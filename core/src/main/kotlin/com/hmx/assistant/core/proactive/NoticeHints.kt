package com.hmx.assistant.core.proactive

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A "worthy reminder": what the record looks like when it is determined to be [TriageDecision.Surface] and the reason why the model writes it. The text comes from the notification (and model) and is only displayed as normal text.
 * [seen] means that the user has clicked on the reminder and it has been written into the reminder dialog.
 */
data class NoticeHint(
    val key: String,
    val packageName: String,
    val postedAtMs: Long,
    val title: String,
    val text: String,
    val reason: String,
    val seen: Boolean = false,
)

/** The user's response to the reminder is calculated as App (only in memory, temporarily only displayed, does not affect any behavior). */
data class HintFeedback(
    /** The reminder was still clicked (I saw it). */
    val seen: Int = 0,
    /** Before clicking on the reminder, the user clicked on or crossed out the notification in the notification bar. */
    val dismissedUnseen: Int = 0,
)

/**
 * Those "worthy of reminder, not read yet": pure logic, only in memory, not touching anything other than notifications.
 *
 * [sync] is used to feed the records and judgment results of the inbox (only those that are judged to be worthy of reminder when the time is matched); [list] are reminders that are still in the inbox (new ones first, up to [limit] reminders,
 * [unseen] is the number of items that have not been seen yet (the number on the capsule).
 * - Click on the reminder ([markSeen]): The items written into the reminder dialogue are recorded as seen, and the number of items is reset to zero; they are still left in [list] (for counting on the active ability page).
 * - The record disappears from the inbox (the user clicks on or crosses out the notification, App is no longer checked, and the function is turned off), and its reminder disappears; the user clicks on or crosses out the notification first by [dismissed].
 * - Judgment is turned off ([sync]'s triageOn is false): the list is cleared; the records of which ones have been seen are retained, and the ones that have been seen will no longer pop up when opened again.
 * - The feedback count ([State.feedback] follows the process, and it is unclear whether the function is turned off (only two numbers are displayed on the active ability page for the time being).
 * - The same key is judged as worthy of reminder again: after viewing it, only the time when the notification is issued is newer than the time it was viewed before it is considered new.
 * - The notification has been updated, and the new one has not yet been judged (or failed): keep the original one; remove it if it is not worth reminding after the judgment.
 * - When there are more than [limit] notifications, the oldest one will be squeezed out and not counted, and it will not appear again (unless that notification is updated and deemed worthy of reminder).
 */
class NoticeHints(private val limit: Int = LIMIT) {
    data class State(val list: List<NoticeHint> = emptyList(), val feedback: Map<String, HintFeedback> = emptyMap()) {
        val unseen: Int get() = list.count { !it.seen }
        val seenTotal: Int get() = feedback.values.sumOf { it.seen }
        val dismissedUnseenTotal: Int get() = feedback.values.sumOf { it.dismissedUnseen }
    }

    private val items = HashMap<String, NoticeHint>()
    /** The sending time of each key viewed: The same key that is not newer than it will no longer be counted as a new reminder. */
    private val acked = HashMap<String, Long>()
    private val feedback = HashMap<String, HintFeedback>()
    private val mutable = MutableStateFlow(State())
    val state: StateFlow<State> = mutable.asStateFlow()

    /** The inbox and the judgment result have changed: [marks] Press the notification button, and it will count only if the sending time matches the record. */
    @Synchronized fun sync(records: List<NoticeRecord>, marks: Map<String, TriageMark>, triageOn: Boolean) {
        val byKey = records.associateBy { it.key }
        items.keys.retainAll(byKey.keys)
        acked.keys.retainAll(byKey.keys)
        if (!triageOn) {
            items.clear()
            publish()
            return
        }
        for (r in records) {
            val mark = marks[r.key]?.takeIf { it.postedAtMs == r.postedAtMs }
            val verdict = (mark as? TriageMark.Done)?.verdict
            val old = items[r.key]
            if (verdict == null) continue // not yet judged or failed: keep the original entry (if any) for now
            if (verdict.decision != TriageDecision.Surface) {
                items.remove(r.key)
                continue
            }
            if (old != null && old.postedAtMs >= r.postedAtMs) continue
            if ((acked[r.key] ?: Long.MIN_VALUE) >= r.postedAtMs) continue
            items[r.key] = NoticeHint(r.key, r.packageName, r.postedAtMs, r.title, r.said, verdict.reason)
        }
        trim()
        publish()
    }

    /** The user clicks on or crosses out this notification in the notification bar (and then removes it from the inbox): if he has not seen it yet, write down "I will deal with it without seeing it". */
    @Synchronized fun dismissed(key: String) {
        val h = items.remove(key) ?: return
        if (!h.seen) bump(h.packageName) { it.copy(dismissedUnseen = it.dismissedUnseen + 1) }
        acked.remove(key)
        publish()
    }

    /** In fact, this notification should not be received (recognize it as a status display that has been resent repeatedly, see [LiveUpdates]): Remove the reminder. If it is not processed by the user, it will not be recorded as "processed without looking at it". */
    @Synchronized fun withdraw(key: String) {
        if (items.remove(key) == null) return
        acked.remove(key)
        publish()
    }

    /**
     * The user clicked on the reminder, and [shown] these items have been written into the reminder dialogue: recorded as seen. Only the recognition key and the issuing time match——
     * During the writing process, the same notification was updated and new reminders came. Those that have not been shown to the user are still not seen.
     */
    @Synchronized fun markSeen(shown: List<NoticeHint>) {
        var changed = false
        for (s in shown) {
            val h = items[s.key] ?: continue
            if (h.seen || h.postedAtMs != s.postedAtMs) continue
            items[s.key] = h.copy(seen = true)
            acked[s.key] = maxOf(acked[s.key] ?: Long.MIN_VALUE, h.postedAtMs)
            bump(h.packageName) { it.copy(seen = it.seen + 1) }
            changed = true
        }
        if (changed) publish()
    }

    /** Only the latest [limit] items are retained (according to the time of issue); the ones squeezed out are regarded as expired and recorded as processed (no longer appear, unless the notification is updated again). */
    private fun trim() {
        if (items.size <= limit) return
        items.values.sortedByDescending { it.postedAtMs }.drop(limit).forEach {
            items.remove(it.key)
            acked[it.key] = maxOf(acked[it.key] ?: Long.MIN_VALUE, it.postedAtMs)
        }
    }

    private inline fun bump(pkg: String, f: (HintFeedback) -> HintFeedback) {
        feedback[pkg] = f(feedback[pkg] ?: HintFeedback())
    }

    private fun publish() {
        mutable.value = State(items.values.sortedByDescending { it.postedAtMs }, HashMap(feedback))
    }

    companion object {
        const val LIMIT = 50
    }
}
