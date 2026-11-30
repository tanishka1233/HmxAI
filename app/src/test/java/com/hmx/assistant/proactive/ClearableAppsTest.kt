package com.hmx.assistant.proactive

import com.hmx.assistant.core.proactive.DayDigest
import com.hmx.assistant.core.proactive.DigestLine
import com.hmx.assistant.core.proactive.DigestNote
import com.hmx.assistant.core.proactive.DigestPool
import com.hmx.assistant.core.proactive.LearnTuning
import com.hmx.assistant.core.proactive.NoteSignal
import com.hmx.assistant.core.proactive.NoticeEntry
import com.hmx.assistant.core.proactive.SpanKind
import com.hmx.assistant.core.proactive.ObservedContact
import com.hmx.assistant.core.proactive.ObservedTopic
import com.hmx.assistant.core.proactive.SpanDigest
import com.hmx.assistant.core.proactive.TopicKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Clear from it" list which App: only appear in the summary App should also be listed (if you only look at topics and contacts, there will be no entry for such App). */
class ClearableAppsTest {
    @Test fun appsThatOnlyAppearInDigestsAreListedToo() {
        val topic = ObservedTopic("k1", TopicKind.Interest, "徒步", 1L, 1L).copy(evidence = mapOf("com.topic" to listOf(20_000L)))
        val contact = ObservedContact("c1", "com.contact", "张三", 1L, 1L)
        val note = DigestNote("d1", "com.note", 20_000L, 1L, 1L, 1, text = "一句", madeAtMs = 1L)
        val day = DayDigest(20_000, 1L, listOf(DigestLine("当日的一句", apps = listOf("com.day", "com.note"))))
        val week = SpanDigest(19_999, 1L, listOf(DigestLine("这一周的一句", apps = listOf("com.week"))))
        val month = SpanDigest(19_980, 1L, listOf(DigestLine("这个月的一句", apps = listOf("com.month"))))
        assertEquals(
            setOf("com.topic", "com.contact", "com.note", "com.day", "com.week", "com.month"),
            clearableApps(listOf(topic), listOf(contact), listOf(note), listOf(day), listOf(week, month)),
        )
        assertEquals(setOf("com.day", "com.note"), clearableApps(emptyList(), emptyList(), emptyList(), listOf(day), emptyList()))
        assertEquals(emptySet<String>(), clearableApps(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()))
        // App that only retain the original text of the notice and have not summarized anything are also listed.
        assertEquals(setOf("com.day", "com.note", "com.raw"), clearableApps(emptyList(), emptyList(), emptyList(), listOf(day), emptyList(), setOf("com.raw", "com.note")))
    }

