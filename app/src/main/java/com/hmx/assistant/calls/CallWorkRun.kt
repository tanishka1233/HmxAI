package com.hmx.assistant.calls

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.telecom.PhoneAccount
import android.telecom.TelecomManager
import android.telecom.VideoProfile
import android.util.Log
import com.hmx.assistant.BuildConfig
import com.hmx.assistant.R
import com.hmx.assistant.voice.cascade.CallUse
import com.hmx.assistant.voice.cascade.CascadeCallProvider
import com.hmx.assistant.voice.model.VoiceErrorCategory
import com.hmx.assistant.voice.model.VoiceModelError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.hmx.assistant.calls.CallRuntime.CallProblem
import com.hmx.assistant.calls.CallRuntime.MediaStage
import com.hmx.assistant.calls.CallRuntime.Work
import com.hmx.assistant.calls.CallRuntime.Companion.MAX_MEDIA_DIAGNOSTICS
import com.hmx.assistant.calls.CallRuntime.Companion.FAREWELL_ENDING
import com.hmx.assistant.calls.CallRuntime.Companion.TOKEN

// Phone runtime: Execution, wakelock and cancellation of a AI call
internal fun CallRuntime.startWork(attempt: Work) {
    check(work == null)
    work = attempt
    detail = app.getString(
        if (attempt.automatic) R.string.calls_answer_pending else R.string.calls_notification_preparing,
    )
    if (attempt.automatic) {
        attempt.autoDelayEndsAt = SystemClock.elapsedRealtime() + attempt.config.autoAnswerDelaySeconds * 1_000L
    }
    attempt.job = scope.launch(start = CoroutineStart.LAZY) { runWork(attempt) }
    publish()
    attempt.job?.start()
}

internal suspend fun CallRuntime.waitAutoAnswerDelay(w: Work) {
    while (w.automatic) {
        val remaining = (w.autoDelayEndsAt ?: break) - SystemClock.elapsedRealtime()
        if (remaining <= 0L) break
        withTimeoutOrNull(minOf(1_000L, remaining)) { w.skipAutoDelay.await() }
        publish()
    }
    w.autoDelayEndsAt = null
    detail = app.getString(R.string.calls_notification_answer_preparing)
    publish()
}

/** A user-confirmed outgoing attempt owns a temporary lease, independent of auto-answer. */
internal suspend fun CallRuntime.ensureOutgoingForegroundService(w: Work) {
    if (standbyService == null) {
        if (!requestCallForegroundService(incoming = false)) {
            throw CallProblem(standbyStartError ?: "Outgoing-call background service failed to start; not dialed")
        }
        if (!awaitCallForegroundReady(
                isStarting = { standbyStarting },
                isReady = { work === w && standbyService?.leaseAvailable == true },
            )) {
            throw CallProblem(standbyStartError ?: "Android did not confirm the outgoing-call background service started; not dialed")
        }
    }
    requireOutgoingForegroundService(w)
}

internal fun CallRuntime.requireOutgoingForegroundService(w: Work) {
    val leaseReady = standbyService?.leaseAvailable == true && CallStandbyService.notificationsAvailable(app)
    if (work !== w || !leaseReady || !hasOutgoingForegroundWork()) {
        throw CallProblem(standbyStartError ?: "Outgoing-call background service unavailable; AI did not continue")
    }
}

