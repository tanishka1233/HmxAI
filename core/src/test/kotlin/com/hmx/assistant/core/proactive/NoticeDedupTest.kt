package com.hmx.assistant.core.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeDedupTest {
    private fun rec(key: String, at: Long, vararg msgAt: Long) = NoticeRecord(key, "com.tencent.mm", at, "t", "x",
        messages = msgAt.map { NoticeMessage("a", "m$it", it) }, conversation = msgAt.isNotEmpty())

    @Test fun samePostIsSeenOnce() {
        val d = NoticeDedup()
        assertTrue(d.accept(rec("k", 1)))
        assertFalse(d.accept(rec("k", 1)))
        assertTrue(d.accept(rec("k", 2)))
        assertTrue(d.accept(rec("other", 2)))
    }

    @Test fun messagingUpdatesCountOnlyNewerMessages() {
        val d = NoticeDedup()
        assertTrue(d.accept(rec("chat", 10, 5, 8)))
        // Reissued (sent time changed) but no new message: not considered new
        assertFalse(d.accept(rec("chat", 11, 5, 8)))
        assertTrue(d.accept(rec("chat", 12, 5, 8, 9)))
        assertFalse(d.accept(rec("chat", 13, 8, 9)))
    }

    @Test fun boundedLeastRecentlyUsed() {
        val d = NoticeDedup(capacity = 3)
        d.accept(rec("a", 1)); d.accept(rec("b", 1)); d.accept(rec("c", 1))
        assertFalse(d.accept(rec("a", 1))) // used once, so a becomes the most recent
        d.accept(rec("d", 1)) // evicts b, the least recently used
        assertEquals(3, d.size())
        assertTrue(d.accept(rec("b", 1)))
    }

    @Test fun roundTripKeepsStateAndHostileKeys() {
        val d = NoticeDedup()
        val nasty = "0|pkg|1|\"],\n\t[\\u0000|x"
        d.accept(rec(nasty, 7))
        d.accept(rec("chat", 10, 5, 8))
        val back = NoticeDedup.decode(d.encode())
        assertEquals(2, back.size())
        assertFalse(back.accept(rec(nasty, 7)))
        assertFalse(back.accept(rec("chat", 11, 8)))
        assertTrue(back.accept(rec("chat", 12, 9)))
    }

    @Test fun garbageDecodesToEmpty() {
        for (s in listOf(
            null, "", "not json", "[[1]]", "{\"a\":1}", "[[\"k\",\"x\",1]]",
            "{\"v\":2,\"seen\":[[\"k\",1,1]]}", // id does not look like an id
            "{\"v\":2,\"seen\":[[1234567890123456,1,1]]}", // id is not a string
            "{\"v\":3,\"seen\":[]}",
        )) assertEquals(s, 0, NoticeDedup.decode(s).size())
    }

    // There is no original key in the saved stuff, not even a short paragraph.
    @Test fun encodedFormHasNoRawKey() {
        val keys = listOf("0|com.tencent.mm|1|wxid_abcdefg12345@chatroom|10123", "0|p|7|secret-tag|0")
        val d = NoticeDedup()
        keys.forEach { d.accept(rec(it, 1)) }
        val out = d.encode()
        for (k in keys) for (part in k.split('|').filter { it.length >= 4 }) assertFalse(part, out.contains(part))
        assertEquals(16, NoticeDedup.idOf(keys[0]).length)
        assertTrue(NoticeDedup.idOf(keys[0]).all { it in "0123456789abcdef" })
        assertEquals(NoticeDedup.idOf(keys[0]), NoticeDedup.idOf(keys[0]))
        assertFalse(NoticeDedup.idOf(keys[0]) == NoticeDedup.idOf(keys[1]))
        // The first 16 digits of SHA-256("abc")
        assertEquals("ba7816bf8f01cfea", NoticeDedup.idOf("abc"))
    }

    // The old format (directly remember the original key, v1) will be regarded as empty when read, and will not be regarded as the new format and written back as it is.
    @Test fun oldFormatDecodesToEmpty() {
        val v1 = "[[\"0|com.tencent.mm|1|wxid_abc@chatroom|10\",1700000000000,-9223372036854775808],[\"0123456789abcdef\",1,1]]"
        val back = NoticeDedup.decode(v1)
        assertEquals(0, back.size())
        assertFalse(back.encode().contains("wxid"))
    }

    @Test fun decodeRespectsCapacity() {
        val d = NoticeDedup()
        (1..10).forEach { d.accept(rec("k$it", 1)) }
        val back = NoticeDedup.decode(d.encode(), capacity = 4)
        assertEquals(4, back.size())
        assertFalse(back.accept(rec("k10", 1)))
        assertTrue(back.accept(rec("k1", 1)))
    }

    // ---- The time of the message is filled in App, please don’t believe it all ----

    private fun chat(at: Long, vararg messages: Pair<String, Long>) = NoticeRecord("chat", "com.chat", at, "t", "x",
        messages = messages.map { (text, time) -> NoticeMessage("a", text, time) }, conversation = true)

    // Fill in the future time: it cannot be recorded as a water level, otherwise the new news will always be older than it.
    @Test fun aFutureMessageTimeDoesNotHideLaterMessages() {
        val d = NoticeDedup()
        assertTrue(d.accept(chat(100, "first" to 9_999_999)))
        assertTrue(d.accept(chat(200, "first" to 9_999_999, "second" to 150)))
        assertFalse(d.accept(chat(300, "first" to 9_999_999, "second" to 150)))
        // There is no future time in the water level
        assertFalse("9999999" in d.encode())
    }

    // Fill in 0 for all. Several messages squeezed into the same millisecond: new messages are still considered new; messages that are resent as they are (sent time has changed) are not counted.
    @Test fun zeroAndSameMillisecondTimesStillShowNewMessages() {
        val zero = NoticeDedup()
        assertTrue(zero.accept(chat(100, "one" to 0)))
        assertFalse(zero.accept(chat(110, "one" to 0)))
        assertTrue(zero.accept(chat(120, "one" to 0, "two" to 0)))
        assertFalse(zero.accept(chat(130, "one" to 0, "two" to 0)))
        val same = NoticeDedup()
        assertTrue(same.accept(chat(100, "one" to 50)))
        assertTrue(same.accept(chat(110, "one" to 50, "two" to 50)))
        assertFalse(same.accept(chat(120, "one" to 50, "two" to 50)))
        // App Excludes the oldest item from the list: there is no new message, so it is not considered new.
        assertFalse(same.accept(chat(130, "two" to 50)))
    }

    // Which ones have I just seen this time (for summary): all the first time, only new ones after that; none that are not conversational.
    @Test fun admitSaysWhichMessagesAreNew() {
        val d = NoticeDedup()
        assertEquals(listOf("one", "two"), d.admit(chat(100, "one" to 10, "two" to 20))!!.newMessages.map { it.text })
        assertEquals(listOf("three"), d.admit(chat(200, "one" to 10, "two" to 20, "three" to 0))!!.newMessages.map { it.text })
        assertEquals(null, d.admit(chat(300, "two" to 20, "three" to 0)))
        assertEquals(emptyList<NoticeMessage>(), d.admit(rec("plain", 1))!!.newMessages)
    }

    // After the process is restarted (the fingerprint is gone), I can only see the time for the first time: if the time is trustworthy, it is as usual; if it is resent as it is, it is not considered new.
    @Test fun afterARestartTimesDecideTheFirstSighting() {
        val before = NoticeDedup()
        before.accept(chat(100, "one" to 10, "two" to 20))
        val saved = before.encode()
        val repost = NoticeDedup.decode(saved)
        assertFalse(repost.accept(chat(300, "one" to 10, "two" to 20)))
        // After that time, there was another competition.
        assertTrue(repost.accept(chat(310, "one" to 10, "two" to 20, "three" to 0)))
        val newer = NoticeDedup.decode(saved)
        assertEquals(listOf("three"), newer.admit(chat(300, "two" to 20, "three" to 250))!!.newMessages.map { it.text })
        // The clock of the server that sent the message is a little faster than that of the mobile phone (the time of the message is one second later than the time when the notification was sent): the message is still sent, and it is still considered new.
        val skewed = NoticeDedup.decode(saved)
        assertEquals(listOf("three"), skewed.admit(chat(300, "two" to 20, "three" to 1_300))!!.newMessages.map { it.text })
        assertFalse(skewed.accept(chat(310, "two" to 20, "three" to 1_300)))
        // I couldn’t believe it for the first time: Even if I’ve seen it before (there’s no way to know), it will be the same as usual next time
        val blind = NoticeDedup.decode(saved)
        assertFalse(blind.accept(chat(300, "two" to 20, "three" to 0)))
        assertTrue(blind.accept(chat(310, "two" to 20, "three" to 0, "four" to 0)))
    }

    // The stored water level is later than the time when the notification was issued (corrupted by the future time filled in by App): it cannot be true, as if there is no
    @Test fun aSavedWatermarkFromTheFutureIsIgnored() {
        val id = NoticeDedup.idOf("chat")
        val poisoned = NoticeDedup.decode("""{"v":2,"seen":[["$id",100,9999999]]}""")
        assertTrue(poisoned.accept(chat(200, "one" to 150)))
        assertFalse(poisoned.accept(chat(210, "one" to 150)))
        assertTrue(poisoned.accept(chat(220, "one" to 150, "two" to 215)))
        assertFalse("9999999" in poisoned.encode())
    }

    // There was a message without any message in the middle (they were all empty): the fingerprint of the last message was still there, and the content of the next message was still the same.
    @Test fun aSightingWithoutMessagesKeepsWhatWasSeen() {
        val d = NoticeDedup()
        assertTrue(d.accept(chat(100, "one" to 0)))
        assertTrue(d.accept(NoticeRecord("chat", "com.chat", 110, "t", "x", conversation = true)))
        assertFalse(d.accept(chat(120, "one" to 0)))
        assertTrue(d.accept(chat(130, "one" to 0, "two" to 0)))
    }

    // What is saved is still the same as before: key id, issue time, latest message time; fingerprint without content
    @Test fun encodedFormIsUnchanged() {
        val d = NoticeDedup()
        d.accept(chat(100, "one" to 10, "two" to 20))
        assertEquals("""{"v":2,"seen":[["${NoticeDedup.idOf("chat")}",100,20]]}""", d.encode())
    }
}
