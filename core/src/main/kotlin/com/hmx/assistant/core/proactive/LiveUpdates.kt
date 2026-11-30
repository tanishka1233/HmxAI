package com.hmx.assistant.core.proactive

/**
 * Recognize the "status display": the same notification is resent over and over again by App, changing a few words each time - "Turn right after 300 meters" for navigation, how many stops are left for delivery, score, and countdown.
 * They are not one thing after another. If you collect one sentence every time you change a word, there will be hundreds of useless things in a few minutes. The original text of judgment, summary and notification is all full of them.
 *
 * Permanent, front-end service, non-clearable, category with navigation or progress, [NoticeFilter] are no longer accepted. What’s in charge here are those that don’t have anything marked:
 * The navigation report of a map App seen on the real device is an ordinary clearable notification. It has no category, no sound, and is resent every two or three seconds.
 * The only thing that can identify it is "How dense is the resend?", so just look at this, not which App it is, or what is written in the title:
 * - Silent notification ([NoticeRecord.silent]): resent to [SILENT_POSTS] times in one minute;
 * - Audible notification: resent to [LOUD_POSTS] times in one minute (people cannot send messages this densely).
 * After recognizing it, this key will not be accepted until it becomes quiet [QUIET_MS].
 *
 * Chat does not count: the notification of a conversation is originally updated once. With conversational style, the category is message/email/social, and has been split according to the chat writing method
 * ([NoticeRecord.group] is not empty) do not look at it. For chats App that do not have these marks and have not been tested, it takes one minute to press a key for [LOUD_POSTS] chats before they are displayed as status
 * (Its notifications are [SILENT_POSTS] when the user sets them to silent.
 *
 * Only in the memory, not saved to the disk; press the notification key to confirm, and a maximum of [capacity] keys will be remembered. Not thread-safe: use it on the ProactiveRuntime serial coroutine.
 */
class LiveUpdates(private val capacity: Int = 200) {
    enum class Verdict {
        /** Collect as usual. */
        Normal,
        /** This resending caused it to be recognized as a status display: this one is not accepted, and the ones that were just received before it should also be removed. */
        BecameLive,
        /** It has been recognized and the status shows: Not accepted. */
        Live,
    }

    private class Track(var lastPostedAtMs: Long = Long.MIN_VALUE, val posts: ArrayDeque<Long> = ArrayDeque(), var liveUntilMs: Long = Long.MIN_VALUE)

    private val tracks = object : LinkedHashMap<String, Track>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Track>) = size > capacity
    }

    /** [record] It is cleaned and dismantled. It will not be counted as an extra time if you read it again if it is sent out at the same time (same time). */
    fun observe(record: NoticeRecord): Verdict {
        if (conversation(record)) return Verdict.Normal
        val at = record.postedAtMs
        val t = tracks.getOrPut(record.key) { Track() }
        // The clock has been set back a lot: what I remembered before is incomparable, let’s start again
        if (at < t.lastPostedAtMs - WINDOW_MS) { t.posts.clear(); t.liveUntilMs = Long.MIN_VALUE; t.lastPostedAtMs = Long.MIN_VALUE }
        val live = at <= t.liveUntilMs
        if (at != t.lastPostedAtMs) {
            t.lastPostedAtMs = maxOf(t.lastPostedAtMs, at)
            t.posts.addLast(at)
            while (t.posts.isNotEmpty() && t.posts.first() < at - WINDOW_MS) t.posts.removeFirst()
            while (t.posts.size > LOUD_POSTS) t.posts.removeFirst()
        }
        if (live) {
            t.liveUntilMs = maxOf(t.liveUntilMs, at + QUIET_MS)
            return Verdict.Live
        }
        if (t.posts.size >= if (record.silent) SILENT_POSTS else LOUD_POSTS) {
            t.liveUntilMs = at + QUIET_MS
            return Verdict.BecameLive
        }
        return Verdict.Normal
    }

    /**
     * The user clicked on and crossed out the notification on this key: this one ends here, and the next one for the same key is counted from the beginning (the ones that were originally recognized as status displays are also recognized again).
     * Otherwise: many App all push notifications share the same notification key, and several unrelated notifications processed by the user one by one will also be counted as "the same notification is being resent".
     * App It does not count if you withdraw and repost by yourself (that is probably reposting), only the user's hands can change this. If the real status display is crossed out and then resent, you can still recognize it after counting the number of times.
     */
    fun ended(key: String) {
        tracks.remove(key)
    }

    fun clear() = tracks.clear()

    companion object {
        /** Window to count the number of retransmissions. */
        const val WINDOW_MS = 60_000L
        /** Silent notification: The status will be displayed in the window after the number of times it has been resent. */
        const val SILENT_POSTS = 4
        /** A notification will be made audibly: the number of times the message will be resent in the window will be considered. */
        const val LOUD_POSTS = 12
        /** After recognizing the status display, it took such a long time for it to be closed again as usual. */
        const val QUIET_MS = 5 * 60_000L

        private val CONVERSATION_CATEGORIES = setOf("msg", "email", "social")

        /** This is a session notification (update it once is what it is). */
        internal fun conversation(r: NoticeRecord): Boolean =
            r.conversation || r.messages.isNotEmpty() || r.group != null || r.category in CONVERSATION_CATEGORIES
    }
}
