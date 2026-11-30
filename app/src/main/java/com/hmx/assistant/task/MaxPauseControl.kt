package com.hmx.assistant.task

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import com.hmx.assistant.MaxApp
import com.hmx.assistant.a11y.MaxAccessibilityService
import com.hmx.assistant.cap.phone.PhoneServices
import com.hmx.assistant.cap.phone.a11y.ScreenAccessibility
import com.hmx.assistant.cap.phone.setup.DeveloperSettings
import com.hmx.assistant.core.device.shell.BuiltinShellControl
import com.hmx.assistant.core.device.shell.BuiltinShellStatus
import com.hmx.assistant.core.device.shell.PermissionCommands
import com.hmx.assistant.core.device.shell.RecoveryCapability
import com.hmx.assistant.core.device.shell.RepairPhase
import com.hmx.assistant.settings.AccessibilityState
import com.hmx.assistant.settings.MaxPause
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * "Pause MAX": The user manually stops MAX until it resumes manually.
 *
 * This is the only thing that pause can do, and the statement on the interface only promises these:
 * - Write a persistent pause mark ([MaxPause]), and then press it to block new work in task services, timing, channels, tasks handed over by the computer, workflow, and automatic repair;
 * - Stop running and queued tasks, and clear the persistent queue;
 * - Stop the built-in assistant and pairing monitoring, and the watchdog will no longer pick it up;
 * - Turn off accessibility services and wireless debugging for MAX.
 * The pairing key, port cache, and "paired" flag are all unchanged: pausing does not unpair, and [BuiltinShellControl.unpair] must not be adjusted here.
 *
 * There are two things that App may not necessarily be done. What cannot be done during recovery must be listed in steps and given to the user:
 * - Accessibility service: App has the authorization to modify system settings, or when the assistant reconnects, it will be automatically repaired ([com.hmx.assistant.core.device.shell.AccessibilityRepair])
 * will open it; when these two paths are not available (or have been repaired but not connected), Android only allows users to open it in the system settings. So after recovery, wait for the results from the repair side first.
 * ([awaitAccessibilityRepair]), and then decide whether to take this step;
 * - The wireless debugging switch can only be written in when authorized to modify system settings. If not, the user must turn it on in the developer options.
 *
 * The write disk of the pause mark ([MaxPause.set] synchronous disk placement) is placed in the IO thread, and the main thread is not blocked; the remaining steps are done in the main thread.
 *
 * Adapted from "Banking mode" in PR #804(Vagif Novruzov).
 */