internal suspend fun CallRuntime.runWork(w: Work) {
    try {
        if (!notifications.show(w.id, detail.orEmpty(), ringing = w.direction == CallDirection.INCOMING)) {
            throw CallProblem("Turn on AI call notifications to cancel or take over at any time")
        }
        if (!interactiveForeground()) acquireCallWakeLock(w, 20_000L)
        if (w.direction == CallDirection.OUTGOING) ensureOutgoingForegroundService(w)
        if (w.automatic) waitAutoAnswerDelay(w)
        prerequisite(ignoreWork = true)?.let { throw CallProblem(it) }
        validateTarget(w)
        val helper = shell ?: throw CallProblem("MAX built-in helper is not connected")
        val migrated = realtimeController.migrated
        val standard = standardCalls
        // Standard call: The status of the task is appended to the front desk of the phone as a trailing note in each round, and the system prompts that the bytes remain unchanged.
        val languageTag = callLanguageTag()
        val ownerBackground = w.ownerTask?.let { PhoneDesk.background(it, languageTag = languageTag) }
        val provider = if (standard) CascadeCallProvider(cascade, CallUse.Phone, background = ownerBackground,
            meter = w.ownerConversationId?.let(app.conversations::meter)) else if (migrated) {
            try {
                realtimeController.callProvider()
            } catch (e: VoiceModelError) {
                throw CallProblem("Realtime voice configuration unavailable; check the voice model")
            }
        } else ProfileRealtimeProvider()
        val profile = if (migrated) {
            activeVoiceProfile()
        } else {
            voiceProfiles.get(w.config.activeVoiceProfileId)
                ?: throw CallProblem("Realtime voice configuration unavailable; select it again")
        }
        val credentials = if (standard) VolcRealtimeCredentials() else if (migrated) {
            try {
                realtimeController.credentials()
            } catch (e: VoiceModelError) {
                throw CallProblem("Realtime voice credentials unavailable; save them again")
            }
        } else {
            withContext(Dispatchers.IO) { voiceProfiles.credentials(profile.id) }
                ?: throw CallProblem("Realtime voice credentials unavailable; save them again")
        }
        if (!probeAudio()) throw CallProblem(audioDetail ?: "Two-way call audio is unavailable on this device")
        if (shell !== helper || w.config.audioMode != settings.state.value.audioMode) {
            throw CallProblem("Call audio settings changed; try again")
        }
        validateTarget(w)
        val ownerRules = withContext(Dispatchers.IO) {
            runCatching { instructions.promptSnapshot() }
                .getOrElse { throw CallProblem("Could not read the call brief; AI did not operate the call") }
        }
        validateTarget(w)
        // The current phone prompt is in the front, and the phone front desk explanation is in the back; the real-time call writes the status of the task at the beginning into the prompt, and then pushes it if it changes later.
        val systemPrompt = PhoneDesk.systemPrompt(
            CallPolicy.prompt(w.config.systemPrompt, w.direction, ownerRules, task = w.task, languageTag = languageTag) + CallRuntime.phoneDtmfPrompt(languageTag),
            task = w.task.takeIf { w.direction == CallDirection.OUTGOING },
            openingOwnerTask = if (standard) null else PhoneDesk.renderOwnerTask(w.ownerTask?.value, languageTag = languageTag),
            canCue = PhoneDesk.canCue(standard, profile.protocol),
            languageTag = languageTag,
        )
        try {
            provider.validate(profile, systemPrompt, enablePhoneDtmf = true)
        } catch (_: IllegalArgumentException) {
            throw CallProblem("Realtime voice configuration or this brief is invalid; AI did not operate the call. Check the configuration or shorten the brief.")
        } catch (_: VoiceModelError) {
            throw CallProblem("Realtime voice configuration unavailable; AI did not operate the call")
        }
        val session = startCallSession(
            direction = w.direction,
            connect = {
                validateSessionTarget(w, helper)
                w.mediaStage = MediaStage.VOLC_CONNECT
                val connected = withTimeoutOrNull(5_000L) {
                    provider.connect(profile, credentials, systemPrompt, enablePhoneDtmf = true, languageTag = languageTag)
                        .also { w.session = it } // Adopt before the timeout/cancellation boundary.
                } ?: throw CallProblem("Realtime voice connection timed out; AI did not take over")
                if (!connected.setMuted(true)) throw CallProblem("Realtime voice service did not become ready")
                validateSessionTarget(w, helper)
                connected
            },
            awaitCarrier = {
                if (!withContext(Dispatchers.IO) { access.ready() }) {
                    armed = false
                    throw CallProblem("System call-management permission unavailable; AI did not operate the call")
                }
                prerequisite(ignoreWork = true)?.let { throw CallProblem(it) }
                val ringingCall = w.track
                if (w.automatic && ringingCall != null && (ringingCall.initialRingPolicy?.incomingScope == IncomingScope.STRANGERS ||
                        settings.state.value.incomingScope == IncomingScope.STRANGERS)) {
                    val number = ringingCall.number
                    if (number == null || !isUnsavedNumber(number) || ringingCall.number != number) {
                        throw CallProblem(app.getString(R.string.calls_strangers_note))
                    }
                }
                validateTarget(w)
                w.mediaStage = MediaStage.TELECOM_CONNECT
                if (w.direction == CallDirection.INCOMING) {
                    val target = w.track ?: throw CallProblem("The call has ended")
                    w.answerSent = true
                    w.telecomActionIssued = true
                    detail = "Waiting for Android to confirm the answer"
                    if (runCatching { target.call.answer(VideoProfile.STATE_AUDIO_ONLY) }.isFailure) {
                        throw CallProblem("Android could not send the answer request")
                    }
                    publish()
                } else {
                    if (liveCalls().isNotEmpty() || managedCallPresent() != false) throw CallProblem("A call is already active or the line is not confirmed idle; not dialed")
                    val sim = w.sim ?: throw CallProblem("No SIM available")
                    val number = w.requestedNumber ?: throw CallProblem("No phone number available")
                    // Recheck the chosen account before placing the call; Telecom must not fall
                    // back to another SIM if the selection disappeared during preparation.
                    readSims()
                    if (w.lockedDialTicket != null && !withContext(Dispatchers.IO) { access.ready() }) {
                        armed = false
                        throw CallProblem("System call-management permission unavailable; locked dial not performed")
                    }
                    if (sims.none { it.handle == sim.handle }) throw CallProblem("The selected dialing SIM is no longer available; choose again")
                    prerequisite(ignoreWork = true)?.let { throw CallProblem(it) }
                    if (liveCalls().isNotEmpty() || managedCallPresent() != false) throw CallProblem("A call is already active or the line is not confirmed idle; not dialed")
                    if (isEmergency(number) != false) throw CallProblem("Could not confirm this number is safe to dial")
                    val extras = Bundle().apply {
                        putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, sim.handle)
                        putBundle(TelecomManager.EXTRA_OUTGOING_CALL_EXTRAS, Bundle().apply { putString(TOKEN, w.id) })
                    }
                    validateLockedDial(w)
                    requireOutgoingForegroundService(w)
                    w.placed = true
                    w.telecomActionIssued = true
                    val issued = try {
                        checkNotNull(telecom).placeCall(Uri.fromParts(PhoneAccount.SCHEME_TEL, number, null), extras)
                        true
                    } catch (_: SecurityException) {
                        false
                    } catch (_: RuntimeException) {
                        false
                    }
                    lockedDial?.takeIf { it.ticket === w.lockedDialTicket }?.let {
                        finishLockedDial(it, if (issued) "Waiting for Android to confirm the locked dial" else "Android rejected the locked dial")
                    }
                    if (!issued) {
                        throw CallProblem("Android rejected the call")
                    }
                    if (!waitFor(CallPolicy.DIAL_TIMEOUT_MS) { w.track != null }) {
                        throw CallProblem("No Android call callback for this number; check the system dialer")
                    }
                }
                val limit = if (w.direction == CallDirection.INCOMING) CallPolicy.CONTROL_TIMEOUT_MS else 55_000L
                if (!waitFor(limit) { w.track?.phase == CallPhase.ACTIVE }) {
                    throw CallProblem("Android did not confirm the call connected; the system is handling the call")
                }
                val target = w.track ?: throw CallProblem("The call has ended")
                if (!carrierCall(target.call) || liveCalls().singleOrNull() !== target) {
                    throw CallProblem("AI cannot safely take over the current call")
                }
                w.activeAt = System.currentTimeMillis()
                w.activeElapsed = SystemClock.elapsedRealtime()
                acquireCallWakeLock(w)
                w.bridging = true
                detail = "Connected; establishing two-way audio"
                publish()
            },
        )
        runAudio(w, helper, session, pushOwnerTask = !standard, canCue = PhoneDesk.canCue(standard, profile.protocol))
    } catch (e: CancellationException) {
        // Coroutine cancellation may carry a secondary descriptor-close exception.
        if (BuildConfig.DEBUG) e.suppressed.take(MAX_MEDIA_DIAGNOSTICS).forEach { debugMediaException(w, it) }
        throw e
    } catch (e: CallProblem) {
        debugMediaException(w, e)
        w.stopReason.record(e.message ?: "AI call not ready")
    } catch (e: CallMediaFailure) {
        debugMediaException(w, e)
        if (w.stopReason.value == null) {
            w.stopReason.record(shellAudioFailure(w) ?: e.message ?: "Call audio disconnected")
        }
    } catch (e: VolcRealtimeException) {
        debugMediaException(w, e)
        w.stopReason.record(when (e.kind) {
            VolcRealtimeException.Kind.AUTH -> "Realtime voice service rejected authentication; check the call voice credentials and service activation"
            VolcRealtimeException.Kind.RATE_LIMITED -> "Realtime voice reached its service limit; the system is handling the call"
            VolcRealtimeException.Kind.TIMEOUT, VolcRealtimeException.Kind.NETWORK -> "Realtime voice connection unavailable; the system is handling the call"
            VolcRealtimeException.Kind.BACKPRESSURE -> "Realtime audio congested; the system is handling the call"
            else -> "Realtime voice service could not continue; check the call configuration"
        })
    } catch (e: VoiceModelError) {
        debugMediaException(w, e)
        w.stopReason.record(when (e.category) {
            VoiceErrorCategory.AUTH_FAILED -> "Realtime voice service rejected authentication; check the call voice credentials and service activation"
            VoiceErrorCategory.RATE_LIMITED -> "Realtime voice reached its service limit; the system is handling the call"
            VoiceErrorCategory.TIMEOUT, VoiceErrorCategory.NETWORK -> "Realtime voice connection unavailable; the system is handling the call"
            else -> "Realtime voice service could not continue; check the call configuration"
        })
    } catch (e: Exception) {
        debugMediaException(w, e)
        w.stopReason.record("AI audio connection failed; the system is handling the call")
    } finally {
        withContext(NonCancellable) {
            w.mediaStage = MediaStage.RELEASE
            runCatching { w.session?.close() }.onFailure { debugMediaException(w, it) }
            val restored = try { restoreAudio(w) } finally { releaseCallWakeLock(w) }
            if (w.stopReason.value == FAREWELL_ENDING) {
                val target = w.track
                val ended = target != null && (confirmedEnded(target) ||
                    waitFor(CallPolicy.CONTROL_TIMEOUT_MS) { confirmedEnded(target) } || confirmedEnded(target))
                w.stopReason.refine(FAREWELL_ENDING, if (ended) CallEndText.FAREWELL_ENDED
                    else "Call wrapped up; Android did not confirm hang-up, so it was returned to the system")
            }
            val reason = w.stopReason.value ?: "AI exited; the system is handling the call"
            if (BuildConfig.DEBUG) w.mediaCounters.playbackDiagnostic()?.let { Log.d("MaxCallMedia", "playback $it") }
            w.track?.let {
                if (w.telecomActionIssued) {
                    val answeredByAi = w.aiActive && w.direction == CallDirection.INCOMING
                    val summaryRequested = settings.state.value.summaryEnabled && w.transcript.isNotEmpty()
                    val record = CallRecord(w.id, it.number, w.direction, w.activeAt ?: it.createdAt,
                        System.currentTimeMillis(), reason, w.transcript.toList(), task = w.task,
                        audioReport = w.mediaCounters.recordReport(),
                        summaryStatus = if (summaryRequested) SummaryStatus.PENDING else SummaryStatus.NOT_REQUESTED)
                    scope.launch {
                        records.append(record)
                        if (answeredByAi) notifications.completed(w.id, record.number, w.direction,
                            summaryPending = summaryRequested)
                        if (summaryRequested) summarizeCall(w.id, record.transcript)
                    }
                }
            }
            if (work === w) {
                lockedDial?.takeIf { it.ticket === w.lockedDialTicket }?.let {
                    finishLockedDial(it, reason, cancelUnplacedWork = false)
                }
                work = null
                detail = if (restored) reason else "$reason; audio recovery is not yet confirmed"
                if (w.lockedDialTicket != null) lockedDialDetail = detail
                stopBackgroundStandbyIfUnneeded()
                if (w.telecomActionIssued && w.track?.phase == CallPhase.ACTIVE) notifications.handoff()
                else notifications.clear()
                publish()
            }
            w.result.complete(fail(detail ?: reason))
            w.cleaned.complete(restored)
        }
    }
}

