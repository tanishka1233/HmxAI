package com.hmx.assistant.proactive

import android.service.notification.NotificationListenerService
import com.hmx.assistant.core.proactive.ContactPool
import com.hmx.assistant.core.proactive.ContactPoolData
import com.hmx.assistant.core.proactive.DayDigest
import com.hmx.assistant.core.proactive.DigestData
import com.hmx.assistant.core.proactive.DigestNote
import com.hmx.assistant.core.proactive.DigestPool
import com.hmx.assistant.core.proactive.LearnBuffer
import com.hmx.assistant.core.proactive.LearnOutcome
import com.hmx.assistant.core.proactive.LearnTuning
import com.hmx.assistant.core.proactive.NoticeJournal
import com.hmx.assistant.core.proactive.NoticeJournalData
import com.hmx.assistant.core.proactive.SpanDigest
import com.hmx.assistant.core.proactive.SpanKind
import com.hmx.assistant.core.proactive.NoticeMessage
import com.hmx.assistant.core.proactive.NoticeRecord
import com.hmx.assistant.core.proactive.ObservedTopic
import com.hmx.assistant.core.proactive.TopicPool
import com.hmx.assistant.core.proactive.TriageConsent
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The "Induction from Notification" schedule runs on the [ProactiveRuntime] serial coroutine like [TriageRunner] and is only alive during the watch period ([watch]).
 *
 * Power saving: no timers, no polling. Only read it once when something happens ([evaluate]): the buffer has changed (accept the next one), the lock screen status has changed,
 * [TriageHooks.busy] changed, switch/agreement/budget/non-inductive App changed ([poke]). "The oldest one is 30 minutes old" is only read at these times.
 * The request being sent while locked is cancelled, and that batch is still waiting to be summarized.
 * Only one batch is sent at a time, and there is only one App in a batch, with a maximum of 12 items. If it is not summarized (recorded as a failure), then it will stop for a while and then send the next batch. The more consecutive failures, the longer the pause will be.
 * ([LearnTuning.FAILURE_HOLD_MS]): Otherwise, if there is a problem with the model, the expired App will be sent out one after another and fail. After arriving, I waited for the next thing to happen before looking at it.
 * The batch itself: the model responded with errors, timed out, and the replies were incomprehensible, so they were discarded without retrying (the summary is originally to save statistics); the models were not connected at all (the models were only on the home network,
 * (People are going out, etc.) Keep it until you can get better. When the budget is exhausted: Stop quietly, keep the event, and no longer send it on the same day (recalculation will be done after the budget is changed).
 * The log ([log]) only records the category and number of entries, but does not record the notification text and topic name.
 *
 * The contact and relationship match the same request (when the contact can read it, the request says it can be given), no separate request is sent. When using the results, click on this batch of events (the title is still there)
 * Calculate the identity, and then connect the topic; after that, the title and text are cleared as usual.
 *
 * Switches and stored items: [on] is the main switch, [digest] is the "summary of the day's news". Whichever one is turned off, the notification will no longer be received or sent, and the original text of the notification will be deleted;
 * What has been summarized (topics, contacts, sentences summarized in sections, summarization at all levels) is retained and can be deleted by the user or when it expires. So there are several ways to clear, delete, and expire.
 * Do the same when the switch is off. Don't assume that "it means nothing is saved".
 */
internal class LearnRunner(
    internal val hooks: TriageHooks,
    internal val on: () -> Boolean,
    internal val consent: () -> TriageConsent?,
    internal val budgetLimit: () -> Long,
    internal val language: () -> String,
    /**
     * Can this App be summarized now? It is checked, and it is not "Do not generalize from it". It is only used to decide whether to receive or not to send;
     * Do not use it to delete stored things (when the list cannot be read out, every App is "not qualified", it is not canceled by the user) - deletion is done by [forgetApps] by naming.
     */
    internal val eligible: (String) -> Boolean,
    /**
     * "Application access" cannot be read: I don't know which App are not allowed to touch, the whole thing is stopped - no collection, no sending, no bringing to tasks; nothing saved is deleted.
     * Once you can read it, continue doing it. (Do not proceed with [on] and [eligible]: when these two are false, the original text will be deleted and the events will be cleared for summary.)
     */
    internal val suspended: () -> Boolean = { false },
    /** The request bit shared with the judgment (only one background request is sent at a time); if you don't give it, you will have one for yourself. */
    internal val slot: RequestSlot = RequestSlot(),
    /** Whether "Sensitive Class Inference" is turned on (default is off). */
    internal val sensitive: () -> Boolean,
    internal val store: TopicPoolStore,
    internal val contactStore: ContactPoolStore = NoContacts,
    internal val purges: LearnPurges = MemoryPurges(),
    /** Whether "News Summary of the Day" is turned on (off by default): Only when it is turned on will the original text of the notification be recorded in the log and saved. */
    internal val digest: () -> Boolean = { false },
    internal val journalStore: NoticeJournalStore = NoJournal,
    internal val digestStore: DigestStore = NoDigest,
    /** The name of App (read from the system according to the package name): used in the input of the day's summary, so that the model can say "in WeChat". */
    internal val appLabel: (String) -> String = { it },
    internal val clock: () -> Long = System::currentTimeMillis,
    internal val zone: () -> ZoneId = ZoneId::systemDefault,
    internal val log: (String) -> Unit = {},
) {
    internal val buffer = LearnBuffer()
    internal var pool: TopicPool? = null
    internal var contactPool: ContactPool? = null
    internal val feed = HashMap<String, LearnFeed>()
    internal var lastDistilledAtMs: Long? = null
    internal var budgetOutDay: Long? = null
    /** How many consecutive batches have not been summarized, and therefore when to stop (see [held]). */
    internal var failures = 0
    internal var holdUntilMs = 0L
    /** Complementary deletions that have been done in the memory but have not yet been saved (see [purge]): cross out from memory the moment they are saved. */
    internal var topicPurgesApplied: Set<String> = emptySet()
    /** id of the topics in the file (when reading it out, writing it down every time it is saved): The extra ones in the memory (the ones that have just been summarized and have not yet been saved) are not in it. */
    internal var savedTopics: Set<String> = emptySet()
    internal var contactPurgesApplied: Set<String> = emptySet()
    internal var digestPurgesApplied: Set<String> = emptySet()
    internal var journalPurgesApplied: Set<String> = emptySet()
    /**
     * Summarize that the copy was not saved last time: the one in the memory is newer than the one in the file. Save it before sending a request for segmentation, day, week, and month summary.
     * If it can't be saved, it won't be distributed - the result is that it can't be retained, and sending it is just a waste of model calls.
     */
    internal var digestUnsaved = false
    /** Notification log: read out when used for the first time ([loadedJournal]); [journalUnsaved] is the number of changes that have not yet been saved. */
    internal var journal: NoticeJournal? = null
    internal var journalUnsaved = 0
    /** Summarize the sentences saved in sections: read them out the first time they are used ([loadedDigest]). */
    internal var digestPool: DigestPool? = null
    /** The batch of segmented summaries being posted belongs to App (not being posted as null); it shares [inFlight] with the batch summarizing topics, and only one is posted at a time. */
    internal var notesApp: String? = null
    /** Which day is the current day summary being done (not being done as null); it also occupies [inFlight]. */
    internal var dayInFlight: Long? = null
    /** The user clicked "Summary today to now" but hasn't done it yet. */
    internal var todayWanted = false
    /** I have tried the daily summary for each day several times in this process (don’t keep trying if you can’t understand the reply). */
    internal val dayTries = HashMap<Long, Int>()
    /**
     * The portion "so far" (automatically made, clicked by the user) has failed several times in this process, and another note: cannot be counted [dayTries]——
     * Otherwise, I won’t be able to read it even if I do it automatically several times today, and I won’t try it tomorrow when it’s time to do today’s complete portion, and the rest of the days will be waiting behind it.
     */
    internal val partialTries = HashMap<Long, Int>()
    internal val daysFlow = MutableStateFlow<List<DayDigest>>(emptyList())
    /** A summary of each day, with the new ones first. */
    val digestDays: StateFlow<List<DayDigest>> = daysFlow.asStateFlow()
    /** The week (month) summary being done indicates which week (month) it is from (not being used as null); it also occupies [inFlight]. */
    internal var spanInFlight: Pair<SpanKind, Long>? = null
    /** The user clicked "Summary this week (month) to now", but has not done it yet. */
    internal var weekWanted = false
    internal var monthWanted = false
    /** Weekly and monthly summaries have been tried several times during this process. */
    internal val spanTries = HashMap<Pair<SpanKind, Long>, Int>()
    internal val weeksFlow = MutableStateFlow<List<SpanDigest>>(emptyList())
    internal val monthsFlow = MutableStateFlow<List<SpanDigest>>(emptyList())
    /** Weekly summary of each week, monthly summary of each month, newest first. */
    val digestWeeks: StateFlow<List<SpanDigest>> = weeksFlow.asStateFlow()
    val digestMonths: StateFlow<List<SpanDigest>> = monthsFlow.asStateFlow()
    internal val removedFlow = MutableStateFlow<Set<Pair<SpanKind, Long>>>(emptySet())
    /** Weekly (monthly) summary that has been deleted by the user and is no longer automatically done. */
    val digestRemoved: StateFlow<Set<Pair<SpanKind, Long>>> = removedFlow.asStateFlow()
    internal val removedDaysFlow = MutableStateFlow<Set<Long>>(emptySet())
    /** Those days (epoch days) that the user deleted for the current day’s summary: it will no longer be automatically done, it should be said so on the page. */
    val digestRemovedDays: StateFlow<Set<Long>> = removedDaysFlow.asStateFlow()
    internal val topicsBlockedFlow = MutableStateFlow(0)
    /** There are several topics that users delete and no longer record. */
    val topicsBlocked: StateFlow<Int> = topicsBlockedFlow.asStateFlow()
    internal val notesFlow = MutableStateFlow<List<DigestNote>>(emptyList())
    /** The segmented summary that has been saved (the "News Summary of the Day" is empty when it is closed and has not been read out). */
    val digestNotes: StateFlow<List<DigestNote>> = notesFlow.asStateFlow()
    internal var status = LearnStatus.Off

    internal val mutable = MutableStateFlow(LearnState())
    val state: StateFlow<LearnState> = mutable.asStateFlow()
    internal val topicsFlow = MutableStateFlow<List<ObservedTopic>>(emptyList())
    /** The topic pool looks like now; it is empty before opening the page ([open]) or when it cannot be read. */
    val topics: StateFlow<List<ObservedTopic>> = topicsFlow.asStateFlow()
    internal val contactsFlow = MutableStateFlow(ContactsView())
    /** How the contact looks now; it was empty before opening the page or when it couldn't be read. */
    val contactsView: StateFlow<ContactsView> = contactsFlow.asStateFlow()

    internal var host: CoroutineScope? = null
    internal var readLocked: () -> Boolean = { true }
    internal var inFlight: Job? = null

    internal val requestActive: Boolean get() = inFlight?.isActive == true

    suspend fun watch(locked: StateFlow<Boolean>, readLocked: () -> Boolean) {
        var mine: CoroutineScope? = null
        try {
            coroutineScope {
                mine = this
                inFlight?.cancel()
                inFlight = null
                slot.release(this@LearnRunner)
                slot.listen(this@LearnRunner) { evaluate() }
                // The "whose request is being sent" left by the last guard will also be cleared: if it is kept, other requests sent this time will be regarded as it and will be canceled by mistake.
                notesApp = null
                dayInFlight = null
                spanInFlight = null
                buffer.abort()
                host = this
                this@LearnRunner.readLocked = readLocked
                launch { buffer.state.collect { evaluate() } }
                launch { locked.collect { evaluate() } }
                // The notification log is irregular: every time the screen is locked or unlocked, the expired ones are deleted and the unsaved ones are saved (most of the processes are taken away by the system after the screen is locked)
                launch { locked.collect { tendJournal() } }
                launch { hooks.busy.collect { evaluate() } }
                awaitCancellation()
            }
        } finally {
            if (host === mine) {
                host = null
                inFlight = null
                notesApp = null
                dayInFlight = null
                spanInFlight = null
                // No longer guarded (complete exit): Save the items not saved in the log
                if (on() && digest()) saveJournal()
                buffer.abort()
                publish(if (on()) LearnStatus.Paused else LearnStatus.Off)
                slot.unlisten(this)
                slot.release(this)
                slot.wakeOthers(this)
            }
        }
    }

    /**
     * I received one in my inbox (cleaned, filtered, de-duplicated). When the main switch is turned off, this App will not be received when it is not summarized; it will not be received when the user has not agreed to send notifications to the model——
     * Without consent, nothing will be saved for the summary, and the original text will not be placed on the disk (the main switch is on but no model is configured, waiting for user confirmation).
     * If you have agreed, but the service provider or model has changed and you are waiting for reconfirmation, you will still receive it: after confirmation, summarize it.
     */
    fun capture(record: NoticeRecord, newMessages: List<NoticeMessage> = emptyList()) {
        if (!on() || suspended() || consent() == null || !eligible(record.packageName)) return
        // The notification log only contains those that are summarized, and the "message summary of the day" must be turned on.
        if (digest()) record(record)
        if (buffer.capture(record, newMessages)) bump(record.packageName) { it.copy(captured = it.captured + 1) }
    }

    /**
     * This notification key is actually a status display that is repeatedly resent (navigation broadcast and the like, see [LiveUpdates]): it is received from [sinceMs] (this period of resending),
     * Remove the items that have not yet been summarized, as well as those in the original notice. Earlier ones on the same key don't move - many App All pushes share a notification key.
     */
    fun dropLive(key: String, packageName: String, sinceMs: Long) {
        // There may be a few requests in the process: the batch of segmented summaries that are being written for this App, or the batch of topics that are summarizing the events of this key.
        // Cancel (the same as when clearing a App): Otherwise, if you reply back, the sentences written according to them and the topics summarized will still be saved.
        // After cancellation, the batch of summarized topics will be returned to be summarized, and will be removed together below (otherwise if you cancel again such as lock screen, they will be sent out again); the remaining ones will be sent out as usual.
        val stopped = notesApp == packageName || buffer.sending().any { it.key == key && it.postedAtMs >= sinceMs }
        if (stopped) stopRequest()
        buffer.forgetKey(key, sinceMs)
        if (on() && digest()) {
            // In the original text of the notification: write it down first like pressing App to delete (see [LearnPurges.journalPurges]). Those that cannot be read at the moment, those that have been removed and not saved,
            // Make up for it when you can read it - otherwise they are still not summarized, and the next segmented summary will be sent to the model.
            val keyId = com.hmx.assistant.core.proactive.NoticeDedup.idOf(key)
            val mark = MARK_KEY + keyId + KEY_SINCE + sinceMs
            val j = loadedJournal()
            if (j == null) {
                purges.journalPurges = purges.journalPurges + mark
            } else if (j.removeKey(keyId, sinceMs, sinceMs + LIVE_WINDOW_MS)) {
                purges.journalPurges = purges.journalPurges + mark
                journalPurgesApplied = journalPurgesApplied + mark
                saveJournal()
            }
        }
        if (stopped && host != null) evaluate()
    }

    /** Remember "this notification key will be removed this time": the hash of the key, from when; if it is not this kind of notation, it is written incorrectly as null. */
    internal fun keyIn(mark: String): Pair<String, Long>? {
        if (!mark.startsWith(MARK_KEY)) return null
        val parts = mark.removePrefix(MARK_KEY).split(KEY_SINCE)
        val since = parts.getOrNull(1)?.toLongOrNull()
        return if (parts.size == 2 && parts[0].isNotEmpty() && since != null) parts[0] to since else null
    }

    /** Record it in the notification log; save enough [JOURNAL_FLUSH_EVERY] segments if they are not saved (the process disappeared between two saves, and the maximum number of segments lost is this many, or after the last lock screen). */
    internal fun record(record: NoticeRecord) {
        val j = loadedJournal() ?: return
        val added = j.add(record)
        if (added == 0) return
        journalUnsaved += added
        if (journalUnsaved >= JOURNAL_FLUSH_EVERY) saveJournal() else publish(status)
    }

    /** The system says that this notification has been removed: click it, cross it out and write it down; "Clear All" doesn't mean anything. What has been summarized is added to the topic to which it belongs. */
    fun removed(key: String, reason: Int) {
        val outcome = outcomeOf(reason)
        val late = buffer.outcome(key, outcome)
        if (late.isEmpty()) return
        val p = loadedPool() ?: return
        if (p.addOutcome(late, outcome, allowSensitive = sensitive())) save(p)
    }

    /**
     * These App are no longer summarized (the user unchecks the check, sets it to "Low", or disables it in "Application Access"): they store the original text of the notification and the sentences summarized in sections,
     * and sentences based on them in all levels of summary are removed; topics and contacts remain unchanged (to delete, use "clear from it"). Do the same when the main switch is off.
     * Delete by name, do not click "Delete all those who are not qualified now": When the list of App cannot be read out, none of the App are qualified, and all the saved ones will be deleted.
     * Summarize what you can't read at the moment, write it down, and make up for it when you can. To be adjusted in the serial coroutine.
     */
    fun forgetApps(packages: Set<String>) {
        if (packages.isNotEmpty()) {
            if (on() && digest()) journalRemove(packages)
            // The summary of the day (week, month) you are doing may contain the App sentence that you just removed: Cancel, and then redo the rest.
            digestRemove(packages, stopRequests = true)
        }
        poke()
    }

    /** The switch, consent, budget, and non-summary App have changed: the events of App that are no longer collected have been removed, and the requests that are being sent should be stopped and read again. To be adjusted in the serial coroutine. */
    fun poke() {
        val sending = buffer.sending().firstOrNull()?.packageName
        if (sending != null && (!on() || !eligible(sending))) stopRequest()
        notesApp?.let { if (!on() || !digest() || !eligible(it)) stopRequest() }
        if ((dayInFlight != null || spanInFlight != null) && (!on() || !digest())) stopRequest()
        buffer.purge(eligible)
        // Original notice: If the main switch or "news summary of the day" is turned off, the entire message will be deleted. Sentences and summaries at all levels that have been summarized will not be deleted with the switch;
        // When a certain App is no longer summarized, the things stored in it will be deleted by forgetApps. The deletion will not be based on whether it is qualified or not.
        if (!on() || !digest()) dropJournal()
        if (host != null) evaluate() else publish(if (on()) LearnStatus.Paused else LearnStatus.Off)
    }

    fun budgetChanged() {
        budgetOutDay = null
        poke()
    }

    /**
     * Turn off active capabilities: request cancellation, unprocessed events, notification text and counts are cleared. The summarized items (topics, contacts, sentences, summaries at all levels) will not move.
     * Deleted by the user themselves.
     */
    fun clear() {
        stopRequest()
        buffer.clear()
        dropJournal()
        todayWanted = false
        weekWanted = false
        monthWanted = false
        feed.clear()
        lastDistilledAtMs = null
        failures = 0
        holdUntilMs = 0L
        publish(if (on()) LearnStatus.Paused else LearnStatus.Off)
    }

    // ---- Operations on the page (uploaded in the serial coroutine) ----

    /**
     * When opening the page: Read out the topic pool and contacts and sort them out (throw away forgotten ones and remove links pointing to topics that have disappeared); save any changes.
     * The ones that stop after failure will no longer stop (the user is looking at this page, most likely because they have just changed the settings and want to see the results): if there is an expiration, try again, and if it fails again, it will continue to stretch.
     */
    fun open() {
        holdUntilMs = 0L
        val p = loadedPool()
        if (p != null) {
            val dropped = p.maintain(clock())
            if (dropped.isNotEmpty()) {
                buffer.forgetTopics(dropped)
                save(p)
            } else {
                topicsFlow.value = p.all()
        topicsBlockedFlow.value = p.blockedCount
            }
        }
        loadedContacts()?.let { c -> if (c.maintain(clock(), p?.all()?.map { it.id }?.toSet())) saveContacts(c) }
        // Expired summaries will be deleted regardless of whether the switch is on or off (the items are still there when it is off, and the expiration date will still be counted)
        freshDigest()
        // The original text of the notice is also read out: "Clear from it" on the page should list App that only has the original text and has not summarized anything (it has not read it when it is not guarding)
        if (on() && digest()) loadedJournal()
        if (p == null) publish(LearnStatus.StoreUnavailable) else if (host != null) evaluate()
    }

    companion object {
        /** Remember to delete the item that means "sensitive class"; anything that does not start with a colon is a package name (there will be no colon in the package name). */
        const val PURGE_SENSITIVE = ":sensitive"
        /** Remember the single deletion: followed by the number (topic, contact person, one-sentence summary) or the epoch day (the starting day of the summary of a certain day, a certain week, a certain month). */
        /** Remember "clear all": the entire copy is not deleted (cannot be saved, the file cannot be deleted), and all the contents are cleared when it can be read. */
        internal const val MARK_ALL = ":all"
        internal const val MARK_TOPIC = ":topic:"
        internal const val MARK_CONTACT = ":contact:"
        /** The original text of the notification: the paragraphs of a certain notification button and a certain period. Followed by the hash of the key, [KEY_SINCE], since when (milliseconds). */
        internal const val MARK_KEY = ":key:"
        internal const val KEY_SINCE = "@"
        /** How long was that period of time: The window that looks back when the recognition status is displayed. */
        internal const val LIVE_WINDOW_MS = com.hmx.assistant.core.proactive.LiveUpdates.WINDOW_MS
        /** A merge: followed by the merged topics id, [MERGE_INTO], and the merged topics id. Both the topic and the contact person can be remembered. */
        internal const val MARK_MERGE = ":merge:"
        internal const val MERGE_INTO = ">"
        internal const val MARK_NOTE = ":note:"
        internal const val MARK_DAY = ":day:"
        internal const val MARK_WEEK = ":week:"
        internal const val MARK_MONTH = ":month:"

        /** Used when not remembering contacts (testing, or not giving a storage place): it is always empty when read, and it is not retained even if it is saved. */
        internal object NoContacts : ContactPoolStore {
            override fun load() = ContactPoolData()
            override fun save(data: ContactPoolData) {}
            override fun dropBroken() {}
            override fun wipe() {}
        }

        /** A maximum of a few topics and contacts can be placed in the paragraph that brings the task (based on the strength and weakness; there is an upper limit of token for the entire paragraph). */
        /** At most, write down a few "no summarizable" weekly (monthly) summaries directly at a time (in case you make a mistake and it cannot be transferred). */
        internal const val AUTO_SPANS_MAX = 64
        const val OBSERVED_TOPICS = 40
        const val OBSERVED_PEOPLE = 20

        /** If the notification log has been saved for so many segments, it will be saved once. */
        const val JOURNAL_FLUSH_EVERY = 20

        /** There is no storage for the day's news summary (for testing, or there is no storage place). */
        internal object NoDigest : DigestStore {
            override fun load() = DigestData()
            override fun save(data: DigestData) {}
            override fun wipe() {}
        }

        /** Used when there is no notification log (testing, or no storage location). */
        internal object NoJournal : NoticeJournalStore {
            override fun load(): NoticeJournalData? = null
            override fun save(data: NoticeJournalData) {}
            override fun wipe() {}
        }

        /** Only stored in memory (for testing; officially it is [ProactivePrefs]). */
        internal class MemoryPurges : LearnPurges {
            override var topicPurges: Set<String> = emptySet()
            override var contactPurges: Set<String> = emptySet()
            override var digestPurges: Set<String> = emptySet()
            override var journalPurges: Set<String> = emptySet()
        }

        /** Reason for removal from the system → What the user did. Clicking on it or crossing it out alone counts; "clear all" or anything else doesn't mean anything. */
        fun outcomeOf(reason: Int): LearnOutcome = when (reason) {
            NotificationListenerService.REASON_CLICK -> LearnOutcome.Opened
            NotificationListenerService.REASON_CANCEL -> LearnOutcome.Dismissed
            else -> LearnOutcome.None
        }
    }
}
