package com.hmx.assistant.core.model.usage

import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.core.model.StreamingChatModel
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.model.Usage
import com.hmx.assistant.core.agent.ContextRequestGuard
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import java.time.Instant

/** The purpose for which a call is issued. The storage is recorded as [key]; the unrecognizable key (written in later versions) is read as [Other]. */
enum class UsagePurpose(val key: String) {
    Main("main"), Vision("vision"), Light("light"), Other("other"), Proactive("proactive");

    companion object {
        fun of(role: ModelRole): UsagePurpose = when (role) {
            ModelRole.Main -> Main
            ModelRole.Vision -> Vision
            ModelRole.Light -> Light
        }

        fun of(key: String): UsagePurpose = entries.firstOrNull { it.key == key } ?: Other
    }
}

/** Whose model is it and for what purpose is it built? Bring it as is when recording the usage. [providerName] is the name of the service provider when building the model (the service provider will be retained even if it is deleted). */
data class UsageSource(
    val providerId: String, val providerName: String, val model: String, val purpose: UsagePurpose,
    val deepSeekDirect: Boolean = false,
)

/**
 * The result of a logical call: [usage] is null, which means that the service provider did not report the usage (or the call failed) and does not estimate token.
 * [httpAttempts] is the number of inference requests actually issued by this call; the two-parameter form is reserved for observers who don't care about the number of requests.
 */
fun interface UsageSink {
    fun record(source: UsageSource, usage: Usage?)

    fun record(source: UsageSource, usage: Usage?, httpAttempts: Int) = record(source, usage)
}

/**
 * Add measurement to the model: every time [ChatModel.complete](and the per-segment text path) ends, a record will be recorded, and if it is successful and the amount is recorded, token will be recorded.
 * Each HTTP request resent by the adapter for compatible services is counted, and the final token reply is only counted once; local failures that do not send requests are not counted as HTTP requests.
 * Transparent to the caller: the name and capabilities are the same as before, exceptions are thrown as they are, and callbacks are made as usual. The original model supports text by paragraph, and the set one also supports it.
 * Errors in the accounting itself do not affect the call.
 */
fun ChatModel.metered(
    source: UsageSource, sink: UsageSink,
    /**
     * The adapter is called before sending another request in the same call (compatible with retry and resending after refreshing the token). The second parameter is the number of requests that have been sent in this call——
     * They will not be recorded into the ledger until the end of this call, and callers with a cap on the number of times will have to add them themselves. If it is thrown, it will not be sent again, and this call ends with this error.
     */
    beforeRetry: (UsageSource, Int) -> Unit = { _, _ -> },
    beforeCall: (UsageSource) -> Unit = {},
): ChatModel =
    if (this is StreamingChatModel) MeteredStreamingModel(this, source, sink, beforeCall, beforeRetry)
    else MeteredModel(this, source, sink, beforeCall, beforeRetry)

private open class MeteredModel(
    private val inner: ChatModel,
    protected val source: UsageSource,
    protected val sink: UsageSink,
    private val beforeCall: (UsageSource) -> Unit,
    private val beforeRetry: (UsageSource, Int) -> Unit,
) : ChatModel {
    override val capabilities get() = inner.capabilities
    override val name: String get() = inner.name

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
        counted(system, messages, tools) { inner.complete(system, messages, tools) }

    protected suspend fun counted(system: String, messages: List<Message>, tools: List<ToolSpec>, call: suspend () -> ModelReply): ModelReply {
        // If it is called in a run, it will also be recorded in the name of this run (see RunUsageTally)
        val context = currentCoroutineContext()
        val tally = context[RunUsageTally]
        val conversation = context[ConversationMeter]
        // When rejecting, the request count is not established, the adapter is not called, and a non-existent logical call is not recorded.
        tally?.checkBudget()
        beforeCall(source)
        val step = context[ConversationMeter.MainRequest]?.step
        if (step != null && conversation != null) {
            val composition = RequestComposition.estimate(name, step, capabilities.contextTokens, system, tools, messages)
            runCatching { conversation.request(composition) }
            ContextRequestGuard.check(capabilities.contextTokens, composition.instructions, composition.total,
                capabilities.compactionTriggerTokens)
        }
        val attempts = ModelHttpAttempts { started -> beforeRetry(source, started) }
        val startedAt = tally?.deepSeekCost?.let { Instant.now() }
        val reply = try {
            withContext(attempts) { call() }
        } catch (e: Throwable) {
            runCatching { conversation?.record(null, attempts.started) }
            note(null, tally, attempts.started, startedAt)
            throw e
        }
        runCatching { conversation?.record(reply.usage, attempts.started) }
        note(reply.usage, tally, attempts.started, startedAt)
        return reply
    }

    private fun note(usage: Usage?, tally: RunUsageTally?, httpAttempts: Int, startedAt: Instant?) {
        runCatching { sink.record(source, usage, httpAttempts) }
        tally?.add(usage, httpAttempts)
        if (startedAt != null) tally?.deepSeekCost?.add(source.model.takeIf { source.deepSeekDirect }, startedAt, usage, httpAttempts)
    }
}

private class MeteredStreamingModel(
    private val inner: StreamingChatModel,
    source: UsageSource,
    sink: UsageSink,
    beforeCall: (UsageSource) -> Unit,
    beforeRetry: (UsageSource, Int) -> Unit,
) : MeteredModel(inner, source, sink, beforeCall, beforeRetry), StreamingChatModel {
    override suspend fun completeStreaming(
        system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
    ): ModelReply = counted(system, messages, tools) { inner.completeStreaming(system, messages, tools, onText) }
}
