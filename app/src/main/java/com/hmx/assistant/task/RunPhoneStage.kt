package com.hmx.assistant.task

import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.core.cap.phone.AppPacePlan
import com.hmx.assistant.core.device.shell.AccessibilityRepair
import com.hmx.assistant.core.device.shell.HelperRestart
import com.hmx.assistant.settings.ui.StatusCopy
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.DeadObjectException
import android.os.IBinder
import android.util.DisplayMetrics
import android.os.RemoteException
import android.util.Log
import com.hmx.assistant.cap.phone.a11y.AndroidScreen
import com.hmx.assistant.cap.phone.a11y.AppCopyReader
import com.hmx.assistant.cap.phone.a11y.CalendarBulkWriter
import com.hmx.assistant.cap.phone.a11y.LazyPhoneScreen
import com.hmx.assistant.cap.phone.a11y.ScreenAccessibility
import com.hmx.assistant.cap.phone.a11y.PhoneUnavailable
import com.hmx.assistant.cap.phone.a11y.launchableApps
import com.hmx.assistant.task.ConfirmationNotifier
import com.hmx.assistant.MaxApp
import com.hmx.assistant.chat.ConversationStore
import com.hmx.assistant.core.agent.GateReason
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.device.access.AppAccessDenied
import com.hmx.assistant.core.run.RunOrigin
import com.hmx.assistant.core.safety.gate.TargetAppRestoreFailed
import com.hmx.assistant.core.screen.uistate.ActionResult
import com.hmx.assistant.cap.phone.display.AgentDisplay
import com.hmx.assistant.cap.phone.display.LazyAgentDisplay
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.settings.Prerequisites
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.hmx.assistant.core.cap.web.WEB
import com.hmx.assistant.task.TaskRun.Companion.SHELL_WAIT_MS
import com.hmx.assistant.task.TaskRun.Companion.DISPLAY_RETRY_MS
import com.hmx.assistant.task.TaskRun.Companion.WAITING_DISPLAY
import com.hmx.assistant.task.TaskRun.Companion.A11Y_WAIT_MS
import com.hmx.assistant.task.TaskRun.Companion.NO_PHONE_HELPER
import com.hmx.assistant.task.TaskRun.Companion.NO_PHONE_HELPER_USB
import com.hmx.assistant.task.TaskRun.Companion.NO_PHONE_HELPER_SHIZUKU
import com.hmx.assistant.task.TaskRun.Companion.TAG

// Run the assembly: connect the mobile phone, prepare the mobile phone port, and lock the screen level
internal suspend fun TaskRun.assemblePhone(a: RunAssembly): RunPhone {
    var watcher by a::watcher
    var afterTask by a::afterTask
    var accessGuard by a::accessGuard
    var smsPrivacy by a::smsPrivacy
    val appAccess = (service.application as MaxApp).appAccess
    val metrics = phoneRuntime.mainScreenMetrics()
    // The rhythm of operation in App (Settings › Task running, uncovered App follows the overall situation; evaluation and real machine acceptance are covered by hooks,
    // When the hook is set to a gear, pressing the application coverage does not participate - the evaluation requires confirmation)
    val hooked = env.evalHooks.operatingPace
    val pace = AppPacePlan(hooked ?: FeatureFlags.get(service).operatingPace(), if (hooked == null) FeatureFlags.get(service).appPaceOverrides() else emptyMap())
    // Whether the assistant is connected; it is considered connected until it is connected to the phone (do not look at it in the web page and sandbox steps)
    val shellUp = MutableStateFlow(true)
    val states = DeviceStateWatcher(service) { id -> phone?.shell?.topTaskId(id) ?: -1 }.also { watcher = it }

    val phoneScreen = LazyPhoneScreen(metrics.widthPixels, metrics.heightPixels,
        listApps = { withContext(Dispatchers.IO) { launchableApps(service.packageManager, service.packageName) } },
        // App in another user wants to ask the built-in assistant: Ask only when the assistant is already connected, and do not answer it for it
        appCopies = {
            phoneServices.hub.shell.value?.let { s ->
                withContext(Dispatchers.IO) { runCatching { AppCopyReader.read(s, launchableApps(service.packageManager, service.packageName)) }.getOrNull() }
            }.orEmpty()
        },
        // Shared files of audio, pictures, and videos will always be handed over to AndroidScreen (see connectPhone). You can directly report the sharing here without checking the ability to answer the phone.
        canShareAudio = true,
        canShareImage = true,
        canShareVideo = true,
        calendarBulkWriter = { events ->
            withContext(Dispatchers.IO) { CalendarBulkWriter.insert(service, events) }
        },
    ) { connectPhone(a, appAccess, metrics, pace, shellUp, states) }
    val accessedPhone = com.hmx.assistant.core.screen.uistate.AppAccessScreenPort(
        phoneScreen, appAccess,
        packages = { phone?.screen?.accessPackages().orEmpty() },
        protectedUi = { appAccess.sensitiveUi }, ownPackage = service.packageName,
        windowToken = { ScreenAccessibility.windowGeneration() },
    ).also { accessGuard = it }
    val privatePhone = com.hmx.assistant.core.cap.phone.sms.SmsPrivateScreen(accessedPhone).also { smsPrivacy = it }
    afterTask = phoneScreen.afterTask
    return RunPhone(appAccess, metrics, pace, shellUp, states, phoneScreen, accessedPhone, privatePhone)
}

