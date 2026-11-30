package com.hmx.assistant.core.proactive

import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.Serializable

/**
 * One-sentence summary (level 1): which App, which day (the epoch day of the local date, take the latest day in the notification it is based on), from what time to what time the notification it is based on,
 * There are several paragraphs; [title] is the common session name of these paragraphs (only if they are the same, taken from the notification itself, not given by the model); [text] is the sentence written by the model (verification, masking).
 * The original text of the notice is not available.
 */
@Serializable
data class DigestNote(
    val id: String,
    val packageName: String,
    val day: Long,
    val fromMs: Long,
    val toMs: Long,
    val count: Int,
    val title: String? = null,
    val text: String,
    /** When was this sentence written? The sentence was written after the day's summary was completed (the notification received last night was made up after unlocking it), and I had to redo it that day. */
    val madeAtMs: Long = 0,
)

/**
 * A sentence that summarizes the day, week, and month, along with where it comes from (write it all the way down, and when you delete any of the following, delete the sentence):
 * [notes] is the segmented induction it is based on id (only the ones that are still there: when the segmented induction expires and is deleted, cross it out from here), [apps] is where those sentences come from App,
 * [days] is the day of the current day it is based on (only available for sentences of week and month summary), [weeks] is the week of the week it is based on (only available for sentences of monthly summary).
 */
@Serializable
data class DigestLine(
    val text: String,
    val notes: List<String> = emptyList(),
    val apps: List<String> = emptyList(),
    val days: List<Long> = emptyList(),
    val weeks: List<Long> = emptyList(),
)

/** Weekly summary (level 3), monthly summary (level 4). */
enum class SpanKind { Week, Month }

/**
 * A summary of the week or month. [start] is Monday of this week and the first of this month (the epoch day of the local date).
 * [partial] means true is the "until now" that the user wants before it is over, and a complete one will be redone after it is over; [inputCount] is when a few sentences are put in.
 * [leftOut]: There are too many sentences at the next level, which cannot be put in one request. There are a few sentences that are not included - this is not written according to all, it must be mentioned when giving tasks or showing it to users.
 */
@Serializable
data class SpanDigest(
    val start: Long, val madeAtMs: Long, val lines: List<DigestLine>, val partial: Boolean = false, val inputCount: Int = 0,
    val leftOut: Int = 0,
    /** A one-sentence summary of this part (the model is given together with the sentence, see [DayDigest.brief]); none is empty. */
    val brief: String = "",
    /** The summary is based on which App sentences are written (see [DayDigest.briefApps]). */
    val briefApps: List<String> = emptyList(),
    /** The user deleted the summary for this week (this month): it was just a mark, remembering "don't do it automatically again". See [DigestPool.deleteSpan]. */
    val removed: Boolean = false,
)

/** The sentence put into the weekly and monthly summary request: [from] is the day's summary (for weekly summary) and which week's weekly summary (for monthly summary) it comes from. */
class SpanInput(val from: Long, val line: DigestLine)

/**
 * Summary of the day for a given day (Level 2). [partial] is true which is the "until now" that the user wants before the day is over. After the day is over, a complete copy will be made again;
 * [noteCount] is to put a few sentences into the segmented summary of the request when doing it. [leftOut]: There are too many sentences on this day, and I can’t put them all in one request. There are a few sentences that I didn’t put in——
 * This document is not written according to the entire day ("complete" just means that the day has been completed), it must be mentioned when giving tasks and users; it is used to summarize the week and month, so there is this gap.
 */
