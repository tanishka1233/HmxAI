package com.hmx.assistant.calls

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import com.hmx.assistant.R
import com.hmx.assistant.task.TaskService
import com.hmx.assistant.ui.MainActivity

/**
 * Ask the owner for instructions on the phone: the problem is registered in [questions](written into the session [conversationId] this call belongs to),
 * At the same time, a notification with a direct reply (RemoteInput, standard API) is sent to the request channel ([CallNotifications.OWNER_ASK_CHANNEL], high importance, will pop up).
 * The owner replies in the session or in the notification, whichever comes first counts; the other side is immediately invalidated (the notification is removed).
 * The channel is closed: the question still enters the conversation (the line reminds you to open it), and the caller tells the other party to reply back; it is not sent even if there is no conversation.
 */
internal class OwnerAskNotifier(
    private val context: Context,
    private val questions: OwnerQuestions,
    private val conversationId: String?,
) : OwnerAsk {
    private var token: String? = null

    override fun ask(question: String, onReply: (String) -> Unit): OwnerReach {
        // Asked again: replace the old one quietly (the line with the new question will be written into the conversation)
        token?.let {
            questions.cancel(it)
            dismiss(context)
        }
        token = null
        val ready = CallNotifications(context).ownerAskReady()
        val handle = questions.open(conversationId, question, notified = ready) { reply ->
            dismiss(context)
            onReply(reply)
        }
        token = handle.token
        if (ready && post(context, handle.token, question, conversationId)) return OwnerReach.Notified
        if (conversationId != null) return OwnerReach.InConversation
        cancel()
        return OwnerReach.Unreachable
    }

    /** End of the call: Questions that have not yet been answered will be removed. Add a line "Withdrawn" to the conversation and the notification will be removed as well. */
    override fun cancel() {
        val id = token ?: return
        token = null
        questions.withdraw(id)
        dismiss(context)
    }

    companion object {
        const val KEY_REPLY = "owner_reply"
        const val EXTRA_TOKEN = "owner_ask_token"
        const val EXTRA_CONVERSATION = "owner_ask_conversation"
        const val ACTION_REPLY = "com.hmx.assistant.calls.OWNER_REPLY"
        private const val NOTIFICATION_ID = 90_118

        /** There was a reply in the notice: If it is correct, please hand it over to the person who asked the question; empty replies will not count, and will be sent again as is for the owner to refill (the system is waiting for this notification to be updated, otherwise the reply box will keep spinning). */
        fun deliver(context: Context, questions: OwnerQuestions, token: String?, reply: String?, conversationId: String?) {
            if (token == null) return
            if (questions.answer(token, reply.orEmpty())) return
            questions.question(token)?.let { post(context, token, it, conversationId) }
        }

        private fun dismiss(context: Context) {
            context.getSystemService(NotificationManager::class.java)?.let { runCatching { it.cancel(NOTIFICATION_ID) } }
        }

        private fun post(context: Context, token: String, question: String, conversationId: String?): Boolean = runCatching {
            val input = RemoteInput.Builder(KEY_REPLY).setLabel(context.getString(R.string.calls_owner_ask_hint)).build()
            // RemoteInput To fill in the reply in Intent, PendingIntent must be variable; Intent specifies the recipient and is not exported
            val replyIntent = Intent(context, OwnerReplyReceiver::class.java).setAction(ACTION_REPLY)
                .putExtra(EXTRA_TOKEN, token).putExtra(EXTRA_CONVERSATION, conversationId)
            val reply = PendingIntent.getBroadcast(
                context, NOTIFICATION_ID, replyIntent, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val action = Notification.Action.Builder(null, context.getString(R.string.calls_owner_ask_reply), reply)
                .addRemoteInput(input)
                .setAllowGeneratedReplies(false)
                .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
            // You can reply directly even if the screen is locked, while the other party is still waiting on the phone.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) action.setAuthenticationRequired(false)
            // Click to open: If there is a conversation, enter the conversation (you can also reply there), if not, enter the AI phone page
            val open = if (conversationId != null) TaskService.openApp(context, conversationId)
            else PendingIntent.getActivity(context, NOTIFICATION_ID, Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_OPEN_CALLS, true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val notification = Notification.Builder(context, CallNotifications.OWNER_ASK_CHANNEL)
                .setSmallIcon(android.R.drawable.sym_action_call)
                .setContentTitle(context.getString(R.string.calls_owner_ask_title))
                .setContentText(question)
                .setStyle(Notification.BigTextStyle().bigText(question))
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .addAction(action.build())
                .build()
            val nm = context.getSystemService(NotificationManager::class.java) ?: return false
            nm.notify(NOTIFICATION_ID, notification)
            true
        }.getOrDefault(false)
    }
}
