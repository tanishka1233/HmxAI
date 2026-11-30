package com.hmx.assistant.core.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeJournalTest {
    private var now = 1_000_000_000L
    private fun journal(capacity: Int = 100, keepMs: Long = 48 * 3_600_000L, data: NoticeJournalData? = null) =
        NoticeJournal(data, capacity, keepMs) { now }
    private fun plain(key: String, text: String, at: Long = now, title: String = "T", pkg: String = "com.chat") =
        NoticeRecord(key, pkg, at, title, text)

    // The notifications in the inbox disappear after being clicked or crossed out; the ones in the log are still there, and every paragraph of text in the same notification is still there.
    @Test fun keepsEveryDistinctTextOfANotificationInOrder() {
        val j = journal()
        assertEquals(1, j.add(plain("k", "[1条]A: 在吗", at = now + 1)))
        assertEquals(1, j.add(plain("k", "[2条]A: 明天来吗", at = now + 2)))
        // Reissue as it is without duplication
        assertEquals(0, j.add(plain("k", "[2条]A: 明天来吗", at = now + 3)))
        assertEquals(1, j.add(plain("other", "快递到了", at = now + 4, pkg = "com.mail")))
        assertEquals(listOf("[1条]A: 在吗", "[2条]A: 明天来吗", "快递到了"), j.between(0, Long.MAX_VALUE).map { it.text })
        assertEquals(listOf("com.chat", "com.chat", "com.mail"), j.between(0, Long.MAX_VALUE).map { it.packageName })
        // It's all empty and I don't remember it
        assertEquals(0, j.add(plain("e", "", title = "")))
    }

    // Notifications with conversational style are resent with the previous message: each message is remembered only once, with who said it and its own time
    // There are only 32 digits in the fingerprint. Two different sentences will collide: if they collide, it will be better than the original text. Both sentences must be written down.
    @Test fun differentTextsWithTheSameFingerprintAreBothRecorded() {
        // The hashCode of "Aa" and "BB" are the same, and the entire fingerprint is also the same.
        assertEquals(listOf("T", null, "Aa").hashCode(), listOf("T", null, "BB").hashCode())
        val j = journal()
        assertEquals(1, j.add(plain("k", "Aa", at = now + 1)))
        assertEquals(1, j.add(plain("k", "BB", at = now + 2)))
        assertEquals(0, j.add(plain("k", "BB", at = now + 3)))
        assertEquals(listOf("Aa", "BB"), j.between(0, Long.MAX_VALUE).map { it.text })
        // The same goes for conversational style
        val said = now
        assertEquals(listOf("a", "Aa", said).hashCode(), listOf("a", "BB", said).hashCode())
        val styled = journal()
        fun chat(at: Long, vararg texts: String) = NoticeRecord("c", "com.chat", at, "T", "", conversation = true,
            messages = texts.map { NoticeMessage("a", it, said) })
        assertEquals(1, styled.add(chat(now + 1, "Aa")))
        assertEquals(1, styled.add(chat(now + 2, "Aa", "BB")))
        assertEquals(0, styled.add(chat(now + 3, "Aa", "BB")))
    }

    // If it is resent as it is, do not record it repeatedly; but if the same sentence is sent again after more than half a day (the greetings for the next day), it is a new one, so you must remember it - otherwise it will not be included in the summary of that day.
    @Test fun theSameTextIsRecordedAgainAfterALongGap() {
        val j = journal()
        val t0 = now
        assertEquals(1, j.add(plain("k", "早上好", at = t0)))
        assertEquals(0, j.add(plain("k", "早上好", at = t0 + LearnTuning.REPEAT_WINDOW_MS - 1)))
        now = t0 + LearnTuning.REPEAT_WINDOW_MS
        assertEquals(1, j.add(plain("k", "早上好", at = now)))
        assertEquals(2, j.between(0, Long.MAX_VALUE).size)
    }

    @Test fun messagingStyleRecordsEachMessageOnce() {
        val j = journal()
        val m1 = NoticeMessage("Alice", "hi", now + 1); val m2 = NoticeMessage("Bob", "hello", now + 2); val m3 = NoticeMessage(null, "ok", 0)
        assertEquals(2, j.add(NoticeRecord("k", "com.chat", now + 2, "Group", "hello", listOf(m1, m2))))
        assertEquals(1, j.add(NoticeRecord("k", "com.chat", now + 9, "Group", "ok", listOf(m1, m2, m3))))
        val all = j.between(0, Long.MAX_VALUE)
        assertEquals(listOf("Alice" to "hi", "Bob" to "hello", null to "ok"), all.map { it.sender to it.text })
        assertTrue(all.all { it.title == "Group" })
        // If the message itself does not have a time, use the time when the notification was sent.
        assertEquals(listOf(now + 1, now + 2, now + 9), all.map { it.atMs })
    }

    @Test fun readsATimeRangeOldestFirst() {
        val j = journal()
        j.add(plain("b", "second", at = now + 200))
        j.add(plain("a", "first", at = now + 100))
        j.add(plain("c", "third", at = now + 300))
        assertEquals(listOf("first", "second"), j.between(now + 100, now + 300).map { it.text })
        assertEquals(emptyList<String>(), j.between(now + 301, now + 400).map { it.text })
    }

    @Test fun boundedByAgeAndCount() {
        val j = journal(capacity = 3, keepMs = 1_000)
        j.add(plain("old", "too old", at = now - 5_000))
        assertEquals(0, j.size)
        (1..5).forEach { j.add(plain("k$it", "t$it", at = now + it)) }
        assertEquals(listOf("t3", "t4", "t5"), j.between(0, Long.MAX_VALUE).map { it.text })
        now += 2_000
        j.add(plain("new", "fresh", at = now))
        assertEquals(listOf("fresh"), j.between(0, Long.MAX_VALUE).map { it.text })
    }

    // Uncheck or disable App: and delete its records; turn off the function: clear all, and note when it started again
    @Test fun purgeByAppAndClear() {
        val j = journal()
        val started = j.sinceMs
        j.add(plain("a", "x", pkg = "com.chat"))
        j.add(plain("b", "y", pkg = "com.mail"))
        j.removePackages { it != "com.chat" }
        assertEquals(listOf("y"), j.between(0, Long.MAX_VALUE).map { it.text })
        assertEquals(started, j.sinceMs)
        now += 60_000
        j.clear()
        assertEquals(0, j.size)
        assertEquals(now, j.sinceMs)
        // After clearing it, come back with the same content and remember it as usual (the duplicate records are also cleared)
        assertEquals(1, j.add(plain("b", "y", pkg = "com.mail")))
    }

    // Save it and read it back (restart): the content and when it started will be the same as last time.
    @Test fun dataRoundTripKeepsEntriesAndSince() {
        val j = journal()
        val since = j.sinceMs
        j.add(plain("a", "one", at = now + 1))
        j.add(NoticeRecord("s", "com.chat", now + 2, "Group", "x", listOf(NoticeMessage("Alice", "hi", now + 2))))
        now += 3_600_000
        val back = journal(data = j.data())
        assertEquals(since, back.sinceMs)
        assertEquals(j.between(0, Long.MAX_VALUE), back.between(0, Long.MAX_VALUE))
        assertEquals(listOf("one", "hi"), back.between(0, Long.MAX_VALUE).map { it.text })
        // The key only stores the hash
        assertTrue(back.data().entries.none { it.keyId == "a" || it.keyId == "s" })
        assertEquals(NoticeDedup.idOf("a"), back.data().entries.first().keyId)
    }

    // After restarting, the same notification will be resent as it is, or with the previous messages: only the new paragraph will be remembered.
    @Test fun repostsAfterRestartAreNotRecordedAgain() {
        val j = journal()
        val m1 = NoticeMessage("Alice", "hi", now + 1); val m2 = NoticeMessage("Bob", "hello", now + 2)
        j.add(NoticeRecord("s", "com.chat", now + 2, "Group", "hello", listOf(m1, m2)))
        j.add(plain("p", "[2条]A: 明天来吗", at = now + 3))
        val back = journal(data = j.data())
        assertEquals(0, back.add(plain("p", "[2条]A: 明天来吗", at = now + 9)))
        val m3 = NoticeMessage("Alice", "new one", now + 10)
        assertEquals(1, back.add(NoticeRecord("s", "com.chat", now + 10, "Group", "new one", listOf(m1, m2, m3))))
        assertEquals(listOf("hi", "hello", "[2条]A: 明天来吗", "new one"), back.between(0, Long.MAX_VALUE).map { it.text })
    }

    // Delete the expired ones: it will be the same if no new notification comes, and it will be the same when it is read back.
    @Test fun expiresWithoutNewNotifications() {
        val j = journal(keepMs = 1_000)
        j.add(plain("a", "old", at = now))
        now += 500
        j.add(plain("b", "newer", at = now))
        assertFalse(j.expire())
        now += 600
        assertTrue(j.expire())
        assertEquals(listOf("newer"), j.between(0, Long.MAX_VALUE).map { it.text })
        val saved = j.data()
        now += 1_000
        assertEquals(0, journal(keepMs = 1_000, data = saved).size)
    }

    // The day that has been summarized: delete the entire paragraph
    @Test fun removeBeforeDropsADigestedDay() {
        val j = journal()
        j.add(plain("a", "yesterday", at = now + 1))
        j.add(plain("b", "today", at = now + 100))
        assertTrue(j.removeBefore(now + 50))
        assertEquals(listOf("today"), j.between(0, Long.MAX_VALUE).map { it.text })
        assertFalse(j.removeBefore(now + 50))
    }

    // What should be used for segmented summary: which App is due and which ones it has not summarized yet; what has been done (the success or failure is not counted) will no longer appear, and it will be the same after it is saved.
    @Test fun pendingDueAndNoted() {
        val j = journal()
        (1..3).forEach { j.add(plain("a$it", "a$it", at = now + it, pkg = "com.a")) }
        j.add(plain("b1", "b1", at = now + 10, pkg = "com.b"))
        assertNull(j.due(now + 20, { true }, dueCount = 5, dueAgeMs = 1_000))
        assertEquals("com.a", j.due(now + 20, { true }, dueCount = 3, dueAgeMs = 1_000))
        // Those whose time has come are counted; if several are due, do the oldest first; those who are not summarized App do not watch
        assertEquals("com.a", j.due(now + 2_000, { true }, dueCount = 50, dueAgeMs = 1_000))
        assertEquals("com.b", j.due(now + 2_000, { it != "com.a" }, dueCount = 50, dueAgeMs = 1_000))
        val batch = j.pending("com.a", limit = 2)
        assertEquals(listOf("a1", "a2"), batch.map { it.text })
        assertTrue(j.markNoted(batch))
        assertFalse(j.markNoted(batch))
        assertEquals(listOf("a3"), j.pending("com.a", 10).map { it.text })
        assertEquals(2, j.pendingCount)
        val back = journal(data = j.data())
        assertEquals(listOf("a3"), back.pending("com.a", 10).map { it.text })
        // The ones that have been summarized are still retained (for use if you need to look up the original text that day)
        assertEquals(4, back.size)
    }

    // The time that the message itself carries is when the notification is sent App Fill in: If it is filled in the future, it will be calculated according to the time when the notification is sent (otherwise it will not be passed, and it will be counted to a certain day in the future)
    @Test fun aMessageTimeInTheFutureIsClampedToThePostTime() {
        val j = journal(keepMs = 1_000)
        val future = NoticeMessage("Eve", "from the future", now + 10_000_000)
        val ok = NoticeMessage("Bob", "fine", now - 10)
        j.add(NoticeRecord("s", "com.chat", now, "Group", "x", listOf(ok, future)))
        assertEquals(listOf(now - 10, now), j.between(0, Long.MAX_VALUE).map { it.atMs })
        now += 2_000
        assertTrue(j.expire())
        assertEquals(0, j.size)
    }

    // When the number of entries is full, squeeze out the old ones: "Since when is it complete?" Move it back (otherwise the day with the most notifications will be regarded as complete), save it, read it back and still have it; clear it and recalculate it
    @Test fun completeSinceMovesWhenTheCapEvicts() {
        val j = journal(capacity = 3)
        val started = j.sinceMs
        (1..3).forEach { j.add(plain("k$it", "t$it", at = now + it)) }
        assertEquals(started, j.completeSinceMs)
        (4..5).forEach { j.add(plain("k$it", "t$it", at = now + it)) }
        assertEquals(now + 2, j.completeSinceMs)
        assertEquals(started, j.sinceMs)
        val back = journal(capacity = 3, data = j.data())
        assertEquals(now + 2, back.completeSinceMs)
        // Deletions after the retention period are not considered "crowded"
        val k = journal(capacity = 100, keepMs = 1_000)
        k.add(plain("a", "x", at = now))
        now += 5_000
        k.add(plain("b", "y", at = now))
        assertEquals(k.sinceMs, k.completeSinceMs)
        now += 10
        back.clear()
        assertEquals(now, back.completeSinceMs)
    }

    // To summarize which notifications are written according to the sentence segmentation: search by App, session name, start and end time (both included); calculate the session name in the same way as when saving sentences (remove the number of unread items)
    @Test fun aroundFindsOneChatsEntriesInsideTheWindow() {
        val j = NoticeJournal(clock = { 10_000L })
        fun rec(key: String, pkg: String, at: Long, title: String, text: String) = NoticeRecord(key, pkg, at, title, text)
        j.add(rec("a", "com.chat", 1_000, "家长群(2条新消息)", "王老师: 明天开会"))
        j.add(rec("a", "com.chat", 2_000, "家长群(3条新消息)", "李老师: 收到"))
        j.add(rec("b", "com.chat", 2_500, "同事群", "张三: 周报"))
        j.add(rec("c", "com.mail", 2_000, "家长群", "别的 App"))
        j.add(rec("a", "com.chat", 9_000, "家长群(4条新消息)", "王老师: 改到后天"))
        assertEquals(listOf("王老师: 明天开会", "李老师: 收到"), j.around("com.chat", "家长群", 1_000, 2_000).map { it.text.substringAfter("]") })
        // The kind of sentence that does not remember the name of the conversation (the paragraphs it is based on are not the same conversation): This App is given during this period.
        assertEquals(3, j.around("com.chat", null, 1_000, 2_500).size)
        assertTrue(j.around("com.chat", "家长群", 3_000, 8_000).isEmpty())
        assertTrue(j.around("com.other", null, 0, 10_000).isEmpty())
    }
}
