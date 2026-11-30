package com.hmx.assistant.core.frontdesk

/** A report to be made by the front desk: [event] is the change of the background task, [title] is the short name given to the task when dispatching the order. */
data class DeskReport(val event: DeskEvent, val title: String)

/**
 * Now follow the entrance to the front desk (chat page, voice call, phone...) and speak out the report in your own way.
 * Returning false means that the entrance is not online and has not spoken; [kotlinx.coroutines.CancellationException] is thrown when interrupted by the user in the middle of speaking.
 */
interface DeskSurface {
    suspend fun deliver(report: DeskReport): Boolean
}

/** The bottom line when there is no entrance online: writing back this session and sending notifications are implemented by the app layer. */
interface DeskSink {
    suspend fun record(conversationId: String, report: DeskReport)
}
