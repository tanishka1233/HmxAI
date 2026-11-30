package com.hmx.assistant.core.proactive

/**
 * A native record of a notification. All text comes from App that sends notifications (anyone can send messages to users), and is only viewed as data:
 * Not parsing links, inappropriate instructions, not rendering formats. Cleaned by [NoticeFilter.sanitize] before entering [NoticeInbox].
 *
 * [key] is the notification key given by the system (it contains App customized tag, which may contain any characters); [postedAtMs] is the issuing time recorded by the system.
 * It is not the display time filled in by App. The following items are notification characteristics used for filtering.
 */
data class NoticeRecord(
    val key: String,
    val packageName: String,
    val postedAtMs: Long,
    val title: String,
    val text: String,
    val messages: List<NoticeMessage> = emptyList(),
    /** Notifications with session style (MessagingStyle). */
    val conversation: Boolean = false,
    val ongoing: Boolean = false,
    val groupSummary: Boolean = false,
    val foregroundService: Boolean = false,
    val clearable: Boolean = true,
    val category: String? = null,
    /**
     * Who said this sentence: Only when you inform yourself to write "who" in the text, and it is not the same as the name of the conversation (someone in the group).
     * It is separated by [NoticeShapes] according to the writing method of App; notifications that cannot be separated, private messages, and non-chat are all null. Notifications with session style: When there is a session name, the system writes it in the title
     * For the spokesperson (the latest received message), the sender of each message looks at [messages].
     */
    val sender: String? = null,
    /** Is this a group chat (true) or a private chat with one person (false)? If you can’t tell, it’s not a chat null. Also determined by [NoticeShapes]. */
    val group: Boolean? = null,
    /**
     * The session name (group name) given by the system in the notification with session style. When it is present, the system writes [title] as "Conversation Name: Speaker" - the speaker changes with each message.
     * It cannot be used to identify conversations. [NoticeShapes] Replace it with [title]; without conversation style, private chat is null.
     */
    val conversationTitle: String? = null,
    /**
     * In a group chat with conversation style, the system does not give a conversation name: At this time, the system writes [title] as the speaker of the latest message, not the name of the conversation.
     * If you use it to identify a conversation, each person in the group will form a "conversation", and it will be mixed with the private chat with the same name; so this kind of notification does not remember the contact person (see [ContactPool.apply]).
     */
    val titleIsSpeaker: Boolean = false,
    /** The system says that this notification will not make a sound or pop up (the importance level is below "Default"); it will make a sound if you don't know. See [LiveUpdates]. */
    val silent: Boolean = false,
) {
    /** The sentence for people and models to see: Who said it on the tape in the group ("Zhang San: See you tomorrow"), and the rest is the text. */
    val said: String get() = if (sender.isNullOrBlank()) text else "$sender: $text"
}

/** A message in the conversation style; [sender] may not be there (sent by yourself or not given by App). */
data class NoticeMessage(val sender: String?, val text: String, val atMs: Long)