/**
 * Take a mobile phone seat before picking up the phone for the first time (the seat will be kept until the end of the task, and will be released at the end of [TaskCenter].
 * When there is no seat, stop at "Waiting for "conversation" to use up the phone", click to jump to the conversation occupying the first seat; after taking it, put back the sentence before "waiting".
 * If you wait, you may not send it out until after you get it (first come, first wait, or give a seat to grab a seat), so you only put it back when the status is still the sentence you sent.
 */
private suspend fun TaskRun.takePhoneSeat() {
    val before = runState._state.value
    var waiting: TaskState? = null
    service.center.seats.take(key) { holders ->
        val holderConv = holders.firstOrNull()?.let { service.center.byKey(it) }?.conversationId
        val title = holderConv?.let { ConversationStore.shared(service).title(it) }
        val held = TaskState.Held(GateReason.waitingSeat(seatWaitCopy(title), holderConv))
        waiting = held
        publish(held)
    }
    // Will not be put back when interrupted by cancellation or pause: ending or pausing will send status
    if (waiting != null && runState._state.value == waiting) publish(before)
}

/** Connect the mobile phone: Connect the built-in assistant, wait for accessibility, and prepare the virtual screen (built until the first launch_app); if anything is missing, report phone_unavailable. */
internal suspend fun TaskRun.connectPhone(a: RunAssembly, appAccess: com.hmx.assistant.settings.AppAccessStore, metrics: DisplayMetrics, pace: AppPacePlan, shellUp: MutableStateFlow<Boolean>, states: DeviceStateWatcher): AndroidScreen {
    var connection by a::connection
    var mute by a::mute
    var shellDeath by a::shellDeath
    var shellBinder by a::shellBinder
    var dispatcher by a::dispatcher
    val resources = a.resources
    val side = a.side
    // The version requirement is for mobile operation only; old systems can still chat, use web pages and sandboxes, and should not be directed to pair with unsupported assistants.
    if (Build.VERSION.SDK_INT < Prerequisites.MIN_SDK) throw PhoneUnavailable(TaskService.TOO_OLD)
    takePhoneSeat()
    val conn = connection ?: phoneServices.sharedShell.acquire().also { connection = it }
    val shell = withTimeoutOrNull(SHELL_WAIT_MS) { conn.shell.filterNotNull().first() }
        ?: run {
            phoneServices.setupPrompt.request(conversationId, runState.runId.value)
            // The assistant that was started with only the USB command stopped: Run the command again according to the truth and prevent people from looking for wireless debugging
            throw PhoneUnavailable(
                when (phoneServices.shellControl.restart) {
                    HelperRestart.UsbCommand -> NO_PHONE_HELPER_USB
                    HelperRestart.Shizuku -> NO_PHONE_HELPER_SHIZUKU
                    HelperRestart.Wireless, HelperRestart.None -> NO_PHONE_HELPER
                },
            )
        }
    // The service is stuck at "open but not running" and is automatically restarting. Wait for a while, fix it and continue working on it. Give up and report the error as usual.
    val a11y = AccessibilityRepair.awaitService(ScreenAccessibility.instance, phoneServices.recovery.accessibilityRepair.phase, A11Y_WAIT_MS)
        ?: throw PhoneUnavailable(StatusCopy.accessibilityUnavailable(phoneServices.recovery.accessibility.value.enabled))
    recovery.beginRun(shell, key)
    // Only the tasks that have been used on the mobile phone are followed by shell: shell is gone, and the virtual screen is gone together with the App above.
    shellDeath = IBinder.DeathRecipient {
        shellDied = true
        val running = loop
        if (running != null) running.cancel() else job?.cancel()
    }.also { shell.asBinder().linkToDeath(it, 0) }
    shellBinder = shell.asBinder()
    side.launch { conn.shell.map { it != null }.collect { shellUp.value = it } }
    val agentDisplay = LazyAgentDisplay(metrics.widthPixels, metrics.heightPixels, sizeOf = { it.width to it.height }) {
        suspend fun create() = resources.acquire(Dispatchers.IO, AgentDisplay::release) { AgentDisplay(shell, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi, service.getSystemService(DisplayManager::class.java)) }
        try {
            create()
        } catch (e: Exception) {
            if (e is CancellationException || e !is IllegalStateException && e !is RemoteException) throw e
            if (!service.otherRunHasDisplay(this@connectPhone)) throw e
            // The shell cannot build a second screen: this task is queued at the back, wait until all the screens for other tasks are released before building it again
            publish(TaskState.Held(GateReason.queued(WAITING_DISPLAY)))
            while (service.otherRunHasDisplay(this@connectPhone)) delay(DISPLAY_RETRY_MS)
            create()
        }.also { d ->
            activePhoneDisplay = d
            runState._displayId.value = d.displayId
            runState._pipInput.value = PipInputImpl(shell, d)
            side.launch {
                combine(d.frames, runState._appShown.flow) { frame, shown -> frame to shown }.collect { (frame, shown) ->
                    if (dispatcher?.surface != WEB) {
                        val allowed = frame.takeIf { a.previewAllowed() }
                        if (dispatcher?.surface != WEB) {
                            runState._frames.value = allowed
                            runState._phoneFrames.value = allowed.takeIf { shown }
                        }
                    }
                }
            }
            side.launch {
                appAccess.state.collect {
                    if (dispatcher?.surface != WEB && !a.previewAllowed()) {
                        runState._frames.value = null
                        runState._phoneFrames.value = null
                    }
                }
            }
        }
    }
    val audio = recovery.audioMute(shell, key).also { mute = it }
    val muter = phoneRuntime.appMuter(shell, audio)
    // Occupy the name in the registration: the share in another user is occupied separately, and the original share is not blocking each other; if you are still using it for the occupied task, ask the built-in assistant
    fun claimKey(pkg: String, user: Int?) = if (user == null) pkg else "$pkg@$user"
    fun stillUsed(pkg: String, user: Int?): () -> Boolean = {
        runCatching { if (user == null) shell.displayOfPackage(pkg) else shell.displayOfPackageInUser(pkg, user) }.getOrDefault(-1) >= 0
    }
    val screen = AndroidScreen(
        a11y, shell, agentDisplay, { recovery.markClipHeld(it) },
        clipLock = service.clipLock, checkOtherTasks = true,
        reserve = { pkg -> service.reservePackage(pkg, key, stillUsed(pkg, null)) },
        reserveCopy = { pkg, user -> service.reservePackage(claimKey(pkg, user), key, stillUsed(pkg, user)) },
        appFree = { pkg, user -> service.packageFree(claimKey(pkg, user), key, stillUsed(pkg, user)) },
        // When the model is needed, wait: When waiting, the interface says "Waiting for another task to finish certain App" (it is still working and does not need to be handled by you). After waiting, put back the original sentence.
        awaitApp = { pkg, user, timeoutMs, free ->
            phoneRuntime.waitingForApp(ConfirmationNotifier.appLabel(service, pkg)) { service.awaitPackage(claimKey(pkg, user), key, timeoutMs, free) }
        },
        clipSaved = { original, ours -> recovery.saveClip(original, ours) },
        handedOver = { handoverRef?.handedOver == true },
        // Type one paragraph at a time; limit browsing speed by App (like human/override in settings) and type more slowly
        typing = { pkg -> pace.of(pkg).typing() },
        // Quiet before starting, and there will be no sound for the first few seconds; restore if startup is refused.
        beforeOpen = muter::beforeOpen,
        notOpened = muter::notOpened,
        appAccess = appAccess,
        shareAudioFile = { path -> phoneRuntime.shareWorkspaceAudio(path) },
        shareImageFile = { path -> shareWorkspaceImage(path) },
        shareVideoFile = { path -> shareWorkspaceVideo(path) },
    )
    val side0 = PhoneSide(shell, a11y, screen, agentDisplay, muter)
    phone = side0
    phoneRuntime.watchTarget(side0, states)
    return screen
}

    // Move back to the virtual screen and wait for the window to appear. Agent Then read the screen to read it.
    internal suspend fun TaskRun.moveTask(taskId: Int, to: Int): Boolean {
        val p = phone ?: return false
        val moved = withContext(Dispatchers.IO) { runCatching { p.shell.moveTask(taskId, to) }.getOrDefault(false) }
        if (moved && to == p.display.current?.displayId) p.screen.awaitContent()
        return moved
    }
    // The App that was moved back was originally on the virtual screen, and the screen must have been built; without a screen, there is nothing to move back.
    internal suspend fun TaskRun.moveBackToAgent(taskId: Int): Boolean {
        val id = phone?.display?.current?.displayId ?: return false
        return moveTask(taskId, id)
    }

