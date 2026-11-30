package com.hmx.assistant.proactive

/**
 * What to do when monitoring when locking/unlocking the screen: pure logic, [ProactiveRuntime] only follow the returned action.
 *
 * A "lock" starts from the first time you see locked until you see unlocked; the lock screen time is only recorded once at the beginning of this period.
 * When the service skips a notification because it is locked, it is considered to be locked, and the lock screen time is moved forward to before this notification:
 * When the broadcast is late, notifications sent after locking the screen and before recording the lock screen time can also be made up after unlocking.
 * The process is started when it is locked: the saved lock screen time is used (earlier, only more will be added, and duplicates will be blocked by deleting and re-blocking).
 *
 * Repayment is "owed": it is owed when a period of locking starts and [start]. Giving [Action.CatchUp] just lets the caller read the notification bar,
 * After the reading is completed, the caller must say ([caughtUp]) to be considered as good - reading the notification bar may fail (the monitor has just been disconnected and the system throws an exception), and that time is equivalent to no repair:
 * Even if the action is given, if the lock screen time is moved back the next time the screen is locked, the batch that is still in the notification bar will fall before it and cannot be made up again.
 * If you owe it, try again when you have the chance ([retry]).
 * Owing to Shi Xin's locking for a period of time, the lock screen time was not moved back (after unlocking, before the monitoring was connected, it was locked again, and the catch-up was not done yet, so moving it back would miss the notification sent in the middle);
 * A skipped notification can still be moved forward.
 */
class ProactiveLockPolicy(lockedAtMs: Long) {
    sealed interface Action {
        /** Save the lock screen time (recharge will be calculated based on it). */
        data class PersistLockedAt(val atMs: Long) : Action
        /** Please unbind the monitoring system (only meaningful when connected). */
        data object Unbind : Action
        /** Please re-bind the system to monitor. */
        data object Rebind : Action
        /** Read the notification bar again and catch up the messages sent while the screen is locked. */
        data object CatchUp : Action
    }

    var lockedAtMs: Long = lockedAtMs
        private set
    var inLockedSpell: Boolean = false
        private set
    /** There is a time when the recollection has not been completed: [lockedAtMs] is the earliest locked section that has not yet been recollected. */
    var catchUpOwed: Boolean = true
        private set

    /** Start looking at the lock screen state (the function is on, or the function is on when the process is started). */
    fun start(locked: Boolean, connected: Boolean): List<Action> {
        // The saved lock screen time has not been recovered yet.
        catchUpOwed = true
        if (locked) {
            inLockedSpell = true
            return if (connected) listOf(Action.Unbind) else emptyList()
        }
        inLockedSpell = false
        return listOf(if (connected) catchUp() else Action.Rebind)
    }

    fun locked(nowMs: Long, connected: Boolean): List<Action> {
        val out = mutableListOf<Action>()
        if (!inLockedSpell) {
            inLockedSpell = true
            // I still owe the last catch-up: the lock screen time is left at the beginning of that period
            if (!catchUpOwed) {
                catchUpOwed = true
                lockedAtMs = nowMs
                out += Action.PersistLockedAt(nowMs)
            }
        }
        if (connected) out += Action.Unbind
        return out
    }

    fun unlocked(connected: Boolean): List<Action> {
        if (!inLockedSpell) return emptyList()
        inLockedSpell = false
        // If the unbinding is not successful (it is still connected), there will be no more "connection", and it will be repaid directly.
        return listOf(if (connected) catchUp() else Action.Rebind)
    }

    /** The service read was locked, skipping a notification from [postedAtMs]. */
    fun ignoredWhileLocked(postedAtMs: Long, connected: Boolean): List<Action> {
        val before = postedAtMs - 1
        val out = mutableListOf<Action>()
        if (!inLockedSpell) {
            inLockedSpell = true
            // When you need to make up for the harvest, just move forward.
            if (!catchUpOwed || before < lockedAtMs) {
                lockedAtMs = before
                out += Action.PersistLockedAt(before)
            }
            catchUpOwed = true
        } else if (before < lockedAtMs) {
            lockedAtMs = before
            out += Action.PersistLockedAt(before)
        }
        if (connected) out += Action.Unbind
        return out
    }

    /** The system has connected the monitor: if it is locked, ask it to unbind it, and if it is not locked, it will be closed again. */
    fun connected(locked: Boolean, nowMs: Long): List<Action> =
        if (locked) locked(nowMs, connected = true) else listOf(catchUp())

    /** Let the caller collect it; if it hasn't been returned yet, wait until it says it has read ([caughtUp]). */
    private fun catchUp(): Action = Action.CatchUp

    /** When the caller reads the notification bar, it reads (even if it is empty, it counts): What is owed has been paid. */
    fun caughtUp() {
        catchUpOwed = false
    }

    /** Still owe back the collection, it is not locked now, and the monitoring is connected: try again. In other cases, do nothing (the locked ones will wait to be unlocked, and the unconnected ones will wait until they are connected, and they will be recovered at that time). */
    fun retry(locked: Boolean, connected: Boolean): List<Action> =
        if (catchUpOwed && !locked && !inLockedSpell && connected) listOf(catchUp()) else emptyList()
}
