package com.hmx.assistant.core.device.shell

import kotlinx.coroutines.flow.StateFlow

/**
 * The current status of the built-in assistant (a privileged process launched by "Wireless Debugging" on this machine, the computer, or su as shell.
 * The interface, settings page and task entry only look at it; the implementation of pairing, connection and watchdog each write the results as one of these types.
 */
sealed interface BuiltinShellStatus {
    /** Not paired yet (or unpaired): You need to go through the guidance. */
    data object NotPaired : BuiltinShellStatus

    /** Paired, but wireless debugging is turned off: it will connect automatically after turning it on. */
    data object WirelessDebuggingOff : BuiltinShellStatus

    /** Pairing, connecting, or launching assistant. */
    data object Connecting : BuiltinShellStatus

    data object Running : BuiltinShellStatus

    /**
     * The user manually paused MAX:The assistant has been stopped and the watchdog will not bring it back up.
     * The pairing is not released (the key and port cache are still there). When restoring, reconnect directly with the paired connection without re-pairing.
     * [BuiltinShellControl.paired] is still true, so this is not [NotPaired].
     */
    data object Paused : BuiltinShellStatus

    /** An error occurred: [reason] indicates which category it is, and [fix] indicates which path to take for one-click repair. */
    data class Failed(val reason: BuiltinShellFailure, val fix: BuiltinShellFix = reason.defaultFix) : BuiltinShellStatus
}

/** Failure category. The copywriting is at the interface level; here only different situations of "what the user should do" are distinguished. */
enum class BuiltinShellFailure(val defaultFix: BuiltinShellFix, val duringPairing: Boolean) {
    /** The pairing code is incorrect or expired. */
    WrongCode(BuiltinShellFix.RePair, duringPairing = true),
    /** The pairing window was closed before filling in the code (pairing port not found). */
    PairingWindowClosed(BuiltinShellFix.RePair, duringPairing = true),
    /** Not connected Wi-Fi: Wireless debugging cannot be opened or connected. */
    NoWifi(BuiltinShellFix.OpenWifi, duringPairing = false),
    /** MAX turned on wireless debugging for the user, but the system immediately turned it off again: This Wi-Fi has not yet been allowed wireless debugging, and the user needs to turn it on and allow it. */
    WifiNotAllowed(BuiltinShellFix.OpenWirelessDebugging, duringPairing = false),
    /** Unable to connect to the wireless debugging of this machine. */
    ConnectFailed(BuiltinShellFix.Retry, duringPairing = false),
    /** ADB The target is not the machine's own address: caller error, not a network failure that will recover on its own. */
    NotLocal(BuiltinShellFix.Retry, duringPairing = false),
    /** The paired authorization is not recognized (it has been revoked by the system if it has not been used for too long, or the user deleted it in the system). */
    AuthorizationRevoked(BuiltinShellFix.RePair, duringPairing = false),
    /** The key used for pairing is stored but cannot be read: the device only recognizes that one and cannot change it quietly. It needs to be paired again (a new key is required only when paired). */
    KeyUnreadable(BuiltinShellFix.RePair, duringPairing = false),
    /** It was connected, but the assistant failed to start or handover. */
    HelperStartFailed(BuiltinShellFix.Retry, duringPairing = false),
    /**
     * The assistant stopped after USB startup command (mostly because the phone has been restarted), and it has not been paired for wireless debugging. MAX cannot get up by itself:
     * Run the startup command again. Do not refer to wireless debugging: Some mobile phones do not have wireless debugging available at all.
     */
    UsbHelperStopped(BuiltinShellFix.RunUsbCommand, duringPairing = false),
    /** I turned on "Start with root", but su refused: I stopped asking myself and waited for the user to click to try again (su will ask for authorization again when retrying). */
    RootDenied(BuiltinShellFix.Retry, duringPairing = false),
    /** su No reply (no one clicked on the authorization pop-up box): Wait for the user to click again and try again. */
    RootNoAnswer(BuiltinShellFix.Retry, duringPairing = false),
    /** "Start with root" is turned on, but su cannot be found on the phone (root has been removed): Turn off this item, or go to pairing wireless debugging. */
    RootUnavailable(BuiltinShellFix.RePair, duringPairing = false),
    /** su agreed, but could not switch to shell Identity: This su cannot get the assistant, so use wireless debugging or computer instead. */
    RootNoShellUid(BuiltinShellFix.RePair, duringPairing = false),
    /** Shizuku is not installed on the phone yet. */
    ShizukuNotInstalled(BuiltinShellFix.Retry, duringPairing = false),
    /** Shizuku It is installed but the service is not running (for example, it has not been activated after restarting). */
    ShizukuNotRunning(BuiltinShellFix.Retry, duringPairing = false),
    /** Shizuku is running, but MAX has not been authorized yet. */
    ShizukuPermissionNeeded(BuiltinShellFix.Retry, duringPairing = false),
    /** I called up the assistant via Shizuku, but failed to bind or transfer it. */
    ShizukuBindFailed(BuiltinShellFix.Retry, duringPairing = false),
    Unknown(BuiltinShellFix.Retry, duringPairing = false),
}