internal suspend fun TaskRun.moveBackTarget(ph: RunPhone, fromMainOnly: Boolean = false): Boolean {
    val p = phone ?: return false
    val displayId = p.display.current?.displayId ?: return false
    val target = p.screen.target.value ?: return true
    return try {
        withContext(Dispatchers.IO) {
            restoreTargetApp(p.screen._target, p.shell, displayId, fromMainOnly, ::moveBackToAgent) { app ->
                try {
                    if (app.userId >= 0) ph.accessedPhone.openAppCopy(app.packageName, app.userId, cold = false)
                    else ph.accessedPhone.openApp(app.packageName, cold = false)
                } catch (e: AppAccessDenied) {
                    ActionResult.Failed(e.code)
                }
            }
        }
    } catch (_: DeadObjectException) {
        false
    } catch (_: RemoteException) {
        throw TargetAppRestoreFailed(target.packageName, "Couldn't check the current task for ${target.packageName}.")
    }
}

internal suspend fun TaskRun.assembleGate(ph: RunPhone): TaskGate {
    val shellUp = ph.shellUp
    val states = ph.states
    val app = service.application as MaxApp
    // WeChat only uses the independent authorization of the currently bound session; the Channel source and original confirmation/takeover rules are still retained.
    // Interface tasks follow the switch of the local machine (the judgment is rechecked each time); for scheduled tasks, either remote/local switch can be used.
    val unlockAuthorized = taskUnlockAuthorization(provenance.origin, channelPeer,
        localUnlockEnabled = { app.deviceAccess.settings.localEnabled }) { peer ->
        app.wechat.store.canUnlock(peer)
    }
    // Local tasks (interface/timing) will be distributed locally when the local switch is on; remote sources will always be distributed remotely.
    fun useLocalUnlock() = (provenance.origin == RunOrigin.Ui || provenance.origin == RunOrigin.Trigger) &&
        app.deviceAccess.settings.localEnabled
    var unlockWasLocal = false
    val taskGate = TaskGate(states.locked, shellUp,
        refreshLocked = states::refresh,
        unattendedUnlock = unlockAuthorized?.let { authorized ->
            {
                // The global action of locking back is unobstructed, and the notification of guarding is gone; if neither is present, the obligation to "lock back" will not be fulfilled and the unlock will not be performed.
                // After turning off the screen overnight, the accessibility service may be disconnecting and reconnecting or automatically repairing: the same bounded wait as when picking up the phone, and it will not unlock until it waits.
                if (AccessibilityRepair.awaitService(ScreenAccessibility.instance,
                        phoneServices.recovery.accessibilityRepair.phase, A11Y_WAIT_MS) == null) {
                    states.refresh()
                    "accessibility_unavailable"
                } else if (!service.startUnlockGuard()) {
                    states.refresh()
                    "notification_unavailable"
                } else {
                    unlockWasLocal = useLocalUnlock()
                    val result = try {
                        if (unlockWasLocal) app.deviceAccess.access.unlockLocal(authorized)
                        else app.deviceAccess.access.unlock(authorized)
                    } catch (e: CancellationException) {
                        // After cancellation, the system may still complete the injected input: change the permanent warning to remind the user to check the lock screen
                        service.notifyRelockFailed()
                        throw e
                    } catch (e: Exception) {
                        service.notifyRelockFailed()
                        throw e
                    }
                    // Only when it is really unlocked will the lockback obligation be mounted; if it is not locked (the user is using it), remove the newly mounted guard.
                    if (result.performedUnlock) service.noteTaskUnlock() else service.clearUnlockGuardIfSafe()
                    states.refresh()
                    Log.i(TAG, "${provenance.origin} unlock finished: ${result.status}")
                    result.status
                }
            }
        },
        // If the task of local authorization (authorization stored on the local machine) fails to be unlocked, it will not be killed: it will wait for the user to manually unlock it.
        recoverUnlockFailure = { unlockAuthorized != null },
        onRecoveryFailure = { status -> service.notifyUnlockRecoveryNeeded(conversationId, status) },
        unlockFailureMessage = {
            tr(when {
                provenance.origin == RunOrigin.Channel -> R.string.wechat_unlock_failed
                // Interface tasks are only diverted to the local machine; scheduled tasks are guided according to the actual division this time.
                provenance.origin == RunOrigin.Ui || unlockWasLocal -> R.string.device_local_unlock_failed
                else -> R.string.trigger_unlock_failed
            })
        },
    ) {
        moveBackTarget(ph)
    }
    gate = taskGate
    return taskGate
}
