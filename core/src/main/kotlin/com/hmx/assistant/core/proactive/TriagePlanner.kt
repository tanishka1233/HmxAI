package com.hmx.assistant.core.proactive

import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId

/**
 * The judgment result of a notification (key press) at a certain time. If the key issuance time changes (the notification is updated), it will no longer count; the key that has been judged will be cooled down for a while after being updated.
 * (See [TriagePlanner.cooldownMs]), it will be judged again when the point is reached. During the cooling period, the interface will still display the old result.
 */
sealed interface TriageMark {
    val postedAtMs: Long

    data class Done(override val postedAtMs: Long, val verdict: TriageVerdict) : TriageMark
    /** That batch of requests failed; it does not automatically retry and waits for the user to click "Try Again". */
    data class Failed(override val postedAtMs: Long) : TriageMark
}

/** Should I send out a batch now? */
sealed interface TriagePlan {
    data class Send(val packageName: String) : TriagePlan
    /** Those who have yet to be judged are waiting for this App to gather together, or the notifications that have been judged are cooling down and have new content; go to [atMs](the earliest one) to see again. */
    data class WaitUntil(val atMs: Long) : TriagePlan
    data class Idle(val why: Why) : TriagePlan

    enum class Why { Locked, Nothing, BudgetUsedUp, Busy, InFlight }
}

/** The pending determination of a certain App: the earliest time and number of items to be determined that it was seen. */
data class PendingApp(val firstAtMs: Long, val count: Int)

/** Several numbers on the interface: to be judged (excluding what is being sent), judged, failed, being sent, and cooling down (there is new content after the judgment, and it is not yet time to judge again). */
data class TriageCounts(val pending: Int = 0, val judged: Int = 0, val failed: Int = 0, val sending: Int = 0, val cooling: Int = 0)

/**
 * Judgment status: Which notifications are pending, batching by App, the upper limit of the number of "remindable" sessions per App per day, the results of each item, "try again if failed". pure logic,
 * Do not touch anything other than time; the caller (the serial coroutine in App) first checks [sync] every time there is a change, and then asks [plan].
 * The results are only in the memory and follow the inbox: if the key is missing from the inbox, the results are also lost. The notification text is only handed over via [begin] and is not saved here.
 *
 * Only one batch is being sent at a time; when the screen is locked or turned off, the caller cancels the request and [abort], this batch is still pending and is not considered a failure.
 *
 * Cooldown: Chat type App Re-send the same notification (same key) every time it comes. After a key is judged, its update is not pending immediately, but waits until the cooldown is completed.
 * (It is calculated from this judgment; the duration only depends on our own judgment and the number of times, see [cooldownMs]; if it is judged as worthy of reminder and updated during the request period, press ignore and note it down.
 * See [finish]). When there is new content, it will be judged and approved as usual. The text saved during this period will be included in one request. Cooling is not timed: the end point is given by [plan]
 * [TriagePlan.WaitUntil], the caller only counts when unlocked.
 * Once the user has processed this item (the key is no longer in the inbox: click on it, cross it out, uncheck this App, clear it), the user will forget its cooling time and times, and the same key will be counted from the beginning in the future.
 *
 * There will be a pause even if it fails: failed requests will also be counted into the number of requests per day, and a broken model plus a chat that has been talking will be sent every 20 seconds.
 * After a batch of failures, each key will be paused for 2, 5, 15, or 30 minutes ([BACKOFF_MS] for the number of consecutive failures ([BACKOFF_MS]). The updates during the pause period are not yet to be determined (the interface is still "Judgment Failure".
 * Count the number of failures); when there is new content, it will be reviewed as usual. If there is no new content, it will always fail and will not be automatically retried. Once the judgment is successful, the number of failures will be reset to zero.
 * "Try again" regardless of whether it has stopped or not, it will be sent once immediately; if it fails again, it will stop again from the increase of one.
 * Brand new keys (this one App and other keys are parked) are sent in batches as usual: when the model is broken, one request will still be sent for each new session, which is acceptable, given the daily request limit.
 */