    // One App is only left in a summary of a certain summary (the saved sentence has not quoted it, and its segmented summary and the summary for that day have expired): it is still listed.
    // After clearing it, the summary is cleared, the sentences that have nothing to do with it remain, and it is no longer in the list. Walk through the real pond every day, week, and month
    @Test fun appsThatOnlySurviveInAnOverviewAreListedAndCanBeCleared() {
        val utc = java.time.ZoneOffset.UTC
        val day = 20_000L
        val at = day * LearnTuning.DAY_MS + 9 * 3_600_000L
        var n = 0
        fun pool() = DigestPool(newId = { "n${++n}" }).also { p ->
            p.add("com.a", listOf(NoticeEntry("com.a", at, "A 的会话", text = "x")), listOf(NoteSignal(listOf(0), "A 的事")), utc, nowMs = at)
            p.add("com.b", listOf(NoticeEntry("com.b", at + 60_000, "B 的会话", text = "y")), listOf(NoteSignal(listOf(0), "B 的事")), utc, nowMs = at + 60_000)
        }
        fun listed(p: DigestPool) = clearableApps(emptyList(), emptyList(), p.all(), p.days(), p.spans(SpanKind.Week) + p.spans(SpanKind.Month))
        fun both(p: DigestPool) = p.dayInput(day).let { input -> input.indices.map { NoteSignal(listOf(it), input[it].text) } }

        // Summary of the day: The saved sentences only quoted B, and the summary was written according to A, B; segmented summarization is due
        pool().let { p ->
            val input = p.dayInput(day)
            p.setDay(day, input, listOf(NoteSignal(listOf(input.indexOfFirst { it.packageName == "com.b" }), "只写了 B 的")), at, partial = false, brief = "A 和 B 的事")
            assertTrue(p.expire(day + LearnTuning.NOTES_KEEP_DAYS + 2))
            assertTrue(p.all().isEmpty())
            assertEquals(setOf("com.b", "com.a"), listed(p))
            assertTrue(p.removePackages { it != "com.a" })
            assertEquals("", p.days().single().brief)
            assertEquals(listOf("只写了 B 的"), p.days().single().lines.map { it.text })
            assertEquals(setOf("com.b"), listed(p))
        }
        // Weekly summary: The summary for that day has also expired, A is only left in the summary of the weekly summary
        pool().let { p ->
            p.setDay(day, p.dayInput(day), both(p), at, partial = false)
            val week = DigestPool.weekOf(day)
            val input = p.spanInput(SpanKind.Week, week, true)
            p.setSpan(SpanKind.Week, week, input, listOf(NoteSignal(listOf(input.indexOfFirst { it.line.apps == listOf("com.b") }), "这一周只写了 B 的")),
                at + LearnTuning.DAY_MS, partial = false, brief = "这一周 A 和 B 的事")
            assertTrue(p.expire(day + 40))
            assertTrue(p.all().isEmpty() && p.days().isEmpty())
            assertEquals(setOf("com.b", "com.a"), listed(p))
            assertTrue(p.removePackages { it != "com.a" })
            assertEquals("", p.spans(SpanKind.Week).single().brief)
            assertEquals(listOf("这一周只写了 B 的"), p.spans(SpanKind.Week).single().lines.map { it.text })
            assertEquals(setOf("com.b"), listed(p))
        }
        // Monthly summary: The weekly summary has also expired, A is only left in the summary of the monthly summary
        pool().let { p ->
            p.setDay(day, p.dayInput(day), both(p), at, partial = false)
            val week = DigestPool.weekOf(day)
            val days = p.spanInput(SpanKind.Week, week, true)
            p.setSpan(SpanKind.Week, week, days, days.indices.map { NoteSignal(listOf(it), days[it].line.text) }, at + LearnTuning.DAY_MS, partial = false)
            val month = DigestPool.monthOfWeek(week)
            val input = p.spanInput(SpanKind.Month, month, true)
            p.setSpan(SpanKind.Month, month, input, listOf(NoteSignal(listOf(input.indexOfFirst { it.line.apps == listOf("com.b") }), "这个月只写了 B 的")),
                at + 2 * LearnTuning.DAY_MS, partial = false, brief = "这个月 A 和 B 的事")
            assertTrue(p.expire(day + 260))
            assertTrue(p.all().isEmpty() && p.days().isEmpty() && p.spans(SpanKind.Week).isEmpty())
            assertEquals(setOf("com.b", "com.a"), listed(p))
            assertTrue(p.removePackages { it != "com.a" })
            assertEquals("", p.spans(SpanKind.Month).single().brief)
            assertEquals(listOf("这个月只写了 B 的"), p.spans(SpanKind.Month).single().lines.map { it.text })
            assertEquals(setOf("com.b"), listed(p))
        }
    }

    // The overview has been cleared and only the old source records remain: it cannot be used to list App (there is nothing left to clear)
    @Test fun aClearedOverviewsLeftoverSourcesAreNotListed() {
        val lines = listOf(DigestLine("只写了 B 的", apps = listOf("com.b")))
        val day = DayDigest(20_000, 1L, lines, brief = "", briefApps = listOf("com.a", "com.b"))
        val span = SpanDigest(19_996, 1L, lines, brief = "", briefApps = listOf("com.a", "com.b"))
        assertEquals(setOf("com.b"), clearableApps(emptyList(), emptyList(), emptyList(), listOf(day), listOf(span)))
        // Only when the overview is still there
        assertEquals(setOf("com.b", "com.a"), clearableApps(emptyList(), emptyList(), emptyList(), listOf(day.copy(brief = "A 和 B")), emptyList()))
        assertEquals(setOf("com.b", "com.a"), clearableApps(emptyList(), emptyList(), emptyList(), emptyList(), listOf(span.copy(brief = "A 和 B"))))
    }

    // "Summary to the present" There is one thing to say about several situations that cannot be done; there is nothing to say when you can do it.
    @Test fun manualDigestSaysWhyItCannotRun() {
        assertEquals(null, makeBlocked(budgetOut = false, status = LearnStatus.Idle))
        assertEquals(null, makeBlocked(budgetOut = false, status = LearnStatus.Waiting))
        assertEquals(com.hmx.assistant.R.string.proactive_learn_state_budget, makeBlocked(budgetOut = true, status = LearnStatus.Idle))
        // There is still one in the ledger, but the request was rejected (the executor remembers that it will not be sent again today)
        assertEquals(com.hmx.assistant.R.string.proactive_learn_state_budget, makeBlocked(budgetOut = false, status = LearnStatus.BudgetUsedUp))
        assertEquals(com.hmx.assistant.R.string.proactive_status_access, makeBlocked(budgetOut = false, status = LearnStatus.Suspended))
        assertEquals(com.hmx.assistant.R.string.proactive_status_access, makeBlocked(budgetOut = true, status = LearnStatus.Suspended))
    }
}
