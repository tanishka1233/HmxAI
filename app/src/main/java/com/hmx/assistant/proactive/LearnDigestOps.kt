package com.hmx.assistant.proactive

import com.hmx.assistant.core.proactive.DigestData
import com.hmx.assistant.core.proactive.DigestPool
import com.hmx.assistant.core.proactive.LearnTuning
import com.hmx.assistant.core.proactive.ProactiveCall
import com.hmx.assistant.core.proactive.NoticeDay
import com.hmx.assistant.core.proactive.LearnLevel
import com.hmx.assistant.core.proactive.SourceTier
import com.hmx.assistant.core.proactive.DigestLevel
import com.hmx.assistant.core.proactive.DigestLine
import com.hmx.assistant.core.proactive.DigestView
import com.hmx.assistant.core.proactive.DigestViewLine
import com.hmx.assistant.core.proactive.DigestsView
import com.hmx.assistant.core.proactive.NoticeSpan
import com.hmx.assistant.core.proactive.SpanKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import com.hmx.assistant.proactive.LearnRunner.Companion.MARK_ALL
import com.hmx.assistant.proactive.LearnRunner.Companion.MARK_NOTE
import com.hmx.assistant.proactive.LearnRunner.Companion.MARK_DAY
import com.hmx.assistant.proactive.LearnRunner.Companion.MARK_WEEK
import com.hmx.assistant.proactive.LearnRunner.Companion.MARK_MONTH
import com.hmx.assistant.proactive.LearnRunner.Companion.AUTO_SPANS_MAX

// Learning: Reading, writing, deleting and triggering daily/weekly/monthly summaries
/**
 * The summary of task reading is used ([NoticeSource.digests]): summary of each day (each week, each month), the new one first; each sentence only gives the sentences that are qualified in the App position of the basis,
 * Those who can't say a word are not listed. The conditions are the same as [notices]; when the saved copy cannot be read, it is null. Upgraded in serial coroutines.
 */
internal fun LearnRunner.digests(which: DigestLevel, level: LearnLevel, tier: (String) -> SourceTier): DigestsView? {
    if (!on() || suspended() || !digest() || level.intoTasks.isEmpty()) return null
    val ok: (String) -> Boolean = { eligible(it) && tier(it) in level.intoTasks }
    val pool = freshDigest() ?: return null
    var withheld = 0
    fun view(start: Long, end: Long, madeAtMs: Long, partial: Boolean, lines: List<DigestLine>, leftOut: Int): DigestView? {
        val (given, rest) = lines.filter { it.apps.isNotEmpty() }.partition { it.apps.all(ok) }
        withheld += rest.size
        return if (given.isEmpty()) null else DigestView(start, end, madeAtMs, partial, given.map { DigestViewLine(it.text, it.apps) }, leftOut)
    }
    val out = when (which) {
        DigestLevel.Day -> pool.days().mapNotNull { view(it.day, it.day, it.madeAtMs, it.partial, it.lines, it.leftOut) }
        DigestLevel.Week -> pool.spans(SpanKind.Week).mapNotNull { view(it.start, it.start + 6, it.madeAtMs, it.partial, it.lines, it.leftOut) }
        DigestLevel.Month -> pool.spans(SpanKind.Month).mapNotNull {
            val cover = DigestPool.monthCover(it.start)
            view(cover.first, cover.last, it.madeAtMs, it.partial, it.lines, it.leftOut)
        }
    }
    return DigestsView(out, withheld)
}

/**
 * Before using the summary (assigning tasks and choosing which one to do): remove those that have passed the retention period first, and save those that have been removed.
 * The timer does not depend on the expiration (the screen does not work), whoever reads it clears it first - otherwise, the "MAX What I Know" page is not opened, and the expired summary will still be brought into the task.
 */
internal fun LearnRunner.freshDigest(): DigestPool? = loadedDigest()?.also { if (it.expire(dayOf(clock()))) saveDigest(it) }

