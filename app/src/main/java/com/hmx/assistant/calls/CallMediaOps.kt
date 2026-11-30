package com.hmx.assistant.calls

import android.media.AudioManager
import android.os.Binder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import com.hmx.assistant.BuildConfig
import com.hmx.assistant.R
import com.hmx.assistant.shell.IMikaShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.hmx.assistant.calls.CallRuntime.CallProblem
import com.hmx.assistant.calls.CallRuntime.MediaStage
import com.hmx.assistant.calls.CallRuntime.Tracked
import com.hmx.assistant.calls.CallRuntime.Work
import com.hmx.assistant.calls.CallRuntime.Companion.MAX_MEDIA_DIAGNOSTICS
import com.hmx.assistant.calls.CallRuntime.Companion.MUTE_ACK_MS
import com.hmx.assistant.calls.CallRuntime.Companion.FAREWELL_ENDING

// Phone Runtime: Call Audio Bridging, Silence Leases and Recovery
internal suspend fun CallRuntime.probeAudio(): Boolean {
    val helper = shell ?: return false
    val mode = settings.state.value.audioMode
    val epoch = ++probeEpoch
    val probe = withContext(Dispatchers.IO) { runCatching { helper.probeCallAudio(mode.wire) }.getOrNull() }
    if (helper !== shell || mode != settings.state.value.audioMode) return false
    val ready = probe?.getBoolean("ready") == true
    if (epoch == probeEpoch) {
        audioReady = ready
        audioDetail = if (ready) app.getString(R.string.calls_audio_probe_ready)
            else probe?.getString("reason")?.take(160)?.takeIf { it.isNotBlank() }
                ?: app.getString(R.string.calls_audio_probe_unavailable)
        publish()
    }
    return ready
}

