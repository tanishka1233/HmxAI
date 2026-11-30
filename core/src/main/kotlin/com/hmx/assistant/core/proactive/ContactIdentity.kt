package com.hmx.assistant.core.proactive

import com.hmx.assistant.core.learn.memory.SensitiveFilter

/**
 * How to calculate contact identity. The one used is [Title]; the other two are kept in order to recognize the id previously calculated based on them (saved contacts, "no longer recorded" list).
 *
 * Why not use the notification key: The key is used to send notifications App. It is decided by yourself and is not guaranteed to be one per session. I saw both on real machines: some App have a fixed key per session;
 * Some App notifications id are added upwards, and the same group will be another key after a while. There is no way to know what kind of App I haven't tested, so I don't use it to identify conversations.
 */
enum class ContactIdStrategy(val prefix: String) {
    /** Only look at notification keys (no longer used): requires one key per session, which is not true. */
    Key("k"),
    /**
     * Only look at the session name (currently used): the same name in the same App is the same contact. The name is the session name given by the notification, with the number of unread items removed.
     * (Group chats with conversation style use the conversation name given by the system, see [NoticeShapes]).
     * Cost: Two conversations with exactly the same name in the same App will be merged into one; if a stranger changes the nickname to be the same as a contact, it will also be merged.
     * The contact only brings the name and relationship into the task, without the message content. This price is acceptable. If the user changes the other party's note name, it will be counted as a new contact from scratch.
     */
    Title("t"),
    /** Look at both the key and the session name (used before): as soon as the key is changed, it becomes another contact, see above. */
    KeyAndTitle("b"),
}

/**
 * The identity of the contact is calculated by ourselves, not named by the model: only three things (package name, notification key, title) are used, a pure function.
 * id is SHA-256. Take the first few hexadecimal digits (the same method as [NoticeDedup.idOf], with the letter of the strategy in front: id There is no name in it, and the key cannot be deduced.
 * When changing strategies, the old id (including those in "No More Recording") will not collide with the new ones.
 *
 * Known limitations: Each member in a group chat is not recorded separately. A group is a "group" type of contact. No system conversation style is used, and the title contains something that changes.
 * (Writing other than the number of unread items recognized here) App will still split a conversation: every time you see one, you will get another ([withoutUnreadCount]).
 */
object ContactIdentity {
    /** The calculated identity; [name] is the display name that can be given by this notification (cleaned and passed the sensitive information level). If it cannot be given, it is null. */
    data class Identity(val id: String, val name: String?)

    // What I saw on the real machine: The title of some App is "Group Name (2 New Messages)", and the title changes when the number of messages changes. If there are too many items, it will be written as "99+" or "more than 99 items"
    private val UNREAD_COUNT = Regex("\\s*[(（]\\s*[0-9]+\\+?\\s*条(?:以上)?新消息\\s*[)）]$")
    // The previously recognized writing method (without "99+"): is only used to recalculate the previous id and cannot be changed.
    private val LEGACY_UNREAD_COUNT = Regex("\\s*[(（]\\s*[0-9]+\\s*条(?:以上)?新消息\\s*[)）]$")

    /**
     * Remove the unread number at the end of the title (something like "(2 new messages)"): it's not part of the name. If you don't delete it, each additional unread message in the same conversation will become another contact.
     * If there are never enough days saved, the items deleted by the user will be returned with a different number of items. Only the name ending with "new message" is recognized, and the parentheses and numbers elsewhere in the name remain unchanged.
     */
    internal fun withoutUnreadCount(cleanTitle: String): String = UNREAD_COUNT.replace(cleanTitle, "")

    /**
     * Session name: Clean, remove the number of unread items at the end, and cut off to [LearnTuning.CONTACT_NAME_MAX]. Both display name and identity come from this string——
     * The saved contact only has the display name, and the same identity as the new notification must be calculated from it (this is used when merging previous entries, see [ContactPool.adoptIdentities]).
     */
    internal fun conversationName(title: String): String =
        NoticeFilter.cap(withoutUnreadCount(NoticeFilter.clean(title, 1_000)), LearnTuning.CONTACT_NAME_MAX).trim()