@Serializable
data class DayDigest(
    val day: Long, val madeAtMs: Long, val lines: List<DigestLine>, val partial: Boolean = false, val noteCount: Int = 0,
    val leftOut: Int = 0,
    /**
     * A one-sentence summary of this part: The model and sentence are given together, for indexing on the page, and no tasks are given. It refers to all the sentences in this part, not to any specific sentence.
     * Therefore, as long as a sentence is deleted in this copy (the thing it is based on is deleted, a certain App is deleted), the summary will be deleted together - if it is left, the deleted things will still be in the summary;
     * When deleting a paragraph summary, deleting a day (week) summary, or clearing a certain App, all summaries covering that day are also cleared (see [DigestPool.clearBriefs]).
     * If not, it is empty (the model is not given, unqualified, or cleared).
     */
    val brief: String = "",
    /**
     * The summary is based on which sentences of App are written: all the sentences sent to the model come from App, not just the few sentences that are saved. When clearing a App, press it to identify——
     * The App written on the saved sentences is not enough: the model was written too much, and the few sentences that were not saved may have said this App, and the summary was mentioned; only a few days are left for segmented summary,
     * There is no way to check what App happened on this day from them later. Empty without an overview.
     */
    val briefApps: List<String> = emptyList(),
    /** The user deleted the daily summary for this day: just a mark (without a sentence), remembering "Don't do it automatically again". See [DigestPool.deleteDay]. */
    val removed: Boolean = false,
)

/** How the news of the day is summarized and saved. */
@Serializable
data class DigestData(
    val version: Int = 1,
    val notes: List<DigestNote> = emptyList(),
    val days: List<DayDigest> = emptyList(),
    val weeks: List<SpanDigest> = emptyList(),
    val months: List<SpanDigest> = emptyList(),
)

/**
 * Summary of the day’s news: pure logic, not thread-safe (used on the ProactiveRuntime serial coroutine).
 * Sentences summarized by paragraphs (level 1) are only added, not rewritten, and left [LearnTuning.NOTES_KEEP_DAYS] days;
 * The daily summary (Level 2) is one copy per day, leaving [LearnTuning.DAYS_KEEP] days; the weekly summary (Level 3) is one copy per week, leaving [LearnTuning.WEEKS_KEEP_DAYS] days;
 * Monthly Summary (Level 4) One copy per month, leaving [LearnTuning.MONTHS_KEEP_DAYS] days. After completing the work at the previous level, the work at the next level will not be deleted: it can still be found when checking.
 *
 * At each level, only the sentences from the first level are taken as input (summarization for the day is used for the week, summary for the week is used for the month), and it is only done after that period of time has passed; the next level is later redone, and the previous level is redone.
 * A week is Monday through Sunday; a week counts toward the month in which it ends (Sunday).
 *
 * Delete and upload: When deleting a segmented summary, a daily summary of a day, a weekly summary, or clearing a certain App, the sentences based on it in the above levels will also be deleted.
 * (The combined sentence still contains what it says). Those deleted after expiration will not be uploaded: the purpose of moving up to one level is to keep them longer than those at the next level.
 *
 * Once deleted, it will no longer be done automatically: After the user deletes the summary of a certain day, a certain week, or a certain month, a "deleted" mark (without a sentence) will be left there. After that, whether it still owes,
 * If a new sentence comes, or if it is redone at the next level, it will no longer be done automatically; it will only be done again if the user asks "until now" again (the mark will disappear).
 * The token treats everyone as if it is not there: readers ([days], [day], [spans], [[span]) cannot see it, and the higher level does not use it as input or redo it.
 * The mark remains as long as that level of summary; it is cleared when all is cleared.
 */
class DigestPool(data: DigestData = DigestData(), private val newId: () -> String = { "d" + UUID.randomUUID().toString().replace("-", "").take(12) }) {
    private val notes = ArrayList<DigestNote>(data.notes)
    private val days = LinkedHashMap<Long, DayDigest>().apply { data.days.forEach { put(it.day, it) } }
    private val weeks = LinkedHashMap<Long, SpanDigest>().apply { data.weeks.forEach { put(it.start, it) } }
    private val months = LinkedHashMap<Long, SpanDigest>().apply { data.months.forEach { put(it.start, it) } }

    fun data(): DigestData = DigestData(
        notes = notes.toList(), days = days.values.sortedBy { it.day },
        weeks = weeks.values.sortedBy { it.start }, months = months.values.sortedBy { it.start },
    )

    /** The summary of each day is summarized, with the new ones first (those deleted by the user are not counted). */
    fun days(): List<DayDigest> = days.values.filter { !it.removed }.sortedByDescending { it.day }

    fun day(day: Long): DayDigest? = days[day]?.takeIf { !it.removed }

    /** Which days were summarized on the day that was deleted by the user (it should be clearly stated on the page that "it has been deleted and will not be automatically done again"). */
    fun removedDays(): Set<Long> = days.values.filter { it.removed }.mapTo(HashSet()) { it.day }