/** [pushOwnerTask]: If the status of the task in the real-time call changes, you need to push it (it is in the notes of each round of standard calls, no need to push); [canCue]: See [PhoneDesk.canCue]. */
internal suspend fun CallRuntime.runAudio(w: Work, helper: IMikaShell, session: CallRealtimeSession, pushOwnerTask: Boolean = false,
                                         canCue: Boolean = true) {
    val languageTag = callLanguageTag()
    val greeting = CallPolicy.spokenGreeting(w.config.greeting, hasTask = w.task != null, languageTag = languageTag)
    val notification = app.getString(
        if (greeting.isBlank()) R.string.calls_notification_connected_waiting else R.string.calls_notification_connected,
    )
    if (!notifications.show(w.id, app.getString(R.string.calls_notification_connecting_audio), ringing = false)) {
        throw CallProblem("Call notifications unavailable; returned to the system")
    }
    // Capture is never started while ringing, dialing, held, or in a different call.
    val target = w.track ?: throw CallProblem("The call has ended")
    if (!sameActiveMuteTarget(w, target) || target.suppressed || shell !== helper) {
        throw CallProblem("Call state changed; AI did not connect audio")
    }
    w.mediaStage = MediaStage.MUTE_ACQUIRE
    val mute = acquireTelecomMute(w, target, helper)
    if (!sameActiveMuteTarget(w, target) || target.suppressed || shell !== helper ||
        !settings.state.value.enabled || !mute.isConfirmed(target.service.telecomMuted, microphoneMuted())) {
        throw CallProblem("Call state or mute changed; AI did not connect audio")
    }
    w.mediaStage = MediaStage.SHELL_OPEN
    w.audioHelper = helper
    val audioAccount = target.call.details?.accountHandle
    val channel = awaitCallAudioOpen(
        isCurrent = {
            sameActiveMuteTarget(w, target) && !target.suppressed && shell === helper &&
                target.call.details?.accountHandle == audioAccount &&
                (w.direction != CallDirection.OUTGOING || (audioAccount != null && audioAccount == w.sim?.handle)) &&
                settings.state.value.enabled && w.config.audioMode == settings.state.value.audioMode &&
                mute.isConfirmed(target.service.telecomMuted, microphoneMuted())
        },
        nowMs = SystemClock::elapsedRealtime,
    ) {
        // A successful attempt transfers every descriptor to Work before cancellation can run cleanup.
        // Only the helper's resource-free readiness rejection can request another attempt.
        withContext(NonCancellable + Dispatchers.IO) {
            val result = helper.openCallAudio(w.config.audioMode.wire, w.audioOwner)
            if (result?.getBoolean("ready") != true) {
                if (result?.getString("errorCode") == "cellular_audio_not_ready") return@withContext null
                throw CallProblem(result?.getString("reason")?.take(160)?.takeIf { it.isNotBlank() } ?: "Two-way call audio was not established on this device")
            }
            val down = result.fd("downlink")
            val up = result.fd("uplink")
            if (down == null || up == null ||
                result.getInt("captureRate") != session.inputSampleRate ||
                result.getInt("playRate") != session.outputSampleRate) {
                runCatching { down?.close() }
                runCatching { up?.close() }
                throw CallProblem("The built-in helper's call audio format is incompatible")
            }
            val capture = ParcelFileDescriptor.AutoCloseInputStream(down)
            val playback = ParcelFileDescriptor.AutoCloseOutputStream(up)
            w.capture = capture
            w.playback = playback
            CallPcmBridge(capture, playback) {
                withContext(Dispatchers.IO) { runCatching { helper.flushCallAudio(w.audioOwner) }.getOrDefault(false) }
            }
        }
    }
    if (!sameActiveMuteTarget(w, target) || target.suppressed || shell !== helper ||
        !settings.state.value.enabled || !mute.isConfirmed(target.service.telecomMuted, microphoneMuted())) {
        throw CallProblem("Call state or mute changed; speech not sent")
    }
    // 0 = No time limit: Long press "Never Trigger" for a timeout (the library has special penalties for waiting for Long.MAX_VALUE, and the alarm will not be scheduled)
    val remaining = w.config.maxCallSeconds.takeIf { it > 0 }
        ?.let { (it * 1_000L - (SystemClock.elapsedRealtime() - w.activeElapsed)).coerceAtLeast(1) }
    w.mediaStage = MediaStage.PCM_BRIDGE
    // Telephone front desk: You can only ask the owner for instructions; the owner's reply and task status are only used as prompts and handed over to the model for interpretation, and are not read to the other party as they are;
    // Replies that have not been handed over to the model before hanging up are recorded in the call record (the callback may come from other threads, so write back to the main thread)
    val desk = PhoneDesk(
        ownerTask = { w.ownerTask },
        ask = OwnerAskNotifier(app, app.ownerQuestions, w.ownerConversationId),
        cue = { text, ended -> session.sendCue(text, ended) },
        unrelayed = { reply -> scope.launch { appendTranscript(w.transcript, CallTranscriptLine.OWNER_UNRELAYED, reply) } },
        context = { text -> session.sendContext(text) },
        canCue = canCue,
        languageTag = languageTag,
    )
    try {
        withTimeoutOrNull(remaining ?: Long.MAX_VALUE) {
            coroutineScope {
                val ownerTaskPush = if (pushOwnerTask) launch { desk.pushOwnerTaskChanges() } else null
                // Before arriving at the point, let AI say goodbye first (both suppliers broadcast it literally); when you say goodbye and hang up naturally, it will end in advance.
                val closingJob = CallPolicy.closingDelayMs(remaining)?.let { closingAt ->
                    launch {
                        delay(closingAt)
                        if (work === w && w.stopReason.value == null && w.aiActive &&
                            !target.suppressed && sameActiveMuteTarget(w, target)) {
                            runCatching { session.sendGreeting(CallPolicy.closingLine(languageTag)) }
                        }
                    }
                }
                val watchdog = launch {
                    var lastBytes = -1L
                    var stalled = 0
                    while (true) {
                        delay(if (w.aiActive) 1_500 else 350)
                        // The lock has a natural expiration date (especially the budget that is obtained by pressing and holding the time limit for no time). You can pick it up again when it expires. You cannot release it until the call is finished.
                        if (w.wakeLock?.isHeld == false) acquireCallWakeLock(w)
                        val stats = withContext(Dispatchers.IO) {
                            runCatching { helper.callAudioStats(w.audioOwner) }.getOrNull()
                        }
                        if (stats?.getBoolean("active") != true) {
                            throw CallMediaFailure(shellAudioStopDiagnostic(stats?.getString("reason"))
                                ?: "The device stopped two-way audio; the system is handling the call")
                        }
                        val bytes = stats.getLong("downBytes")
                        if (!w.aiActive) {
                            if (callAudioHasStarted(greeting, bytes, stats.getLong("upBytes"))) {
                                if (!notifications.show(w.id, notification, ringing = false)) {
                                    throw CallProblem("Call notifications unavailable; returned to the system")
                                }
                                w.aiActive = true
                                detail = notification
                                if (w.direction == CallDirection.INCOMING) {
                                    w.result.complete(ok(if (greeting.isBlank()) "Android answered; AI is waiting for the other party to speak"
                                        else "Android answered; the two-way audio bridge is transmitting"))
                                }
                                publish()
                            } else if (SystemClock.elapsedRealtime() - w.activeElapsed >= 7_000) {
                                throw CallMediaFailure("Two-way audio was not established in time; the system is handling the call")
                            }
                        } else {
                            stalled = if (lastBytes == bytes) stalled + 1 else 0
                            if (stalled >= 2) throw CallMediaFailure("Carrier audio input made no progress; the system is handling the call")
                        }
                        lastBytes = bytes
                    }
                }
                try {
                    channel.run(
                        session, greeting, counters = w.mediaCounters,
                        onTranscript = { role, text -> appendTranscript(w.transcript, role, text) },
                        onStage = { stage ->
                            if (work === w && w.voiceStage != stage) {
                                w.voiceStage = stage
                                publish()
                            }
                        },
                        sendDtmf = { digits -> onMain { sendCallDtmf(target, digits, owner = w) } },
                        desk = desk::execute,
                        onFinalTranscript = { role, text ->
                            if (work === w && w.stopReason.value == null && target.phase == CallPhase.ACTIVE &&
                                liveCalls().singleOrNull() === target && liveTranscriptCallId == target.id &&
                                appendTranscript(liveTranscript, role, text)) {
                                publish()
                            }
                        },
                        playedOutputFrames = {
                            withContext(Dispatchers.IO) {
                                val stats = helper.callAudioStats(w.audioOwner)
                                if (stats?.getBoolean("upPlaybackHeadFresh") == true && stats.getBoolean("upPlaybackRouteReady")) {
                                    (stats.getLong("upPlaybackHeadFrames") - stats.getLong("upPlaybackPrimeFrames"))
                                        .coerceIn(0L, stats.getLong("upPlaybackEpochDataBytes") / 2L)
                                } else 0L
                            }
                        },
                        awaitFarewellDrain = { fence ->
                            if (!sameActiveMuteTarget(w, target) || target.suppressed || work !== w) false
                            else awaitFarewellPlayback(helper, w, fence)
                        },
                        commitFarewell = {
                            // No suspension: speech can still cancel the waiter up to this point.
                            if (target.suppressed || w.stopReason.value != null || shell !== helper ||
                                !settings.state.value.enabled || !sameActiveMuteTarget(w, target) ||
                                !mute.isConfirmed(target.service.telecomMuted, microphoneMuted())) false
                            else if (runCatching { target.call.disconnect() }.isSuccess) w.stopReason.record(FAREWELL_ENDING)
                            else false
                        },
                    )
                } finally {
                    watchdog.cancel()
                    closingJob?.cancel()
                    ownerTaskPush?.cancel()
                }
            }
        }
    } finally {
        // End of call: Remove pending questions and notifications, and late replies will no longer be forwarded.
        desk.close()
    }
    // A natural ending already issued the owner-bound disconnect with media still running.
    if (w.stopReason.value == FAREWELL_ENDING) return
    // No time limit: The normal return of the bridge can only end naturally (as caught above). This is the end of the abnormality. Don't lie about the upper limit of the time.
    if (w.config.maxCallSeconds <= 0) return
    val ending = "AI call time limit reached"
    if (!w.stopReason.record(ending)) return
    w.mediaStage = MediaStage.RELEASE
    w.session?.close()
    val restored = restoreAudio(w)
    w.aiActive = false
    w.bridging = false
    if (!restored || work !== w || target.suppressed || !sameActiveMuteTarget(w, target)) return
    // The hang-up may not be confirmed: try several times and don’t put the live phone back into the user’s hand without confirmation the first time.
    var ended = false
    repeat(CallPolicy.HANGUP_ATTEMPTS) {
        if (ended || work !== w || target.suppressed || !sameActiveMuteTarget(w, target)) return@repeat
        ended = runCatching { target.call.disconnect() }.isSuccess &&
            (waitFor(CallPolicy.CONTROL_TIMEOUT_MS) { confirmedEnded(target) } || confirmedEnded(target))
    }
    w.stopReason.refine(ending, if (ended) CallEndText.MAX_DURATION_ENDED
        else "Time limit reached; Android did not confirm hang-up, so the call was returned to the system")
}

