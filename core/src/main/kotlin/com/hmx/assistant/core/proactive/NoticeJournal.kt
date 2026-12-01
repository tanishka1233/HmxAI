package com.hmx.assistant.core.proactive

import kotlinx.serialization.Serializable

/**
 * A notification text received. [title] is the name of the conversation (person or group, or something like "account notification"), [sender] is the person speaking in the group (if not, just null),
 * [text] is that sentence. The words are all written by other App, others.
 *
 * [keyId] is the hash of the notification key ([NoticeDedup.idOf], the original key cannot be deduced backwards), [sig] is the fingerprint of this content, [styled] says it comes from a notification with session style:
 * These three items are only used to identify "whether this sentence in this notification has been recorded or not." They can also be recognized after being saved and restarted.
 */
@Serializable
data class NoticeEntry(
    val packageName: String,
    val atMs: Long,
    val title: String,
    val sender: String? = null,
    val text: String,
    val keyId: String = "",
    val sig: Int = 0,
    val styled: Boolean = false,
    /** This section has been summarized in sections (Level 1, see [NoticeNotes]); any failure to summarize is considered done and will not be posted again. */
    val noted: Boolean = false,
    /** Group chat (true), private chat (false), cannot be seen as null (see [NoticeRecord.group]). */
    val group: Boolean? = null,
)

/**
 * How the notification log is saved: [sinceMs] When was this log started? [entries] From old to new;
 * [cutMs] is the latest period of time that was squeezed out because the number of entries was full (it is 0 if it has not been squeezed out).
 */
@Serializable
data class NoticeJournalData(val version: Int = 1, val sinceMs: Long, val entries: List<NoticeEntry> = emptyList(), val cutMs: Long = 0)

/**
 * Notification log (level 0 of the day's message summary): Each piece of notification text received is recorded according to time (it has been whitelisted, filtered, deduplicated, cleaned, and split).
 * Different from [NoticeInbox], after the user clicks on and crosses out the notification, it is still here - "What have I received today" is what is read.
 *
 * Pure logic, not thread-safe (used on the ProactiveRuntime serial coroutine). Whether to save to disk and when to save are decided by the caller ([data] gives the appearance of saving,
 * When it comes back during construction, it will continue from the last time). Notifications are not read while the screen is locked (only those left in the notification bar can be retrieved after unlocking), so [sinceMs] remember when this one was recorded,
 * Readers should make it clear "from what point it starts, it may not be complete".
 *
 * Only keep the most recent [keepMs] ([expire]; if there are no new notifications, someone will adjust them), up to [capacity], and when it is full, the oldest ones will be discarded.
 *
 * The same content in the same notification is only remembered once: notifications with conversational style will carry the previous messages every time they are resent. Press (who said it, text, time) to recognize;
 * Other notifications (WeChat, QQ resend the same notification for each sentence) are recognized by conversation name, speaker, and text, and will not be remembered if they are the same as the previous notification.
 * The recognition basis ([NoticeEntry.keyId], [NoticeEntry.sig]) is stored with the entry, and the same notification will not be remembered again after the restart.
 */
