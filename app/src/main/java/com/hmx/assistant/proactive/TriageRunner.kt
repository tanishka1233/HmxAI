package com.hmx.assistant.proactive

import com.hmx.assistant.core.proactive.NoticeInbox
import com.hmx.assistant.core.proactive.NoticeTriage
import com.hmx.assistant.core.proactive.ProactiveCall
import com.hmx.assistant.core.proactive.TargetedModel
import com.hmx.assistant.core.proactive.TriageConsent
import com.hmx.assistant.core.proactive.TriageCounts
import com.hmx.assistant.core.proactive.TriageGate
import com.hmx.assistant.core.proactive.TriageMark
import com.hmx.assistant.core.proactive.TriagePlan
import com.hmx.assistant.core.proactive.TriagePlanner
import com.hmx.assistant.core.proactive.TriageResult
import com.hmx.assistant.core.proactive.TriageTarget
import com.hmx.assistant.core.model.usage.ProactiveBudget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Everything used in the judgment and App elsewhere are given by MaxApp through lambda: nothing is touched when the judgment is turned off (service provider configuration, usage ledger).
 * [target] is the service provider and model that will be used now (no model is built, and the interface and door are checked); [model] builds the model, along with the target used to build it
 * (Read the configuration at the same time, check it for approval before sending the request); [busy] means "there is a task running".
 */
class TriageHooks(
    val target: () -> TriageTarget?,
    /** Build a model. The parameter is what kind of request to send this time (the upper limit of the reply is determined according to it). */
    val model: (ProactiveCall) -> TargetedModel?,
    val tokensToday: () -> Long,
    val callsToday: () -> Long,
    val usageVersion: () -> StateFlow<Long>,
    val busy: StateFlow<Boolean>,
)

enum class TriageStatus {
    Off,
    /** The judgment is on, but the active ability is not guarded (during complete exit): do nothing. */
    Paused,
    NoModel,
    NeedsConsent,
    /** The "Application Access" setting cannot be read: I don't know which App are not allowed to be touched, and are parked; the ones that need to be determined are kept. */
    Suspended,
    /** If you cannot connect to the model (or there is no response after the timeout), please wait for a while and try again; leave the ones to be determined. */
    Unreachable,
    Locked,
    /** There is a task running, wait for it to end. */
    Busy,
    /** It is determined that the Token has been used up today (or the request was rejected, and Token will be used): continue tomorrow. */
    TokensUsedUp,
    /** It is determined that the number of requests has been used up today: continue tomorrow. */
    CallsUsedUp,
    /** Those who have yet to be judged are waiting for this App to gather together, or the judged notifications have new content and are waiting for the cooldown point. */
    Waiting,
    Sending,
    Idle,
}

/**
 * What is given to the interface: the current status, the results of each item (press the notification button; the one corresponding to the sending time is the result this time, and the one older than the record is the result before cooling down), and several numbers.
 */
data class TriageState(
    val status: TriageStatus = TriageStatus.Off,
    val marks: Map<String, TriageMark> = emptyMap(),
    val counts: TriageCounts = TriageCounts(),
)

/**
 * Determined scheduling: run on the [ProactiveRuntime] serial coroutine and only survive during the guard period ([watch]).
 *
 * Power saving: no polling. Only read it again ([evaluate]) when the inbox has changed, the lock screen status has changed, [TriageHooks.busy] has changed, or external switches or budgets have been changed ([poke]);
 * The timer (cooling down point for approval, approved or failed notifications) is only available when unlocked. It will be canceled as soon as it is locked. When it is locked, it will be viewed after unlocking. The request being sent while locked is also cancelled, and that batch is still to be judged (not counted as a failure) and will be sent after unlocking.
 * Only one batch is sent at a time, and there is only one App in a batch. No automatic retry: The failed batch will be recorded as failed, and the period will be paused according to the number of consecutive failures. Updates during the pause period will not be sent.
 * It will not be judged until there is new content after stopping; if there is no new content, it will wait until the user clicks "Try Again" ([retryFailed]) before posting again.
 * When the budget is used up (the request is rejected, or the account book has reached the upper limit), it will be stopped quietly for the same day.
 * The results are only stored in the memory ([TriagePlanner]); the log ([log]) only records the result category and number, but does not record the notification text and reason.
 */
