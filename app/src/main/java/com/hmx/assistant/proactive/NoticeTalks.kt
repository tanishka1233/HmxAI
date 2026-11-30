package com.hmx.assistant.proactive

import com.hmx.assistant.chat.ConversationStore
import com.hmx.assistant.chat.CurrentChat
import com.hmx.assistant.core.agent.NoticeTurn
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.core.proactive.NoticeHint
import com.hmx.assistant.core.proactive.NoticeHints
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Reminder dialogue: When the user clicks on the reminder, MAX writes the selected notifications as his own message and puts them in (see how to write the message)
 * [com.hmx.assistant.core.proactive.NoticeTalk];How to recognize and treat each other in that round [NoticeTurn]).
 *
 * - One per day: Open it again on the same day and write it in the same conversation; after one day or the conversation is deleted by the user, open a new one.
 * "Which one is it today" is recorded in [ProactivePrefs.hintTalk] (only the dialogue id and the day).
 * - After writing, set it to "the conversation the user is in at the moment": the card in the floating window follows it, the user replies in the card, and the task runs in this conversation;
 * When you return to MAX, you will see the same conversation, so you can continue.
 * - The title and text of the notification are not written until this moment (the conversation file is not encrypted like other conversations): reminders that have not been clicked will not be written.
 */
class NoticeTalks(
    private val store: ConversationStore,
    private val prefs: ProactivePrefs,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /**
     * The message to write, and the title to use when opening a new conversation. [shown] is the number of messages actually listed (the first few of the messages handed to it):
     * These are the only ones marked as seen. A message that cannot be listed cannot be counted as viewed - the user has not seen them, but the number of reminders has been reset to zero, and they can no longer be seen.
     */
    class Draft(val message: String, val title: String, val shown: Int)

    private val lock = Mutex()

    /**
     * The user clicks on the reminder: hand over the unread items in [board] (new ones first) to [draft] to write a message and put it into today's reminder conversation. These items will be recorded as seen.
     * Returns id for that conversation. [draft] To null (nothing to write): Write nothing, return to today's existing reminder dialogue (nothing for null).
     *
     * Only do one at a time: click twice in succession, click on both entries at the same time, the latter one will have to wait until the previous one is finished and will be recorded as seen, so the same items will not be written twice.
     * Only the few items listed in the message are recorded as viewed ([Draft.shown]; new ones during the writing process and messages that cannot be listed are not counted - click again to continue the list).
     * Write the dialogue file on [io]; if it cannot be written, it will be thrown as usual, and those few items will not be counted as read.
     */
    suspend fun open(board: NoticeHints, nowMs: Long, draft: (List<NoticeHint>) -> Draft?): String? = lock.withLock {
        val fresh = board.state.value.list.filter { !it.seen }
        var shown = 0
        withContext(io) {
            val d = draft(fresh) ?: return@withContext today(nowMs)
            post(d.message, d.title, nowMs).also { shown = d.shown.coerceIn(0, fresh.size) }
        }.also { board.markSeen(fresh.take(shown)) }
    }

    /** Today’s reminder conversation; the one that has not been opened, was already yesterday, and has been deleted is null. */
    @Synchronized fun today(nowMs: Long): String? =
        prefs.hintTalk?.takeIf { (id, day) -> day == dayOf(nowMs) && store.turns(id).isNotEmpty() }?.first

    /**
     * Write [message] as a reminder of MAX in the conversation (if there is no user), and set this conversation as the current conversation; [title] is only used when opening a new conversation.
     * Return to conversation id. If it cannot be written, it will be thrown as usual, which is decided by the caller (those reminders are therefore not counted as seen).
     */
    @Synchronized fun post(message: String, title: String, nowMs: Long): String {
        val existing = today(nowMs)
        val id = existing ?: store.newConversation()
        store.append(id, Turn("", message, "succeeded", runId = NoticeTurn.RUN_PREFIX + newId()))
        if (existing == null) {
            // If there are no users in the first round, you cannot come up with a title (automatic naming only looks at conversations that have not yet been rounded): Write one yourself
            store.setTitle(id, title)
            prefs.hintTalk = id to dayOf(nowMs)
        }
        store.setCurrent(CurrentChat.Open(id))
        return id
    }

    private fun dayOf(ms: Long): Long = Instant.ofEpochMilli(ms).atZone(zone()).toLocalDate().toEpochDay()
}