    /** Has the daily summary for this day been deleted by the user (it will no longer be done automatically). */
    fun dayRemoved(day: Long): Boolean = days[day]?.removed == true

    /** How many weeks (months) have been deleted by the user? (It should be clearly stated on the page that "it has been deleted and will not be automatically done again"). */
    fun removedSpans(kind: SpanKind): Set<Long> = store(kind).values.filter { it.removed }.mapTo(HashSet()) { it.start }

    /**
     * Which day should be used for the day's summary: [today] The earliest day among the days that there is segmented summary, [settled] before, [settled], as long as it does not have a complete day's summary,
     * Or after finishing the complete copy, I wrote down new sentences for that day (when unlocking, I first summarized yesterday, and then added last night’s notice: I have to redo it, otherwise those sentences will not be included in any copy).
     * [settled] Tell me whether all the notices for this day have been summarized in sections (if there are any that have not been done, please wait, otherwise they will be summarized for half a day). None for null.
     */
    fun dueDay(today: Long, settled: (Long) -> Boolean): Long? = notes.asSequence().map { it.day }.distinct().sorted()
        .firstOrNull { it < today && needsDigest(it) && settled(it) }

    private fun needsDigest(day: Long): Boolean {
        val d = days[day] ?: return true
        // Deleted by user: no longer automatically done
        if (d.removed) return false
        return d.partial || notes.any { it.day == day && it.madeAtMs > d.madeAtMs }
    }

    /**
     * Sentences for the day issued to Level 2: chronologically from oldest to newest, up to [LearnTuning.DAY_NOTES_MAX] sentences. If there are more, take each App in turn, and keep the new one first for each App:
     * Don't let a talkative App crowd out the rest of App's whole day's work (as long as the last few sentences are enough, the morning's work will be gone). Those not put in are counted by [setDay].
     */
    fun dayInput(day: Long): List<DigestNote> {
        val all = notes(day)
        if (all.size <= LearnTuning.DAY_NOTES_MAX) return all
        val byApp = all.groupBy { it.packageName }.values.map { it.asReversed() }
        val picked = HashSet<String>()
        var round = 0
        while (picked.size < LearnTuning.DAY_NOTES_MAX && byApp.any { round < it.size }) {
            for (app in byApp) {
                if (picked.size >= LearnTuning.DAY_NOTES_MAX) break
                app.getOrNull(round)?.let { picked += it.id }
            }
            round++
        }
        return all.filter { it.id in picked }
    }

    /**
     * Write down the summary of the day and replace the original one for that day. [input] are the sentences sent out (the subscripts correspond to [NoteSignal.entries]).
     * I don’t remember a single word (I’ve done it this day and there’s nothing worth saying).
     */
    fun setDay(day: Long, input: List<DigestNote>, lines: List<NoteSignal>, nowMs: Long, partial: Boolean, brief: String? = null) {
        val alive = notes.mapTo(HashSet()) { it.id }
        val out = lines.mapNotNull { l ->
            val cited = l.entries.distinct().filter { it in input.indices }.map { input[it] }
            // There is something in the sentence that is based on that is no longer there (the App was cleared when the request was in progress): the entire sentence is not required. It is not enough to just cross it out of the evidence;
            // The text of the sentence still contains the App thing
            if (cited.isEmpty() || l.text.isBlank() || cited.any { it.id !in alive }) null
            else DigestLine(l.text, cited.map { it.id }, cited.map { it.packageName }.distinct())
        }
        // The time of writing should not be earlier than the time when the last sentence it is based on is written: otherwise there will be "new sentences" just after finishing it.
        days[day] = DayDigest(
            day, maxOf(nowMs, input.maxOfOrNull { it.madeAtMs } ?: 0), out, partial, input.size,
            leftOut = (notes.count { it.day == day } - input.size).coerceAtLeast(0),
            // Some of the sentences sent out were requested to be deleted in transit: the summary was written exactly as it was, and may have been talking about the deleted sentence - even if there was not a single sentence missing from the sentence that was saved.
            // (I wrote too much about the model and quoted it in the few sentences that were not saved, and also mentioned it in the summary), and don’t
            brief = if (input.all { it.id in alive }) kept(brief, out.size, lines.size) else "",
        ).let { d -> if (d.brief.isEmpty()) d else d.copy(briefApps = input.map { it.packageName }.distinct()) }
    }

