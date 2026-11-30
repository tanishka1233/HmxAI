package com.hmx.assistant.cap.phone.shell

/**
 * At the end, move the tasks behind the main screen until they are really out of sight of the user (pure logic, do not touch the system interface, and directly test the unit test).
 *
 * After moving over, the system has to put a period of TO_BACK transition. During this period, TaskInfo.isVisible is still true. The "visible" read at a certain time cannot be regarded as a failure.
 * So look at it every [POLL_MS]: if you can’t see it, settle it down; if you can still see it, line it up again every [REORDER_EVERY_MS] to the end;
 * What is still visible at [TIMEOUT_MS] cannot be left in front of the user's eyes. Leave it to the escape route ([Plan.Done.fallback]): move it back to MAX and close it with the screen. If you can't move it back, close it directly.
 * (The same path as the one who moved over and made a sound again). As a result, it was recorded that nothing was left. Those that are no longer on the home screen (used for other tasks, or have been closed) are no longer managed and do not count as remaining.
 */
object SettleBehind {
    const val TIMEOUT_MS = 2_000L
    const val REORDER_EVERY_MS = 750L
    const val POLL_MS = 100L

    /** What a moved task looks like now: [onMain] is still on the home screen; [visible] is visible on the home screen (when isVisible cannot be read, the caller presses "Is it at the top of the home screen"? */
    data class Seen(val id: Int, val onMain: Boolean, val visible: Boolean)

    sealed interface Plan {
        /** Still in transition: [reorder] is the one that will be queued to the end in this round (may be empty), [gone] will not be followed from now on; look at [POLL_MS] again. */
        data class Wait(val reorder: Set<Int>, val gone: Set<Int>) : Plan

        /** It’s decided: [kept] will stay behind the main screen; [fallback] will still be visible after the timeout, so retreat; [gone] will no longer be on the main screen. */
        data class Done(val kept: Set<Int>, val fallback: Set<Int>, val gone: Set<Int>) : Plan
    }

    /**
     * What to do this round. [moved] is the tasks that are still being followed, [seen] is what they look like at the moment (those not listed are considered to be no longer on the home screen),
     * [elapsedMs] is how long it has been since the start of waiting, [sinceReorderMs] is how long it has been since the last time it was queued (it has not been queued yet for null).
     */
    fun plan(moved: Set<Int>, seen: List<Seen>, elapsedMs: Long, sinceReorderMs: Long?): Plan {
        val byId = seen.associateBy { it.id }
        val gone = moved.filterTo(LinkedHashSet()) { byId[it]?.onMain != true }
        val front = moved.filterTo(LinkedHashSet()) { byId[it]?.let { s -> s.onMain && s.visible } == true }
        val behind = moved - gone - front
        if (front.isEmpty()) return Plan.Done(behind, emptySet(), gone)
        if (elapsedMs >= TIMEOUT_MS) return Plan.Done(behind, front, gone)
        val due = sinceReorderMs == null || sinceReorderMs >= REORDER_EVERY_MS
        return Plan.Wait(if (due) front else emptySet(), gone)
    }

    /**
     * After waiting, go back to the lock and set it again (the lock is not occupied while waiting, and the task may be taken away by other tasks during this time). [moved] is everything moved over,
     * [fallback] is what is still visible after the timeout, [seen] is what it looks like on the main screen at this moment: those who are not on the main screen are no longer counted as remaining; only those who have timed out and are still visible at this moment are left;
     * What was originally moved to the back but is now visible is what the user clicked on and remains unchanged.
     */
    fun closeOut(moved: Set<Int>, fallback: Set<Int>, seen: List<Seen>): Plan.Done {
        val byId = seen.associateBy { it.id }
        val gone = moved.filterTo(LinkedHashSet()) { byId[it]?.onMain != true }
        val front = (fallback intersect moved).filterTo(LinkedHashSet()) { byId[it]?.let { s -> s.onMain && s.visible } == true }
        return Plan.Done(moved - gone - front, front, gone)
    }
}
