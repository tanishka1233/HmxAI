package com.hmx.assistant.core.agent

import com.hmx.assistant.core.model.TokenEstimate
import com.hmx.assistant.core.run.trace.RunTrace
import com.hmx.assistant.core.action.ConfirmDecision
import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.ModelNeed
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.model.StreamingChatModel
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.model.Usage
import com.hmx.assistant.core.net.RateLimitGovernor
import com.hmx.assistant.core.run.record.Redactor
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.tool.ToolDispatcher
import com.hmx.assistant.core.tool.parseArgs
import kotlinx.coroutines.CancellationException
import com.hmx.assistant.core.model.usage.ConversationMeter
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * One model call: the history is only appended, and it is compressed only once when the trigger point is estimated to be exceeded ([ContextCompressor], the complete history does not move). If the main model fails temporarily, press [retry] to retry. If the context is too long, press harder and send again.
 * lightSteps Press [router] when opening to divide the work between large and small models (lightweight models do not retry if there is an error, this step directly changes to the main model). Each mission starts with [reset].
 *
 * Both the main model and the lightweight model can be a model group ([ModelPool]): select one according to member capabilities and strategies in one call, if failed, press [FailoverPolicy] to change to the next one;
 * Each member has a copy of the compression status and usage anchor point. When changing members, use [viewFor] to remove the private data of other models.
 */