    // ---- Weekly summary (level 3), monthly summary (level 4) ----

    private fun store(kind: SpanKind) = if (kind == SpanKind.Week) weeks else months

    /** Summary of each week (each month), new ones first (those deleted by users are not counted). */
    fun spans(kind: SpanKind): List<SpanDigest> = store(kind).values.filter { !it.removed }.sortedByDescending { it.start }

    fun span(kind: SpanKind, start: Long): SpanDigest? = store(kind)[start]?.takeIf { !it.removed }

    /** A copy of the next level: which day (which week), when it was done, whether it was "until now", the sentences in it, and how many sentences were missed when it was done by itself. */
    private class Lower(val key: Long, val madeAtMs: Long, val partial: Boolean, val lines: List<DigestLine>, val leftOut: Int)

    /**
     * The ones at the next level of this week (this month): daily summary of each day of the week, weekly summary of each week of the month (ending in this month); from old to new.
     * The copies deleted by the user do not count as: improper input, "completed next level", and its time does not count as "redone at the next level".
     */
    private fun lower(kind: SpanKind, start: Long): List<Lower> = when (kind) {
        SpanKind.Week -> days.values.filter { !it.removed && weekOf(it.day) == start }.sortedBy { it.day }.map { Lower(it.day, it.madeAtMs, it.partial, it.lines, it.leftOut) }
        SpanKind.Month -> weeks.values.filter { !it.removed && monthOfWeek(it.start) == start }.sortedBy { it.start }.map { Lower(it.start, it.madeAtMs, it.partial, it.lines, it.leftOut) }
    }

    /** The time to finish the complete next level (not one copy is empty): whether there is a previous level and whether it needs to be redone, only the complete one is viewed. */
    private fun settledLower(kind: SpanKind, start: Long): List<Long> = lower(kind, start).filter { !it.partial }.map { it.madeAtMs }

    /** Do you want to (re)do it this week (this month): There is a complete one at the next level, but not yet at this level, only "so far", or you have to do it again at the next level after you finish it. */
    private fun needsSpan(kind: SpanKind, start: Long): Boolean {
        val made = settledLower(kind, start)
        if (made.isEmpty()) return false
        val d = store(kind)[start] ?: return true
        // Deleted by user: no longer automatically done
        if (d.removed) return false
        return d.partial || made.any { it > d.madeAtMs }
    }

    /** This day still owes the day's summary (there are sentences, but not complete, or new sentences come after finishing). */
    private fun dayOwed(day: Long): Boolean = notes.any { it.day == day } && needsDigest(day)

    /** This week still owes the weekly summary: it needs to be done (re), or there is still a day that is owed for the daily summary (it will be done this week after it is completed). */
    private fun weekOwed(week: Long): Boolean = needsSpan(SpanKind.Week, week) || (week..week + 6).any(::dayOwed)

    /**
     * For which week the weekly summary should be done: [today] is the earliest week before that week and the week to be (re)done. Ask first every day this week [waitForDay]
     * (On that day, is it still due for the day's summary?): If you say you want to wait, don't do it this week - if you are owed, wait for it to be completed. If it doesn't work after several attempts, don't wait.
     * There are also notifications that have not been summarized in sections. [skip] He said that he had tried several times this week but it didn’t work, so he wouldn’t do it this time. None for null.
     */
    fun dueWeek(today: Long, waitForDay: (day: Long, owed: Boolean) -> Boolean, skip: (Long) -> Boolean): Long? {
        val thisWeek = weekOf(today)
        return days.keys.asSequence().map(::weekOf).distinct().sorted().firstOrNull { w ->
            w < thisWeek && needsSpan(SpanKind.Week, w) && !skip(w) && (w..w + 6).none { waitForDay(it, dayOwed(it)) }
        }
    }