enum class BuiltinShellFix {
    /** Connect again with the paired key. */
    Retry,
    /** Go through the pairing step again. */
    RePair,
    /** Go to your system's Wi-Fi settings. */
    OpenWifi,
    /** Go to developer options and turn on wireless debugging yourself. */
    OpenWirelessDebugging,
    /** Run the USB startup command again (the interface gives the command and copy button). */
    RunUsbCommand,
}

/**
 * What the assistant relies on to get up again after it stops depends on how it got up last time. It all depends on where to redirect users when stopped, what to say about the success page and settings page.
 */
enum class HelperRestart {
    /** Haven't set it up yet. */
    None,
    /** Paired with wireless debugging: MAX Try it again by yourself; just turn on wireless debugging after restarting the phone (you don’t even need this step if you can turn it on for the user). */
    Wireless,
    /**
     * Only the USB startup command has been used, but wireless debugging has not been paired: MAX cannot get up by itself, and if it stops (for example, after the phone is restarted), the command must be run again.
     * Some mobile phones do not have wireless debugging available and can only take this route, so they are not prompted to turn on wireless debugging at this time.
     */
    UsbCommand,
    /** Started by Shizuku Assistant: No wireless debugging or computer commands required. */
    Shizuku,
}

/** Find results for the pairing port (local mDNS) published in the "Pair a device with a pairing code" window. */
sealed interface PairingDiscovery {
    data object Idle : PairingDiscovery
    data object Searching : PairingDiscovery
    data class Found(val port: Int) : PairingDiscovery
}

/**
 * Built-in assistant interface to the interface. Responsible for pairing (mDNS to find the port, 6-digit code), connect the machine adbd, pull up and watch the assistant;
 * All results are reflected through [status], and the action itself does not throw exceptions.
 */
interface BuiltinShellControl {
    val status: StateFlow<BuiltinShellStatus>
    val pairingDiscovery: StateFlow<PairingDiscovery>

    /** Paired with wireless debugging (MAX, you can start the assistant and run commands through it yourself). The assistant may also be started by the computer USB, so running it does not mean it has been paired. */
    val paired: Boolean get() = status.value != BuiltinShellStatus.NotPaired

    /** What does the assistant rely on to get up again after it stops (see [HelperRestart]). */
    val restart: HelperRestart get() = when {
        status.value == BuiltinShellStatus.Failed(BuiltinShellFailure.UsbHelperStopped) -> HelperRestart.UsbCommand
        paired -> HelperRestart.Wireless
        else -> HelperRestart.None
    }

    /** The user has turned on "Start with root" and it can be used at this moment: Watchdog first starts the assistant through su (when the status is connecting, the interface says it is starting with root). */
    val rootStart: Boolean get() = false

    /** At this moment, priority is given to Shizuku to start the assistant (not only wireless debugging mode and Shizuku is ready). */
    val shizukuStart: Boolean get() = false

    /** The currently selected launch channel. */
    val transport: ShellTransport get() = ShellTransport.Auto

    /** Switch the startup channel. */
    fun selectTransport(transport: ShellTransport) {}

    /** Start looking for the pairing port (the user is opening the pairing window). There is no harm in calling it repeatedly: if you are still looking, just restart the timer from this point on. */
    fun startDiscovery()
    fun stopDiscovery()

    /** Use the 6-digit pairing code to pair, then connect and start the assistant after success. When [port] is empty, the found paired port is used. */
    suspend fun startPairing(code: String, port: Int? = null)

    /** Reconnect with the paired key and start the assistant. */
    suspend fun retry()

    /** Delete the paired key, stop the assistant, and revoke the assistant's authorization to MAX; the subsequent status is [BuiltinShellStatus.NotPaired]. */
    suspend fun unpair()

    /** Whether the user has paused MAX (read the persistent pause mark, do not save it separately): The watchdog does not restart the assistant when paused, [status] is [BuiltinShellStatus.Paused]. */
    val paused: Boolean get() = false

    /**
     * The pause mark has just changed, press it to re-project: pause to stop the assistant, cancel retry and pairing discovery; to resume, press the existing pairing to reconnect.
     * Pairing is not released, the key and port cache are retained. Repeated calls are harmless.
     */
    fun pauseChanged() {}
}

/** Pairing code: 6 digits. Users may include spaces, dashes or full-width numbers, which will be standardized; if the number is not 6 digits, null will be returned. */
object PairingCode {
    const val LENGTH = 6

    /** Various horizontal lines that may be typed by the input method: half-width, full-width, hyphen, short horizontal line, long horizontal line. */
    private const val DASHES = "-－‐‑–—"

    fun normalize(input: String): String? {
        val digits = input.filterNot { it.isWhitespace() || it in DASHES }
            .map { c -> if (c in '０'..'９') '0' + (c - '０') else c }
            .joinToString("")
        return digits.takeIf { it.length == LENGTH && it.all { c -> c in '0'..'9' } }
    }

    /** Manually entered port: 1–65535. */
    fun port(input: String): Int? = input.trim().toIntOrNull()?.takeIf { it in 1..65535 }
}