internal suspend fun CallRuntime.awaitFarewellPlayback(helper: IMikaShell, w: Work, fence: CallFarewellFence): Boolean {
    suspend fun reached(): Boolean {
        val stats = withContext(Dispatchers.IO) { runCatching { helper.callAudioStats(w.audioOwner) }.getOrNull() }
        return stats?.getBoolean("active") == true && fence.reached(
            playedEpoch = stats.getLong("upPlaybackEpoch", -1L),
            acceptedBytes = stats.getLong("upPlaybackEpochDataBytes", -1L),
            primeFrames = stats.getLong("upPlaybackPrimeFrames", -1L),
            playedFrames = stats.getLong("upPlaybackHeadFrames", -1L),
            fresh = stats.getBoolean("upPlaybackHeadFresh"),
            routed = stats.getBoolean("upPlaybackRouteReady"),
        )
    }
    return withTimeoutOrNull(10_000L) {
        while (!reached()) delay(100L)
        // Keep the collector live through the quiet tail; any new speech cancels this waiter.
        delay(if (fence.explicit) 1_000L else 3_500L)
        reached()
    } == true
}

internal fun CallRuntime.appendTranscript(lines: MutableList<CallTranscriptLine>, role: String, text: String): Boolean {
    val line = CallTranscriptLine(role, text.trim().take(CallHistory.MAX_LINE_LENGTH))
    if (line.text.isEmpty() || lines.lastOrNull() == line) return false
    if (lines.size >= CallHistory.MAX_LINES) lines.removeAt(0)
    lines.add(line)
    return true
}