class NoticeJournal(
    data: NoticeJournalData? = null,
    private val capacity: Int = CAPACITY,
    private val keepMs: Long = KEEP_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val entries = ArrayDeque<NoticeEntry>()

    /** When did this record start (the first time it was built, or the last time it was [clear]? */
    var sinceMs: Long = data?.sinceMs ?: clock()
        private set

    /** The latest period of time when the number of items is full and has been squeezed out; it is 0 if the number of items has not been squeezed out. */
    private var cutMs: Long = data?.cutMs ?: 0L

    /** Since when does this portion become complete: when it starts to be recorded, after the number of entries is full and the old ones are squeezed out, it means the ones that have been squeezed out. */
    val completeSinceMs: Long get() = maxOf(sinceMs, cutMs)

    /**
     * Have any of the copies read in passed the retention period (they have been removed from the memory when they were created). If there are any, they are still in the file:
     * People who read it must save it immediately, otherwise [expire] will never say "changed" again, and the expired original text will always lie in the file.
     */
    val expiredOnLoad: Boolean

    init {
        expiredOnLoad = if (data != null) {
            entries.addAll(data.entries)
            expire()
        } else false
    }

    val size: Int get() = entries.size

    fun data(): NoticeJournalData = NoticeJournalData(sinceMs = sinceMs, entries = entries.toList(), cutMs = cutMs)

    /** Write down the new content in a cleaned and unpacked record. Go back and jot down a few paragraphs. */
    fun add(record: NoticeRecord): Int {
        val keyId = NoticeDedup.idOf(record.key)
        var added = 0
        if (record.messages.isNotEmpty()) {
            val seen = entries.filterTo(ArrayList()) { it.styled && it.keyId == keyId }
            for (m in record.messages) {
                if (m.text.isBlank()) continue
                val sig = listOf(m.sender, m.text, m.atMs).hashCode()
                // Fingerprints only have 32 digits, so two different sentences will collide: If they collide, compare the original text again (the original text is retained in the log), and only if they are the same will it be considered a demerit.
                if (seen.any { it.sig == sig && it.sender == m.sender && it.text == m.text }) continue
                entries += NoticeEntry(
                    // The time included in the message is the time when the notification was sent App If filled in: If not, the time when the notification was sent will be used. If it is later than the notification (wrongly filled in, intentionally filled into the future), it will also be calculated according to the notification.
                    // Otherwise, it will not pass the expiration date and will be counted to a certain day in the future.
                    record.packageName, m.atMs.takeIf { NoticeDedup.trusted(it, record.postedAtMs) }?.coerceAtMost(record.postedAtMs) ?: record.postedAtMs, record.title, m.sender, m.text,
                    keyId = keyId, sig = sig, styled = true, group = record.group,
                )
                seen += entries.last()
                added++
            }
        } else if (record.title.isNotBlank() || record.text.isNotBlank()) {
            val sig = listOf(record.title, record.sender, record.text).hashCode()
            val last = entries.lastOrNull { !it.styled && it.keyId == keyId }
            // The notification will not be remembered if it is the same as the previous one (the same notification will be resent as it is every time App). "Same" must be the same as the original text (the fingerprint only has 32 digits),
            // And it’s not long ago: it’s a new one after more than half a day (the same sentence was sent again the next day), so remember it, otherwise it won’t be included in that day’s summary
            val repeat = last != null && last.sig == sig && last.title == record.title && last.sender == record.sender &&
                last.text == record.text && record.postedAtMs - last.atMs < LearnTuning.REPEAT_WINDOW_MS
            if (!repeat) {
                entries += NoticeEntry(
                    record.packageName, record.postedAtMs, record.title, record.sender, record.text, keyId = keyId, sig = sig, group = record.group,
                )
                added++
            }
        }
        if (added > 0) {
            expire()
            while (entries.size > capacity) cutMs = maxOf(cutMs, entries.removeFirst().atMs)
        }
        return added
    }

    /** Between [fromMs](inclusive) to [toMs](exclusive), from oldest to newest. */
    fun between(fromMs: Long, toMs: Long): List<NoticeEntry> = entries.filter { it.atMs in fromMs until toMs }.sortedBy { it.atMs }

    /**
     * One sentence summary ([DigestNote]) is based on which notifications are written: it only records App, session name and start and end time, but does not record which paragraphs it is - so what is given is
     * This App is a notification between [fromMs] to [toMs](both inclusive); when [title] is not null, only the conversation (calculated from the title in the same way as when saving a sentence
     * To compare session names, see [ContactIdentity.displayName]). There may be a few more paragraphs than were based on at the time (that were not quoted during the same period). From old to new.
     */
    fun around(packageName: String, title: String?, fromMs: Long, toMs: Long): List<NoticeEntry> = entries
        .filter { it.packageName == packageName && it.atMs in fromMs..toMs && (title == null || ContactIdentity.displayName(it.title) == title) }
        .sortedBy { it.atMs }

    // ---- What to use for segmented summary (level 1): What has not been summarized yet ----

    /** There are a few paragraphs that haven’t been summarized yet. */
    val pendingCount: Int get() = entries.count { !it.noted }

    /**
     * Which App: should be summarized now? Just look at [eligible] recognized App that have not been summarized yet; if you have accumulated enough [dueCount] segments, or the oldest segment has passed [dueAgeMs], it will be considered expired.
     * When several are due, do the oldest one first. Those that have not expired are null. Untimed: Asked by the caller when something happens.
     */
    fun due(nowMs: Long, eligible: (String) -> Boolean, dueCount: Int, dueAgeMs: Long): String? = entries
        .filter { !it.noted && eligible(it.packageName) }
        .groupBy { it.packageName }
        .filter { (_, list) -> list.size >= dueCount || nowMs - list.minOf { it.atMs } >= dueAgeMs }
        .minByOrNull { (_, list) -> list.minOf { it.atMs } }
        ?.key

    /** Is there anything between [fromMs](inclusive) to [toMs](exclusive) that has not been summarized ([eligible] recognized in App): If there is, the daily summary during this period will wait. */
    fun hasPending(fromMs: Long, toMs: Long, eligible: (String) -> Boolean): Boolean =
        entries.any { !it.noted && it.atMs in fromMs until toMs && eligible(it.packageName) }

    /** This App has not been summarized yet, from oldest to newest, up to [limit] paragraphs. */
    fun pending(packageName: String, limit: Int): List<NoticeEntry> =
        entries.filter { !it.noted && it.packageName == packageName }.sortedBy { it.atMs }.take(limit)

    /** [done] These paragraphs have been summarized in sections (success or failure will not count). Returns true if changed. */
    fun markNoted(done: List<NoticeEntry>): Boolean {
        if (done.isEmpty()) return false
        val ids = done.mapTo(HashSet()) { identity(it) }
        var changed = false
        for (i in entries.indices) {
            val e = entries[i]
            if (!e.noted && identity(e) in ids) {
                entries[i] = e.copy(noted = true)
                changed = true
            }
        }
        return changed
    }

    private fun identity(e: NoticeEntry) = listOf(e.packageName, e.keyId, e.sig, e.atMs, e.styled)

    /** Those that have expired will be removed. Returns true if removed. Not only when new notifications come in: if there are no new notifications, expired ones will also be deleted. */
    fun expire(): Boolean = removeBefore(clock() - keepMs)

    /** [beforeMs] Remove the previous ones (the day after the retention period and the summary has been completed). Returns true with removal. */
    fun removeBefore(beforeMs: Long): Boolean = entries.removeAll { it.atMs < beforeMs }

    /** When a certain App is no longer summarized (unchecked, disabled, not summarized from it, cleared), its records will be removed as well. Returns true with removal. */
    fun removePackages(keep: (String) -> Boolean): Boolean = entries.removeAll { !keep(it.packageName) }

    /**
     * This key ([keyId] is the hash of the notification key) is actually a status display that is retransmitted repeatedly (see [LiveUpdates]): it removes the segments starting from [sinceMs] that have not been summarized into segments.
     * Earlier (previous normal notification on the same key) and already summarized immobility (the sentence has already been written, and the original text is left as a basis for it). Returns true if removed.
     */
    fun removeKey(keyId: String, sinceMs: Long, untilMs: Long = Long.MAX_VALUE): Boolean =
        entries.removeAll { it.keyId == keyId && !it.noted && it.atMs in sinceMs..untilMs }

    /** Which original notification text of App is retained now (only the package name, without content). */
    fun packages(): Set<String> = entries.mapTo(LinkedHashSet()) { it.packageName }

    /** Clear them all and start recording again from now on. */
    fun clear() {
        entries.clear()
        sinceMs = clock()
        cutMs = 0L
    }

    companion object {
        const val CAPACITY = 2_000
        /** How long to keep the original text: today and yesterday. */
        const val KEEP_MS = 48 * 3_600_000L
    }
}
