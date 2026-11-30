package com.hmx.assistant.proactive

import com.hmx.assistant.core.proactive.ContactDrop
import com.hmx.assistant.core.proactive.ExistingTopic
import com.hmx.assistant.core.proactive.LearnDrop
import com.hmx.assistant.core.proactive.LearnResult
import com.hmx.assistant.core.proactive.LearnTuning
import com.hmx.assistant.core.proactive.ProactiveCall
import com.hmx.assistant.core.proactive.NoticeLearn
import com.hmx.assistant.core.proactive.TopicPool
import com.hmx.assistant.core.proactive.TriageGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

// Learning: Refining and calling a batch of notifications and implementing the results
internal fun LearnRunner.evaluate() {
    try {
        evaluateOrThrow()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Errors in external things (model configuration, usage ledger) cannot bring down the guard (in the same job as lock screen and judgment)
        log("learn evaluate failed: ${e.javaClass.simpleName}")
        // A batch has been opened, but the request has not been sent: the error is something outside, not this batch, keep it, wait for a while and send it again
        if (inFlight == null && buffer.sending().isNotEmpty()) keepBatch(clock())
        // The request that is already being sent does not move: reading the configuration error does not mean that it should be stopped (stopping it has already paid for it, and you have to send it again). Only no new ones will be posted this time.
        // But only leave it when the screen is really not locked: the lock screen status cannot be read, or it is locked, or it is still stopped - it is a hard rule not to lock the screen
        if (inFlight != null && unlockedForSure()) publish(LearnStatus.Sending) else stopAndPublish(LearnStatus.Idle)
    }
}

/** The lock screen status can be read and it is unlocked. Those that cannot be read are not counted. */
internal fun LearnRunner.unlockedForSure(): Boolean =
    try { !readLocked() } catch (e: CancellationException) { throw e } catch (e: Exception) { false }

internal fun LearnRunner.evaluateOrThrow() {
    val scope = host ?: return
    if (!on()) return stopAndPublish(LearnStatus.Off)
    if (suspended()) return stopAndPublish(LearnStatus.Suspended)
    if (readLocked()) return stopAndPublish(LearnStatus.Locked)
    when (TriageGate.of(true, consent(), hooks.target())) {
        TriageGate.NoModel -> return stopAndPublish(LearnStatus.NoModel)
        TriageGate.NeedsConsent -> return stopAndPublish(LearnStatus.NeedsConsent)
        else -> {}
    }
    if (inFlight != null) return publish(LearnStatus.Sending)
    // Summarize the things that were not saved last time: make up for it every time (you don’t have to wait until there is another summarization to do)
    if (digestUnsaved) digestPool?.let(::saveDigest)
    // When "News Summary of the Day" is turned on, the notification log that has not yet been summarized by segments will also be to-do on the day when the summary of the day should be done.
    val notesPending = digest() && (loadedJournal()?.pendingCount ?: 0) > 0
    val now = clock()
    val dayDue = dayToDigest(now)
    // Weekly and monthly summaries are ranked behind the day's summaries: if there is a day that should be done, do that day first.
    val spanDue = if (dayDue == null) spanToDigest(now) else null
    if (buffer.pendingCount == 0 && !notesPending && dayDue == null && spanDue == null) return publish(LearnStatus.Idle)
    if (hooks.busy.value) return publish(LearnStatus.Busy)
    if (!budgetLeft(now)) return publish(LearnStatus.BudgetUsedUp)
    if (held(now)) return publish(LearnStatus.Waiting)
    // Determine which side is sending: wait until it finishes sending (it will ask this side to read it again). Only one background request for active capabilities is sent at a time.
    if (slot.heldByOther(this)) return publish(LearnStatus.Waiting)
    // The group that summarizes the topics first; those that are not due, then look at the segmented summarization to see if there are any that are due. Only send one request at a time
    buffer.due(now, eligible)?.let { return send(scope, it) }
    // The summary is still not saved (it was just added once): Requests for segments, days, weeks, and months will not be sent (see digestUnsaved)
    if (digestUnsaved && (notesPending || dayDue != null || spanDue != null)) return publish(LearnStatus.StoreUnavailable)
    if (notesPending) {
        journal?.due(now, eligible, LearnTuning.NOTES_DUE_COUNT, LearnTuning.NOTES_DUE_AGE_MS)?.let { return sendNotes(scope, it) }
    }
    dayDue?.let { (day, partial) -> return sendDay(scope, day, partial) }
    spanDue?.let { (kind, start, partial) -> return sendSpan(scope, kind, start, partial) }
    publish(LearnStatus.Waiting)
}

