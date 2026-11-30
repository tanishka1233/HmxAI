package com.hmx.assistant.proactive

import com.hmx.assistant.core.proactive.ContactPool
import com.hmx.assistant.core.proactive.ContactType
import com.hmx.assistant.core.proactive.DigestNote
import com.hmx.assistant.core.proactive.DigestPool
import com.hmx.assistant.core.proactive.LearnTuning
import com.hmx.assistant.core.proactive.NoticeJournal
import com.hmx.assistant.core.proactive.LearnLevel
import com.hmx.assistant.core.proactive.ObservedContext
import com.hmx.assistant.core.proactive.SourceTier
import com.hmx.assistant.core.proactive.NoticeView
import com.hmx.assistant.core.proactive.SpanKind
import java.time.Instant
import kotlinx.coroutines.CancellationException
import com.hmx.assistant.proactive.LearnRunner.Companion.MARK_ALL
import com.hmx.assistant.proactive.LearnRunner.Companion.LIVE_WINDOW_MS
import com.hmx.assistant.proactive.LearnRunner.Companion.OBSERVED_TOPICS
import com.hmx.assistant.proactive.LearnRunner.Companion.OBSERVED_PEOPLE

// Learning: Notification log reading and writing with observed raw data
/** If it is not read out, read it once (if there is no file, it will be remembered from now on); if it cannot be read out (the keystore is temporarily unavailable, IO), it will be null, and try again next time. During this period, it will not be remembered or saved. */
internal fun LearnRunner.loadedJournal(): NoticeJournal? {
    journal?.let { return it }
    return try {
        NoticeJournal(journalStore.load(), clock = clock).also {
            journal = it
            // Press App to delete the memorized ones that have not yet been recorded (those that could not be read at the time, deleted but not saved): make up for them now and cross them out after they have been saved (see saveJournal)
            val pending = purges.journalPurges
            if (pending.isNotEmpty()) {
                it.removePackages { p -> MARK_ALL !in pending && p !in pending }
                // Remembered status display (see dropLive): only remove that period - normal notifications after pressing the same key remain unchanged
                for (w in pending) keyIn(w)?.let { (keyId, since) -> it.removeKey(keyId, since, since + LIVE_WINDOW_MS) }
                journalPurgesApplied = journalPurgesApplied + pending
            }
            // When reading in, there are expired ones: they have been removed from the memory, but they are still in the file - save them immediately (saving them will refresh the numbers on the page)
            if (it.expiredOnLoad || pending.isNotEmpty()) saveJournal() else publish(status)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn journal unavailable: ${e.javaClass.simpleName}")
        null
    }
}

/** Delete those that have expired, and save those that have been changed or not saved. Nothing will be done when "News Summary of the Day" is turned off or the log has not been used. */
internal fun LearnRunner.tendJournal() {
    if (!on() || !digest()) return
    val j = loadedJournal() ?: return
    if (j.expire() || journalUnsaved > 0) saveJournal()
}

internal fun LearnRunner.saveJournal() {
    val j = journal ?: return
    j.expire()
    try {
        journalStore.save(j.data())
        journalUnsaved = 0
        // Press App to delete and save what you have done: don’t remember it again, so that when this App is allowed again in the future, delete the new ones after that.
        if (journalPurgesApplied.isNotEmpty()) {
            purges.journalPurges = purges.journalPurges - journalPurgesApplied
            journalPurgesApplied = emptySet()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn journal save failed: ${e.javaClass.simpleName}")
        // Remember that there are still some that have not been saved: save them during the next sorting (otherwise, there will be no other changes to bring them to disk after expiration and deletion)
        if (journalUnsaved == 0) journalUnsaved = 1
    }
    publish(status)
}

/** Delete the entire file: the file in the memory (also delete it if it cannot be read). The batch being sent will be canceled in batches. */
internal fun LearnRunner.dropJournal() {
    if (notesApp != null) stopRequest()
    val had = journal?.size ?: 0
    journal = null
    journalUnsaved = 0
    // The entire copy has been deleted and there is nothing left to make up. What cannot be deleted (the file is still old, the copy in the memory has been lost, and it will come back the next time I read it):
    // Make a note of "Full Clear" and clear it according to it when you can read it.
    journalPurgesApplied = emptySet()
    if (wipe("journal") { journalStore.wipe() }) {
        if (purges.journalPurges.isNotEmpty()) purges.journalPurges = emptySet()
    } else if (purges.journalPurges != setOf(MARK_ALL)) {
        purges.journalPurges = setOf(MARK_ALL)
    }
    if (had > 0) publish(status)
}

/**
 * Remove these App from the original notification text. The same method as [digestRemove]: if you delete it, write it in [purges] and then save it, and then cross it out after saving it ([saveJournal]);
 * Write down what you can't read at this time, and make up for it when you can ([loadedJournal]). If you don't remember it, if you can't read it out, it means you didn't delete it, you deleted it but didn't save it, and the process is gone.
 * The file is still old - after this App is allowed again, the old original text within two days can be read and summarized again.
 * Don't delete the entire text just because you can't read it: [forgetApps] Every time the list changes, the entire list of unqualified people will come with it. If the key database is temporarily unavailable, all the original texts saved will be deleted.
 */
internal fun LearnRunner.journalRemove(packages: Set<String>) {
    if (packages.isEmpty()) return
    val j = loadedJournal()
    if (j == null) {
        if (!purges.journalPurges.containsAll(packages)) purges.journalPurges = purges.journalPurges + packages
        return
    }
    if (j.removePackages { it !in packages }) {
        if (!purges.journalPurges.containsAll(packages)) purges.journalPurges = purges.journalPurges + packages
        journalPurgesApplied = journalPurgesApplied + packages
        saveJournal()
    } else if (packages.any { it in purges.journalPurges }) {
        saveJournal()
    }
}

/**
 * The "obtained from the notice" section to be brought in this mission (see [ObservedContext]): Select the qualified ones according to the degree of radicalness [level] and the source level [tier] of each App,
 * Line up a section, the limit is very long. When the summary is closed, the most conservative level, and nothing else is qualified, it is null. Do not tune the model; tune on the serial coroutine.
 *
 * Qualified: The source file is in [LearnLevel.intoTasks], and it is still summarized in App——
 * - Today's (up to now) and yesterday's sentences in the day's summary: Only those sentences based on several App are qualified;
 * - Topic: Only count the days that are qualified App to confirm, full [LearnLevel.topicDays] days;
 * - Contact: Established.
 * Sensitive topics and contacts are only included when "Sensitive Class Inference" is turned on.
 */
internal fun LearnRunner.observed(level: LearnLevel, tier: (String) -> SourceTier): String? {
    if (!on() || suspended() || level.intoTasks.isEmpty()) return null
    val ok: (String) -> Boolean = { eligible(it) && tier(it) in level.intoTasks }
    val now = clock()
    val today = dayOf(now)
    val digests = if (digest()) freshDigest() else null
    fun linesOf(day: Long): List<String> =
        digests?.day(day)?.lines.orEmpty().filter { it.apps.isNotEmpty() && it.apps.all(ok) }.map { it.text }
    val allowSensitive = sensitive()
    // Those that should be forgotten (retained below FORGET_BELOW) are not removed: they will not be removed from the pool until the next sorting, and sorting only accepts new summaries,
    // Do this when opening the content page - if there has been no new summary for a long time and the page has not been opened, the topics and contacts that should have been forgotten are still in the pool.
    // It's just not brought here, and we don't change the pool or save the disk on the way to the task. Contacts that the user has a relationship with will not be forgotten (same as ContactPool.maintain)
    val topics = loadedPool()?.all().orEmpty()
        .filter { (allowSensitive || !it.sensitive) && it.retention(now) >= LearnTuning.FORGET_BELOW && ObservedContext.qualifiedTopic(it, level, ok) }
        .sortedByDescending { it.score(now) }.take(OBSERVED_TOPICS)
    val people = loadedContacts()?.all().orEmpty()
        .filter { ok(it.packageName) && it.established && (allowSensitive || !it.sensitive) }
        .filter { it.userSet || it.retention(now) >= LearnTuning.FORGET_BELOW }
        .sortedByDescending { it.score(now) }.take(OBSERVED_PEOPLE)
        .map { ObservedContext.Person(it.name, it.type == ContactType.Group, it.relation, it.userSet) }
    val asOf = digests?.day(today)?.let { java.time.Instant.ofEpochMilli(it.madeAtMs).atZone(zone()).toLocalTime() }
        ?.let { "%02d:%02d".format(java.util.Locale.ENGLISH, it.hour, it.minute) }
    // The week and month that just passed: only bring the complete portion (the "so far" does not count as the last week or month)
    fun earlier(kind: SpanKind, key: Long, days: LongRange): ObservedContext.Earlier? =
        digests?.span(kind, key)?.takeIf { !it.partial }?.lines.orEmpty()
            .filter { it.apps.isNotEmpty() && it.apps.all(ok) }.map { it.text }
            .takeIf { it.isNotEmpty() }?.let { ObservedContext.Earlier(days.first, days.last, it, digests?.span(kind, key)?.leftOut ?: 0) }
    val lastWeek = DigestPool.weekOf(today) - 7
    val lastMonth = DigestPool.monthOf(DigestPool.monthOf(today) - 1)
    return ObservedContext.render(
        linesOf(today), linesOf(today - 1), topics, people, asOf,
        lastWeek = earlier(SpanKind.Week, lastWeek, lastWeek..lastWeek + 6),
        // The monthly summary covers the weeks that end in that month: the title states the days it actually covers
        lastMonth = earlier(SpanKind.Month, lastMonth, DigestPool.monthCover(lastMonth)),
        // During those two days of daily summarization, were there any sentences that couldn’t be put down? If so, just say them in the title.
        todayLeftOut = digests?.day(today)?.leftOut ?: 0,
        yesterdayLeftOut = digests?.day(today - 1)?.leftOut ?: 0,
    )
}

/**
 * The task reading notification uses ([NoticeSource]): the original text and segmented summary of notifications between [fromMs] to [toMs] and App with qualified source files.
 * When summary or "news summary of the day" is turned off, the most conservative file, and the log cannot be read, it is null. Upgraded in serial coroutines.
 */
internal fun LearnRunner.notices(fromMs: Long, toMs: Long, level: LearnLevel, tier: (String) -> SourceTier): NoticeView? {
    if (!on() || suspended() || !digest() || level.intoTasks.isEmpty()) return null
    val ok: (String) -> Boolean = { eligible(it) && tier(it) in level.intoTasks }
    val j = loadedJournal() ?: return null
    // Expired items will be deleted first: readers should not see items that have expired.
    if (j.expire()) saveJournal()
    // When the summary cannot be read out, it cannot be given as "no sentence": the original text is given, and it is explained that the sentence cannot be read out at this time.
    val pool = freshDigest()
    val notes = pool?.all().orEmpty()
        .filter { ok(it.packageName) && it.toMs in fromMs until toMs }.sortedBy { it.fromMs }
    val (given, rest) = j.between(fromMs, toMs).partition { ok(it.packageName) }
    // How many App were not given because the gear was not qualified (only the number was given): The reader said "there are still a few App who haven't read it" instead of "nothing else today"
    val withheld = rest.filter { eligible(it.packageName) }.mapTo(HashSet()) { it.packageName }.size
    return NoticeView(j.completeSinceMs, given, notes, withheld, notesUnavailable = pool == null)
}

/**
 * The page uses: [note] This sentence summarizes which notifications are written according to it (see [NoticeJournal.around]; for the user to see for themselves, without looking at the source file).
 * Those that are due will be deleted first and then given. Upgraded in serial coroutines.
 */
internal fun LearnRunner.rawFor(note: DigestNote): RawNotices {
    if (!on() || !digest()) return RawNotices.Off
    if (suspended()) return RawNotices.Unavailable
    val j = loadedJournal() ?: return RawNotices.Unavailable
    if (j.expire()) saveJournal()
    return RawNotices.Found(j.around(note.packageName, note.title, note.fromMs, note.toMs))
}