internal suspend fun CallRuntime.acquireTelecomMute(w: Work, target: Tracked, helper: IMikaShell): TelecomMuteLease {
    val service = target.service
    val lease = awaitTelecomMuteBaseline(
        isCurrent = { sameActiveMuteTarget(w, target) && !target.suppressed && settings.state.value.enabled &&
            shell === helper && runCatching { helper.asBinder().isBinderAlive }.getOrDefault(false) &&
            settings.state.value.credentialsConfigured && w.config.audioMode == settings.state.value.audioMode },
        nowMs = SystemClock::elapsedRealtime,
        sample = { TelecomMuteBaseline(
            cellularModeReady = runCatching { app.getSystemService(AudioManager::class.java)?.mode == AudioManager.MODE_IN_CALL }.getOrDefault(false),
            telecomMuted = service.telecomMuted,
            hardwareMuted = microphoneMuted(),
            observationRevision = service.muteObservationRevision,
        ) },
    )
    w.muteLease = lease
    if (lease.needsMuteRequest) {
        // Mark before the Binder request: an in-flight mute still needs a compensating
        // unmute if the acknowledgement times out while this exact call remains active.
        lease.markMuteRequested()
        if (!service.requestMute(target.call, true)) {
            throw CallProblem("Android did not accept this call's mute request")
        }
    }
    val confirmed = awaitMute {
        sameActiveMuteTarget(w, target) && !target.suppressed &&
            lease.isConfirmed(service.telecomMuted, microphoneMuted())
    }
    if (!confirmed) throw CallProblem("Android did not confirm the call microphone was muted; AI did not connect audio")
    return lease
}

internal fun CallRuntime.sameActiveMuteTarget(w: Work, target: Tracked): Boolean =
    target.phase == CallPhase.ACTIVE && sameMuteTarget(w, target)

internal fun CallRuntime.sameMuteTarget(w: Work, target: Tracked): Boolean =
    work === w && w.track === target && isCurrentCall(target, target.id) &&
        (target.phase == CallPhase.ACTIVE || target.phase == CallPhase.HOLDING) && target.service.tracks(target.call)

internal fun CallRuntime.microphoneMuted(): Boolean? = runCatching {
    app.getSystemService(AudioManager::class.java)?.isMicrophoneMute
}.getOrNull()

internal suspend fun CallRuntime.awaitMute(ready: () -> Boolean): Boolean = withTimeoutOrNull(MUTE_ACK_MS) {
    while (!ready()) delay(40)
    true
} == true

internal suspend fun CallRuntime.shellAudioFailure(w: Work): String? = withContext(Dispatchers.IO) {
    val helper = w.audioHelper ?: return@withContext null
    val stats = runCatching { helper.callAudioStats(w.audioOwner) }.getOrNull() ?: return@withContext null
    if (stats.getBoolean("active")) null else shellAudioStopDiagnostic(stats.getString("reason"))
}

internal suspend fun CallRuntime.restoreAudio(w: Work): Boolean {
    // Release and flush hardware media before making the handset microphone available again.
    val shellRestored = restoreShellAudio(w)
    val muteRestored = restoreTelecomMute(w)
    return shellRestored && muteRestored
}

internal suspend fun CallRuntime.restoreTelecomMute(w: Work): Boolean {
    val lease = w.muteLease ?: return true
    val target = w.track
    fun sameCall() = target != null && sameMuteTarget(w, target)
    val plan = lease.beginRelease(sameCall())
    if (plan == TelecomMuteLease.Release.REQUEST_UNMUTE && target != null) {
        // No suspension since sameCall() above. Do not send a global mute command on a
        // different call, even if this service is still bound after the original call ended.
        target.service.requestMute(target.call, false)
    }
    val restored = awaitMute {
        plan.confirmed(sameCall(), target?.service?.telecomMuted, microphoneMuted())
    }
    if (restored) w.muteLease = null
    return restored
}

