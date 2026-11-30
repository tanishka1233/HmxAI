package com.hmx.assistant.core.frontdesk

import com.hmx.assistant.core.agent.TaskState

/**
 * Which task events should be proactively announced by the front desk: starting, queuing, asking the user to answer or take action, and ending (orders that start on the spot will not be reported as the start, and will be filtered out by [FrontDesk]); those that the user cancels themselves will not be mentioned;
 * The progress will not be mentioned within [progressQuietMs] after the last report on the same task, so as not to keep talking about it; when the user asks about the progress, the front desk will answer according to the task board, and will not be released here.
 * [shouldReport] Returning to true is deemed to have been reported this time, and the time will be restarted from this moment.
 */
class ReportPolicy(private val clock: () -> Long, private val progressQuietMs: Long = 90_000) {
    private val lastReportAt = HashMap<String, Long>()

    @Synchronized
    fun shouldReport(event: DeskEvent): Boolean {
        val report = when (event) {
            // Same as saysEnding: don’t tell if the user canceled it himself
            is DeskEvent.Cancelled -> false
            is DeskEvent.Progress -> quietPassed(event.taskId)
            else -> true
        }
        when (event) {
            is DeskEvent.Succeeded, is DeskEvent.Failed, is DeskEvent.Cancelled -> forget(event.taskId)
            else -> if (report) lastReportAt[event.taskId] = clock()
        }
        return report
    }

    private fun quietPassed(taskId: String): Boolean {
        val last = lastReportAt[taskId] ?: return true
        return clock() - last >= progressQuietMs
    }

    /** The completed tasks will no longer have progress, and the records will be cleared. */
    private fun forget(taskId: String) {
        lastReportAt -= taskId
    }

    companion object {
        /**
         * When there is no entrance to continue (no one is watching this conversation), and the report can only be done in detail, should this message be sent as a notification: if it is completed and the preconditions are not met;
         * Start, queue, and progress are not posted, so as not to disturb the user (it is up to you to decide which lines to write in the session). Those that require the user to answer, confirm, and accept are only written back to the conversation: the task itself will send the message with a reply box and
         * The "Need You to Handle" notification of the confirmation and takeover buttons will be sent by the front desk again. It is the same thing. The precondition task does not send another reminder, so it is sent by the front desk.
         */
        fun notifies(event: DeskEvent): Boolean = when (event) {
            is DeskEvent.Started, is DeskEvent.Queued, is DeskEvent.Progress -> false
            is DeskEvent.NeedsAnswer -> false
            is DeskEvent.NeedsAction -> event.kind == ActionKind.Prerequisite
            is DeskEvent.Succeeded, is DeskEvent.Failed, is DeskEvent.Cancelled -> true
        }

        /** When the task followed by the front desk ends with [end], will the front desk tell this ending: not only what was canceled by the user, but the rest (the same as [shouldReport]. */
        fun saysEnding(end: TaskState.Terminal): Boolean = end != TaskState.Cancelled
    }
}