internal class ModelCaller(
    private val model: ChatModel,
    private val tools: ToolDispatcher,
    private val router: ModelRouter?,
    private val flags: SpeedFlags,
    private val retry: RetryPolicy,
    private val emit: (RunEvent) -> Unit,
    private val now: () -> Long,
    private val autonomous: Boolean = false,
    private val trace: RunTrace? = null,
    /** Backup of the main model (Project 3): If this step of the main model fails and [Failover] says to change, it will take over in sequence; by default, it will behave the same as before. */
    private val fallbacks: List<ChatModel> = emptyList(),
    /** The service provider ID parallel to the main model chain is used to determine whether the daily budget is suitable for backup. */
    private val chainProviderIds: List<String?> = emptyList(),
) {
    /** Each model has a copy of the compression state: its own context, its own history, and the compression of the lightweight model does not involve the request prefix of the main model. */
    private val compressors = java.util.IdentityHashMap<ChatModel, ContextCompressor>()
    private fun compressorFor(m: ChatModel) =
        compressors.getOrPut(m) { ContextCompressor(tools.index, structured = flags.structuredCompaction,
            diffScreens = tools.inlineScreen, triggerOverride = m.capabilities.compactionTriggerTokens,
            foldEvery = m.capabilities.compactionEveryRounds) }
    private val compactions = java.util.IdentityHashMap<ChatModel, CompactionState>()
    /** The time that has elapsed for retry in this task (facing [RetryPolicy.taskWaitBudgetMs]). */
    private var taskRetryWaitMs = 0L

    /** Main model chain: [model] plus backup. After switching over, use it for the rest of this task (the same as deactivating the lightweight model), [reset] and return to the main model. */
    private val chain: List<ChatModel> = listOf(model) + fallbacks
    private var chainIndex = 0

    /** The initial errors of the main model in this task, and the first errors made by the models on each chain (when the entire chain fails, use MK-1 Batch 2); [reset] Clear. */
    private var headError: ModelError? = null
    private val trialLog = ArrayList<Pair<Int, ModelError>>()

    /** The model actually used in the latest main model call: it is the backup after switching to backup; [routed] is used for accounting. */
    var lastMainUsed: ChatModel = model
        private set

    /** The system prompt word for this task: Press the same tool list sent to the model when starting work ([SystemPrompt.assemble]), and it remains unchanged within the task. */
    var systemPrompt: String = ""

    /** Plug-in prompt word hook: The assembled system prompt word is sent before the model; when it is null, it is sent as it is. */
    var promptTransform: (suspend (String) -> String)? = null

    /** The time it took for the most recent call to succeed before the request (failed request, backoff, member change); starting from the first actual request. */
    var lastRetryWaitMs = 0L
        private set

    /** Each reply that has been entered into the history is given by which model (according to the message identity); when changing models, click it to remove the private data of other models. Those that are not recorded (those that were in the history before the mission started) are regarded as given by the main model. */
    private val producers = java.util.IdentityHashMap<Message, ChatModel>()

    /** The reply with the actual usage (by message identity) and the model giving it, is the anchor point for the size of the request ([UsageMeter]); cleared after compression rewrite prefix. */
    private val anchors = java.util.IdentityHashMap<Message, Pair<ChatModel, UsageMeter.Anchor>>()
    /** The fixed cost estimate of the latest request for each model; when the reply is entered into the history, it will be recorded in the anchor point together with the usage. */
    private val lastOverhead = java.util.IdentityHashMap<ChatModel, Int>()

    /**
     * The fixed surface (system prompt + tool definitions) is rescanned only when it changes: within one tool offer it is
     * the same megabytes of text at every step and retry, and the scan used to run again on each attempt.
     */
    private var fixedPrompt: String? = null
    private var fixedSpecs: List<ToolSpec>? = null
    private var fixedTokens = 0

    /** Full scans actually performed; test evidence that the fixed surface is reused instead of recomputed per attempt. */
    internal var overheadScans = 0
        private set

    private fun fixedOverhead(specs: List<ToolSpec>): Int {
        val prompt = systemPrompt
        if (prompt === fixedPrompt && specs === fixedSpecs) return fixedTokens
        var total = TokenEstimate.of(prompt)
        for (s in specs) total += TokenEstimate.of(s.name + s.description + s.parametersJsonSchema)
        fixedPrompt = prompt
        fixedSpecs = specs
        fixedTokens = total
        overheadScans++
        return total
    }

    fun reset(prompt: String) {
        systemPrompt = prompt
        compactions.clear()
        taskRetryWaitMs = 0
        chainIndex = 0
        headError = null
        trialLog.clear()
        lastMainUsed = model
        compressors.values.forEach { it.forget() }
        producers.clear()
        anchors.clear()
        lastOverhead.clear()
        fixedPrompt = null
        fixedSpecs = null
        fixedTokens = 0
        overheadScans = 0
    }

    /** The reply is entered into the history: record which model gave it; if there is a real usage, record it as the anchor point of the context size. */
    fun noteReply(m: Message, used: ChatModel, usage: Usage?) {
        if (m.role == Role.Assistant) producers[m] = used
        val overhead = lastOverhead[used]
        if (usage != null && overhead != null) anchors[m] = used to UsageMeter.Anchor(usage, overhead)
    }

    /** How big is the entire request sent to [using]: The most recent reply it gave with real usage is used as the anchor point. If not, the full amount is estimated (see [UsageMeter]). */
    private fun requestTokens(messages: List<Message>, using: ChatModel, overhead: Int, scale: Double): Int =
        UsageMeter.of(messages, overhead, scale) { m -> anchors[m]?.takeIf { it.first === using }?.second }

    /** Is the division of labor working in this task: the switch is turned on, the lightweight model can accept mobile phone steps, and it is not deactivated due to unrecoverable errors. */
    private val routing: Boolean get() = flags.lightSteps && router?.active == true

    /** Once the division of labor is enabled, record the model and role of each call in the running record (also record it after deactivation, for easy comparison). */
    val recordRoles: Boolean get() = flags.lightSteps && router != null

    fun roleOf(m: ChatModel) = if (router?.isLight(m) == true) ROLE_LIGHT else ROLE_MAIN

    /** Which model group the member used for this call belongs to; a single model is null. Fallback to the main pool when the subtask does not have router. */
    fun groupOf(m: ChatModel): String? {
        router?.groupOf(m)?.let { return it }
        val mainPool = model.asPool()
        return if (mainPool === m || mainPool.owns(m)) mainPool.groupName else null
    }

    /**
     * Press [router] to select the model. The lightweight model has an error, the tool has not been adjusted (the reply without calling is the final answer, only given by the main model), or it is necessary to give up, confirm, take over, question, or do irreversible things.
     * Its reply is not executed (note the usage as [ROLE_LIGHT_REJECTED]. In this step, the main model is changed. Before changing the question, use [restarted] to report the new question time.
     * Returns the response and the actual model used.
     */
    suspend fun routed(
        history: List<Message>, specs: List<ToolSpec>, track: StepTrack, step: Int, restarted: (Long) -> Unit,
        onText: ((String) -> Unit)? = null,
    ): Pair<ModelReply, ChatModel> {
        val r = router?.takeIf { routing } ?: return askRouted(history, specs, step, onText = onText)
        val picked = r.pick(track.context(step, history.any { m -> m.parts.any { it is Part.Image } }).copy(userSpoke = userSpokeSinceReply(history)))
        if (!r.isLight(picked)) return askRouted(history, specs, step, onText = onText)
        // The context of a lightweight model may be smaller: it is reported to be too long, and how much it is folded at that time does not affect the main model (the compression status is recorded separately by model)
        val asked = now()
        val light = try {
            complete(history, specs, picked.asPool(), RetryPolicy.NONE, step, onText)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ModelError.TaskBudgetExceeded) {
            // The entire run shares a single budget; after a lightweight failure, the main model cannot be re-interrogated.
            throw e
        } catch (e: Exception) {
            // Key, the quota, the model name, and the request itself are incorrect, and it is useless to try again: the remaining steps of this task use the main model
            if (e is ModelError.Auth || e is ModelError.IllegalHeader || e is ModelError.QuotaExceeded || e is ModelError.DailyBudgetExceeded || e is ModelError.ModelNotFound ||
                e is ModelError.ModelNotAvailable || e is ModelError.ToolsUnsupported || e is ModelError.FreeUsageLimit ||
                e is ModelError.OpenCodeCredentialFailed || e is ModelError.OpenCodeServerFailed ||
                e is ModelError.ChatGptLimitReached || e is ModelError.ChatGptNotEligible || e is ModelError.SignInExpired || e is ModelError.AccountPlanNotAllowed ||
                e is ModelError.GroupUnavailable || e is ModelError.GroupExhausted ||
                (e is ModelError.Server && e.status in 400..499)) r.disable()
            null
        }
        val first = light?.first?.parts?.firstActionCall()
        if (light != null && first != null && !needsMain(first)) return light
        r.noteTrouble()
        val reply = light?.first
        val used = light?.second
        val text = reply?.parts?.filterIsInstance<Part.Text>()?.joinToString("") { it.text }?.trim().orEmpty()
        emit(RunEvent.ModelReply(
            now(), step, RunEvent.clip(Redactor.text(text)), first?.name, first?.let { Redactor.args(tools.verb(it.name), it.argsJson, secretField = true) },
            reply?.usage?.inputTokens, reply?.usage?.outputTokens,
            reply?.usage?.takeIf { it.cacheReported }?.cachedInputTokens, now() - asked,
            used?.name ?: picked.name, ROLE_LIGHT_REJECTED, group = r.groupOf(picked),
        ))
        emit(RunEvent.State(now(), "light_to_main", first?.name ?: if (light == null) "light_error" else "no_tool"))
        onText?.invoke("")
        restarted(now())
        return askRouted(history, specs, step, onText = onText)
    }

    /** The last model reply is followed by the user's own words (interjection, see [Author.User]); the opening sentence is before the first reply and does not count. */
    private fun userSpokeSinceReply(history: List<Message>): Boolean {
        val last = history.indexOfLast { it.role == Role.Assistant }
        return last >= 0 && (last + 1 until history.size).any { history[it].author == Author.User }
    }

    private fun needsMain(call: Part.ToolCall): Boolean =
        ModelRouter.mainOnly(call.name, tools.verb(call.name)) ||
            (!autonomous && ConfirmDecision.mayBeIrreversible(tools, call.name, parseArgs(call.argsJson)))

    /**
     * Question [using](the default main model): What is sent is a compressed copy of the history ([viewFor) shown to it.
     * When asking the main model, go to the main model chain: [complete] give up (retries are exhausted or cannot be retried) and [Failover] says change, just change the chain and ask the next one;
     * If the chain runs out, or [Failover] says not to change, it will be thrown as is, and the failure statement will be the same as when there is no backup. Asked if other models are still single-shot.
     */
    suspend fun ask(history: List<Message>, specs: List<ToolSpec>, step: Int, using: ChatModel = model, onText: ((String) -> Unit)? = null): ModelReply =
        askRouted(history, specs, step, using, onText).first

    /** Same as [ask], returns the actual answer model (it may be any member of the group). When asking about the main model, you also follow the main model chain. */
    suspend fun askRouted(
        history: List<Message>, specs: List<ToolSpec>, step: Int, using: ChatModel = model, onText: ((String) -> Unit)? = null,
    ): Pair<ModelReply, ChatModel> {
        if (using !== model) return complete(viewFor(history, using), specs, using.asPool(), retry, step, onText)
        // What to say when the entire chain fails (MK-1 Batch 2): Focus on the initial error of the main model, and attach the error of each backup (see [terminalError]);
        // After only trying one model, it was handed over as is, which is the same as when there was no backup. Record the error in [trialLog] at each step: after cutting over,
        // The next step is directly from the backup. The fault of the main model is not at hand. Only by relying on this record can the whole chain be restored.
        while (true) {
            val current = chain[chainIndex]
            try {
                val result = complete(viewFor(history, current), specs, current.asPool(), retry, step, onText)
                lastMainUsed = result.second
                return result
            } catch (e: ModelError) {
                if (trialLog.none { it.first == chainIndex }) trialLog += chainIndex to e
                if (chainIndex == 0 && headError == null) headError = e
                val next = Failover.nextIndex(e, chainIndex, chainProviderIds, chain.size) ?: throw terminalError(e)
                onText?.invoke("")
                emit(RunEvent.State(now(), "model_switch", "${current.name} -> ${chain[next].name} ${RetryPolicy.label(e)}"))
                chainIndex = next
            }
        }
    }

    /** The chain is no longer changed, and it is decided which error to hand over: the budget error is as is; only one model is tried as is; the entire chain is tried as [ModelError.ChainFailed]. */
    private fun terminalError(e: ModelError): ModelError {
        // When the current error is a budget error, it shall prevail; otherwise, the earlier budget error on the chain will take precedence over packaging (review T-1112-74a8f2 D1): budget errors are not included ChainFailed, and will be handed over as is
        if (e is ModelError.TaskBudgetExceeded || e is ModelError.DailyBudgetExceeded) return e
        trialLog.map { it.second }.firstOrNull {
            it is ModelError.TaskBudgetExceeded || it is ModelError.DailyBudgetExceeded
        }?.let { return it }
        return if (trialLog.size < 2) e
        else ModelError.ChainFailed(headError ?: e, trialLog.map { (index, err) -> chain[index].name to err })
    }

    /**
     * History sent to [to]: Not [to] The reply given removes the thought content and private data on the call (these can only be returned to the model that generated it as is).
     * Replies whose source is not recorded are treated as if they were sent by the main model: keep them when sending them to the main model (or a group containing the main model), and peel them off when sending them to lightweight models or backups. Only check whether the field is present, regardless of service provider.
     */
    private fun viewFor(history: List<Message>, to: ChatModel): List<Message> {
        if (producers.isEmpty() && to === model) return history
        return history.map { m ->
            val from = producers[m]
            val foreign = m.role == Role.Assistant && (from?.let { !belongsTo(to, it) } ?: !belongsTo(to, model))
            if (!foreign || m.parts.none { it is Part.Thinking || (it is Part.ToolCall && it.opaque != null) }) m
            else m.copy(parts = m.parts.mapNotNull { p ->
                when {
                    p is Part.Thinking -> null
                    p is Part.ToolCall && p.opaque != null -> p.copy(opaque = null)
                    else -> p
                }
            })
        }
    }

    /** [from] Is [to] a member of this pool; single models are the same by object. */
    private fun belongsTo(to: ChatModel, from: ChatModel): Boolean =
        (to as? ModelPool)?.owns(from) ?: (to === from)

    /** The first time a request is actually issued in a call; it is also retained after changing members, and the waiting time is calculated from it. */
    private class AttemptClock { var firstAttemptAt: Long? = null }

    /**
     * One call: Arrange the members according to the strategy and try them one by one; successfully return the reply and the actual model used.
     * When there are multiple candidates in the group, the same member can only retry once at most, leaving the opportunity to the next one; the single model maintains the original number of retries.
     */
    private suspend fun complete(
        history: List<Message>, specs: List<ToolSpec>, pool: ModelPool, policy: RetryPolicy, step: Int,
        onText: ((String) -> Unit)? = null,
    ): Pair<ModelReply, ChatModel> {
        lastRetryWaitMs = 0
        // The single model pool does not look at the selection conditions: it is not necessary to estimate the entire history for it (this step is expensive in long conversations)
        val candidates = if (pool is SingleMemberPool) pool.members else pool.ordered(needOf(history, specs))
        if (candidates.isEmpty()) throw ModelError.GroupUnavailable(pool.groupName ?: "", "没有可用成员")
        val clock = AttemptClock()
        var last: Throwable? = null
        for ((index, member) in candidates.withIndex()) {
            val using = member.model
            val memberBegan = now()
            try {
                val reply = attemptMember(
                    viewFor(history, using), specs, using, policy, step, onText, clock,
                    maxRetries = if (candidates.size > 1) minOf(policy.maxRetries, 1) else policy.maxRetries,
                )
                pool.noteResult(member, now() - memberBegan, null)
                return reply to using
            } catch (e: CancellationException) {
                throw e
            } catch (e: ModelError) {
                last = e
                pool.noteResult(member, now() - memberBegan, e)
                if (!FailoverPolicy.canFailover(e) || index == candidates.lastIndex) throw e
                onText?.invoke("")
                val next = candidates.getOrNull(index + 1)
                emit(RunEvent.State(
                    now(), "model_route",
                    "${pool.groupName ?: "group"} ${member.label} -> ${next?.label ?: "-"} ${RetryPolicy.label(e)}",
                ))
            } catch (e: Exception) {
                last = e
                pool.noteResult(member, now() - memberBegan, e)
                if (index == candidates.lastIndex) throw e
                onText?.invoke("")
            }
        }
        throw last ?: ModelError.GroupUnavailable(pool.groupName ?: "")
    }

    /** A complete attempt on [using]: compression, sending request, retrying with the same member, and re-pressing if it is too long. */
    private suspend fun attemptMember(
        history: List<Message>, specs: List<ToolSpec>, using: ChatModel, policy: RetryPolicy, step: Int,
        onText: ((String) -> Unit)?, clock: AttemptClock, maxRetries: Int,
    ): ModelReply {
        var retries = 0
        val overhead = fixedOverhead(specs)
        val contextTokens = using.capabilities.contextTokens
        val compressor = compressorFor(using)
        var compaction = compactions[using] ?: CompactionState()
        var overflowRetried = false
        var overflowRewrote = false
        while (true) {
            val current = ContextRecovery.ensure(history, compressor.current(history, contextTokens))
            val currentTokens = requestTokens(current, using, overhead, compressor.scale)
            val raw = compressor.compress(history, contextTokens, currentTokens, compaction.aggressive, overhead, using.capabilities.maxImages)
            if (raw.rewritten) anchors.clear()
            val restored = ContextRecovery.ensure(history, raw.messages)
            val sent = if (restored === raw.messages) raw else raw.copy(messages = restored, estimate = TokenEstimate.of(restored))
            val (next, report) = CompactionPolicy.sent(compaction, sent.foldedSteps)
            if (report) emit(RunEvent.Compressed(now(), sent.foldedSteps))
            compaction = next
            compactions[using] = compaction
            try {
                // When the differential base is cut or folded, the next write operation must be issued in full
                if (tools.inlineScreen) tools.setVisibleObservations(visibleReads(sent.messages))
                // If you hit 429, wait until the global cooling window has passed before sending again (return immediately if not in cooling, zero overhead)
                RateLimitGovernor.awaitClear(using.name)
                // Counting from the first time the request is issued: failed requests, backoffs and member changes are all counted as retry waiting, and preparations before the first time are not counted.
                val sentAt = now()
                lastRetryWaitMs = clock.firstAttemptAt?.let { sentAt - it } ?: 0L
                if (clock.firstAttemptAt == null) clock.firstAttemptAt = sentAt
                suspend fun invokeModel(): ModelReply {
                    val prompt = promptTransform?.invoke(systemPrompt) ?: systemPrompt
                    return if (onText == null) using.complete(prompt, sent.messages, specs)
                    else if (using is StreamingChatModel) using.completeStreaming(prompt, sent.messages, specs, onText)
                    else using.complete(prompt, sent.messages, specs).also { result ->
                        result.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                            .takeIf(String::isNotEmpty)?.let(onText)
                    }
                }
                suspend fun send(): ModelReply =
                    if (currentCoroutineContext()[ConversationMeter] != null && roleOf(using) == ROLE_MAIN)
                        withContext(ConversationMeter.MainRequest(step)) { invokeModel() }
                    else invokeModel()
                val reply = if (trace == null) send() else {
                    val change = when {
                        overflowRewrote -> "overflow_compaction folded=" + raw.foldedSteps
                        raw.rewritten && current != sent.messages -> "history_rewritten folded=" + raw.foldedSteps
                        else -> null
                    }
                    overflowRewrote = false
                    trace.modelCall(step, using, tools::verb, change, sent.messages) { send() }
                }
                return reply.also { r ->
                    RateLimitGovernor.reportSuccess(using.name)
                    lastOverhead[using] = overhead
                    r.usage?.let { compressor.calibrate(sent.estimate + overhead, it.inputTokens) }
                }
            } catch (e: ModelError.ContextTooLong) {
                onText?.invoke("")
                val (after, again) = CompactionPolicy.overflow(compaction, overflowRetried) {
                    compressor.overflow(history, contextTokens, overhead)
                }
                compaction = after
                compactions[using] = compaction
                overflowRetried = true
                if (again) { anchors.clear(); overflowRewrote = true }
                if (!again) throw e
            } catch (e: ModelError) {
                onText?.invoke("")
                if (e is ModelError.RateLimited) {
                    // 429: Recorded in the global cooling window, other tasks/subagents will also wait together; if there is no retry quota, it will be handed over to the link switch immediately.
                    val wait = RateLimitGovernor.reportRateLimited(using.name, e.retryAfterMs)
                    val hasFallback = chainIndex + 1 < chain.size && chain[chainIndex] === using
                    val withinRetryLimit = retries < maxRetries &&
                        (!hasFallback || retries < RATE_LIMIT_FAILOVER_RETRIES)
                    val withinWaitLimit = !hasFallback || wait <= RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS
                    if (!withinRetryLimit || !withinWaitLimit || taskRetryWaitMs + wait > policy.taskWaitBudgetMs) throw e
                    retries += 1
                    taskRetryWaitMs += wait
                    emit(RunEvent.State(now(), "model_retry", "${roleOf(using)} rate_limited #$retries ${wait}ms"))
                    continue
                }
                val wait = policy.delayFor(e, retries, taskRetryWaitMs, maxRetries) ?: throw e
                retries += 1
                taskRetryWaitMs += wait
                emit(RunEvent.State(now(), "model_retry", "${roleOf(using)} ${RetryPolicy.label(e)} #$retries ${wait}ms"))
                // The task of canceling while waiting is over.
                delay(wait)
            }
        }
    }

    /** This request asks for the requirements for members: do they need tools, do they have pictures, and how big is the estimate. */
    private fun needOf(history: List<Message>, specs: List<ToolSpec>): ModelNeed {
        val images = history.sumOf { m -> m.parts.count { it is Part.Image } }
        val overhead = fixedOverhead(specs)
        return ModelNeed(
            toolCalls = specs.isNotEmpty(), vision = images > 0, images = images,
            estimatedTokens = TokenEstimate.of(history) + overhead,
        )
    }

    companion object {
        /** The value of [RunEvent.ModelReply.role]; when division of labor does not work, it is null. */
        const val ROLE_MAIN = "main"
        const val ROLE_LIGHT = "light"
        /** The reply of the lightweight model was not executed, and this step changed the main model; it is still a model call, and the usage is taken into account. */
        const val ROLE_LIGHT_REJECTED = "light_rejected"
        /** When backup is available, only one 429 retry opportunity is given to the current main model to avoid exhausting the task budget during single-model cooldown. */
        private const val RATE_LIMIT_FAILOVER_RETRIES = 1
        /** When there is backup, if this period exceeds Retry-After, the backup will be switched directly. */
        private const val RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS = 5_000L
    }
}

/** Reads (by number) are also fully visible in the emitted history: read results with element lists and action results with screen objects. */
internal fun visibleReads(messages: List<Message>): Set<String> {
    val out = HashSet<String>()
    for (m in messages) for (p in m.parts) {
        if (p !is Part.ToolResult) continue
        val obj = try { Json.parseToJsonElement(p.content) as? JsonObject } catch (e: SerializationException) { null } ?: continue
        val shown = (obj["screen"] as? JsonObject) ?: obj.takeIf(ScreenElementTable::hasRows) ?: continue
        (shown["snapshotId"] as? JsonPrimitive)?.contentOrNull?.let(out::add)
    }
    return out
}