    /**
     * For which month the monthly summary should be made: [today] The earliest month before the month where the summary is to be made (re). Every week of this month (ending in this month) first ask [waitForWeek]
     * (That week, does it still owe the weekly summary?): If you say you want to wait, don’t do it this month. [skip] said I won’t do it this month. None for null.
     */
    fun dueMonth(today: Long, waitForWeek: (week: Long, owed: Boolean) -> Boolean, skip: (Long) -> Boolean): Long? {
        val thisMonth = monthOf(today)
        // Weeks with things in this month: some summaries for the day, some sentences
        val known = (days.keys.asSequence() + notes.asSequence().map { it.day }).map(::weekOf).distinct().toList()
        return weeks.keys.asSequence().map(::monthOfWeek).distinct().sorted().firstOrNull { m ->
            m < thisMonth && needsSpan(SpanKind.Month, m) && !skip(m) &&
                known.none { w -> monthOfWeek(w) == m && waitForWeek(w, weekOwed(w)) }
        }
    }

    /** Should today’s summary of the day be done (re) first and then summarized upwards: There are sentences today, but there is no summary of the day, or new sentences came after finishing it. */
    /**
     * Should I automatically make a summary of the day "so far" today (see the [LearnTuning.TODAY_AUTO_MIN_NOTES] group for the threshold).
     * What was deleted by the user today will not be automatically restored.
     */
    fun todayAutoDue(today: Long, nowMs: Long): Boolean {
        val d = days[today]
        if (d?.removed == true) return false
        if (d != null && nowMs - d.madeAtMs < LearnTuning.TODAY_AUTO_INTERVAL_MS) return false
        val fresh = notes.filter { it.day == today && (d == null || it.madeAtMs > d.madeAtMs) }
        if (fresh.size < LearnTuning.TODAY_AUTO_MIN_NOTES) return false
        return fresh.size >= LearnTuning.TODAY_AUTO_READY_NOTES || nowMs - fresh.minOf { it.madeAtMs } >= LearnTuning.TODAY_AUTO_WAIT_MS
    }

    fun todayStale(today: Long): Boolean {
        val d = days[today]
        // Today's one was deleted by the user: I asked for this week's and this month's, but I can't make it back by the way.
        if (d?.removed == true) return false
        return notes.any { it.day == today && (d == null || it.madeAtMs > d.madeAtMs) }
    }

    /**
     * Input sent to the weekly (monthly) summary: sentences from each copy of the next level, from oldest to newest in time. When [withPartial] is false, only the complete portions are required (it is automatically done without taking the half portions as input).
     * The total number of words does not exceed [LearnTuning.SPAN_INPUT_CHARS]: if it exceeds, take each copy in turn, and keep the sentences ranked first in each copy (the next level is arranged according to importance).
     */
    fun spanInput(kind: SpanKind, start: Long, withPartial: Boolean): List<SpanInput> {
        val groups = lower(kind, start).filter { withPartial || !it.partial }.map { it.key to it.lines.filter { l -> l.text.isNotBlank() } }
        val taken = IntArray(groups.size)
        var chars = 0
        var round = 0
        var full = false
        while (!full && groups.indices.any { round < groups[it].second.size }) {
            for (i in groups.indices) {
                val line = groups[i].second.getOrNull(round) ?: continue
                if (chars > 0 && chars + line.text.length > LearnTuning.SPAN_INPUT_CHARS) { full = true; break }
                taken[i] = round + 1
                chars += line.text.length
            }
            round++
        }
        return groups.flatMapIndexed { i, (from, lines) -> lines.take(taken[i]).map { SpanInput(from, it) } }
    }

