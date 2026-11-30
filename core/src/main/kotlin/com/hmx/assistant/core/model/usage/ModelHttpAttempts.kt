package com.hmx.assistant.core.model.usage

import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * The number of inference requests actually delivered to the HTTP client in a logical model call.
 * Both compatible retries and outer retries within the adapter pass through the same counting point; they only exist in the coroutine context of the current call and are not accumulated across calls.
 */
internal class ModelHttpAttempts(
    /** Called before the second and subsequent requests in the same logical call are sent (parameter: how many have been sent in this call); it will not be sent if it is thrown. */
    private val beforeRetry: ((started: Int) -> Unit)? = null,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ModelHttpAttempts>

    private val count = AtomicInteger()
    val started: Int get() = count.get()

    fun start() {
        count.get().let { if (it > 0) beforeRetry?.invoke(it) }
        count.incrementAndGet()
    }
}
