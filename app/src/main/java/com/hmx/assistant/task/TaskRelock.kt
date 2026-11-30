package com.hmx.assistant.task

/**
 * The task is to unlock the phone after unlocking it. When unlocking, record the home screen accessibility interaction count as a baseline;
 * The task remains pending until the system confirms that it has been re-locked. If the lock-back is rejected or does not take effect, you can try again.
 * Wait until all tasks are completed and the main screen interaction returns to the baseline (the user does not continue to use it) before locking back; if there is a new interaction during the waiting period, wait for a period of idle time.
 * At the end of idle time, a new baseline will be determined based on the count at that time.
 */
internal class TaskRelock {
    private var baseline: Long? = null

    @Synchronized fun hasPending() = baseline != null

    /** A task-driven unlock is completed: [interactions] is the home screen interaction count at this moment. The baseline is not moved when the task is already pending. */
    @Synchronized fun unlocked(interactions: Long) { if (baseline == null) baseline = interactions }

    /** The system is confirmed to be locked: the task is completed. */
    @Synchronized fun confirmed() { baseline = null }

    /** The idle wait is over: there is no new interaction during the period ([start] == [current]) before the count at this moment is collected as the new baseline; if it changes, it will not be collected. */
    @Synchronized fun acceptIdle(start: Long, current: Long): Boolean {
        if (baseline == null || start != current) return false
        baseline = current
        return true
    }

    @Synchronized fun decide(runsRemain: Boolean, locked: Boolean, interactions: Long, canLock: Boolean): Decision {
        val recorded = baseline ?: return Decision.NONE
        if (runsRemain) return Decision.WAIT
        if (locked) { baseline = null; return Decision.NONE }
        return when {
            !canLock -> Decision.WARN
            interactions != recorded -> Decision.WAIT_IDLE
            else -> Decision.LOCK
        }
    }

    enum class Decision { NONE, WAIT, WAIT_IDLE, WARN, LOCK }
}