    /**
     * Write down the summary for the week (month) and replace the original one. [input] are the sentences sent out (the subscripts correspond to [NoteSignal.entries]).
     * I don’t remember a word of it (I’ve done it, but there’s nothing worth saying). Write down each sentence to the end: which days (which weeks) are based on, which paragraphs are summarized, and which App.
     */
    fun setSpan(kind: SpanKind, start: Long, input: List<SpanInput>, lines: List<NoteSignal>, nowMs: Long, partial: Boolean, brief: String? = null) {
        val alive = notes.mapTo(HashSet()) { it.id }
        // Is the sentence that was sent still there? Recognize by text and App, not by the entire record - when the request is in progress, the segmented summarization is due, the id written on the sentence will be crossed out, but the sentence itself has not changed.
        fun there(i: SpanInput): Boolean = when (kind) {
            SpanKind.Week -> days[i.from]?.lines
            SpanKind.Month -> weeks[i.from]?.lines
        }?.any { it.text == i.line.text && it.apps == i.line.apps } == true
        val out = lines.mapNotNull { l ->
            val cited = l.entries.distinct().filter { it in input.indices }.map { input[it] }
            // There is something in the sentence that is based on that is no longer there (the request was deleted while it was in transit, its App was cleared): the entire sentence is not required
            if (cited.isEmpty() || l.text.isBlank() || cited.any { !there(it) }) null
            else DigestLine(
                l.text,
                notes = cited.flatMap { it.line.notes }.distinct().filter { it in alive },
                apps = cited.flatMap { it.line.apps }.distinct(),
                days = if (kind == SpanKind.Week) cited.map { it.from }.distinct() else cited.flatMap { it.line.days }.distinct(),
                weeks = if (kind == SpanKind.Month) cited.map { it.from }.distinct() else emptyList(),
            )
        }
        // The time of completion should not be earlier than the time when any part of the next level is completed: otherwise, it will be "re-done at the next level" as soon as it is finished.
        val made = maxOf(nowMs, lower(kind, start).maxOfOrNull { it.madeAtMs } ?: 0)
        // There are a few sentences in the next level, and a few sentences are included: the ones that are bad are those that cannot be put in. The things you missed when doing it yourself at the next level are also included——
        // The weekly summary written based on an incomplete daily summary also did not see all of that week.
        val used = lower(kind, start).filter { partial || !it.partial }
        val available = used.sumOf { l -> l.lines.count { it.text.isNotBlank() } }
        store(kind)[start] = SpanDigest(
            start, made, out, partial, input.size,
            leftOut = (available - input.size).coerceAtLeast(0) + used.sumOf { it.leftOut },
            // Same as [setDay]: There are requests in the sent sentences that were lost in transit (the summary of that day and week was deleted, and its App was cleared), the summary is not required
            brief = if (input.all(::there)) kept(brief, out.size, lines.size) else "",
        ).let { d -> if (d.brief.isEmpty()) d else d.copy(briefApps = input.flatMap { it.line.apps }.distinct()) }
    }

    /**
     * When the user deletes the summary of a certain week (or month): leave a "deleted" mark in place and no longer do it automatically; when deleting the weekly summary, the sentences based on it in the monthly summary will also be removed.
     * If there is no such copy or it has been deleted, false will be returned.
     */
    fun deleteSpan(kind: SpanKind, start: Long): Boolean {
        val d = store(kind)[start]?.takeIf { !it.removed } ?: return false
        store(kind)[start] = SpanDigest(start, d.madeAtMs, emptyList(), removed = true)
        if (kind == SpanKind.Week) {
            dropLines(fromDays = false) { start in it.weeks }
            // Overview of monthly summary together with clearance (Monday falls within this week and month)
            clearBriefs(start, fromDay = false)
        }
        return true
    }

    /**
     * [day] The events of this day are deleted: The summary of this day, its week, and that month is cleared, whether or not they have sentences removed.
     * The overview may mention a few sentences that were written too much about the model and have not been saved ([NoteDrop.OverLimit]); such sentences are not recorded and can only be deleted together with the summary when deleting.
     * When [fromDay] is false, only the week and month are cleared. If cleared, return true.
     */
    private fun clearBriefs(day: Long, fromDay: Boolean = true): Boolean {
        var changed = false
        if (fromDay) days[day]?.takeIf { it.brief.isNotEmpty() }?.let { days[day] = it.copy(brief = ""); changed = true }
        val week = weekOf(day)
        weeks[week]?.takeIf { it.brief.isNotEmpty() }?.let { weeks[week] = it.copy(brief = ""); changed = true }
        val month = monthOfWeek(week)
        months[month]?.takeIf { it.brief.isNotEmpty() }?.let { months[month] = it.copy(brief = ""); changed = true }
        return changed
    }

