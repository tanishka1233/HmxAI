package com.hmx.assistant.cap.phone.shell

/**
 * The record of tasks that "popped to the top" on the home screen (screen 0) is fed by the built-in assistant every time it views the task list ([scan]).
 * Only remember the facts, without judging whether it was caused by the actions of Agent (that is on the MAX side, see MainScreenSpill):
 * If a task is changed at the top of the home screen, an entry will be recorded; it is still the same task, but if the page at the top is changed, an entry will be recorded ([Arrival.sameTask]).
 * On each strip, which screen this task was last seen on ([Arrival.from], [NEW] if you haven't seen it before is [NEW]), and those who have moved it from other screens (takeovers) will recognize it accordingly.
 * Pure logic, the clock is given by the caller.
 */
internal class MainScreenLog(private val keepMs: Long = KEEP_MS) {
    /** A task I saw: [topActivity] is the complete class name of the top page, [standard] is the ordinary App page (not the desktop, recent tasks, assistants, etc.). */
    data class Task(
        val taskId: Int,
        val displayId: Int,
        val packageName: String?,
        val userId: Int,
        val topActivity: String?,
        val standard: Boolean = true,
    )

    data class Arrival(
        val taskId: Int,
        val packageName: String?,
        val userId: Int,
        val at: Long,
        val from: Int,
        val sameTask: Boolean,
        val standard: Boolean,
        val topActivity: String? = null,
    )

    private var top: Task? = null
    private var displays: Map<Int, Int> = emptyMap()
    private val arrivals = ArrayDeque<Arrival>()

    /**
     * Feed the task list once ([tasks]: all tasks on the screen, sorted by most recently used, in the same order as the system getTasks.
     * When [record] is false, I only write down what it looks like at the moment, not what appears (it was changed during the period when I wasn't looking at it, I can't tell when).
     */
    fun scan(tasks: List<Task>, now: Long, record: Boolean) {
        val mainTop = tasks.firstOrNull { it.displayId == MAIN }
        val last = top
        if (record && mainTop != null && last != null) {
            when {
                mainTop.taskId != last.taskId -> add(mainTop, now, displays[mainTop.taskId] ?: NEW, sameTask = false)
                mainTop.topActivity != last.topActivity -> add(mainTop, now, MAIN, sameTask = true)
            }
        }
        top = mainTop
        displays = tasks.associate { it.taskId to it.displayId }
        while (arrivals.isNotEmpty() && now - arrivals.first().at > keepMs) arrivals.removeFirst()
    }

    private fun add(t: Task, now: Long, from: Int, sameTask: Boolean) {
        arrivals.addLast(Arrival(t.taskId, t.packageName, t.userId, now, from, sameTask, t.standard, t.topActivity))
    }

    /** The topmost task on the home screen at the moment; it is -1 if it has not been viewed or there is no task on the home screen. */
    val topTaskId: Int get() = top?.taskId ?: -1

    /** Records after [since](inclusive) are arranged in order. */
    fun since(since: Long): List<Arrival> = arrivals.filter { it.at >= since }

    /** The screen on which this task was last seen; -1 when it is no longer visible. */
    fun displayOf(taskId: Int): Int = displays[taskId] ?: -1

    companion object {
        const val MAIN = 0
        const val NEW = -1
        const val KEEP_MS = 60_000L
    }
}
