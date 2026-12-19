package com.hmx.assistant.core.device.shell

/**
 * MAX The wish given to the built-in assistant: whether to pull up the own process after it is killed ([revive]), and whether to write the accessibility service of MAX back to the system list before pulling it up ([accessibility]).
 * The assistant cannot read the settings of MAX and only recognizes the one submitted by [Binder last time by [Binder (see [RestoreWishSender]).
 */
data class RestoreWish(val revive: Boolean, val accessibility: Boolean) {
    /** Integer passed via AIDL. */
    val flags: Int get() = (if (revive) REVIVE else 0) or (if (accessibility) ACCESSIBILITY else 0)

    companion object {
        const val REVIVE = 1
        const val ACCESSIBILITY = 2

        /** When the assistant just wakes up and MAX has not handed in the wish: do nothing. */
        val NONE = RestoreWish(revive = false, accessibility = false)

        fun fromFlags(flags: Int) = RestoreWish(flags and REVIVE != 0, flags and ACCESSIBILITY != 0)

        /**
         * Restore the user's still-used abilities when dying abnormally: the capsule is always displayed, tasks are running, or accessibility services are turned on.
         * The last one also restores the service authorization, which cannot be repaired only when the resident capsule or task is in progress.
         * After the user explicitly exits (including clearing recent tasks), [userExited] will leave the wish empty until MAX is manually opened next time.
         * Accessibility services are only available if the user has not turned off "Turn on accessibility for me" in [MAX ([accessibilityWanted]),
         * And when there is indeed MAX([accessibilityOn]) in the system list, it is written back: The user turned it off in the system settings while MAX was alive and did not open it for him.
         */
        fun of(
            capsuleAlways: Boolean,
            taskRunning: Boolean,
            accessibilityWanted: Boolean,
            accessibilityOn: Boolean,
            userExited: Boolean = false,
            wakeWord: Boolean = false,
        ): RestoreWish {
            if (userExited) return NONE
            val revive = capsuleAlways || taskRunning || wakeWord || accessibilityOn
            return RestoreWish(revive, revive && accessibilityWanted && accessibilityOn)
        }
    }
}

/**
 * MAX Side: Give your wish to the assistant in your hand. Submit only after you have changed your assistant (new Binder) or your wish has changed; if you fail to submit, it will not be remembered and you will submit again next time.
 * [send] Returns whether it was delivered.
 */
class RestoreWishSender<T : Any>(private val send: (T, RestoreWish) -> Boolean) {
    private var shell: T? = null
    private var sent: RestoreWish? = null

    @Synchronized
    fun update(current: T?, wish: RestoreWish) {
        if (current == null) {
            shell = null
            sent = null
            return
        }
        if (current === shell && wish == sent) return
        if (send(current, wish)) {
            shell = current
            sent = wish
        } else {
            shell = null
            sent = null
        }
    }
}

/** What the assistant tells MAX when handing over: the last time it was pulled up, how many times it was pulled up in the recent window, and the last time it was stopped because it was pulled too hard (wall clock milliseconds, 0 means none). */
data class HelperRestoreReport(val lastRestoredAtMs: Long, val recent: Int, val gaveUpAtMs: Long) {
    val empty: Boolean get() = lastRestoredAtMs == 0L && gaveUpAtMs == 0L
}

/**
 * Assistant side: When the process of MAX is gone or has not returned after [GRACE_MS], decide whether to pull it up.
 * Just look at the last [RestoreWish] handed in by MAX and whether the system marks the package as forced stop; [windowMs] can be pulled at most [maxAttempts] times, and if it is pulled up and it dies immediately, stop and wait for the window to pass.
 */
class HelperRestorePolicy(
    private val maxAttempts: Int = MAX_ATTEMPTS,
    private val windowMs: Long = WINDOW_MS,
) {
    enum class Decision {
        Restore,
        /** MAX Not required (the user has explicitly exited, or has no ability that is still in use and needs to be restored). */
        NotWanted,
        /** The user forcibly stopped MAX in the system; this death cannot be automatically reversed like abnormal death. */
        ForceStopped,
        /** While waiting for a while, MAX himself came back (or was handing over). */
        AppBack,
        /** I've been pulling too hard recently: MAX As soon as I pull it, it dies again and I don't pull it anymore. */
        BackedOff,
    }

    private val attempts = ArrayDeque<Long>()
    private var lastRestoredAt = 0L
    private var gaveUpAt = 0L

    @Synchronized
    fun decide(wish: RestoreWish, appBack: Boolean, now: Long, forceStopped: Boolean = false): Decision {
        if (appBack) return Decision.AppBack
        if (forceStopped) return Decision.ForceStopped
        if (!wish.revive) return Decision.NotWanted
        prune(now)
        if (attempts.size >= maxAttempts) {
            gaveUpAt = now
            return Decision.BackedOff
        }
        attempts.addLast(now)
        lastRestoredAt = now
        return Decision.Restore
    }

    @Synchronized
    fun report(now: Long): HelperRestoreReport {
        prune(now)
        return HelperRestoreReport(lastRestoredAt, attempts.size, gaveUpAt)
    }

    private fun prune(now: Long) {
        // It is also cleared when the clock goes backwards: it does not count if it cannot be seen clearly.
        while (attempts.isNotEmpty() && (now - attempts.first() >= windowMs || now < attempts.first())) attempts.removeFirst()
    }

    companion object {
        /** MAX Wait this long after death: the system or user may reopen it immediately, so there is no need for the assistant to do it. */
        const val GRACE_MS = 8_000L
        const val MAX_ATTEMPTS = 3
        const val WINDOW_MS = 10 * 60_000L
    }
}

/** Before the assistant pulls up MAX, write back the accessibility service command (the way the original Android version settings is written). */
object RestoreCommands {
    const val ENABLE_ACCESSIBILITY = "settings put secure accessibility_enabled 1"

    /** If there is no MAX in the list, add it (other services will not move), if there is, just turn on the main switch; [current] is the original output read by `settings get`. */
    fun accessibility(current: String?, component: String): List<String> =
        if (AccessibilityList.contains(current, component)) listOf(ENABLE_ACCESSIBILITY)
        else PermissionCommands.writeAccessibility(AccessibilityList.with(current, component))
}

/** MAX Accessibility service problem seen at startup: It was removed from the system list, or it was in the list but never bound. */
enum class A11yLoss { Removed, Unbound }

/** Accessibility service issue and time (wall clock milliseconds) last seen at MAX startup. */
data class A11yLossRecord(val loss: A11yLoss, val atMs: Long)

object A11yStartCheck {
    /** How long to wait for the service to connect: When the process first starts, the system usually binds within a few seconds. */
    const val CONNECT_WAIT_MS = 5_000L

    /**
     * [initial] is MAX as it was when it first got up, [connectedSoon] is [CONNECT_WAIT_MS] is it connected internally?
     * It is not a problem when [expected] is false (the service has never been connected, for example, it has not been set up).
     */
    fun loss(initial: A11yObservation, connectedSoon: Boolean, expected: Boolean): A11yLoss? = when {
        !expected || initial.connected -> null
        !initial.enabled -> A11yLoss.Removed
        !connectedSoon -> A11yLoss.Unbound
        else -> null
    }
}