    // What I saw on the real machine: Some App session names end with a number in brackets ("Group Name (1,234)"), and the number changes after a while for the same group.
    private val TRAILING_COUNT = Regex("\\s*[(（]\\s*[0-9][0-9,，.]*\\+?\\s*[)）]$")

    /**
     * The name used to identify the session: Clean and remove the number of unread entries in the same way as [conversationName], then remove the number in the closing brackets, and then truncate; the comparison is case-insensitive, full-width, and blank.
     * The number remains in the display name (it may be part of the name, "Project Group (2)"), but it is not assigned to the conversation: if it is recognized, the number changes to the same group and becomes another contact.
     * Cost: "Program (2)" and "Program (3)" will be merged into one.
     * Count first, then truncate: On the other hand, when the name plus the number just exceeds the upper limit, the brackets will be cut off in half and it will be unrecognizable. Once the number changes, it will still be another contact.
     * The saved display name is truncated with the number first: when the name and the number do not exceed the upper limit, the calculation from it is the same as the calculation from the notification; the same is true for the name itself that exceeds the upper limit.
     * (The cutout is the beginning of the same paragraph). Only the one in the middle (the name is not exceeded, only the number is added) is different: the brackets in the display name are cut off in half. This kind of entry was saved in the past
     * When I changed my identity, I didn't go to the new notification, I kept it until it was forgotten.
     */
    internal fun identityName(title: String): String {
        val full = withoutUnreadCount(NoticeFilter.clean(title, 1_000))
        return TopicPool.normalize(NoticeFilter.cap(TRAILING_COUNT.replace(full, ""), LearnTuning.CONTACT_NAME_MAX).trim())
    }

    /** The identity cannot be calculated (the session name is empty under the session name policy) and is null. */
    fun of(packageName: String, key: String, title: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Identity? {
        val name = displayName(title)
        val material = when (strategy) {
            ContactIdStrategy.Key -> key
            ContactIdStrategy.Title -> identityName(title).ifEmpty { return null }
            // The previous algorithm remains as it is: id calculated according to it is still in the "no longer recorded" list
            ContactIdStrategy.KeyAndTitle -> key + "\n" +
                TopicPool.normalize(LEGACY_UNREAD_COUNT.replace(NoticeFilter.clean(title, LearnTuning.TITLE_MAX), "")).ifEmpty { return null }
        }
        return Identity(strategy.prefix + NoticeDedup.idOf("contact\u0000$packageName\u0000$material"), name)
    }

    /** For a saved contact, press [strategy] which id: should be. Only the display name is available, so it can only be calculated for the policy that only looks at the session name. */
    internal fun ofStored(packageName: String, name: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): String? =
        if (strategy == ContactIdStrategy.Title) of(packageName, "", name, strategy)?.id else null

    /**
     * Display name: Clean as notification text, cut to [LearnTuning.CONTACT_NAME_MAX]. The empty one is null; it is the same as the new topic name, like a URL, with a long series of numbers,
     * Those that cannot pass [SensitiveFilter] are also null (check the entire paragraph without truncation): the title is the sender of a phone number, a push with a tracking number, and is not saved as a name.
     * Therefore, the sender who is only shown as a number will not become a contact (if the sender cannot give the name for the first time, it will not be remembered).
     */
    fun displayName(title: String): String? {
        val full = withoutUnreadCount(NoticeFilter.clean(title, 1_000))
        if (full.isEmpty()) return null
        val normalized = LearnText.nfkc(full)
        if (LearnText.urlLike(normalized) || LearnText.longDigits(normalized) || LearnText.sensitive(full)) return null
        return conversationName(title).ifEmpty { null }
    }
}