internal suspend fun CallRuntime.restoreShellAudio(w: Work): Boolean = withContext(Dispatchers.IO) {
    val helper = w.audioHelper
    runCatching { w.capture?.close() }.onFailure { debugMediaException(w, it) }
    runCatching { w.playback?.close() }.onFailure { debugMediaException(w, it) }
    w.capture = null
    w.playback = null
    if (helper == null) return@withContext true
    runCatching {
        helper.stopCallAudio(w.audioOwner)
        val stats = helper.callAudioStats(w.audioOwner) ?: return@runCatching false
        w.mediaCounters.outputShellAccepted(
            bytes = stats.getLong("upBytes", -1L),
            zeroCount = stats.getLong("upWriteZeroCount", -1L),
            zeroMaxMs = stats.getLong("upWriteZeroMaxMs", -1L),
            lastWriteAgeMs = stats.getLong("upLastWriteAgeMs", -1L),
            playbackHeadFrames = stats.getLong("upPlaybackHeadFrames", -1L),
            flushMaxMs = stats.getLong("upFlushMaxMs", -1L),
            captureSilencedMs = if (stats.getBoolean("clientSilencedKnown")) stats.getLong("clientSilencedMaxMs", -1L) else -1L,
            playbackRebuilds = stats.getLong("upPlaybackRebuilds", -1L),
            rebuildDroppedBytes = stats.getLong("upRebuildDroppedBytes", -1L),
        )
        !stats.getBoolean("active") && stats.getBoolean("microphoneRestored")
    }.onFailure { debugMediaException(w, it) }.getOrDefault(false).also {
        if (it) w.audioHelper = null
    }
}

internal fun CallRuntime.debugMediaException(w: Work, error: Throwable) {
    if (!BuildConfig.DEBUG || w.mediaDiagnosticCount >= MAX_MEDIA_DIAGNOSTICS) return
    w.mediaDiagnosticCount++
    val type = error.javaClass.simpleName.take(64).ifBlank { "Exception" }
    Log.d("MaxCallMedia", "stage=${w.mediaStage.name} exception=$type")
}

/** Never spend the outgoing ringing interval with an unattended cloud session. */
internal fun CallRuntime.validateSessionTarget(w: Work, helper: IMikaShell) {
    prerequisite(ignoreWork = true)?.let { throw CallProblem(it) }
    if (shell !== helper || w.config.audioMode != settings.state.value.audioMode) {
        throw CallProblem("Call audio settings or the built-in helper changed; AI did not connect")
    }
    if (w.direction == CallDirection.INCOMING) {
        validateTarget(w)
    } else {
        requireOutgoingForegroundService(w)
        val target = w.track ?: throw CallProblem("The outgoing call ended; AI did not connect")
        val account = target.call.details?.accountHandle
        if (!sameActiveMuteTarget(w, target) || target.suppressed || !carrierCall(target.call) ||
            target.direction != CallDirection.OUTGOING || account == null || account != w.sim?.handle) {
            throw CallProblem("The outgoing call changed; AI did not connect")
        }
    }
}

internal fun CallRuntime.validateTarget(w: Work) {
    if (w.direction == CallDirection.INCOMING) {
        val t = w.track
        if (t == null || !isCurrentCall(t, w.expectedCallId) || t.phase != CallPhase.RINGING ||
            t.direction != CallDirection.INCOMING || t.suppressed || !t.service.tracks(t.call) || !carrierCall(t.call)) {
            throw CallProblem("The incoming call changed; AI did not answer")
        }
        if (w.automatic) {
            if (!canAutomaticallyAnswerHere()) throw CallProblem("Background standby unavailable; the system is handling this incoming call")
            val config = settings.state.value
            val initial = t.initialRingPolicy
            if (autoPauseWriting || initial == null ||
                !CallPolicy.callerAllowed(initial, t.number, t.ringObservedWallMs, t.type, confirmedStranger(t)) ||
                !CallPolicy.callerAllowed(config, t.number, type = t.type, isStranger = confirmedStranger(t)) || config.audioMode != w.config.audioMode ||
                SystemClock.elapsedRealtime() - t.ringObservedAt > CallPolicy.AUTO_ANSWER_WINDOW_MS) {
                throw CallProblem("The incoming call timed out or no longer matches the auto-answer rules")
            }
        }
    } else {
        if (liveCalls().isNotEmpty()) throw CallProblem("A call is already active; not dialed")
        validateLockedDial(w)
    }
}
