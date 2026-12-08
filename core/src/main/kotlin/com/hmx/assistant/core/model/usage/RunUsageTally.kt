package com.hmx.assistant.core.model.usage

import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.Usage
import com.hmx.assistant.core.run.record.RunEvent
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Total of measured model calls and actual HTTP requests in a run. Run it and put it into its own coroutine context, [metered] and add a sum at the end of each call to the model attached to it,
 * Therefore, every bypass call outside the main loop (intent judgment, verification, image viewing, compression...) and failed retries are counted under this run name;
 * Compatible retransmissions within the adapter increase the actual number of requests, but not the number of logical calls. Calls that are not in this context (ending judgment after handing over the answer, memory retrieval) do not count,
 * Token The usage page is still recorded. Only added in memory, multi-thread safe.
 */
class RunUsageTally(val tokenBudget: Long? = null, val deepSeekCost: DeepSeekRunCost? = null) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RunUsageTally>

    init { require(tokenBudget == null || tokenBudget > 0) }

    private val logicalCalls = AtomicInteger()
    private val calls = AtomicInteger()
    private val unreported = AtomicInteger()
    private val httpUnreported = AtomicInteger()
    private val input = AtomicLong()
    private val output = AtomicLong()
    private val cached = AtomicLong()
    private val cacheReportedCalls = AtomicInteger()

    /** One logical call and its [httpAttempts] actual requests are recorded; only the final successful reply [usage] can be recorded as token. */
    fun add(usage: Usage?, httpAttempts: Int) {
        logicalCalls.incrementAndGet()
        if (usage == null) unreported.incrementAndGet()
        val attempts = httpAttempts.coerceAtLeast(0)
        calls.addAndGet(attempts)
        httpUnreported.addAndGet((attempts - if (usage == null) 0 else 1).coerceAtLeast(0))
        if (usage == null) return
        input.addAndGet(usage.inputTokens.toLong())
        output.addAndGet(usage.outputTokens.toLong())
        if (usage.cacheReported) {
            cacheReportedCalls.incrementAndGet()
            cached.addAndGet(usage.cachedInputTokens.toLong())
        }
    }

    /** Reported input plus output; cache hits are already included in the input and cannot be added again. */
    fun totalTokens(): Long = input.get() + output.get()

    /** Called before the next actual request; no final, retry, or bypass calls are allowed to consume when the budget is reached. */
    fun checkBudget() {
        val limit = tokenBudget ?: return
        val used = totalTokens()
        if (used >= limit) throw ModelError.TaskBudgetExceeded(limit, used)
    }

    /** The total at this moment is regarded as [RunEvent.ModelCalls] in the running record. */
    fun event(atMs: Long, cost: DeepSeekCost? = null) = RunEvent.ModelCalls(
        atMs, logicalCalls.get(), unreported.get(), input.get(), output.get(), cached.get(), calls.get(), httpUnreported.get(),
        deepSeekCost = cost, cacheReportedCalls = cacheReportedCalls.get(),
    )
}
