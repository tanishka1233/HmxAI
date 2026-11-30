package com.hmx.assistant.core.device.shell

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withTimeoutOrNull

/** App Accessibility service seen by MAX: whether it is in the system list ([enabled]) and whether the service instance is connected ([connected]). */
data class A11yObservation(val enabled: Boolean, val connected: Boolean) {
    /**
     * If the service is not running, it needs to be repaired: whether it is open in the system but not bound (the system will treat it as a crash after the process is killed),
     * It was still removed from the system list (the system will do this when forced to stop). If the user wants to turn it off, turn off "Turn on accessibility for me".
     */
    val stuck: Boolean get() = !connected
}

/** At what stage does the automatic restart of the accessibility service proceed: The party who wants to use the service decides to wait a little longer or give up immediately. */
enum class RepairPhase {
    /** There is nothing to fix (the service is connected, the user turned it off in MAX and turned it on for me, the assistant is not there, I tried twice and gave up). */
    Idle,
    /** If it's stuck, wait a while to see if the system can connect by itself. */
    Pending,
    /** Removing and adding it again, waiting for the service to connect. */
    Repairing,
}

/** The result of the last automatic restart of the accessibility service (only recorded in memory, say something to the settings page). */
data class RepairOutcome(val restarted: Boolean, val atMillis: Long, val attempts: Int)

/**
 * The accessibility service of MAX is not automatically opened at runtime: the built-in assistant is used to write the service of MAX back to the system list at runtime.
 * ([RecoveryPermissions.restartAccessibility]: If it is in the list, remove it and add it back to let the system rebind it. If it is not in the list, add it directly.)
 * App When you have the authorization to modify the system settings ([direct], you can write directly without waiting for the assistant (wireless debugging can also be turned off).
 * Only look at the three-way status: service ([A11yObservation]), built-in assistant and whether the user is unlocked; any changes will be re-judged without polling.
 *
 * - Fix as long as it's not running; only if the user has turned off "Turn on accessibility for me" in MAX.
 * - If the user has not unlocked it once after booting (the encrypted credential storage has not been unlocked), services that do not support direct startup cannot be bound: it will not be repaired at this time.
 * Wait for the user to unlock it ([watch]'s unlocked changes to true) and then judge again, and the repair will still be done.
 * - Wait first when it is stuck [GRACE_MS]: When the process just starts up, the system will usually connect immediately, so there is no need to do anything.
 * - Each time it gets stuck, the maximum number of attempts is [MAX_ATTEMPTS], and the interval is gradually lengthened; if it still fails to connect, it will stop, leaving a prompt for manual processing on the interface.
 * This time is considered to have passed only when the service is connected, and will be counted again when it is disconnected.
 */