class MaxPauseControl private constructor(
    private val app: Context,
    private val pause: MaxPause,
    private val shell: BuiltinShellControl,
    private val canWriteSecureSettings: () -> Boolean,
) {
    companion object {
        private const val HANDOFF_MS = 1_500L
        /** The assistant reconnects (while connecting) and automatically repairs the worst case scenario, leaving enough margin; after that, the steps will be listed truthfully. */
        private const val REPAIR_WAIT_MS = 60_000L

        fun create(context: Context): MaxPauseControl {
            val app = context.applicationContext
            return MaxPauseControl(app, MaxPause.get(app), PhoneServices.of(app).shellControl) {
                app.checkSelfPermission(PermissionCommands.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
            }
        }
    }

    /** The real status at this moment: barrier-free, wireless debugging, and assistant all read the system directly without reading the cache. */
    fun snapshot(): PauseState {
        val instanceRunning = ScreenAccessibility.instance.value != null
        val enabled = Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').mapNotNull { ComponentName.unflattenFromString(it.trim()) }
        val me = ComponentName(app, MaxAccessibilityService::class.java)
        val accessibility = when {
            instanceRunning -> AccessibilityState.On
            me in enabled -> AccessibilityState.EnabledNotRunning
            else -> AccessibilityState.Off
        }
        return PauseState(
            paused = pause.paused(),
            accessibility = accessibility,
            wirelessDebugging = DeveloperSettings.wirelessDebugging(app.contentResolver),
            helper = shell.status.value,
            helperPaired = shell.paired,
        )
    }

    /**
     * Pause: first write the mark to the disk (if it cannot be written, nothing will happen, and it will return to null), then stop the task, stop the assistant, turn off accessibility, and turn off wireless debugging.
     * The mark goes first, so every subsequent asynchronous handover point will re-read "pause", and the pause will remain if there is an error in the middle.
     * Called in the main thread ([ScreenAccessibility.disableSelf] is the accessibility service method); when writing the disk, it switches to the IO thread.
     * Finish once you start (do not cancel when you leave the interface), and there will be no half-finished state where the mark is written but the subsequent steps are not completed.
     */
    suspend fun pause(): PauseResult? = withContext(NonCancellable) { pauseNow() }

    private suspend fun pauseNow(): PauseResult? {
        val tasksRunning = (app as? MaxApp)?.taskState?.runs?.value?.isNotEmpty() ?: false
        if (!withContext(Dispatchers.IO) { pause.set(true) }) return null
        val before = snapshot()
        TaskService.pauseAll(app)
        (app as? MaxApp)?.workflows?.haltForPause()
        // Stop the assistant and pairing listener: the watchdog does not restart it from this moment on; the pairing key and port cache are not changed.
        shell.pauseChanged()
        runCatching { PhoneServices.of(app).pairing.end() }
        // Accessibility: The service can turn off itself when running; if it is not in the list but is not running, the user can only turn it off in the system settings.
        var a11yOff = before.accessibility == AccessibilityState.Off
        var a11yNeedsManual = false
        if (!a11yOff) {
            val instance = ScreenAccessibility.instance.value
            if (instance != null) {
                a11yOff = runCatching { instance.disableSelf() }.isSuccess
                a11yNeedsManual = !a11yOff
            } else {
                a11yNeedsManual = true
            }
        }
        // Wireless debugging: only turn off the switch, not unpairing; when writing cannot be entered, the user is prompted to go to the developer options to turn it off.
        var wirelessOff = !before.wirelessDebugging
        var wirelessNeedsManual = false
        if (!wirelessOff) {
            wirelessOff = canWriteSecureSettings() &&
                DeveloperSettings.turnOffWirelessDebugging(app.contentResolver) &&
                !DeveloperSettings.wirelessDebugging(app.contentResolver)
            wirelessNeedsManual = !wirelessOff
        }
        return PauseResult(
            tasksStopped = tasksRunning,
            accessibilityOff = a11yOff,
            accessibilityNeedsManual = a11yNeedsManual,
            wirelessOff = wirelessOff,
            wirelessNeedsManual = wirelessNeedsManual,
            helperPaused = shell.status.value == BuiltinShellStatus.Paused,
        )
    }

    /**
     * Recovery: First clear the mark (return to null if unable to write, keep paused), turn on wireless debugging when paired (when written in), and then ask the assistant to reconnect according to the paired connection.
     * Re-schedule the alarm regularly (windows that expire during the pause period will be skipped and advanced to the next time as usual), and there will be no make-up.
     * The skipped timings, rejected messages and tasks during the pause period will not be rerun. You only need to re-pair if you lose the pairing. Normally you would never take that step.
     * Accessibility may still be being repaired automatically when you return: to wait until it has results before listing the steps, then call [awaitAccessibilityRepair].
     * Called in the main thread; writing disk, writing switch and scheduling alarm clock are switched to the IO thread. Same as [pause] Finish once started.
     */
    suspend fun resume(): ResumeResult? = withContext(NonCancellable) { resumeNow() }

    private suspend fun resumeNow(): ResumeResult? {
        if (!withContext(Dispatchers.IO) { pause.set(false) }) return null
        val before = snapshot()
        if (!before.wirelessDebugging && before.helperPaired && canWriteSecureSettings()) {
            withContext(Dispatchers.IO) { DeveloperSettings.turnOnWirelessDebugging(app.contentResolver) }
        }
        shell.pauseChanged()
        withContext(Dispatchers.IO) { runCatching { TriggerRuntime.rearm(app) } }
        // Read the system again: the write switch may be withdrawn by the system on Wi-Fi which is not allowed, subject to actual measurement.
        return ResumeResult(planResumeSteps(snapshot()))
    }

    /** Can automatic repair now turn on accessibility for the user: The user has not turned off "Turn on accessibility for me", and App can directly write system settings or the assistant has been paired and running. */
    private fun accessibilityRepairPossible(): Boolean {
        val phone = PhoneServices.of(app)
        if (!phone.recoverySettings.consent.value.wants(RecoveryCapability.Accessibility)) return false
        return canWriteSecureSettings() || shell.paired || shell.status.value == BuiltinShellStatus.Running
    }

    /**
     * After recovery, the automatic repair without any problems will have a result: the service is connected, or the repair side stops (gives up, there is no way to repair, the assistant is not connected), at most [REPAIR_WAIT_MS].
     * Return immediately when there is no road to build. The side that is repairing when the pause mark is first cleared will take over after a while, so leave [HANDOFF_MS] for it first.
     */
    suspend fun awaitAccessibilityRepair() {
        if (ScreenAccessibility.instance.value != null || !accessibilityRepairPossible()) return
        val repair = PhoneServices.of(app).recovery.accessibilityRepair
        val handedOff = flow { emit(false); delay(HANDOFF_MS); emit(true) }
        withTimeoutOrNull(REPAIR_WAIT_MS) {
            combine(ScreenAccessibility.instance, shell.status, repair.phase, handedOff) { service, helper, phase, waited ->
                service != null || (waited && phase == RepairPhase.Idle && helper != BuiltinShellStatus.Connecting)
            }.first { it }
        }
    }

}

/** Pause related true state. */
data class PauseState(
    val paused: Boolean,
    val accessibility: AccessibilityState,
    val wirelessDebugging: Boolean,
    val helper: BuiltinShellStatus,
    val helperPaired: Boolean,
)

/** After pausing once, the user has to do what is turned off and what needs to be done by hand. */
data class PauseResult(
    val tasksStopped: Boolean,
    val accessibilityOff: Boolean,
    val accessibilityNeedsManual: Boolean,
    val wirelessOff: Boolean,
    val wirelessNeedsManual: Boolean,
    val helperPaused: Boolean,
) {
    /** Everything that was promised to be turned off was turned off. */
    val complete: Boolean get() = accessibilityOff && wirelessOff && helperPaused
}

/** After the restoration is completed, what steps are left for the user to do manually? */
data class ResumeResult(val steps: List<ResumeStep>)

/** When restoring App steps that cannot be done by yourself and must be done by the user. */
enum class ResumeStep {
    /** Go to the system settings and turn on the accessibility service of MAX: it is only needed when the automatic repair has no way out or the repair fails to connect. */
    OpenAccessibilitySettings,
    /** Go to developer options and turn on wireless debugging: App This is only needed if the switch cannot be written. */
    OpenWirelessDebuggingPage,
    /** Pairing has been lost: Go through the pairing process again. Doesn't usually show up. */
    RePairHelper,
}

/** Pure function: Based on the true state after recovery, calculate the remaining steps that the user needs to do manually. Wireless debugging is only required to be turned on if the assistant is connected via its pairing; assistants started with Shizuku or root do not mention pairing. */
fun planResumeSteps(state: PauseState): List<ResumeStep> = buildList {
    if (state.accessibility != AccessibilityState.On) add(ResumeStep.OpenAccessibilitySettings)
    if (state.helperPaired && !state.wirelessDebugging) add(ResumeStep.OpenWirelessDebuggingPage)
    if (state.helper == BuiltinShellStatus.NotPaired) add(ResumeStep.RePairHelper)
}
