package com.hmx.assistant.core.proactive

import com.hmx.assistant.core.proactive.LiveUpdates.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveUpdatesTest {
    private val t0 = 1_000_000_000L
    private fun post(key: String, at: Long, text: String, silent: Boolean = true, category: String? = null, pkg: String = "com.maps") =
        NoticeRecord(key, pkg, at, "标题", text, category = category, silent = silent)

    // Many App all push notifications share the same notification button: several unrelated ones came in one minute, and the user clicked on or crossed them out one by one - not the same one was reposted
    @Test fun notificationsTheUserDealtWithOneByOneAreNotCountedAsOneBeingReposted() {
        val live = LiveUpdates()
        repeat(6) { i ->
            assertEquals(Verdict.Normal, live.observe(post("shared", t0 + i * 10_000L, "第 $i 件事")))
            live.ended("shared")
        }
        // The number that has not been disposed of remains the same.
        val other = LiveUpdates()
        assertEquals(listOf(Verdict.Normal, Verdict.Normal, Verdict.Normal, Verdict.BecameLive),
            (0 until 4).map { i -> other.observe(post("shared", t0 + i * 10_000L, "第 $i 件事")) })
        // The item displayed in the recognition status is crossed out: the next item of the same key is counted from the beginning; if it is really being reissued, it will still be recognized after enough counting.
        other.ended("shared")
        assertEquals(listOf(Verdict.Normal, Verdict.Normal, Verdict.Normal, Verdict.BecameLive, Verdict.Live),
            (5 until 10).map { i -> other.observe(post("shared", t0 + i * 2_500L + 60_000L, "${i} 米后右转")) })
        other.ended("nothing")
    }

    // Navigation broadcast seen on the real machine: an ordinary clearable notification, no category, no sound, resent every two or three seconds, and another paragraph when the distance changes.
    @Test fun aSilentNotificationRepostedEveryFewSecondsIsAStatusDisplay() {
        val live = LiveUpdates()
        val verdicts = (0 until 40).map { i -> live.observe(post("nav", t0 + i * 2_500L, "${300 - i * 5} 米后右转")) }
        assertEquals(listOf(Verdict.Normal, Verdict.Normal, Verdict.Normal, Verdict.BecameLive), verdicts.take(4))
        assertTrue(verdicts.drop(4).all { it == Verdict.Live })
        // It stopped before the quiet period and then continued to send: still not accepted
        assertEquals(Verdict.Live, live.observe(post("nav", t0 + 39 * 2_500L + LiveUpdates.QUIET_MS - 1, "到达目的地附近")))
        // After it has been quiet for long enough, the next time you press this key will be collected as usual.
        val later = t0 + 40 * 2_500L + 3 * LiveUpdates.QUIET_MS
        assertEquals(Verdict.Normal, live.observe(post("nav", later, "新的一条")))
        // Other keys are not affected
        assertEquals(Verdict.Normal, live.observe(post("promo", t0 + 10_000L, "满减券到账", pkg = "com.shop")))
    }

    // Updates that are widely spaced do not count: status changes once every half a minute or every few minutes are one thing.
    @Test fun spacedOutUpdatesAreOrdinaryNotifications() {
        val live = LiveUpdates()
        assertTrue((0 until 30).all { live.observe(post("order", t0 + it * 25_000L, "订单状态 $it")) == Verdict.Normal })
    }

    // The audible notifications are much denser: the twelfth time in a minute
    @Test fun aNotificationThatAlertsNeedsFarMoreReposts() {
        val live = LiveUpdates()
        val verdicts = (0 until 14).map { live.observe(post("ticker", t0 + it * 4_000L, "第 $it 次", silent = false)) }
        assertTrue(verdicts.take(LiveUpdates.LOUD_POSTS - 1).all { it == Verdict.Normal })
        assertEquals(Verdict.BecameLive, verdicts[LiveUpdates.LOUD_POSTS - 1])
        assertEquals(Verdict.Live, verdicts.last())
        // It does not count if it is less than this dense (once every five seconds, twelve times a minute, up to twelve times in the window - here it is slowed down to six seconds)
        val slower = LiveUpdates()
        assertTrue((0 until 60).all { slower.observe(post("x", t0 + it * 6_000L, "第 $it 次", silent = false)) == Verdict.Normal })
    }

    // Do not read the chat: the notification of a conversation is updated once and it is what it is (conversation style, message category, divided according to the chat writing method)
    @Test fun conversationsAreNeverTreatedAsStatusDisplays() {
        val styled = { at: Long -> NoticeRecord("c", "com.chat", at, "群", "一句", listOf(NoticeMessage("甲", "一句", at)), conversation = true, silent = true) }
        val byCategory = { at: Long -> post("m", at, "张三: 一句", category = "msg") }
        val shaped = { at: Long -> NoticeRecord("q", "com.chat.other", at, "群", "一句", sender = "甲", group = true, silent = true) }
        for (make in listOf(styled, byCategory, shaped)) {
            val live = LiveUpdates()
            assertTrue((0 until 50).all { live.observe(make(t0 + it * 1_000L)) == Verdict.Normal })
        }
    }

    // If you send it at the same time and read it again (when you re-receive it, read it again in the notification bar), it will not be counted once more.
    @Test fun readingTheSamePostAgainDoesNotCount() {
        val live = LiveUpdates()
        repeat(20) { assertEquals(Verdict.Normal, live.observe(post("nav", t0, "300 米后右转"))) }
        assertEquals(Verdict.Normal, live.observe(post("nav", t0 + 1_000L, "290 米后右转")))
    }

    // Remember only the most recently used keys
    @Test fun onlyTheMostRecentKeysAreRemembered() {
        val live = LiveUpdates(capacity = 2)
        repeat(3) { live.observe(post("a", t0 + it * 1_000L, "a$it")) }
        live.observe(post("b", t0, "b"))
        live.observe(post("c", t0, "c"))
        // a was squeezed out: counting from the beginning
        assertEquals(Verdict.Normal, live.observe(post("a", t0 + 3_000L, "a3")))
    }
}
