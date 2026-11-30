package com.hmx.assistant.proactive

import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.proactive.DayResult
import com.hmx.assistant.core.proactive.DigestPool
import com.hmx.assistant.core.proactive.LearnTuning
import com.hmx.assistant.core.proactive.ProactiveCall
import com.hmx.assistant.core.proactive.NoticeNotes
import com.hmx.assistant.core.proactive.NotesResult
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.job
import kotlinx.coroutines.launch

// Learning: Model calling for summary summarization and note summarization
/**
 * Summarize shared requests for the day, week, and month: approval, model building, and pause after failure are all the same as other batches. [begin] Note which one you are working on before sending the request;
 * [request] Adjust the model; [apply] Record the understood results in [pool] and return the sentence written in the log; [tried] Add one to the number of failures for this copy
 * (The model will only be counted if the reply is wrong and the reply cannot be read; it will not be counted if the reply is not connected at all).
 */
internal fun LearnRunner.sendRollup(
    scope: CoroutineScope, what: String, call: ProactiveCall, pool: DigestPool, begin: () -> Unit,
    request: suspend (ChatModel, String, java.time.ZoneId) -> DayResult, apply: (DayResult.Done) -> String, tried: () -> Unit,
) {
    val consented = consent() ?: return publish(LearnStatus.NeedsConsent)
    val built = try {
        hooks.model(call)
    } catch (e: Exception) {
        log("learn model unavailable: ${e.javaClass.simpleName}")
        failed(clock())
        return publish(LearnStatus.Waiting)
    }
    if (built == null) return publish(LearnStatus.NoModel)
    if (!consented.covers(built.target)) {
        log("$what not sent: target is not the consented one")
        return publish(LearnStatus.NeedsConsent)
    }
    val model = built.model
    val lang = language()
    val z = zone()
    begin()
    publish(LearnStatus.Sending)
    val job = scope.launch(start = CoroutineStart.LAZY) {
        val result = try {
            request(model, lang, z)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("$what request failed: ${e.javaClass.simpleName}")
            DayResult.Failed()
        }
        if (inFlight !== coroutineContext.job) return@launch
        inFlight = null
        slot.release(this@sendRollup)
        dayInFlight = null
        spanInFlight = null
        try {
            // It was cleared on the way (the sentence was replaced with a new one), and the result this time will not be written back.
            val stillOk = digestPool === pool &&
                runCatching { on() && digest() && consent() == consented && consented.covers(hooks.target()) }.getOrDefault(false)
            if (!stillOk) {
                log("$what dropped: switch or consent changed")
            } else when (result) {
                is DayResult.Done -> {
                    val summary = apply(result)
                    saveDigest(pool)
                    failures = 0
                    holdUntilMs = 0L
                    val drops = result.dropped.entries.joinToString(",") { "${it.key}=${it.value}" }
                    log("$what: $summary" + if (drops.isEmpty()) "" else ", dropped $drops")
                }
                is DayResult.Failed -> {
                    failed(clock())
                    if (!result.unreachable) tried()
                    log("$what failed: unreachable=${result.unreachable}")
                }
                DayResult.BudgetExhausted -> budgetOutDay = dayOf(clock())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("$what apply failed: ${e.javaClass.simpleName}")
            failed(clock())
            tried()
        }
        // Call the waiting judgment first (judgment first), and then see if you have anything else to send.
        slot.wakeOthers(this@sendRollup)
        evaluate()
    }
    slot.take(this)
    inFlight = job
    job.start()
}

/**
 * The first level of news summary of the day: The original text of this App notification that has not been summarized (the oldest one is sent first, and the batch has the most [LearnTuning.NOTES_BATCH_MAX] paragraphs) is given to the model to write a few sentences.
 * Agreeing, building a model, and pausing after failure are all the same as the group that summarized the topic. After this batch comes back: those who understand it will write down the sentences; if the model replies wrongly, those who don’t understand it will be considered done.
 * (The same batch will not be sent again); those that are not connected at all or canceled (lock screen, switch changed) will not be counted and will be saved for next time.
 */
internal fun LearnRunner.sendNotes(scope: CoroutineScope, packageName: String) {
    val j = journal ?: return publish(LearnStatus.Waiting)
    val pool = loadedDigest() ?: return publish(LearnStatus.StoreUnavailable)
    val consented = consent() ?: return publish(LearnStatus.NeedsConsent)
    val batch = j.pending(packageName, LearnTuning.NOTES_BATCH_MAX)
    if (batch.isEmpty()) return publish(LearnStatus.Idle)
    val built = try {
        hooks.model(ProactiveCall.Notes)
    } catch (e: Exception) {
        log("learn model unavailable: ${e.javaClass.simpleName}")
        failed(clock())
        return publish(LearnStatus.Waiting)
    }
    if (built == null) return publish(LearnStatus.NoModel)
    if (!consented.covers(built.target)) {
        log("notes not sent: target is not the consented one")
        return publish(LearnStatus.NeedsConsent)
    }
    val model = built.model
    val lang = language()
    val z = zone()
    notesApp = packageName
    publish(LearnStatus.Sending)
    val job = scope.launch(start = CoroutineStart.LAZY) {
        val result = try {
            NoticeNotes(model, lang).note(packageName, batch, z)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("notes request failed: ${e.javaClass.simpleName}")
            NotesResult.Failed()
        }
        if (inFlight !== coroutineContext.job) return@launch
        inFlight = null
        slot.release(this@sendNotes)
        notesApp = null
        try {
            // If it has been cleared on the way (the log and sentences are replaced with a new one), the results this time cannot be written back: that will bring back the cleared things.
            val stillOk = journal === j && digestPool === pool &&
                runCatching { on() && digest() && eligible(packageName) && consent() == consented && consented.covers(hooks.target()) }
                    .getOrDefault(false)
            if (!stillOk) {
                log("notes result dropped: switch, app or consent changed")
            } else when (result) {
                is NotesResult.Noted -> {
                    val before = pool.data()
                    val added = pool.add(packageName, batch, result.notes, z, clock())
                    pool.expire(dayOf(clock()))
                    // After the sentence is saved, the original text is marked as "done" and co-existed: the process is lost in the middle, the worst is to summarize the same batch again, and it will not be lost.
                    if (saveDigest(pool)) {
                        j.markNoted(batch)
                        saveJournal()
                        failures = 0
                        holdUntilMs = 0L
                        val drops = result.dropped.entries.joinToString(",") { "${it.key}=${it.value}" }
                        log("notes batch: ${batch.size} entries, $added notes" + if (drops.isEmpty()) "" else ", dropped $drops")
                    } else {
                        // The sentence was not saved: This batch is not counted as done. If the original text is still marked as "done" and saved, there will be no sentences and the original text will no longer be queued after restarting.
                        // This batch is lost forever. The sentences in the memory are also returned - if they are kept, it will be heavy to summarize this batch next time
                        restoreDigest(before)
                        failed(clock())
                        log("notes batch not kept: ${batch.size} entries, digest save failed")
                    }
                }
                is NotesResult.Failed -> {
                    failed(clock())
                    if (!result.unreachable) {
                        j.markNoted(batch)
                        saveJournal()
                    }
                    log("notes batch failed: ${batch.size} entries, unreachable=${result.unreachable}")
                }
                NotesResult.BudgetExhausted -> budgetOutDay = dayOf(clock())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("notes apply failed: ${e.javaClass.simpleName}")
            failed(clock())
        }
        // Call the waiting judgment first (judgment first), and then see if you have anything else to send.
        slot.wakeOthers(this@sendNotes)
        evaluate()
    }
    slot.take(this)
    inFlight = job
    job.start()
}