    /** The summary is only retained when there is no missing sentence or no sentence in the received sentence (sentences that are missing when the request is in progress will be discarded as a whole sentence, see [setDay]). */
    private fun kept(brief: String?, stored: Int, given: Int): String = if (stored > 0 && stored == given) brief.orEmpty() else ""

    /**
     * Remove the sentences that match [gone] in the above levels: [fromDays] becomes true from the current day, otherwise only the week and month will be moved. Returns true with removal.
     * If the sentence is removed, the summary is also cleared (see [DayDigest.brief]).
     */
    private fun dropLines(fromDays: Boolean, gone: (DigestLine) -> Boolean): Boolean {
        var changed = false
        if (fromDays) for ((k, d) in days.entries.toList()) {
            val left = d.lines.filterNot(gone)
            if (left.size != d.lines.size) { days[k] = d.copy(lines = left, brief = ""); changed = true }
        }
        for (m in listOf(weeks, months)) for ((k, d) in m.entries.toList()) {
            val left = d.lines.filterNot(gone)
            if (left.size != d.lines.size) { m[k] = d.copy(lines = left, brief = ""); changed = true }
        }
        return changed
    }

    fun all(): List<DigestNote> = notes.toList()

    /** Sentences on a certain day are listed from oldest to newest based on the notification time. */
    fun notes(day: Long): List<DigestNote> = notes.filter { it.day == day }.sortedBy { it.fromMs }

    /**
     * Summarize and write down the sections of a batch. [entries] is the batch sent out (the subscript corresponds to [NoteSignal.entries]); App is the batch we divided, not from the model.
     * Returned and jotted down a few new words.
     */
    fun add(packageName: String, entries: List<NoticeEntry>, signals: List<NoteSignal>, zone: ZoneId, nowMs: Long = 0): Int {
        var added = 0
        for (s in signals) {
            val cited = s.entries.distinct().filter { it in entries.indices }.map { entries[it] }
            if (cited.isEmpty() || s.text.isBlank()) continue
            val from = cited.minOf { it.atMs }
            val to = cited.maxOf { it.atMs }
            val title = cited.map { it.title }.distinct().singleOrNull()?.takeIf(String::isNotBlank)
                ?.let { ContactIdentity.displayName(it) }
            var id = newId()
            while (notes.any { it.id == id }) id = newId()
            notes += DigestNote(id, packageName, TopicPool.dayOf(to, zone), from, to, cited.size, title, s.text, nowMs)
            added++
        }
        return added
    }

    /**
     * Those outside the retention period are removed ([today] is today’s epoch day). Returns true with removal. No uploading after expiration: the sentences at all levels above will be retained.
     *
     * The fourth level is the same algorithm: counting a thing from the last day it is managed, leaving N days full, and removing it on the N+1 day - the last day of the sentence and the day's summary is that day,
     * The weekly ending is Sunday and the monthly ending is the last day of that month. (If the monthly summary is calculated from the beginning of the month, it will be deleted nearly one month earlier than the other three levels.)
     */
    fun expire(today: Long): Boolean {
        val a = notes.removeAll { it.day < today - LearnTuning.NOTES_KEEP_DAYS }
        val b = days.keys.removeAll { it < today - LearnTuning.DAYS_KEEP }
        val c = weeks.keys.removeAll { it + 6 < today - LearnTuning.WEEKS_KEEP_DAYS }
        val d = months.keys.removeAll { lastDayOfMonth(it) < today - LearnTuning.MONTHS_KEEP_DAYS }
        // Summarize the paragraphs that are due to be deleted and cross them out from the basis of sentences at all levels: they can no longer be deleted individually, leaving id is just taking up space in vain
        if (a) forgetDeadNotes()
        return a || b || c || d
    }

    /** [monthStart] The last day of that month (epoch day). */
    private fun lastDayOfMonth(monthStart: Long): Long = java.time.LocalDate.ofEpochDay(monthStart).plusMonths(1).toEpochDay() - 1

    private fun forgetDeadNotes() {
        val alive = notes.mapTo(HashSet()) { it.id }
        fun trim(lines: List<DigestLine>): List<DigestLine>? =
            if (lines.none { l -> l.notes.any { it !in alive } }) null else lines.map { l -> l.copy(notes = l.notes.filter { it in alive }) }
        for ((k, d) in days.entries.toList()) trim(d.lines)?.let { days[k] = d.copy(lines = it) }
        for (m in listOf(weeks, months)) for ((k, d) in m.entries.toList()) trim(d.lines)?.let { m[k] = d.copy(lines = it) }
    }

