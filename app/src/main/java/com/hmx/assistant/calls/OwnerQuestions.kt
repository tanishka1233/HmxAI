package com.hmx.assistant.calls

import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.frontdesk.DeskNotifier
import java.util.UUID

/**
 * For requests that have not been answered on the phone, the entire process will be copied: the question will be written into the conversation to which the call belongs (if any), and the owner will write the next sentence in the conversation or reply in the notification.
 * Whoever comes first counts and the problem is cleared. Answers are also recorded in the conversation and kept for future reference. Calls that do not belong to a conversation can only be answered from notifications.
 * When writing a conversation, use the one-line reply written by the front desk ([DeskNotifier.STATUS]), which is a normal reply in the conversation.
 */
class OwnerQuestions(
    private val write: (conversationId: String, turn: Turn) -> Unit,
    private val askedLine: (question: String, notified: Boolean) -> String,
    private val answeredLine: () -> String,
    private val withdrawnLine: () -> String,
) {
    class Handle(val token: String, val conversationId: String?, val question: String)

    private class Entry(val handle: Handle, val onAnswer: (String) -> Unit)

    private val open = LinkedHashMap<String, Entry>()

    /** Register a question; if [notified] is false, it means that the notification cannot be sent, and the line in the conversation will remind you to open it. */
    fun open(conversationId: String?, question: String, notified: Boolean, onAnswer: (String) -> Unit): Handle {
        val handle = Handle(UUID.randomUUID().toString(), conversationId, question)
        synchronized(open) { open[handle.token] = Entry(handle, onAnswer) }
        conversationId?.let { write(it, Turn(userText = "", outcome = askedLine(question, notified), status = DeskNotifier.STATUS)) }
        return handle
    }

    /** The question that has not been answered yet; has been answered or withdrawn as null. */
    fun question(token: String): String? = synchronized(open) { open[token]?.handle?.question }

    /** Replied in the notification; not correct (replied, withdrawn) or empty reply returned false. */
    fun answer(token: String, text: String): Boolean {
        val reply = text.trim().takeIf { it.isNotEmpty() } ?: return false
        val entry = synchronized(open) { open.remove(token) } ?: return false
        deliver(entry, reply)
        return true
    }

    /** In the conversation [conversationId], the user sent a sentence: If there is a question waiting there, even if it is answered (the one asked recently), return true; otherwise false, handle it as usual. */
    fun answerIn(conversationId: String, text: String): Boolean {
        val reply = text.trim().takeIf { it.isNotEmpty() } ?: return false
        val entry = synchronized(open) {
            open.values.lastOrNull { it.handle.conversationId == conversationId }?.also { open.remove(it.handle.token) }
        } ?: return false
        deliver(entry, reply)
        return true
    }

    /** Quietly remove it (when replacing it with a new question, use: The line of the new question has been written into the conversation). */
    fun cancel(token: String) {
        synchronized(open) { open.remove(token) }
    }

    /**
     * The call has been hung up and the question has not been answered: Withdraw it and add a line "Withdrawn" in the session to avoid the host having to answer a question that no one is waiting for.
     * If you are late, there is also context (any typing in the conversation afterwards will be handed over to the front desk as usual). Those that have been replied or withdrawn will not be written again.
     */
    fun withdraw(token: String) {
        val entry = synchronized(open) { open.remove(token) } ?: return
        entry.handle.conversationId?.let { write(it, Turn(userText = "", outcome = withdrawnLine(), status = DeskNotifier.STATUS)) }
    }

    private fun deliver(entry: Entry, reply: String) {
        entry.handle.conversationId?.let { write(it, Turn(userText = reply, outcome = answeredLine(), status = DeskNotifier.STATUS)) }
        entry.onAnswer(reply)
    }
}
