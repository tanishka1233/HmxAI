package com.hmx.assistant.core.proactive

/**
 * Organize a chat notification into something you can recognize later: [NoticeRecord.title] is the name of the conversation (person or group), [NoticeRecord.sender] is the person speaking in the group,
 * [NoticeRecord.text] The only thing left is that sentence, [NoticeRecord.group] saying whether this is a group. The number of unread items is not the content, so remove it. Pure function, cleaning
 * ([NoticeFilter.sanitize]) and before entering the inbox, all subsequent judgments, reminders, summaries, and contacts should be organized.
 *
 * Notification with session style (any App): session name, whether the group listens to the system ([styled]), regardless of which company it is App.
 *
 * There are several chats App that do not use the system conversation style and squeeze "which conversation, who said it, and what number" into the title and text. Here they are broken down according to each company's writing method.
 * Only those companies that have seen the writing method on real phones; others App will not guess - if you guess wrong, a "spokesperson" will appear for notifications that are not chats.
 *
 * Each writer’s writing style (only looking at the structure, not the content):
 * - QQ Group: As seen on the real machine, the title is "Group name (13 new messages)" and the text is "Someone: That sentence".
 * - QQ Private chat: **I haven’t seen it on a real device**, so I guessed it by clicking "The title is the other party, and the text does not contain "someone:"".
 * - WeChat private chat: As seen on the real phone, the title is the other party, the text is "[3 items] Someone: That sentence", and "someone" is the title.
 * - WeChat group: **I haven’t seen it on a real phone**, so I guessed it based on "The title is the group name, and "someone" in the text is not the title."
 * The two guesses need to be verified on the real machine; the consequence of incorrect opening before verification is that the speaker and group/private chat of that item are incorrectly marked.
 * Notifications with conversational style and other App notifications remain unchanged. App When the writing method is changed, or when you encounter a writing method you have never seen before, if you cannot take it apart, just leave it as it is without guessing.
 *
 * Known misjudgment: The words sent by the other party in the private chat itself are "time: tomorrow" (QQ There is no prefix in the text of the private chat), and it will be regarded as being said by a person named "time" in the group.
 * It only affects the display of who said this item, and does not affect which conversation it is counted in.
 */
object NoticeShapes {
    private val QQ = setOf("com.tencent.mobileqq", "com.tencent.tim", "com.tencent.qqlite", "com.tencent.mobileqqi")
    private const val WECHAT = "com.tencent.mm"

    /** "[3 items]" at the beginning of the WeChat text. */
    private val UNREAD_PREFIX = Regex("^\\[[0-9]+条\\]\\s*")
    /** "Someone: That sentence": The name is not long and there is no colon in it. */
    private val SAID = Regex("^([^:：]{1,40}): (.+)$")

    fun apply(r: NoticeRecord): NoticeRecord = when {
        // If you use conversational style, you can tell who said what; the name of the conversation should be replaced with the one given by the system.
        r.conversation || r.messages.isNotEmpty() -> styled(r)
        r.packageName in QQ -> chat(r, ContactIdentity.withoutUnreadCount(r.title), r.text, privateWithoutPrefix = true)
        r.packageName == WECHAT -> chat(r, r.title, UNREAD_PREFIX.replace(r.text, ""), privateWithoutPrefix = false)
        else -> r
    }

    /**
     * Conversation-style group chat: The system writes the notification title as "Conversation Name: Speaker" (the speaker takes the latest message), and the conversation name is placed in another field.
     * If the title is used as the name of the conversation, everyone in the same group will become another "conversation". If there is a conversation name, use it as the title, and put the speaker in the title [NoticeRecord.sender]
     * (Reminder and the sentence in the judgment include who said it).
     *
     * Whether it is a group: the system says yes; the system does not say, if there is a session name, it is a group (in the old way, the session name is only set for group chat). The system says it’s not, but there is a session name and I can’t tell——
     * The old way of writing only sets the conversation name and does not say it is a group. The new way of writing can also give the private chat a session name - leaving it to the model to judge and not insisting that it is a private chat.
     *
     * No conversation name: The title of the private chat is originally the other party and does not move. The title of the group chat (the system says it is a group) is the speaker of the latest chat. If you don’t recognize the conversation, make a note of it.
     */
    private fun styled(r: NoticeRecord): NoticeRecord {
        val name = r.conversationTitle?.trim().orEmpty()
        if (name.isEmpty()) return if (r.group == true) r.copy(titleIsSpeaker = true) else r
        val rest = r.title.trim().removePrefix(name).trimStart()
        val speaker = if (rest.startsWith(":") || rest.startsWith("：")) rest.drop(1).trim() else ""
        // The speaker is the conversation name (private chat with the other party's name as the conversation name). Do not record it separately. It is the same as [chat]
        return r.copy(title = name, sender = speaker.takeIf { it.isNotEmpty() && it != name }, group = if (r.group == false) null else true)
    }

    /**
     * [title], [text] remove the number of unread items. When the text is "someone: that sentence": the person who is the title is a private chat, and the person who is not the title is someone in the group.
     * When the text does not look like this: [privateWithoutPrefix] and App(QQ) are treated as private messages; nothing else can be seen.
     */
    private fun chat(r: NoticeRecord, title: String, text: String, privateWithoutPrefix: Boolean): NoticeRecord {
        val m = if (title.isBlank()) null else SAID.matchEntire(text)
        val name = m?.groupValues?.get(1)?.trim().orEmpty()
        return when {
            m == null || name.isEmpty() -> r.copy(title = title, text = text, sender = null, group = if (privateWithoutPrefix && title.isNotBlank()) false else null)
            name == title.trim() -> r.copy(title = title, text = m.groupValues[2].trim(), sender = null, group = false)
            else -> r.copy(title = title, text = m.groupValues[2].trim(), sender = name, group = true)
        }
    }
}