/** If it is not read out, read it once; if it cannot be read out (the keystore is temporarily unavailable, IO), it will be null. Try again next time, and never cover the file with an empty one. */
internal fun LearnRunner.loadedDigest(): DigestPool? {
    digestPool?.let { return it }
    return try {
        DigestPool(digestStore.load()).also {
            digestPool = it
            notesFlow.value = it.all()
            daysFlow.value = it.days()
            weeksFlow.value = it.spans(SpanKind.Week)
            monthsFlow.value = it.spans(SpanKind.Month)
            removedFlow.value = removedOf(it)
            removedDaysFlow.value = it.removedDays()
            // Delete the remembered ones that have not yet been placed on the disk (the ones that could not be read at the time, the ones that were deleted but not saved): make up for it now. Cross it out from the memorized list after saving it (see saveDigest)
            val pending = purges.digestPurges
            if (pending.isNotEmpty()) {
                applyDigestPurges(it, pending)
                digestPurgesApplied = digestPurgesApplied + pending
                saveDigest(it)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn digest unavailable: ${e.javaClass.simpleName}")
        null
    }
}

/** Returns true when saved. */
internal fun LearnRunner.saveDigest(pool: DigestPool): Boolean {
    notesFlow.value = pool.all()
    daysFlow.value = pool.days()
    weeksFlow.value = pool.spans(SpanKind.Week)
    monthsFlow.value = pool.spans(SpanKind.Month)
    removedFlow.value = removedOf(pool)
    removedDaysFlow.value = pool.removedDays()
    return try {
        digestStore.save(pool.data())
        digestUnsaved = false
        // The deletions you have made are saved: don’t remember them again, so as not to do them again in the future, and delete the new ones saved after this.
        if (digestPurgesApplied.isNotEmpty()) {
            purges.digestPurges = purges.digestPurges - digestPurgesApplied
            digestPurgesApplied = emptySet()
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn digest save failed: ${e.javaClass.simpleName}")
        digestUnsaved = true
        false
    }
}

/** The summary in the memory returns to [data] as it was at that time (the page changes accordingly). Memorized deletions are not affected: they are already done in [data] and are remembered until saved. */
internal fun LearnRunner.restoreDigest(data: DigestData) {
    val pool = DigestPool(data)
    digestPool = pool
    notesFlow.value = pool.all()
    daysFlow.value = pool.days()
    weeksFlow.value = pool.spans(SpanKind.Week)
    monthsFlow.value = pool.spans(SpanKind.Month)
    removedFlow.value = removedOf(pool)
    removedDaysFlow.value = pool.removedDays()
}

internal fun LearnRunner.removedOf(pool: DigestPool): Set<Pair<SpanKind, Long>> =
    SpanKind.entries.flatMapTo(HashSet()) { kind -> pool.removedSpans(kind).map { kind to it } }

/** The user deletes a sentence. */
internal fun LearnRunner.deleteNote(id: String) = digestRemove(setOf(MARK_NOTE + id))

/** Delete the entire file: the file in the memory (also delete it if it cannot be read). */
internal fun LearnRunner.dropDigest() {
    if (notesApp != null || dayInFlight != null || spanInFlight != null) stopRequest()
    digestPool = null
    digestUnsaved = false
    todayWanted = false
    weekWanted = false
    monthWanted = false
    dayTries.clear()
    partialTries.clear()
    spanTries.clear()
    if (notesFlow.value.isNotEmpty()) notesFlow.value = emptyList()
    if (daysFlow.value.isNotEmpty()) daysFlow.value = emptyList()
    if (weeksFlow.value.isNotEmpty()) weeksFlow.value = emptyList()
    if (monthsFlow.value.isNotEmpty()) monthsFlow.value = emptyList()
    if (removedFlow.value.isNotEmpty()) removedFlow.value = emptySet()
    if (removedDaysFlow.value.isNotEmpty()) removedDaysFlow.value = emptySet()
    // Same as dropJournal:. If you delete it, there will be nothing to make up; if it cannot be deleted, mark it as "clear all", and clear it according to it when you can read it.
    digestPurgesApplied = emptySet()
    purges.digestPurges = if (wipe("digest") { digestStore.wipe() }) emptySet() else setOf(MARK_ALL)
}

/** The topic is gone: events and contacts no longer point to it. */
internal fun LearnRunner.topicsGone(ids: Set<String>) {
    if (ids.isEmpty()) return
    buffer.forgetTopics(ids)
    val c = contactPool ?: loadedContacts() ?: return
    if (c.forgetTopics(ids)) saveContacts(c)
}

/**
 * Which day should be done now for the day's summary (Level 2): The user has just asked for "today until now" (to be done only if there are sentences today); otherwise it is before today, there are sentences, and there is no complete summary.
 * The notifications for that day are also the earliest day that has been divided into sections; there are none. Let’s see if we should automatically make a copy of today’s “so far” ([DigestPool.todayAutoDue]).
 * If you have tried [LearnTuning.DAY_TRIES_MAX] times in this process and failed, don’t try again. None for null.
 */
internal fun LearnRunner.dayToDigest(now: Long): Pair<Long, Boolean>? {
    if (!digest()) {
        // "Summary of the day's news" is closed: the things are still there, and the deadline will still apply. The copy that has been read in will still be cleared; the file will not be read specifically to clear it.
        // (No one can get these summaries at this time - the tasks are not given and will be cleared as soon as the page is opened)
        digestPool?.let { if (it.expire(dayOf(now))) saveDigest(it) }
        return null
    }
    // Every time you check whether there is any summary to be done, delete the expired ones first: the saved summaries are deleted regularly and do not depend on someone to open the page or task to read them.
    val pool = freshDigest() ?: return null
    val today = dayOf(now)
    if (todayWanted) {
        if (pool.dayInput(today).isNotEmpty()) return today to true
        todayWanted = false
    }
    val j = journal
    pool.dueDay(today) { d ->
        (dayTries[d] ?: 0) < LearnTuning.DAY_TRIES_MAX && (j == null || !j.hasPending(startOf(d), startOf(d + 1), eligible))
    }?.let { return it to false }
    // There is no need to wait for the user to click on today’s one: if you have saved enough sentences and it has been long enough since the last one, you will automatically make a “so far” one.
    if ((partialTries[today] ?: 0) < LearnTuning.DAY_TRIES_MAX && pool.todayAutoDue(today, now)) return today to true
    return null
}

internal fun LearnRunner.startOf(day: Long): Long = java.time.LocalDate.ofEpochDay(day).atStartOfDay(zone()).toInstant().toEpochMilli()

/** The user clicked "Summary today to now": if there is a segmented summary today, make one (marked as "so far"), and after this day, the complete summary will be redone. */
internal fun LearnRunner.digestToday() {
    if (!on() || suspended() || !digest()) return
    todayWanted = true
    // The user is looking at this page: What stopped after failure will no longer stop.
    holdUntilMs = 0L
    if (host != null) evaluate()
}

/** The user deletes the daily summary for a certain day. */
internal fun LearnRunner.deleteDay(day: Long) {
    loadedDigest() ?: return
    if (dayInFlight == day) stopRequest()
    if (day == dayOf(clock())) todayWanted = false
    digestRemove(setOf(MARK_DAY + day))
}

/**
 * Level 2 of the day's news summary: summarize the App segments of [day] on this day into one. Only Level 1 sentences are put into the request, without the original text being informed.
 * Agreeing, building a model, and pausing after failure are all the same as other batches.
 */
internal fun LearnRunner.sendDay(scope: CoroutineScope, day: Long, partial: Boolean) {
    val pool = loadedDigest() ?: return publish(LearnStatus.StoreUnavailable)
    if (consent() == null) return publish(LearnStatus.NeedsConsent)
    val input = pool.dayInput(day)
    if (input.isEmpty()) return publish(LearnStatus.Idle)
    sendRollup(
        scope, "day digest", ProactiveCall.Day, pool,
        begin = {
            dayInFlight = day
            if (partial) todayWanted = false
        },
        request = { model, lang, z -> NoticeDay(model, lang).digest(input, z, appLabel) },
        apply = {
            // Sentences of App that were cleared on the way: those sentences based on it are discarded entirely by setDay
            pool.setDay(day, input, it.lines, clock(), partial, it.brief)
            "${input.size} notes, ${pool.day(day)?.lines?.size ?: 0} lines, partial=$partial, brief=${pool.day(day)?.brief?.isNotEmpty() == true}"
        },
        tried = { (if (partial) partialTries else dayTries).let { it[day] = (it[day] ?: 0) + 1 } },
    )
}

/**
 * Which week and month should be summarized now (levels 3 and 4): The user has just asked for "this week (this month) to now" (do it only when there is something to summarize); otherwise, it has already been completed.
 * The earliest week when the next level has been completed and has not yet been fully summarized, and there is no week to do before looking at the month. If there is no sentence at the next level, it will be directly recorded as done without asking about the model.
 * If you have tried [LearnTuning.SPAN_TRIES_MAX] times in this process and failed, don’t try again. None for null.
 */
internal fun LearnRunner.spanToDigest(now: Long): Triple<SpanKind, Long, Boolean>? {
    if (!digest()) return null
    val pool = loadedDigest() ?: return null
    val today = dayOf(now)
    val j = journal
    fun given(kind: SpanKind, start: Long) = (spanTries[kind to start] ?: 0) >= LearnTuning.SPAN_TRIES_MAX
    // Automatically done: only take the complete next level as input; write down directly if there is no sentence during that time (you don’t have to wait for the upper level)
    fun auto(kind: SpanKind, due: () -> Long?): Long? {
        repeat(AUTO_SPANS_MAX) {
            val start = due() ?: return null
            if (pool.spanInput(kind, start, withPartial = false).isNotEmpty()) return start
            pool.setSpan(kind, start, emptyList(), emptyList(), now, partial = false)
            saveDigest(pool)
            log("${kind.name.lowercase()} digest: nothing to merge, recorded empty")
        }
        return null
    }
    if (weekWanted) {
        val week = DigestPool.weekOf(today)
        if (pool.spanInput(SpanKind.Week, week, withPartial = true).isNotEmpty()) return Triple(SpanKind.Week, week, true)
        weekWanted = false
    }
    auto(SpanKind.Week) {
        pool.dueWeek(
            today,
            // If you still owe the day of the day's summary, please wait for it (even if it doesn't work after trying several times); there are also notifications that have not been divided into sections. Wait for it.
            waitForDay = { d, owed ->
                (owed && (dayTries[d] ?: 0) < LearnTuning.DAY_TRIES_MAX) || (j != null && j.hasPending(startOf(d), startOf(d + 1), eligible))
            },
            skip = { given(SpanKind.Week, it) },
        )
    }?.let { return Triple(SpanKind.Week, it, false) }
    if (monthWanted) {
        val month = DigestPool.monthOf(today)
        if (pool.spanInput(SpanKind.Month, month, withPartial = true).isNotEmpty()) return Triple(SpanKind.Month, month, true)
        monthWanted = false
    }
    auto(SpanKind.Month) {
        pool.dueMonth(today, waitForWeek = { w, owed -> owed && !given(SpanKind.Week, w) }, skip = { given(SpanKind.Month, it) })
    }?.let { return Triple(SpanKind.Month, it, false) }
    return null
}

/**
 * The user clicked "Summary of this week so far": if there is a summary of the day this week, make a summary (marked as so far), and the complete one will be redone after this week.
 * If a new sentence comes today, first summarize and redo the day from today to now, and then do this week.
 */
internal fun LearnRunner.digestWeek() {
    if (!on() || suspended() || !digest()) return
    if (loadedDigest()?.todayStale(dayOf(clock())) == true) todayWanted = true
    weekWanted = true
    holdUntilMs = 0L
    if (host != null) evaluate()
}

/**
 * The user clicked "Summary this month to now": first do the results from today and this week (if it is included in this month) to now, and then do this month's work.
 * If this week's summary is deleted by the user, it will not be made back (the one you want is this month's, not it); the same is true for today (see [DigestPool.todayStale]).
 */
internal fun LearnRunner.digestMonth() {
    if (!on() || suspended() || !digest()) return
    val today = dayOf(clock())
    val pool = loadedDigest()
    if (pool?.todayStale(today) == true) todayWanted = true
    val week = DigestPool.weekOf(today)
    if (DigestPool.monthOfWeek(week) == DigestPool.monthOf(today) && pool?.removedSpans(SpanKind.Week)?.contains(week) != true) weekWanted = true
    monthWanted = true
    holdUntilMs = 0L
    if (host != null) evaluate()
}

/** The user deletes the summary of a certain week (a certain month). */
internal fun LearnRunner.deleteSpan(kind: SpanKind, start: Long) {
    loadedDigest() ?: return
    if (spanInFlight == kind to start) stopRequest()
    // I just clicked "Summary until now" and haven't done anything yet: Delete it and I won't do it.
    val today = dayOf(clock())
    if (kind == SpanKind.Week && start == DigestPool.weekOf(today)) weekWanted = false
    if (kind == SpanKind.Month && start == DigestPool.monthOf(today)) monthWanted = false
    digestRemove(setOf((if (kind == SpanKind.Week) MARK_WEEK else MARK_MONTH) + start))
}

/**
 * Levels 3 and 4 of the daily news summary: combine the daily summaries for each day of the week (weekly summaries for each week of the month) into one. Only the next-level sentences are put into the request.
 * [partial] for true is the "until now" that the user wants: the unfinished portion of the next level is also put in.
 */
internal fun LearnRunner.sendSpan(scope: CoroutineScope, kind: SpanKind, start: Long, partial: Boolean) {
    val pool = loadedDigest() ?: return publish(LearnStatus.StoreUnavailable)
    if (consent() == null) return publish(LearnStatus.NeedsConsent)
    val input = pool.spanInput(kind, start, withPartial = partial)
    if (input.isEmpty()) return publish(LearnStatus.Idle)
    val name = "${kind.name.lowercase()} digest"
    sendRollup(
        scope, name, ProactiveCall.Span, pool,
        begin = {
            spanInFlight = kind to start
            if (partial) { if (kind == SpanKind.Week) weekWanted = false else monthWanted = false }
        },
        request = { model, lang, _ -> NoticeSpan(model, lang).digest(kind, start, input, appLabel) },
        apply = {
            // Sentences that were deleted or cleared App along the way: the sentences that relied on it were discarded entirely by setSpan
            pool.setSpan(kind, start, input, it.lines, clock(), partial, it.brief)
            "${input.size} lines in, ${pool.span(kind, start)?.lines?.size ?: 0} lines, partial=$partial, brief=${pool.span(kind, start)?.brief?.isNotEmpty() == true}"
        },
        tried = { spanTries[kind to start] = (spanTries[kind to start] ?: 0) + 1 },
    )
}