internal class TriageRunner(
    private val inbox: NoticeInbox,
    private val hooks: TriageHooks,
    private val on: () -> Boolean,
    private val consent: () -> TriageConsent?,
    private val budgetLimit: () -> Long,
    private val language: () -> String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val planner: TriagePlanner = TriagePlanner(),
    private val log: (String) -> Unit = {},
    /** Each App will remind you of up to a few different sessions per day (varying with the aggressiveness). */
    private val surfaceCap: () -> Int = { TriagePlanner.SURFACE_CAP_PER_APP },
    /** "Application access" cannot be read: it is stopped and no request is sent; the ones to be judged are still kept, and the judgment is continued after it can be read. */
    private val suspended: () -> Boolean = { false },
    /** The request bit shared with induction (only one background request is sent at a time); if you don't give it, you will have one for yourself. */
    private val slot: RequestSlot = RequestSlot(),
) {
    private val mutable = MutableStateFlow(TriageState())
    val state: StateFlow<TriageState> = mutable.asStateFlow()

    private var host: CoroutineScope? = null
    private var readLocked: () -> Boolean = { true }
    private var timer: Job? = null
    private var inFlight: Job? = null

    /**
     * When the model cannot be connected (the network is unreachable or the agent is unreachable), or when it is connected but there is no response until it times out, the entire process will stop for a while, not just the few notifications in this batch: this has nothing to do with the content of the notification.
     * If you only cool down by session, each new session will be connected again (new sessions are not included in the cooldown). If there are too many sessions, the connection will be reconnected and the number of requests will be wasted.
     * The longer the pause is, the longer it fails to connect several times in a row ([TriagePlanner.failureHoldMs]). They are all cleared if they are classified into a batch, the user clicks retry, changes the service provider or model, and restarts monitoring.
     * The batch that is not connected is still to be judged and is not considered a failure; the batch that times out is considered a failure (it may be a problem with this batch itself, and it is not automatically resent, and the user can try again manually).
     */
    private var unreachable = 0
    private var unreachableUntilMs = 0L
    /** Which model of which company was used when stopping? If you change it, it will not stop. Recognize by service provider id and model name (same as agreed), do not look at the display name, do not compare objects. */
    private var unreachableTarget: TriageConsent? = null

    private fun reachableAgain() {
        unreachable = 0
        unreachableUntilMs = 0L
        unreachableTarget = null
    }

    /** Test to see if the timing (batch batching or cooling to point) is on. */
    internal val timerActive: Boolean get() = timer?.isActive == true
    internal val requestActive: Boolean get() = inFlight?.isActive == true

    /**
     * It keeps running during the watch; when it is canceled (it will not be canceled until the screen is locked, it will be canceled only after turning off the function or completely exiting), the timing and request will be canceled, and the batch being sent is still pending.
     * [readLocked] Read the lock screen status from the system each time (also read it once before sending the request, not just the old value of [locked].
     */
    suspend fun watch(locked: StateFlow<Boolean>, readLocked: () -> Boolean) {
        var mine: CoroutineScope? = null
        try {
            coroutineScope {
                mine = this
                // What was left behind by the last guard (who may not have finished yet) does not count: that batch remains to be judged
                timer?.cancel()
                timer = null
                inFlight?.cancel()
                inFlight = null
                slot.release(this@TriageRunner)
                planner.abort()
                // Restart guarding (turn the switch off and on, return to the front desk): What stopped last time due to failure to connect does not continue.
                reachableAgain()
                host = this
                slot.listen(this@TriageRunner) { evaluate() }
                this@TriageRunner.readLocked = readLocked
                launch { inbox.state.collect { evaluate() } }
                launch { locked.collect { evaluate() } }
                launch { hooks.busy.collect { evaluate() } }
                awaitCancellation()
            }
        } finally {
            // When you stop and immediately start guarding again, the new one may have taken over: only take care of your own.
            if (host === mine) {
                host = null
                timer = null
                inFlight = null
                planner.abort()
                publish(if (on()) TriageStatus.Paused else TriageStatus.Off)
                slot.unlisten(this)
                slot.release(this)
                slot.wakeOthers(this)
            }
        }
    }

    /** Switches, consents, budgets, etc. have changed: look again. To be adjusted in the serial coroutine. */
    fun poke() {
        if (host != null) evaluate() else publish(if (on()) TriageStatus.Paused else TriageStatus.Off)
    }

    /**
     * App that will no longer be received (disabled in "Application Access"): the batch that is being sent will be canceled (still pending; the record will then be removed from the inbox and will no longer be sent),
     * Watch it again. To increase the serial coroutine, after removing the record from the inbox.
     */
    fun dropApps(keep: (String) -> Boolean) {
        val pkg = planner.inFlightApp ?: return
        if (keep(pkg)) return
        stopRequest()
        poke()
    }

    /** "If it fails, try again": Click once to try one more time. To be adjusted in the serial coroutine. */
    fun retryFailed() {
        planner.retryFailed(clock())
        // The user is waiting for the result: If the connection cannot be connected and it stops, it will not stop. Try again immediately.
        reachableAgain()
        poke()
    }

    /** The user changed the budget: the request that was rejected today is no longer recognized, and the budget is recalculated according to the ledger. */
    fun budgetChanged() {
        planner.clearBudgetLatch()
        poke()
    }

    /** When the active ability is turned off: the results are cleared together (live and die together with the inbox). */
    fun clear() {
        stopRequest()
        timer?.cancel()
        timer = null
        planner.clear()
        publish(if (on()) TriageStatus.Paused else TriageStatus.Off)
    }

    /**
     * Take a look at what to do now. The external tools used (model configuration, usage ledger) cannot bring down the watcher even if they throw an exception (it is in the same job as the lock screen watcher):
     * Make a note of the category and treat it as if you are doing nothing this time.
     */
    private fun evaluate() {
        try {
            evaluateOrThrow()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("triage evaluate failed: ${e.javaClass.simpleName}")
            // A batch has been opened, but the request has not been sent out: count this batch as a failure to avoid being stuck in "Sending" all the time.
            if (inFlight == null && planner.inFlightNow) planner.fail(clock())
            // The request that is already being sent does not move: reading the configuration error does not mean that it should be stopped (stopping it has already paid for it, and you have to send it again). Only no new ones will be posted this time.
            // But only leave it when the screen is really not locked: the lock screen status cannot be read, or it is locked, or it is still stopped - it is a hard rule not to lock the screen
            val unlocked = try { !readLocked() } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
            if (inFlight != null && unlocked) publish(TriageStatus.Sending) else stopAndPublish(TriageStatus.Idle)
        }
    }

    private fun evaluateOrThrow() {
        val scope = host ?: return
        timer?.cancel()
        timer = null
        val now = clock()
        planner.sync(inbox.state.value, now)
        if (!on()) return stopAndPublish(TriageStatus.Off)
        if (suspended()) return stopAndPublish(TriageStatus.Suspended)
        if (readLocked()) return stopAndPublish(TriageStatus.Locked)
        when (TriageGate.of(true, consent(), hooks.target())) {
            TriageGate.NoModel -> return stopAndPublish(TriageStatus.NoModel)
            TriageGate.NeedsConsent -> return stopAndPublish(TriageStatus.NeedsConsent)
            else -> {}
        }
        // Unable to connect to the model, it is stopped: check again when the time is reached (the clock has been set back, and the remaining levels longer than the longest level are not counted; if the service provider or model has been changed, it will not stop)
        if (unreachable > 0 && unreachableTarget?.covers(hooks.target()) != true) reachableAgain()
        val offlineFor = unreachableUntilMs - now
        if (unreachable > 0 && offlineFor > 0 && offlineFor <= TriagePlanner.BACKOFF_MS.last()) {
            timer = scope.launch {
                delay(offlineFor)
                timer = null
                evaluate()
            }
            return publish(TriageStatus.Unreachable)
        }
        when (val plan = planner.plan(unlocked = true, busy = hooks.busy.value, budgetLeft = budgetLeft(), nowMs = now)) {
            // Summarize what is being sent over there: wait for it to finish sending out (it will ask this person to read it again after sending it out)
            is TriagePlan.Send -> if (slot.heldByOther(this)) publish(TriageStatus.Waiting) else send(scope, plan.packageName)
            is TriagePlan.WaitUntil -> {
                timer = scope.launch {
                    delay((plan.atMs - now).coerceAtLeast(0))
                    timer = null
                    evaluate()
                }
                publish(TriageStatus.Waiting)
            }
            is TriagePlan.Idle -> publish(when (plan.why) {
                TriagePlan.Why.Locked -> TriageStatus.Locked
                TriagePlan.Why.Nothing -> TriageStatus.Idle
                TriagePlan.Why.BudgetUsedUp -> budgetStatus()
                TriagePlan.Why.Busy -> TriageStatus.Busy
                TriagePlan.Why.InFlight -> TriageStatus.Sending
            })
        }
    }

    private fun send(scope: CoroutineScope, packageName: String) {
        val items = planner.begin(packageName)
        if (items.isEmpty()) return publish(TriageStatus.Idle)
        // The consent is given to this model of this family: check it again against the target used to build the model, and check it again when you come back.
        val consented = consent()
        // The model building (to be decrypted Key) failed and the calculation of this batch failed. Otherwise, every time one comes, another error will occur.
        val built = try {
            hooks.model(ProactiveCall.Triage)
        } catch (e: Exception) {
            planner.fail(clock())
            log("triage model unavailable: ${e.javaClass.simpleName}")
            return publish(TriageStatus.Idle)
        }
        if (built == null || consented == null) {
            planner.abort()
            return publish(TriageStatus.NoModel)
        }
        // The configuration may have changed after checking at the door: if the model used to build the model is not the one approved, it will not be posted (still pending judgment, waiting for the user to reconfirm)
        if (!consented.covers(built.target)) {
            planner.abort()
            log("triage not sent: target is not the consented one")
            return publish(TriageStatus.NeedsConsent)
        }
        val model = built.model
        val lang = language()
        publish(TriageStatus.Sending)
        // Write down the job first and then start running: compare it with inFlight in the request body
        val job = scope.launch(start = CoroutineStart.LAZY) {
            // Throwing it here will bring down the whole guard (lock screen, summary are all included): if there is an accident while reading the reply, only this batch of failures will be counted.
            val result = try {
                NoticeTriage(model, lang).triage(items)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("triage request failed: ${e.javaClass.simpleName}")
                TriageResult.Failed()
            }
            // It is no longer the one being shipped (it was cancelled, but the model is still back; a new batch may have been shipped): nothing moves
            if (inFlight !== coroutineContext.job) return@launch
            inFlight = null
            slot.release(this@TriageRunner)
            // The same is true when using results: if something unexpected happens, treat the batch as a failure.
            try {
                val now = clock()
                planner.sync(inbox.state.value, now)
                val stillConsented = runCatching { on() && consent() == consented && consented.covers(hooks.target()) }.getOrDefault(false)
                if (!stillConsented) {
                    planner.abort()
                    log("triage result dropped: consent or switch changed")
                } else when (result) {
                    is TriageResult.Judged -> {
                        planner.surfaceCap = surfaceCap()
                        planner.finish(result.verdicts, now)
                        reachableAgain()
                    }
                    is TriageResult.Failed -> {
                        // Not connected: It has nothing to do with the content of this batch. This batch is still to be judged. Other failures will be recorded in this batch
                        if (result.unreachable) planner.abort() else planner.fail(now)
                        // Not connected, or no response after timeout: wait for a while and try again (see unreachable)
                        if (result.unreachable || result.unanswered) {
                            unreachable++
                            unreachableUntilMs = now + TriagePlanner.failureHoldMs(unreachable)
                            unreachableTarget = TriageConsent.of(built.target)
                        }
                    }
                    TriageResult.BudgetExhausted -> planner.budgetExhausted(now)
                }
                // Please indicate what kind of failure it is (not connected/can’t read the reply). There are only these few words and no content.
                val why = (result as? TriageResult.Failed)
                    ?.let { if (it.unreachable) " unreachable" else if (it.unanswered) " unanswered" else if (it.unreadable) " unreadable" else "" }.orEmpty()
                log("triage batch: ${result.javaClass.simpleName}$why, ${items.size} items")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("triage apply failed: ${e.javaClass.simpleName}")
                if (planner.inFlightNow) planner.fail(clock())
            }
            // First check whether you have anything to send (judgment first), and then call the waiting summary
            evaluate()
            slot.wakeOthers(this@TriageRunner)
        }
        slot.take(this)
        inFlight = job
        job.start()
    }

    /** Determine whether the portion ([ProactiveBudget.TRIAGE_SHARE_PERCENT]%) is still there; the rest of the entire portion is reserved for other uses of the active ability. */
    private fun budgetLeft(): Boolean = triageExhausted() == null

    private fun triageExhausted(): ProactiveBudget.Limit? =
        ProactiveBudget.triageExhausted(hooks.tokensToday(), hooks.callsToday(), budgetLimit())

    /**
     * Which item is the reason for the stop? First, check which portion is used; which portion is still there but was rejected when requesting (remember that day, the entire portion was used for other purposes). Determine which item of the entire portion has been used;
     * I can't even see it (the ledger hasn't kept up yet) and it's calculated by Token.
     */
    private fun budgetStatus(): TriageStatus {
        val limit = triageExhausted()
            ?: ProactiveBudget.exhausted(hooks.tokensToday(), hooks.callsToday(), budgetLimit())
            ?: ProactiveBudget.Limit.Tokens
        return if (limit == ProactiveBudget.Limit.Calls) TriageStatus.CallsUsedUp else TriageStatus.TokensUsedUp
    }

    /** Cancel the request being sent (lock the screen, turn it off, change the service provider): that batch is still to be determined. */
    private fun stopRequest() {
        val job = inFlight ?: return
        inFlight = null
        job.cancel()
        planner.abort()
        log("triage request cancelled")
        slot.release(this)
        slot.wakeOthers(this)
    }

    private fun stopAndPublish(status: TriageStatus) {
        stopRequest()
        publish(status)
    }

    private fun publish(status: TriageStatus) {
        mutable.value = TriageState(status, planner.marks(), planner.counts())
    }
}
