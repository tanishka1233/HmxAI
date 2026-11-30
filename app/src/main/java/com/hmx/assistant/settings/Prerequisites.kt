package com.hmx.assistant.settings

import com.hmx.assistant.core.device.shell.BuiltinShellStatus
import com.hmx.assistant.core.device.shell.HelperRestart
import com.hmx.assistant.core.device.shell.PairingChannelHealth
import com.hmx.assistant.core.device.shell.ShellTransport
import com.hmx.assistant.core.device.shell.ShizukuPlatformState

enum class AccessibilityState {
    Off,
    /** It is enabled in the system settings, but the service is not running (App is common after it is forcibly stopped) and needs to be turned off and on again. */
    EnabledNotRunning,
    On,
}

data class SystemStatus(
    val sdkInt: Int,
    /** The status of the built-in assistant. */
    val builtinShell: BuiltinShellStatus,
    val accessibility: AccessibilityState,
    val notificationsAllowed: Boolean,
    /** The "Need You to Handle" notification channel has been adjusted below high priority by the user or the system (does not pop up and may not sound). */
    val attentionLowered: Boolean = false,
    /** The same applies to the "Task Result" notification channel. */
    val resultLowered: Boolean = false,
    /** "Pairing" notification channel: Fill in the pairing code here, and the guide page will say it when it is turned off or adjusted not to pop up. */
    val pairingChannel: PairingChannelHealth = PairingChannelHealth.Ready,
    /** The three tasks notify the current importance of the channel; if it is empty, it means that the channel has not been established yet. The notification page is displayed accordingly. */
    val attentionImportance: Int? = null,
    val resultImportance: Int? = null,
    val progressImportance: Int? = null,
    /** The system "Developer Options" is turned on. */
    val developerOptions: Boolean = false,
    /** The system "wireless debugging" is turned on. */
    val wirelessDebugging: Boolean = false,
    /** There is no "wireless debugging" item in the system (it does not have this function): the boot page accordingly says "Start with computer instead". */
    val wirelessDebuggingMissing: Boolean = false,
    /** The "Developer Options" page cannot be opened in the system: When established together with [wirelessDebuggingMissing], this environment cannot be set up for mobile operation. */
    val developerSettingsMissing: Boolean = false,
    /** System "USB Debugging" is turned on: When it is turned on Wi-Fi, it will not stop even if the assistant is disconnected. */
    val usbDebugging: Boolean = true,
    /** The user has turned on "Start mobile assistant with root" and now can use: watchdog to start the assistant via su (without relying on Wi-Fi and wireless debugging). */
    val rootStart: Boolean = false,
    /** The system may prevent accessibility from being opened (since Android 13, App that has not been installed from the App Store must first allow restricted settings). */
    val restrictedSettings: Boolean = false,
    /** How to get the assistant up again after it is stopped: just use USB to start the command. When the start command expires, wireless debugging will not be initiated anywhere. Please tell me clearly that you want to run the command again. */
    val helperRestart: HelperRestart = HelperRestart.None,
    /** The user has not unlocked it once after booting ([android.os.UserManager.isUserUnlocked] is false): Accessibility services cannot be bound at this time. */
    val userLocked: Boolean = false,
    /** The currently selected assistant starts the channel. */
    val shellTransport: ShellTransport = ShellTransport.Auto,
    /** The installation, operational and licensing status of Shizuku. */
    val shizuku: ShizukuPlatformState = ShizukuPlatformState.Unavailable,
    /** Whether wireless debugging has been paired; if empty, it means [builtinShell] will be used. */
    val wirelessPaired: Boolean? = null,
    /** Whether to give priority to starting the assistant via Shizuku at this moment. */
    val shizukuStart: Boolean = false,
)

fun SystemStatus.notificationOverview() = NotificationOverview.of(
    notificationsAllowed, attentionImportance, resultImportance, progressImportance,
)

sealed interface Problem {
    /** MAX phone operation capabilities are not enabled below Android 12. */
    data object SystemTooOld : Problem
    /** The built-in assistant is not running (no settings, wireless debugging is off, connecting, error). */
    data class PhoneHelper(val status: BuiltinShellStatus) : Problem
    /** When [userLocked] is true, it is not running because it has not been unlocked after booting; when [restrictedSettings] is true, the system may prevent binding. */
    data class Accessibility(val state: AccessibilityState, val userLocked: Boolean = false, val restrictedSettings: Boolean = false) : Problem
    data object NoModel : Problem
    /** The task is not blocked, but the progress and "need you" reminder are not visible. */
    data object NotificationsOff : Problem
    /** The notification "needing your processing" (taking over, asking questions, confirming) or "task result" has been turned down, does not pop up, and may not be visible; [attention], [result] Please explain which one it is. */
    data class AttentionLowered(val attention: Boolean, val result: Boolean) : Problem
    /** Don’t block tasks: The virtual screen of Android 12 and 13 does not have independent focus, and background operations may cause the input focus of the main screen to be temporarily lost. */
    data object FocusMayLeak : Problem
}

/** Check before starting the task; the interface prompts accordingly and the task entrance is blocked accordingly. */
object Prerequisites {
    /** Minimum version for mobile App operation; chat, web, and sandbox do not require this capability. */
    const val MIN_SDK = 31
    /** Starting from Android 14, the virtual screen can have its own focus and no longer affects the main screen. */
    const val OWN_FOCUS_SDK = 34
    private fun isWarning(p: Problem) = p == Problem.NotificationsOff || p == Problem.FocusMayLeak || p is Problem.AttentionLowered

    data class Check(val problems: List<Problem>) {
        /** Problems blocking tasks. The system version operated by the mobile phone, the built-in assistant, and accessibility are only required when operating the mobile phone App. */
        val blockers: List<Problem> get() = problems.filter { !isWarning(it) && !phoneOnly(it) }
        val canStartTask: Boolean get() = blockers.isEmpty()
        /** Ability to operate mobile phone App. */
        val phoneReady: Boolean get() = problems.none(::phoneOnly)
    }

    private fun phoneOnly(p: Problem) = p is Problem.SystemTooOld || p is Problem.PhoneHelper || p is Problem.Accessibility

    fun check(status: SystemStatus, hasMainModel: Boolean): Check = Check(
        buildList {
            if (status.sdkInt < MIN_SDK) add(Problem.SystemTooOld)
            // Functions on phones below Android 12 are unavailable, as explained by SystemTooOld
            if (status.sdkInt >= MIN_SDK && status.builtinShell != BuiltinShellStatus.Running) {
                add(Problem.PhoneHelper(status.builtinShell))
            }
            if (status.sdkInt >= MIN_SDK && status.accessibility != AccessibilityState.On) {
                add(Problem.Accessibility(status.accessibility, status.userLocked, status.restrictedSettings))
            }
            if (!hasMainModel) add(Problem.NoModel)
            if (!status.notificationsAllowed) add(Problem.NotificationsOff)
            else if (status.attentionLowered || status.resultLowered) add(Problem.AttentionLowered(status.attentionLowered, status.resultLowered))
            if (status.sdkInt in MIN_SDK until OWN_FOCUS_SDK) add(Problem.FocusMayLeak)
        },
    )
}