internal fun LearnRunner.send(scope: CoroutineScope, packageName: String) {
    val p = loadedPool() ?: return publish(LearnStatus.StoreUnavailable)
    val consented = consent() ?: return publish(LearnStatus.NeedsConsent)
    val events = buffer.begin(packageName)
    if (events.isEmpty()) return publish(LearnStatus.Idle)
    val built = try {
        hooks.model(ProactiveCall.Learn)
    } catch (e: Exception) {
        // There was an error in building the model (to decrypt Key): it is not a problem with this batch, keep it; stop for a while and try again, so as not to make another error every time.
        log("learn model unavailable: ${e.javaClass.simpleName}")
        keepBatch(clock())
        return publish(LearnStatus.Waiting)
    }
    if (built == null) {
        buffer.abort()
        return publish(LearnStatus.NoModel)
    }
    // After checking at the door, the configuration may have changed: if the model used to build the model is not the one approved, it will not be published (the event will be kept)
    if (!consented.covers(built.target)) {
        buffer.abort()
        log("learn not sent: target is not the consented one")
        return publish(LearnStatus.NeedsConsent)
    }
    val model = built.model
    val now = clock()
    // The topic shown to the model corresponds to the t1... in its reply one-to-one; if it is deleted during the request, it will be discarded when used.
    val allowSensitive = sensitive()
    // This one App has been confirmed by itself and is ranked first: it is probably still promoting those topics, and it can only be quoted if the model can see it.
    val shown = p.strongest(now, includeSensitive = allowSensitive, packageName = packageName).map { ExistingTopic(it.id, it.kind, it.label) }
    // If the contact cannot be read out, do not ask for the model (if you give it, it will not be saved)
    val contactsOn = loadedContacts() != null
    val lang = language()
    bump(packageName) { it.copy(batches = it.batches + 1) }
    publish(LearnStatus.Sending)
    // Write down the job first and then start running: compare it with inFlight in the request body
    val job = scope.launch(start = CoroutineStart.LAZY) {
        // Throwing it here will bring down the entire guard (the lock screen and judgment are all included): if there is an accident while reading the reply, only this batch of failures will be counted.
        val result = try {
            NoticeLearn(model, lang, allowSensitive, contactsOn).learn(packageName, events, shown)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("learn request failed: ${e.javaClass.simpleName}")
            LearnResult.Failed()
        }
        // It is no longer the one being shipped (it was cancelled, but the model is still back; a new batch may have been shipped): nothing moves
        if (inFlight !== coroutineContext.job) return@launch
        inFlight = null
        slot.release(this@send)
        // The same is true when using results: if something unexpected happens, treat the batch as a failure.
        try {
            val stillOk = runCatching { on() && eligible(packageName) && consent() == consented && consented.covers(hooks.target()) }
                .getOrDefault(false)
            if (!stillOk) {
                buffer.abort()
                log("learn result dropped: switch, app or consent changed")
            } else when (result) {
                is LearnResult.Learned -> {
                    applyResult(p, packageName, result)
                    failures = 0
                    holdUntilMs = 0L
                }
                is LearnResult.Failed -> if (result.unreachable) keepBatch(clock()) else dropBatch(clock())
                LearnResult.BudgetExhausted -> {
                    buffer.abort()
                    budgetOutDay = dayOf(clock())
                }
            }
            val drops = (result as? LearnResult.Learned)?.dropped.orEmpty().entries.joinToString(",") { "${it.key}=${it.value}" }
            val why = (result as? LearnResult.Failed)?.let { if (it.unreachable) " unreachable" else if (it.unreadable) " unreadable" else "" }.orEmpty()
            log("learn batch: ${result.javaClass.simpleName}$why, ${events.size} events" + if (drops.isEmpty()) "" else ", dropped $drops")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("learn apply failed: ${e.javaClass.simpleName}")
            if (buffer.sending().isNotEmpty()) dropBatch(clock())
        }
        // Call the waiting judgment first (judgment first), and then see if you have anything else to send.
        slot.wakeOthers(this@send)
        evaluate()
    }
    slot.take(this)
    inFlight = job
    job.start()
}

