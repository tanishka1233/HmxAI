package com.hmx.assistant.proactive

import com.hmx.assistant.R
import com.hmx.assistant.core.proactive.DayDigest
import com.hmx.assistant.core.proactive.DigestLine
import com.hmx.assistant.core.proactive.DigestNote
import com.hmx.assistant.core.proactive.DigestPool
import com.hmx.assistant.core.proactive.SpanDigest
import com.hmx.assistant.core.proactive.SpanKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "What did MAX know?" The pure logic of the hierarchical page: what is listed in the index, and whether the thing pointed to by a certain page is still there. */
class KnowPagesTest {
    private val today = 20_000L
    private val week = DigestPool.weekOf(today)
    private val month = DigestPool.monthOf(today)
    private fun note(id: String, day: Long) = DigestNote(id, "com.chat", day, 1, 2, 1, "群", "句 $id")
    private val line = DigestLine("一句", notes = listOf("n1"), apps = listOf("com.chat"))
    private fun data(
        canMake: Boolean = false, notes: List<DigestNote> = emptyList(), days: List<DayDigest> = emptyList(),
        weeks: List<SpanDigest> = emptyList(), months: List<SpanDigest> = emptyList(),
    ) = KnowData(today, canMake, notes, days, weeks, months)

    // Every day: those who have summaries for the day and those who only summarize in sections (the summaries have not been made or have been deleted) are listed; there is always a row for today when it can be done; the new ones are first, and there is no repetition.
    @Test fun theIndexListsDaysWithADigestOrNotesAndTodayWhenItCanBeMade() {
        assertTrue(data().dayKeys().isEmpty())
        assertEquals(listOf(today), data(canMake = true).dayKeys())
        val d = data(
            notes = listOf(note("a", today - 3), note("b", today - 1), note("c", today - 1)),
            days = listOf(DayDigest(today - 1, 1, listOf(line)), DayDigest(today - 9, 1, emptyList())),
        )
        assertEquals(listOf(today - 1, today - 3, today - 9), d.dayKeys())
        assertEquals(listOf(today, today - 1), data(canMake = true, days = listOf(DayDigest(today - 1, 1, listOf(line)))).dayKeys())
    }

    // Weekly, monthly: saved; if possible, there will be one row each for this week and this month.
    @Test fun theIndexListsStoredSpansAndTheCurrentOnesWhenTheyCanBeMade() {
        val old = SpanDigest(week - 14, 1, listOf(line))
        assertEquals(listOf(week - 14), data(weeks = listOf(old)).spanKeys(SpanKind.Week))
        assertEquals(listOf(week, week - 14), data(canMake = true, weeks = listOf(old)).spanKeys(SpanKind.Week))
        assertEquals(listOf(month), data(canMake = true).spanKeys(SpanKind.Month))
        assertTrue(data().spanKeys(SpanKind.Month).isEmpty())
    }

    // If the thing pointed to on a page is no longer there, it will not count (the page will return to the previous level): identify it by which day or sentence, not by location.
    @Test fun aPageIsValidOnlyWhileWhatItPointsAtIsStillThere() {
        val other = DigestLine("另一句", notes = listOf("n2"), apps = listOf("com.chat"))
        val d = data(
            notes = listOf(note("n1", today - 1)), days = listOf(DayDigest(today - 1, 1, listOf(line))),
            weeks = listOf(SpanDigest(week, 1, listOf(line))),
        )
        for (always in listOf(KnowPage.Topics, KnowPage.Contacts, KnowPage.Clear)) assertTrue(data().valid(always))
        assertTrue(d.valid(KnowPage.Day(today - 1)))
        assertFalse(d.valid(KnowPage.Day(today - 2)))
        assertFalse("今天还没有东西、也做不了", d.valid(KnowPage.Day(today)))
        assertTrue(data(canMake = true).valid(KnowPage.Day(today)))
        assertTrue(d.valid(KnowPage.DayLine(today - 1, line)))
        // That sentence was removed and replaced by another sentence: the original page no longer counts and does not fall over the other sentence that is now ranked in that position.
        val replaced = data(days = listOf(DayDigest(today - 1, 2, listOf(other))))
        assertFalse(replaced.valid(KnowPage.DayLine(today - 1, line)))
        assertTrue(replaced.valid(KnowPage.DayLine(today - 1, other)))
        assertTrue(d.valid(KnowPage.Span(SpanKind.Week, week)))
        assertFalse(d.valid(KnowPage.Span(SpanKind.Month, month)))
        assertTrue(d.valid(KnowPage.SpanLine(SpanKind.Week, week, line)))
        assertFalse(d.valid(KnowPage.SpanLine(SpanKind.Week, week, other)))
        assertFalse(d.valid(KnowPage.SpanLine(SpanKind.Month, month, line)))
        assertTrue(d.valid(KnowPage.Note("n1")))
        assertFalse(d.valid(KnowPage.Note("n9")))
    }

    // Those sentences that say "it will automatically summarize" and "click the line below" are only used when you can really do it now; when you can't do it, just say "not yet"
    @Test fun theNoteOverADaysDigestOnlyPromisesWhatCanHappen() {
        val full = DayDigest(today, 1, listOf(line))
        val empty = DayDigest(today, 1, emptyList())
        for (canMake in listOf(true, false)) for (isToday in listOf(true, false)) {
            assertEquals(null, dayNote(full, removed = false, isToday = isToday, canMake = canMake))
            assertEquals(R.string.proactive_learn_day_nothing, dayNote(empty, false, isToday, canMake))
        }
        assertEquals(R.string.proactive_learn_day_none, dayNote(null, removed = false, isToday = true, canMake = true))
        assertEquals(R.string.proactive_know_day_pending, dayNote(null, removed = false, isToday = false, canMake = true))
        assertEquals(R.string.proactive_learn_empty, dayNote(null, removed = false, isToday = true, canMake = false))
        assertEquals(R.string.proactive_learn_empty, dayNote(null, removed = false, isToday = false, canMake = false))
        // Deleted: Only today and when you can do it, say "If you want, click the line below"
        assertEquals(R.string.proactive_learn_span_removed, dayNote(null, removed = true, isToday = true, canMake = true))
        assertEquals(R.string.proactive_know_removed, dayNote(null, removed = true, isToday = true, canMake = false))
        assertEquals(R.string.proactive_know_removed, dayNote(null, removed = true, isToday = false, canMake = true))
    }

    @Test fun theNoteOverASpansDigestOnlyPromisesWhatCanHappen() {
        assertEquals(null, spanNote(SpanDigest(week, 1, listOf(line)), false, SpanKind.Week, true))
        assertEquals(R.string.proactive_learn_span_nothing, spanNote(SpanDigest(week, 1, emptyList()), false, SpanKind.Week, false))
        assertEquals(R.string.proactive_learn_week_none, spanNote(null, false, SpanKind.Week, canMake = true))
        assertEquals(R.string.proactive_learn_month_none, spanNote(null, false, SpanKind.Month, canMake = true))
        assertEquals(R.string.proactive_learn_empty, spanNote(null, false, SpanKind.Week, canMake = false))
        assertEquals(R.string.proactive_learn_span_removed, spanNote(null, true, SpanKind.Month, canMake = true))
        assertEquals(R.string.proactive_know_removed, spanNote(null, true, SpanKind.Month, canMake = false))
    }
}