    /** Remove the segmented summary of App: that is no longer summarized; delete the sentences based on it in the summary of the day, week, and month (even if other App are based on it at the same time). Returns true if changed. */
    fun removePackages(keep: (String) -> Boolean): Boolean {
        // On the days when it has sentences: even if there are no existing sentences based on it, the summary is cleared (see [clearBriefs])
        val touched = notes.filter { !keep(it.packageName) }.mapTo(HashSet()) { it.day }
        val a = notes.removeAll { !keep(it.packageName) }
        val b = dropLines(fromDays = true) { line -> !line.apps.all(keep) }
        var c = false
        for (day in touched) if (clearBriefs(day)) c = true
        // The segmented summary has expired and been deleted for those days that cannot be found: identify the source according to the summary. I don’t remember the summary of the source (saved before adding this item)
        // I can’t tell who wrote it, so I’ll delete it when clearing App
        fun stale(brief: String, apps: List<String>) = brief.isNotEmpty() && (apps.isEmpty() || !apps.all(keep))
        for ((k, d) in days.entries.toList()) if (stale(d.brief, d.briefApps)) { days[k] = d.copy(brief = "", briefApps = emptyList()); c = true }
        for (m in listOf(weeks, months)) for ((k, d) in m.entries.toList()) {
            if (stale(d.brief, d.briefApps)) { m[k] = d.copy(brief = "", briefApps = emptyList()); c = true }
        }
        return a || b || c
    }

    /**
     * Summary of the day when the user deletes a certain day: leave a "deleted" mark in place and no longer do it automatically (even if a notification for this day is received later);
     * In the weekly and monthly summaries, all sentences based on this day are removed. If there is no such copy or it has been deleted, false will be returned.
     */
    fun deleteDay(day: Long): Boolean {
        val d = days[day]?.takeIf { !it.removed } ?: return false
        days[day] = DayDigest(day, d.madeAtMs, emptyList(), removed = true)
        dropLines(fromDays = false) { day in it.days }
        clearBriefs(day, fromDay = false)
        return true
    }

    /**
     * The user deletes a sentence and summarizes it in sections. Also delete the sentences that are based on it in the summary of the day, week, and month: the merged sentence still contains what it said, and just deleting this sentence means that it has not been deleted.
     * Returns true if there are changes.
     */
    fun delete(id: String): Boolean {
        val day = notes.firstOrNull { it.id == id }?.day ?: return false
        notes.removeAll { it.id == id }
        dropLines(fromDays = true) { id in it.notes }
        clearBriefs(day)
        return true
    }

    fun clear(): Boolean {
        if (notes.isEmpty() && days.isEmpty() && weeks.isEmpty() && months.isEmpty()) return false
        notes.clear()
        days.clear()
        weeks.clear()
        months.clear()
        return true
    }

    companion object {
        /** Monday of the week in which this day occurs (epoch day; 1970-01-01 is Thursday). */
        fun weekOf(day: Long): Long = day - Math.floorMod(day + 3, 7L)

        /** The first day of the month (epoch day) where this day falls. */
        fun monthOf(day: Long): Long = java.time.LocalDate.ofEpochDay(day).withDayOfMonth(1).toEpochDay()

        /** Which month does this week (given as Monday) count into: the month it ends (Sunday). */
        fun monthOfWeek(week: Long): Long = monthOf(week + 6)

        /**
         * The actual days of the monthly summary of this month (given on the 1st) are: Monday of the first week counted, to Sunday of the last week counted.
         * Therefore, the beginning of the month may carry the last few days of the previous month and the last days of the end of the month (that week ends next month) into the next month.
         */
        fun monthCover(month: Long): LongRange {
            val next = java.time.LocalDate.ofEpochDay(month).plusMonths(1).toEpochDay()
            val lastWeek = weekOf(next - 1).let { if (it + 6 < next) it else it - 7 }
            return weekOf(month)..lastWeek + 6
        }
    }
}
