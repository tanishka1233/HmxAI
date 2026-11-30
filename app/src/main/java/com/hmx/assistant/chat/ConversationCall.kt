package com.hmx.assistant.chat

import kotlinx.serialization.Serializable

/**
 * A voice call in the conversation: the time when the call was connected, the time and reason for hanging up, and whether the conversation was completed.
 * Each round of what is said in the call is saved into the conversation as usual ([com.hmx.assistant.core.agent.Turn.callId] refers back to [id]),
 * This record is only for interface use: the chat page draws "Voice call · 9:41" and "Call ended · 3:12" before and after those rounds.
 * They are listed in "Call History" in the upper right corner of the call page. Calls that do not say a word are also recorded as one line, and the chat page is drawn as a line.
 *
 * [endMs] is still on the call for null:, or App was killed during the call and did not have time to record the hang up.
 * [endReason] is an online value like [END_IDLE]; if you don’t know it, just hang up.
 */
@Serializable
data class ConversationCall(
    val id: String,
    val startMs: Long,
    val endMs: Long? = null,
    val endReason: String? = null,
    /** Is there any dialogue turn saved in this call? If not, just draw a line "no talking" on the chat page. */
    val spoke: Boolean = false,
) {
    val durationMs: Long? get() = endMs?.let { (it - startMs).coerceAtLeast(0) }

    companion object {
        const val END_HANGUP = "hangup"
        const val END_IDLE = "idle"
    }
}

/** Records are arranged according to the time of connection; new records with the same number replace the old ones (one record is recorded when connected, and completed when hung up). */
internal fun List<ConversationCall>.upsert(call: ConversationCall): List<ConversationCall> =
    (filterNot { it.id == call.id } + call).sortedBy { it.startMs }
