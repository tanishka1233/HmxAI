package com.hmx.assistant.task.ui

import com.hmx.assistant.settings.DeviceAccessConfig

/** The battery policy given by the system to MAX. Limited time alarm clocks and front desk services may be blocked, and they may not be able to run as planned. */
internal enum class PlanBatteryPolicy { Restricted, Managed, Unrestricted, Unknown }

/**
 * Can the mobile phone step in the scheduled task be unlocked by itself when the screen is locked (the mechanism of #852: the scheduled task can be unlocked by turning on either the local or remote switch.
 * The local switch takes priority; if neither is turned on, the mobile phone steps and waits for the user to unlock it).
 */
internal enum class PlanUnlockReadiness {
    /** The switch is on; those who have set a lock screen password have also saved their credentials. */
    Ready,
    /** The switch is on, but the lock screen password is set but no credentials are saved: the unlock will fail at this point and will wait for the user to unlock. */
    NeedsCredential,
    /** Deactivated after the last failed unlock, requiring the user to recheck credentials. */
    Blocked,
    /** Neither switch is turned on: the mobile phone step is waiting for the user to unlock it, and the reminder, web page, and sandbox steps are not affected. */
    Off,
}

/** There are three conditions for whether the plan can run on time when the screen is turned off. Read only system and settings, don't change anything. */
internal data class ScreenOffReadiness(
    val exactAlarm: Boolean,
    val battery: PlanBatteryPolicy,
    val unlock: PlanUnlockReadiness,
)

/** Judging by the actual diversion when the task is running: the local switch is turned on, otherwise the remote switch is used (see RunPhoneStage.assembleGate). */
internal fun unlockReadiness(config: DeviceAccessConfig, deviceSecure: Boolean): PlanUnlockReadiness {
    if (!config.localEnabled && !config.enabled) return PlanUnlockReadiness.Off
    val blocked = if (config.localEnabled) config.localBlocked else config.blocked
    return when {
        blocked -> PlanUnlockReadiness.Blocked
        deviceSecure && config.kind == null -> PlanUnlockReadiness.NeedsCredential
        else -> PlanUnlockReadiness.Ready
    }
}
