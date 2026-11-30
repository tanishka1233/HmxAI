package com.hmx.assistant.core.device.shell

/**
 * Which channel should the mobile phone's built-in assistant take to start.
 * [Auto] Prioritize the available Shizuku, if not, use the original root / Wireless debugging;
 * [WirelessDebugging] Ignore Shizuku and just take the original route;
 * [Shizuku] Only go to Shizuku, never fall back to root or wireless debugging.
 */
enum class ShellTransport {
    Auto,
    WirelessDebugging,
    Shizuku;

    companion object {
        fun parse(raw: String?): ShellTransport {
            val normalized = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return Auto
            return entries.firstOrNull { it.name.equals(normalized, ignoreCase = true) } ?: Auto
        }
    }
}

/** Shizuku status seen on the platform: whether it is installed, whether the service is running, and whether MAX is authorized. */
data class ShizukuPlatformState(
    val installed: Boolean = false,
    val running: Boolean = false,
    val permissionGranted: Boolean = false,
) {
    val ready: Boolean get() = installed && running && permissionGranted

    fun failure(): BuiltinShellFailure = when {
        !installed -> BuiltinShellFailure.ShizukuNotInstalled
        !running -> BuiltinShellFailure.ShizukuNotRunning
        !permissionGranted -> BuiltinShellFailure.ShizukuPermissionNeeded
        else -> BuiltinShellFailure.ShizukuBindFailed
    }

    companion object {
        val Unavailable = ShizukuPlatformState()
    }
}
