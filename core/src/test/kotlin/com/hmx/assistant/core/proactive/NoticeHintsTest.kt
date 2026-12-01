package com.hmx.assistant.core.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeHintsTest {
    // It is recognized as a notification with status display: the reminder is removed, but it is not handled by the user, so "handled without looking at it" is not remembered.
    @Test fun aWithdrawnHintIsNotCountedAsDismissedUnseen() {
        val h = NoticeHints()
        val a = rec("a", pkg = "p1")
        h.sync(listOf(a), surface(a), triageOn = true)
        assertEquals(1, h.state.value.list.size)
        h.withdraw("a")
        assertTrue(h.state.value.list.isEmpty())
        assertEquals(0, h.state.value.dismissedUnseenTotal)
        h.withdraw("nothing")
    }

    private fun rec(key: String, posted: Long = 1, pkg: String = "p", text: String = "x") = NoticeRecord(key, pkg, posted, "t-$key", text)
    private fun done(posted: Long, d: TriageDecision, reason: String = "why") = TriageMark.Done(posted, TriageVerdict(d, reason))
    private fun surface(vararg rs: NoticeRecord) = rs.associate { it.key to done(it.postedAtMs, TriageDecision.Surface) }

    @Test fun onlySurfaceWithMatchingPostTimeCounts() {
        val h = NoticeHints()
        val a = rec("a"); val b = rec("b"); val c = rec("c", posted = 5); val d = rec("d")
        val marks = mapOf(
            "a" to done(1, TriageDecision.Surface, "r-a"),
            "b" to done(1, TriageDecision.Remember),
            "c" to done(4, TriageDecision.Surface), // judged against the earlier occurrence
            "d" to TriageMark.Failed(1),
        )
        h.sync(listOf(a, b, c, d), marks, triageOn = true)
        val s = h.state.value
        assertEquals(listOf("a"), s.list.map { it.key })
        assertEquals(1, s.unseen)
        assertEquals("r-a", s.list.single().reason)
        assertEquals("t-a", s.list.single().title)
    }

    @Test fun newestFirstAndBounded() {
        val h = NoticeHints(limit = 3)
        val rs = (1..5).map { rec("k$it", posted = it.toLong()) }
        h.sync(rs, surface(*rs.toTypedArray()), true)
        assertEquals(listOf("k5", "k4", "k3"), h.state.value.list.map { it.key })
        // The result remains unchanged after synchronizing again.
        h.sync(rs, surface(*rs.toTypedArray()), true)
        assertEquals(listOf("k5", "k4", "k3"), h.state.value.list.map { it.key })
    }

    @Test fun droppedByBoundDoNotComeBack() {
        val h = NoticeHints(limit = 2)
        val rs = (1..4).map { rec("k$it", posted = it.toLong()) }
        h.sync(rs, surface(*rs.toTypedArray()), true)
        h.markSeen(h.state.value.list)
        h.sync(rs, surface(*rs.toTypedArray()), true)
        assertEquals(listOf("k4", "k3"), h.state.value.list.map { it.key })
        assertEquals(0, h.state.value.unseen)
        // The excluded item has been updated and is deemed worthy of reminder: it is considered new.
        val k1 = rec("k1", posted = 9)
        val now = rs.drop(1) + k1
        h.sync(now, surface(*now.toTypedArray()), true)
        assertEquals(listOf("k1"), h.state.value.list.filter { !it.seen }.map { it.key })
    }

    @Test fun openingMarksSeenKeepsListAndCountsPerApp() {
        val h = NoticeHints()
        val a = rec("a", pkg = "p1"); val b = rec("b", pkg = "p2"); val c = rec("c", pkg = "p1")
        h.sync(listOf(a, b, c), surface(a, b, c), true)
        assertEquals(3, h.state.value.unseen)
        h.markSeen(h.state.value.list)
        val s = h.state.value
        assertEquals(0, s.unseen)
        assertEquals(3, s.list.size)
        assertTrue(s.list.all { it.seen })
        assertEquals(HintFeedback(seen = 2), s.feedback["p1"])
        assertEquals(HintFeedback(seen = 1), s.feedback["p2"])
        // Open the non-repeat plan again
        h.markSeen(h.state.value.list)
        assertEquals(3, h.state.value.seenTotal)
        // The same judgment remains unchanged no matter how synchronized it is, and I have never seen it again.
        h.sync(listOf(a, b, c), surface(a, b, c), true)
        assertEquals(0, h.state.value.unseen)
    }

    @Test fun removedFromInboxDisappears() {
        val h = NoticeHints()
        val a = rec("a"); val b = rec("b")
        h.sync(listOf(a, b), surface(a, b), true)
        h.sync(listOf(b), surface(a, b), true) // no longer checked, evicted
        assertEquals(listOf("b"), h.state.value.list.map { it.key })
        assertEquals(0, h.state.value.dismissedUnseenTotal)
    }

    @Test fun userDismissBeforeSeenIsCounted() {
        val h = NoticeHints()
        val a = rec("a", pkg = "p1"); val b = rec("b", pkg = "p1"); val c = rec("c", pkg = "p2")
        h.sync(listOf(a, b, c), surface(a, b, c), true)
        h.dismissed("a")
        h.sync(listOf(b, c), surface(a, b, c), true)
        assertEquals(listOf("b", "c").toSet(), h.state.value.list.map { it.key }.toSet())
        assertEquals(HintFeedback(dismissedUnseen = 1), h.state.value.feedback["p1"])
        // Crossing it off after reading it does not count as "processing it without reading it"
        h.markSeen(h.state.value.list)
        h.dismissed("b")
        assertEquals(1, h.state.value.dismissedUnseenTotal)
        assertEquals(2, h.state.value.seenTotal)
        // Crossing out the keys that are not reminders will have no effect
        h.dismissed("zzz")
        assertEquals(1, h.state.value.dismissedUnseenTotal)
    }

    @Test fun reSurfaceAfterSeenOnlyWhenPostedLater() {
        val h = NoticeHints()
        val a1 = rec("a", posted = 10, text = "one")
        h.sync(listOf(a1), surface(a1), true)
        h.markSeen(h.state.value.list)
        assertEquals(0, h.state.value.unseen)
        // It was the same time (the time of issue has not changed) and it didn’t change again. I haven’t seen it yet.
        h.sync(listOf(a1), surface(a1), true)
        assertEquals(0, h.state.value.unseen)
        // The notification has been updated and is deemed worthy of reminder: it is considered new.
        val a2 = rec("a", posted = 20, text = "two")
        h.sync(listOf(a2), surface(a2), true)
        val s = h.state.value
        assertEquals(1, s.unseen)
        assertEquals("two", s.list.single().text)
    }

    @Test fun updatedNoticeReplacesUnseenItemInPlace() {
        val h = NoticeHints()
        val a1 = rec("a", posted = 10, text = "one")
        h.sync(listOf(a1), surface(a1), true)
        val a2 = rec("a", posted = 20, text = "two")
        // The new one has not been judged yet: keep the original one for now
        h.sync(listOf(a2), surface(a1), true)
        assertEquals("one", h.state.value.list.single().text)
        h.sync(listOf(a2), surface(a2), true)
        assertEquals("two", h.state.value.list.single().text)
        assertEquals(1, h.state.value.unseen)
        // If updated again, it will be judged as ignored: remove it.
        val a3 = rec("a", posted = 30)
        h.sync(listOf(a3), mapOf("a" to done(30, TriageDecision.Ignore)), true)
        assertEquals(0, h.state.value.list.size)
    }

    @Test fun seenItemUpdatedButStillPendingStaysSeen() {
        val h = NoticeHints()
        val a1 = rec("a", posted = 10)
        h.sync(listOf(a1), surface(a1), true)
        h.markSeen(h.state.value.list)
        h.sync(listOf(rec("a", posted = 20)), surface(a1), true)
        assertEquals(0, h.state.value.unseen)
        assertEquals(1, h.state.value.list.size)
    }

    @Test fun triageOffClearsListAndSeenOnesDoNotReturn() {
        val h = NoticeHints()
        val a = rec("a"); val b = rec("b")
        h.sync(listOf(a), surface(a), true)
        h.markSeen(h.state.value.list)
        h.sync(listOf(a, b), surface(a, b), true)
        assertEquals(1, h.state.value.unseen)
        // Turn off judgment: the result is still in marks, but the list is cleared
        h.sync(listOf(a, b), surface(a, b), false)
        assertEquals(0, h.state.value.list.size)
        assertEquals(0, h.state.value.unseen)
        // Open again: those who have seen it a will not come back, those who have not seen it b will come back
        h.sync(listOf(a, b), surface(a, b), true)
        assertEquals(listOf("b"), h.state.value.list.map { it.key })
    }

    // When you click on the reminder, only the items written into the conversation will be recorded as viewed: those that are new during the writing process, or the same item that has been updated, have not yet been viewed by the user.
    @Test fun markSeenOnlyCoversWhatWasShown() {
        val h = NoticeHints()
        val a1 = rec("a", posted = 10, text = "one"); val b = rec("b", posted = 11)
        h.sync(listOf(a1, b), surface(a1, b), true)
        val shown = h.state.value.list
        // In the process of writing: a updated and deemed worthy of reminder, c new
        val a2 = rec("a", posted = 20, text = "two"); val c = rec("c", posted = 21)
        h.sync(listOf(a2, b, c), surface(a2, b, c), true)
        h.markSeen(shown)
        val s = h.state.value
        assertEquals(setOf("a", "c"), s.list.filter { !it.seen }.map { it.key }.toSet())
        assertEquals(2, s.unseen)
        assertEquals(1, s.seenTotal)
        // Those that are no longer there or empty have no effect.
        h.markSeen(listOf(NoticeHint("gone", "p", 1, "", "", "")))
        h.markSeen(emptyList())
        assertEquals(2, h.state.value.unseen)
    }

    @Test fun featureOffEmptiesListButKeepsCounters() {
        val h = NoticeHints()
        val a = rec("a")
        h.sync(listOf(a), surface(a), true)
        h.markSeen(h.state.value.list)
        h.sync(emptyList(), emptyMap(), true)
        assertEquals(0, h.state.value.list.size)
        assertEquals(1, h.state.value.seenTotal)
        // After the inbox is cleared and the same key is used again (reopen function), it will be considered new.
        h.sync(listOf(a), surface(a), true)
        assertEquals(1, h.state.value.unseen)
    }
}