class TriagePlanner(
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val windowMs: Long = WINDOW_MS,
    private val batchMax: Int = NoticeTriage.MAX_BATCH,
    surfaceCap: Int = SURFACE_CAP_PER_APP,
) {
    /** Each App can remind at most a few different sessions per day; with varying aggressiveness ([LearnLevel.surfaceCap]), set by the scheduler before using the results. */
    var surfaceCap: Int = surfaceCap

    private val marks = HashMap<String, TriageMark>()
    /** The keys that have been judged or failed are cooled down (the failed ones are paused for a period), and are recorded separately from [marks]; the keys that are no longer in the inbox are discarded together. */
    private val cools = HashMap<String, Cool>()
    /** The time of the most recent [sync] / [plan]: Click it until it is cooled down. */
    private var nowMs = Long.MIN_VALUE
    private val firstAt = HashMap<String, Long>()
    private var records: List<NoticeRecord> = emptyList()
    private var history: Map<String, List<NoticeLine>> = emptyMap()
    /** The batch being issued: (key, issue time), and its App. */
    private var inFlight: List<Pair<String, Long>>? = null
    private var inFlightPackage: String? = null
    /**
     * Today, each App notification key has been judged as "worthy of reminder" (only the fingerprint of the key is saved, only in the memory); calculated based on the session, the same key is judged as worthy of reminder again and will not occupy the quota.
     * Recorded separately from [marks], the result is cleared, the key disappears from the inbox and comes back, and the upper limit is not reset.
     */
    private val surfaced = HashMap<String, HashSet<Long>>()
    private var surfacedDay = Long.MIN_VALUE
    /** When requesting, it is found that the active capacity's budget for today has been exhausted; it will not be sent again on that day. */
    private var budgetOutDay: Long? = null

    /** What the inbox looks like now; remove results and cooldowns that are no longer in the inbox, note the first time the cooldown key had new content, and the earliest time each App was pending. */
    fun sync(snapshot: NoticeInbox.Snapshot, nowMs: Long) {
        records = snapshot.records
        history = snapshot.history
        val keys = records.mapTo(HashSet()) { it.key }
        marks.keys.retainAll(keys)
        cools.keys.retainAll(keys)
        // Keys processed by the user during the request will no longer record the result (the same key will be a new one later and should not be cooled down)
        inFlight = inFlight?.filter { it.first in keys }
        for (r in records) {
            val c = cools[r.key] ?: continue
            if (c.newerAtMs == null && mark(r) == null && !sending(r)) cools[r.key] = c.copy(newerAtMs = nowMs)
        }
        refresh(nowMs)
    }

    /** The result of this record (this issue time); there is no one, or an earlier one, is null. */
    fun mark(record: NoticeRecord): TriageMark? = marks[record.key]?.takeIf { it.postedAtMs == record.postedAtMs }

    /** A copy of the existing results, used for the interface: [TriageMark.postedAtMs] The upper record is the result this time, and the older record is the result before there is new content. */
    fun marks(): Map<String, TriageMark> = HashMap(marks)

    /** To be determined: There is no result yet at this sending time, it is not being sent, and it is not cooling down. */
    fun pending(): List<NoticeRecord> = records.filter { unjudged(it) && !cooling(it) }

    /** Cooling down: The judgment has been passed, and there is new content later, and it is not yet time to judge again. */
    fun cooling(): List<NoticeRecord> = records.filter { unjudged(it) && cooling(it) }

    fun pendingApps(): Map<String, PendingApp> = pending().groupBy { it.packageName }
        .mapValues { (pkg, list) -> PendingApp(firstAt[pkg] ?: Long.MAX_VALUE, list.size) }

    fun counts(): TriageCounts {
        var judged = 0
        var failed = 0
        for (r in records) when (mark(r)) {
            is TriageMark.Done -> judged++
            is TriageMark.Failed -> failed++
            null -> {}
        }
        // If it stops after the judgment fails and there is new content, it still fails on the interface, and the number of failures is counted.
        val (heldFailed, cooling) = cooling().partition { marks[it.key] is TriageMark.Failed }
        return TriageCounts(pending().size, judged, failed + heldFailed.size, inFlight?.size ?: 0, cooling.size)
    }

    val inFlightNow: Boolean get() = inFlight != null

    /** The batch being sent is App; the batch that is not being sent is null. */
    val inFlightApp: String? get() = inFlightPackage

    /** What to do now. [budgetLeft] It's not enough on the ledger side; it's not enough on the day when it was found that it was used up when requesting ([budgetExhausted]). */
    fun plan(unlocked: Boolean, busy: Boolean, budgetLeft: Boolean, nowMs: Long): TriagePlan {
        refresh(nowMs)
        if (unlocked && inFlight != null) return TriagePlan.Idle(TriagePlan.Why.InFlight)
        val left = budgetLeft && budgetOutDay != dayOf(nowMs)
        val wake = cooling().mapNotNull { cools[it.key]?.untilMs }.minOrNull()
        return decide(unlocked, busy, left, pendingApps(), nowMs, windowMs, batchMax, wake)
    }

    /** The batch of [packageName] started to be sent: its earliest items are at most [batchMax] to be judged, together with their respective texts. */
    fun begin(packageName: String): List<TriageItem> {
        check(inFlight == null) { "one batch at a time" }
        val batch = pending().filter { it.packageName == packageName }.sortedBy { it.postedAtMs }.take(batchMax)
        if (batch.isEmpty()) return emptyList()
        inFlight = batch.map { it.key to it.postedAtMs }
        inFlightPackage = packageName
        // The new content this time has been handed over; new content coming later will have a different starting point.
        batch.forEach { r -> cools[r.key]?.let { cools[r.key] = it.copy(newerAtMs = null) } }
        return batch.map { TriageItem(it, history[it.key].orEmpty()) }
    }

    /**
     * This criticism is over: only the ones that are still in the inbox are remembered; this App conversation (different keys) judged as worthy of reminder that day reaches the upper limit, and new keys are judged as worthy of reminder.
     * Press Ignore (built-in instructions); keys that have already been calculated today will still be reminded. The result is recorded in the one that was sent out.
     * Regarding the issue time; if it is updated during the request period, it will still start to cool down from now on (otherwise the chat that has been talking will be repeated in each batch), and new content will be judged after the cool down point.
     * At this time, it is judged to be worthy of reminder. The result does not match the new issuance time, and the reminder cannot be issued ([NoticeHints] only recognizes the correct ones), and the cooling is calculated based on the ignored and recorded step-by-step duration.
     * Do not click [SURFACE_COOLDOWN_MS] for "marked".
     * Changes to the inbox during the request are counted [sync] first.
     */
    fun finish(verdicts: Map<String, TriageVerdict>, nowMs: Long) {
        val batch = takeBatch() ?: return
        val pkg = inFlightPackage.also { inFlightPackage = null } ?: return
        rollDay(nowMs)
        for ((key, posted) in batch) {
            val record = records.firstOrNull { it.key == key } ?: continue
            var v = verdicts[key] ?: TriageVerdict(TriageDecision.Ignore, note = TriageNote.NoVerdict)
            if (v.decision == TriageDecision.Surface) {
                val seen = surfaced.getOrPut(pkg) { HashSet() }
                val h = fingerprint(key)
                if (h !in seen) {
                    if (seen.size >= surfaceCap) v = TriageVerdict(TriageDecision.Ignore, note = TriageNote.SurfaceCapped)
                    else seen += h
                }
            }
            marks[key] = TriageMark.Done(posted, v)
            val n = (cools[key]?.verdicts ?: 0) + 1
            val updated = record.postedAtMs != posted
            val wait = if (updated && v.decision == TriageDecision.Surface) cooldownMs(TriageDecision.Ignore, n)
                else cooldownMs(v.decision, n)
            // The judgment is successful: the number of failures is reset to zero
            cools[key] = Cool(nowMs + wait, n, newerAtMs = nowMs.takeIf { updated })
        }
    }

    /**
     * This batch of requests failed ([nowMs] is the time of failure): those still in the inbox are recorded as failures (recorded at the time when they were sent) and will no longer be sent automatically;
     * The number of consecutive failed key presses for each key is paused for a period of time ([failureHoldMs]), and updates during the pause period are not yet to be determined. The number of judgments remains unchanged.
     */
    fun fail(nowMs: Long) {
        val batch = takeBatch() ?: return
        inFlightPackage = null
        for ((key, posted) in batch) {
            val record = records.firstOrNull { it.key == key } ?: continue
            marks[key] = TriageMark.Failed(posted)
            val c = cools[key]
            val f = (c?.failures ?: 0) + 1
            cools[key] = Cool(nowMs + failureHoldMs(f), c?.verdicts ?: 0, nowMs.takeIf { record.postedAtMs != posted }, f)
        }
    }

    /** This batch was not sent (screen locked, closed and canceled, or budget ran out): it is still pending and is not considered a failure. */
    fun abort() {
        inFlight = null
        inFlightPackage = null
    }

    /** When applying, I found that the budget had been exhausted: this batch is still pending and will not be issued on the same day. */
    fun budgetExhausted(nowMs: Long) {
        abort()
        budgetOutDay = dayOf(nowMs)
    }

    /** The user has changed the budget: it no longer recognizes "used today" and recalculates according to the ledger. */
    fun clearBudgetLatch() {
        budgetOutDay = null
    }

    fun budgetLatched(nowMs: Long): Boolean = budgetOutDay == dayOf(nowMs)

    /**
     * "If the judgment fails, try again": The failed ones (including those that are stopped and have new content) will be re-awaited for judgment. There is no need to wait for approval, and it does not matter whether the game has stopped after the failure;
     * Clicking once will only try one more time (if it fails again, it will fail again, and the number of failures will increase by one and then stop). Return a few.
     */
    fun retryFailed(nowMs: Long): Int {
        val failed = records.filter { marks[it.key] is TriageMark.Failed }
        failed.forEach { r ->
            marks.remove(r.key)
            cools[r.key]?.let { cools[r.key] = it.copy(untilMs = minOf(it.untilMs, nowMs)) }
        }
        failed.map { it.packageName }.toSet().forEach { pkg ->
            firstAt[pkg] = minOf(firstAt[pkg] ?: Long.MAX_VALUE, nowMs - windowMs)
        }
        return failed.size
    }

    /** When the function or judgment is turned off: all results, cooling, and timing starting points are not retained; the daily upper limit count is retained (it will not be reset if it is turned off and on again in the same day). */
    fun clear() {
        marks.clear()
        cools.clear()
        firstAt.clear()
        records = emptyList()
        history = emptyMap()
        abort()
    }

    /**
     * Press [now] to update the starting point of each App batch (the key to cool down to the point also becomes undetermined here, and [plan] also counts when [plan]. There is a key for new content in the cooldown,
     * The starting point is the later one between the end of the cooldown and the first time you see the new content: if it is locked, you don’t have to wait anymore after it is unlocked; updates that come after the cooldown will still wait for approval as usual.
     */
    private fun refresh(now: Long) {
        nowMs = now
        val pending = pending()
        // The starting point of the App that is being sent is also retained: this batch is still pending for judgment after being canceled (locked), and there is no need to wait again after unlocking
        val apps = pending.mapTo(HashSet()) { it.packageName } + listOfNotNull(inFlightPackage)
        firstAt.keys.retainAll(apps)
        for (r in pending) {
            val start = cools[r.key]?.let { c -> maxOf(c.untilMs, c.newerAtMs ?: now) } ?: now
            firstAt[r.packageName] = minOf(firstAt[r.packageName] ?: Long.MAX_VALUE, start)
        }
        inFlightPackage?.let { firstAt.putIfAbsent(it, now) }
    }

    /** There is no result yet on the release time, and it is not being released yet. */
    private fun unjudged(r: NoticeRecord) = mark(r) == null && !sending(r)

    private fun cooling(r: NoticeRecord) = (cools[r.key]?.untilMs ?: Long.MIN_VALUE) > nowMs

    private fun takeBatch(): List<Pair<String, Long>>? = inFlight.also { inFlight = null }

    private fun sending(r: NoticeRecord) = inFlight?.any { it.first == r.key && it.second == r.postedAtMs } == true

    private fun dayOf(ms: Long): Long = Instant.ofEpochMilli(ms).atZone(zone()).toLocalDate().toEpochDay()

    /** Fingerprint of the notification key (the first 8 bytes of SHA-256): the key itself is not included in the count. */
    private fun fingerprint(key: String): Long {
        val d = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        var h = 0L
        for (i in 0 until 8) h = (h shl 8) or (d[i].toLong() and 0xFF)
        return h
    }

    private fun rollDay(nowMs: Long) {
        val d = dayOf(nowMs)
        if (d != surfacedDay) { surfacedDay = d; surfaced.clear() }
    }

    /**
     * The cooling of a key: [untilMs] reaches the point (calculated according to the latest judgment or failure); [verdicts] is the number of successful judgments made while the user did not process it;
     * [newerAtMs] is the time when you first see new content during the cooldown (no new content is null); [failures] is the number of consecutive failures since the last success.
     */
    private data class Cool(val untilMs: Long, val verdicts: Int, val newerAtMs: Long? = null, val failures: Int = 0)

    companion object {
        /** How long can a App wait at most to collect a batch after having the first one to be determined? */
        const val WINDOW_MS = 20_000L
        /** Each App has a maximum of several conversations (different notification keys) per day that are considered "worthy of reminder". */
        const val SURFACE_CAP_PER_APP = 10

        private const val MINUTE_MS = 60_000L
        /** The cooldown after being judged as "worthy of reminder": It has been marked, and the latest text can be seen by the user himself. */
        const val SURFACE_COOLDOWN_MS = 30 * MINUTE_MS
        /** The cooling after being judged as ignored and recorded will be extended step by step according to the number of times the user did not deal with it, and will be the last level thereafter. */
        val BACKOFF_MS: List<Long> = listOf(2 * MINUTE_MS, 5 * MINUTE_MS, 15 * MINUTE_MS, 30 * MINUTE_MS)

        /** After a key is judged as [decision] for the [verdicts] time (from 1), how long does it take to cool down before judging again. We only look at our own judgment and times, not the content of the notification. */
        fun cooldownMs(decision: TriageDecision, verdicts: Int): Long =
            if (decision == TriageDecision.Surface) SURFACE_COOLDOWN_MS
            else BACKOFF_MS[(verdicts - 1).coerceIn(0, BACKOFF_MS.lastIndex)]

        /** How long to wait after a key fails to judge for the [failures] consecutive times (from 1): use the same set of durations as ignore and write down. */
        fun failureHoldMs(failures: Int): Long = BACKOFF_MS[(failures - 1).coerceIn(0, BACKOFF_MS.lastIndex)]

        /**
         * Should I send a batch: pure functions. If it is locked, nothing will be done (no timing); if there is nothing to be determined, the budget has been exhausted, or there are tasks running, it will not be sent;
         * Otherwise, collect enough [batchMax] items or wait for the earliest one among App that is full of [windowMs] to be sent; if it does not arrive, wait until the earliest one arrives.
         * [coolingUntilMs] is the earliest time in the cooldown with new content (not null, it must be later than [nowMs]): even if it is the only one, you have to wait until then to see it.
         * Wait for the first one to arrive together with the batch.
         */
        fun decide(
            unlocked: Boolean, busy: Boolean, budgetLeft: Boolean, pending: Map<String, PendingApp>, nowMs: Long,
            windowMs: Long = WINDOW_MS, batchMax: Int = NoticeTriage.MAX_BATCH, coolingUntilMs: Long? = null,
        ): TriagePlan {
            if (!unlocked) return TriagePlan.Idle(TriagePlan.Why.Locked)
            if (pending.isEmpty() && coolingUntilMs == null) return TriagePlan.Idle(TriagePlan.Why.Nothing)
            if (!budgetLeft) return TriagePlan.Idle(TriagePlan.Why.BudgetUsedUp)
            if (busy) return TriagePlan.Idle(TriagePlan.Why.Busy)
            val ready = pending.filter { (_, p) -> p.count >= batchMax || nowMs - p.firstAtMs >= windowMs }
            ready.minByOrNull { it.value.firstAtMs }?.let { return TriagePlan.Send(it.key) }
            val windowEnd = pending.values.minOfOrNull { it.firstAtMs + windowMs }
            return TriagePlan.WaitUntil(listOfNotNull(windowEnd, coolingUntilMs).min())
        }
    }
}
