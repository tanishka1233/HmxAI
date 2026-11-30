package com.hmx.assistant.frontdesk

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import com.hmx.assistant.R
import com.hmx.assistant.chat.ConversationStore
import com.hmx.assistant.core.agent.DeskTurn
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.core.frontdesk.ActionKind
import com.hmx.assistant.core.frontdesk.DeskEvent
import com.hmx.assistant.core.frontdesk.DeskReport
import com.hmx.assistant.core.frontdesk.DeskSink
import com.hmx.assistant.core.frontdesk.ReportPolicy
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.i18n.trPlural
import com.hmx.assistant.task.TaskService
import com.hmx.assistant.ui.MarkdownModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** A front-end notification to be sent: Click to enter [conversationId]; when [[needsYou] is true, go to the "Need Your Handling" channel. */
data class DeskNotice(val conversationId: String, val title: String, val text: String, val needsYou: Boolean)

/**
 * The backend of the front desk when there is no entrance online: the final report is written back to the session as a line of front desk reply (`status = desk_report`); which sends a notification by
 * [ReportPolicy.notifies] Determined (ending, the preconditions are not met; the start, queue, and progress are not posted; the task itself needs to answer, confirm, and take over
 * Notification reminders with buttons will not be posted here).
 * Which lines to write: Only write the ending - if it is done, write the complete text of the result given by the backend, if it is not done, write "This: It was not done...". Start, queue, progress, if you want to handle it, don’t write it down
 * (The progress bar and question card on the chat page show the real-time status of the task, not the lines in the session). At the end of the run that the front desk is following, the task no longer issues "Task Completed" by itself.
 * ([DeskRegistry.reportsEnding]), so there is only one way to complete a task.
 * It will only come here if there is no entry for this conversation (the user is not looking at it), so it will be sent regardless of whether MAX is in the foreground or not.
 */
class DeskNotifier(
    private val conversations: ConversationStore,
    private val notify: (DeskNotice) -> Unit,
) : DeskSink {
    override suspend fun record(conversationId: String, report: DeskReport) {
        val event = report.event
        if (event is DeskEvent.Queued) return
        val line = line(event)
        val outcome = rowText(report)
        if (outcome != null) withContext(Dispatchers.IO) {
            conversations.append(conversationId, Turn(userText = "", outcome = outcome, status = STATUS,
                runId = DeskTurn.RUN_PREFIX + UUID.randomUUID(), deskTasks = listOf(event.taskId)))
        }
        // Which notifications are sent is determined by ReportPolicy
        if (!ReportPolicy.notifies(event)) return
        val needsYou = event is DeskEvent.NeedsAnswer || event is DeskEvent.NeedsAction
        // The notification is not rendered Markdown: The mark is removed from the text; the line written back to the conversation retains the original text, and the chat page is rendered as usual
        val text = MarkdownModel.toPlainText(line).ifBlank { line }
        notify(DeskNotice(conversationId, report.title, text, needsYou))
    }

    companion object {
        /** The front desk writes back the status of the row in the session. */
        const val STATUS = DeskTurn.REPORT_STATUS
        private const val TAG = "MaxDesk"

        /**
         * The closing report is written back to the line of the session: Done is the complete text of the result (if the result is empty, "This item: Done" is returned), if it is not completed or canceled, it is "This item:...";
         * Start, queue, progress, you need to process the non-writing line, which is null.
         */
        fun rowText(report: DeskReport): String? = when (val event = report.event) {
            is DeskEvent.Succeeded -> event.answer.trim().ifBlank { tr(R.string.desk_report_line, report.title, line(event)) }
            is DeskEvent.Failed, is DeskEvent.Cancelled -> tr(R.string.desk_report_line, report.title, line(event))
            else -> null
        }

        /** A sentence that changes a task this time (without the task name), according to the interface language. */
        fun line(event: DeskEvent): String = when (event) {
            is DeskEvent.Started -> tr(R.string.desk_report_started)
            is DeskEvent.Queued -> trPlural(R.plurals.queue_ahead, event.position)
            is DeskEvent.Progress -> event.line
            is DeskEvent.NeedsAnswer -> tr(R.string.desk_report_needs_answer, event.prompt)
            is DeskEvent.NeedsAction -> tr(when (event.kind) {
                ActionKind.Confirm -> R.string.desk_report_needs_confirm
                ActionKind.Takeover -> R.string.desk_report_needs_takeover
                ActionKind.Prerequisite -> R.string.desk_report_needs_prerequisite
            })
            is DeskEvent.Succeeded -> tr(R.string.desk_report_succeeded, event.answer)
            is DeskEvent.Failed -> tr(R.string.desk_report_failed, event.reason)
            is DeskEvent.Cancelled -> tr(R.string.desk_report_cancelled)
        }

        /** Use the task notification channel to send out: if you want to handle it, go to "Need You to Handle", and for the rest, go to the results channel; click to open that conversation. */
        fun post(context: Context, notice: DeskNotice) {
            try {
                TaskService.ensureChannels(context)
                val channel = if (notice.needsYou) TaskService.CHANNEL_ATTENTION else TaskService.CHANNEL_RESULT
                context.getSystemService(NotificationManager::class.java).notify(TaskService.nextResultId(),
                    Notification.Builder(context, channel)
                        .setSmallIcon(R.drawable.ic_notification)
                        .setContentTitle(notice.title)
                        .setContentText(notice.text)
                        .setStyle(Notification.BigTextStyle().bigText(notice.text))
                        .setContentIntent(TaskService.openApp(context, notice.conversationId))
                        .setAutoCancel(true)
                        .build())
            } catch (e: Exception) {
                // When the notification cannot be sent (no notification permission, etc.), the report has been written back to the session and can still be seen when the session is opened.
                Log.w(TAG, "could not post desk notice", e)
            }
        }
    }
}