class AccessibilityRepair(
    private val restart: suspend (gapMs: Long) -> PermissionResult,
    private val consent: () -> RecoveryConsent,
    /** App When you can write the system settings yourself (obtained the authorization to modify the system settings), it is true:. At this time, you do not need to wait for the built-in assistant. */
    private val direct: () -> Boolean = { false },
    private val now: () -> Long = System::currentTimeMillis,
    /** Accessibility will not be written back to false: after explicit exit; the active flow of [watch] will be re-judged the next time it is manually opened. */
    private val allowed: () -> Boolean = { true },
    /** When the user pauses MAX, it is true (read the persistent pause mark): Even if the assistant status has not caught up, accessibility will not be automatically turned on. */
    private val paused: () -> Boolean = { false },
) {
    private val _last = MutableStateFlow<RepairOutcome?>(null)
    val last: StateFlow<RepairOutcome?> = _last.asStateFlow()

    private val _phase = MutableStateFlow(RepairPhase.Idle)
    val phase: StateFlow<RepairPhase> = _phase.asStateFlow()

    private enum class Result { Restored, GaveUp, Interrupted }

    private data class WatchInputs(
        val service: A11yObservation,
        val helper: BuiltinShellStatus,
        val unlocked: Boolean,
        val active: Boolean,
    )

    /**
     * Keep watching until canceled. Changes in status during the repair process (including removing and adding back by yourself) will be judged again based on the latest version.
     * [unlocked] is whether the user has unlocked it after booting; if it has not been unlocked, it will not be repaired. Its changes during unlocking will be judged again here.
     * [active] is true when there is no explicit exit; changes in exit and manual opening will also cause re-judgment here.
     */
    suspend fun watch(
        service: StateFlow<A11yObservation>,
        helper: StateFlow<BuiltinShellStatus>,
        unlocked: StateFlow<Boolean> = MutableStateFlow(true),
        active: Flow<Boolean> = flowOf(true),
    ) {
        var exhausted = false
        combine(service, helper, unlocked, active, ::WatchInputs).conflate().collect { (s, h, u, activeNow) ->
            if (!activeNow) return@collect
            if (s.connected) {
                exhausted = false
                return@collect
            }
            if (exhausted || !eligible(s, h, u)) return@collect
            try {
                _phase.value = RepairPhase.Pending
                delay(GRACE_MS)
                if (!eligible(service.value, helper.value, unlocked.value)) return@collect
                _phase.value = RepairPhase.Repairing
                exhausted = repair(service, helper, unlocked) == Result.GaveUp
            } finally {
                _phase.value = RepairPhase.Idle
            }
        }
    }

    private fun eligible(s: A11yObservation, h: BuiltinShellStatus, unlocked: Boolean) =
        // Accessibility is never automatically turned on when paused: pausing itself turns it off, and automatically fixing it is equivalent to canceling the pause.
        // After recovery, repair as usual; if the repair fails, the user will be asked to open the recovery page in the system settings.
        allowed() && !paused() && s.stuck && unlocked && h != BuiltinShellStatus.Paused &&
            (direct() || h == BuiltinShellStatus.Running) && consent().wants(RecoveryCapability.Accessibility)

    private suspend fun repair(
        service: StateFlow<A11yObservation>,
        helper: StateFlow<BuiltinShellStatus>,
        unlocked: StateFlow<Boolean>,
    ): Result {
        for (attempt in 1..MAX_ATTEMPTS) {
            if (attempt > 1) {
                delay(BACKOFF_MS * (attempt - 1))
                val s = service.value
                if (s.connected) return Result.Restored.also { record(true, attempt - 1) }
                if (!eligible(s, helper.value, unlocked.value)) return Result.Interrupted
            }
            if (restart(GAP_MS * attempt) == PermissionResult.Done &&
                withTimeoutOrNull(CONNECT_TIMEOUT_MS) { service.first { it.connected } } != null
            ) {
                return Result.Restored.also { record(true, attempt) }
            }
        }
        record(false, MAX_ATTEMPTS)
        return Result.GaveUp
    }

    private fun record(restarted: Boolean, attempts: Int) {
        _last.value = RepairOutcome(restarted, now(), attempts)
    }

    companion object {
        const val GRACE_MS = 3_000L
        const val MAX_ATTEMPTS = 2
        /** The pause between removing and adding back is lengthened one by one (1 second, 2 seconds): the two writes are too close together, and the system may only see the last list. */
        const val GAP_MS = 1_000L
        const val BACKOFF_MS = 5_000L
        const val CONNECT_TIMEOUT_MS = 8_000L
        /** How long does it take at the longest time from getting stuck to giving up: wait for a while, remove it twice, then add it back, wait for each connection, retreat once in the middle, and leave some margin for running commands. */
        const val WORST_CASE_MS = GRACE_MS + MAX_ATTEMPTS * CONNECT_TIMEOUT_MS + GAP_MS * 3 + BACKOFF_MS + 2_000L

        /**
         * Wait for it when you want to use accessibility services: wait as usual [baseMs]; not connected yet, but about to be repaired or being repaired ([phase] not Idle),
         * Then wait until the connected or repaired side stops (the service has been connected after repairing, and returns null after giving up), the total does not exceed [capMs].
         * If there is nothing to repair, it will be the same as before, [baseMs] and return to null.
         */
        suspend fun <T : Any> awaitService(
            service: StateFlow<T?>,
            phase: StateFlow<RepairPhase>,
            baseMs: Long,
            capMs: Long = WORST_CASE_MS,
        ): T? {
            withTimeoutOrNull(baseMs) { service.filterNotNull().first() }?.let { return it }
            if (phase.value == RepairPhase.Idle) return service.value
            return withTimeoutOrNull((capMs - baseMs).coerceAtLeast(0)) {
                combine(service, phase, ::Pair).first { (s, p) -> s != null || p == RepairPhase.Idle }.first
            }
        }
    }
}
