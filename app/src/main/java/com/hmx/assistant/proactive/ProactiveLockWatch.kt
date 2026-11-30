package com.hmx.assistant.proactive

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Actively control your own lock screen status: Do not let the phone wake up for this function once when the screen is turned off.
 *
 * The status is read from the system every time ([read]: whether the screen is on or not, whether the lock screen is on or not), SCREEN_OFF / SCREEN_ON / USER_PRESENT broadcast only when
 * "It's time to take another look" was changed from [ProactiveRuntime] to [refresh]. When the screen is turned off, it only waits for the broadcast and does nothing regularly.
 * The only thing that needs to be polled is "it's on but the lock screen is still there": some unlocking methods send USER_PRESENT first, and the lock screen will go away after a while, and then there will be no more broadcasts
 * (See [com.hmx.assistant.task.LockState] above for instructions. Only when reading this state and after guarding ([start]
 * Read again every [POLL_MS]; stop polling when reading something else (screen off or unlocked). Whether to poll or not is determined by the pure function [shouldPoll].
 *
 * All methods must be called up in the [scope] serial coroutine (broadcasts are also thrown there first), so no additional locks are required.
 */
internal class ProactiveLockWatch(private val read: () -> Reading, private val scope: CoroutineScope) {
    data class Reading(val interactive: Boolean, val keyguardLocked: Boolean) {
        val locked get() = !interactive || keyguardLocked
    }

    private var active = false
    private val _locked = MutableStateFlow(true)
    /** Turn off or lock the screen; [start] If you have not read it before, treat it as locked (prefer to read less). */
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    /** Running polling; only available when "on guard, on, and the lock screen is still there". Test it to see it. */
    internal var pollJob: Job? = null
        private set

    /** Start guarding: read it once. */
    fun start() {
        active = true
        refresh()
    }

    /** Stop guarding: Stop polling; after that [refresh] will still read, but no longer start polling. */
    fun stop() {
        active = false
        cancelPoll()
    }

    /** Read it once from the system, and decide whether to start or stop polling based on what you read. */
    fun refresh() {
        val r = read()
        _locked.value = r.locked
        if (!shouldPoll(active, r)) cancelPoll()
        else if (pollJob?.isActive != true) pollJob = scope.launch { poll() }
    }

    /** Polling itself will exit directly when it reads that it should no longer poll, without canceling itself through [refresh]. */
    private suspend fun poll() {
        while (true) {
            delay(POLL_MS)
            val r = read()
            _locked.value = r.locked
            if (!shouldPoll(active, r)) {
                pollJob = null
                return
            }
        }
    }

    private fun cancelPoll() {
        pollJob?.cancel()
        pollJob = null
    }

    companion object {
        const val POLL_MS = 500L

        /** It only polls when the screen is on, the screen is on, and the lock screen is still there; it does not poll when the screen is turned off (wait SCREEN_ON). */
        fun shouldPoll(active: Boolean, r: Reading): Boolean = active && r.interactive && r.keyguardLocked
    }
}
