package com.hmx.assistant.chat.ui

/** A targetable message location within the chat page. Rounds start from 0; steerIndex is the serial number of this round of interruptions. */
sealed interface ChatTarget {
    /** User bubble;steerIndex is null indicating the first user message of this round. */
    data class Message(val turnIndex: Int, val steerIndex: Int?) : ChatTarget

    /** A completed or interrupted answer after an interjection. */
    data class Reply(val turnIndex: Int, val steerIndex: Int, val interrupted: Boolean) : ChatTarget

    /** File cards for this round. */
    data class Files(val turnIndex: Int) : ChatTarget

    /** Results card for this round. */
    data class Status(val turnIndex: Int) : ChatTarget

    /** The line at the beginning of a voice call (skip from "Call History" on the call page). */
    data class Call(val callId: String) : ChatTarget
}

/** A one-time redirect request. serial Let jumping to the same place twice in a row count as a new request. */
data class ChatJump(val conversationId: String, val target: ChatTarget, val serial: Long)