/** Use the results of the previous batch: The results of this batch are used now (the clicks and crosses may have arrived after they were sent out). There is no hanging point in the middle. */
internal fun LearnRunner.applyResult(p: TopicPool, packageName: String, result: LearnResult.Learned) {
    val events = buffer.sending()
    val now = clock()
    // Sensitive categories are counted according to the switch at the moment of use: those that are turned off during the request, and those marked as sensitive will not be accepted this time.
    val applied = p.apply(packageName, events, result.signals, now, zone(), allowSensitive = sensitive())
    // Save topics first, then contacts: When the topics connected to the contacts are placed, they must already be in the topic pool (if the process disappears midway, there will be no links pointing to empty spaces)
    save(p)
    // Contact: The identity requires a title, which must be calculated before finish clears the title.
    val contactDropped = HashMap(result.contactDropped)
    var contactsAccepted = 0
    val c = loadedContacts()
    if (c == null) {
        if (result.contacts.isNotEmpty()) contactDropped[ContactDrop.Off] = (contactDropped[ContactDrop.Off] ?: 0) + result.contacts.size
    } else {
        val r = c.apply(events, result.contacts, applied.byEvent, now, zone(), allowSensitive = sensitive())
        r.dropped.forEach { (k, v) -> contactDropped[k] = (contactDropped[k] ?: 0) + v }
        contactsAccepted = r.accepted
        if (c.maintain(now, p.all().map { it.id }.toSet()) || r.changed) saveContacts(c)
    }
    buffer.finish(applied.byEvent.mapKeys { (i, _) -> events[i].seq })
    lastDistilledAtMs = now
    bump(packageName) { f ->
        val dropped = HashMap(f.dropped)
        result.dropped.forEach { (k, v) -> dropped[k] = (dropped[k] ?: 0) + v }
        // Items that have been verified but are confiscated from the pool (topics were deleted during the request, sensitive categories were closed during the request) are also considered discarded.
        if (applied.missing > 0) dropped[LearnDrop.NotApplied] = (dropped[LearnDrop.NotApplied] ?: 0) + applied.missing
        if (applied.blocked > 0) dropped[LearnDrop.Blocked] = (dropped[LearnDrop.Blocked] ?: 0) + applied.blocked
        val cd = HashMap(f.contactDropped)
        contactDropped.forEach { (k, v) -> cd[k] = (cd[k] ?: 0) + v }
        f.copy(
            distilled = f.distilled + events.size, accepted = f.accepted + applied.applied, dropped = dropped,
            contactsAccepted = f.contactsAccepted + contactsAccepted, contactDropped = cd,
        )
    }
}

/** If this batch is not summarized, throw it away; record it as a failure, stop for a while, and then send the next batch. */
internal fun LearnRunner.dropBatch(now: Long) {
    val pkg = buffer.sending().firstOrNull()?.packageName
    // Stop first and then move the buffer: once the buffer changes, you will watch it again, and it must be stopped at that time.
    failed(now)
    buffer.fail()
    if (pkg != null) bump(pkg) { it.copy(failed = it.failed + 1) }
}

/** This batch was not shipped, but it was not the problem (the model was not connected, the model was built incorrectly): it is reserved for summary; also record a failure, stop for a while and then publish again. */
internal fun LearnRunner.keepBatch(now: Long) {
    val pkg = buffer.sending().firstOrNull()?.packageName
    failed(now)
    buffer.abort()
    if (pkg != null) bump(pkg) { it.copy(failed = it.failed + 1) }
}

internal fun LearnRunner.failed(now: Long) {
    failures++
    holdUntilMs = now + LearnTuning.failureHoldMs(failures)
}

/** The previous batch was not summarized and is still pending. The clocks that have been set back (the remaining levels are longer than the longest level) do not count. */
internal fun LearnRunner.held(now: Long): Boolean =
    failures > 0 && now < holdUntilMs && holdUntilMs - now <= LearnTuning.FAILURE_HOLD_MS.last()