/** Only a pending AI attempt or active call can hold a timed partial wake lock. */
internal fun CallRuntime.acquireCallWakeLock(w: Work, timeoutMs: Long = CallStandbyPolicy.activeWakeBudgetMs(w.config.maxCallSeconds)) {
    releaseCallWakeLock(w)
    runCatching { w.wakeLock = app.timedPartialWakeLock("MAX:ActiveCall", timeoutMs) }
        .onFailure { debugMediaException(w, it) }
}

/** The CPU lock is not counted and released by itself when the point is reached (the screen is not lit); when the power service cannot be obtained, it is null, acquire and the error is thrown as usual. */
internal fun Context.timedPartialWakeLock(tag: String, timeoutMs: Long): PowerManager.WakeLock? {
    val power = getSystemService(PowerManager::class.java) ?: return null
    return power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag).apply {
        setReferenceCounted(false)
        acquire(timeoutMs)
    }
}

internal fun CallRuntime.releaseCallWakeLock(w: Work) {
    val lock = w.wakeLock ?: return
    w.wakeLock = null
    runCatching { if (lock.isHeld) lock.release() }.onFailure { debugMediaException(w, it) }
}

internal fun CallRuntime.cancelWork(reason: String): Work? {
    val active = work ?: return null
    active.stopReason.record(reason)
    active.track?.suppressed = true
    active.job?.cancel()
    publish()
    return active
}

internal suspend fun CallRuntime.awaitCleanup(w: Work?): Boolean =
    w == null || withTimeoutOrNull(CallPolicy.CONTROL_TIMEOUT_MS) { w.cleaned.await() } == true

internal suspend fun CallRuntime.awaitResult(w: Work): CallActionResult = try {
    w.result.await()
} catch (e: CancellationException) {
    if (!w.telecomActionIssued && !w.automatic && work === w) cancelWork("Action canceled; the system is handling the call")
    throw e
}

internal suspend fun CallRuntime.waitFor(timeout: Long, test: () -> Boolean): Boolean =
    withTimeoutOrNull(timeout) { changes.first { test() }; true } == true
