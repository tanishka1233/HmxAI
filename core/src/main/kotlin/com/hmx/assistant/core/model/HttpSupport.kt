package com.hmx.assistant.core.model

import com.hmx.assistant.core.net.NetProxy
import com.hmx.assistant.core.net.ProxyFailure
import com.hmx.assistant.core.run.trace.TraceCall
import com.hmx.assistant.core.model.usage.ModelHttpAttempts
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class RawResponse(val status: Int, val retryAfter: String?, val body: String, private val onPacket: ((String) -> Unit)? = null) {
    /** Some chat endpoints send a buffered SSE body even when streaming was not requested. */
    fun replay(events: List<String>, accept: (String) -> Unit) {
        for (event in events) {
            onPacket?.invoke(event)
            accept(event)
        }
    }
}

/** HTTP execution (enqueue + coroutine cancellation) and Retry-After parsing shared by all adapters. */
internal object HttpSupport {
    suspend fun execute(http: OkHttpClient, req: Request): RawResponse =
        observe(req) { attempt -> executeRaw(http, req, attempt) }.also(::requireProxyAccepted)

    /** HTTP 407 will only be the agent on the way asking for the account password (or refusing to give it), not the service provider's reply. */
    private fun requireProxyAccepted(raw: RawResponse) {
        if (raw.status == 407) throw ModelError.Proxy(ProxyFailure.AuthFailed)
    }

    /** Connection failure: If the proxy is gone and the error is in the proxy section, it is said to be a proxy problem. Otherwise, it is still considered a network failure. */
    fun networkError(http: OkHttpClient, req: Request, e: IOException): ModelError =
        NetProxy.failure(http, req.url, e)?.let { ModelError.Proxy(it, e) } ?: ModelError.Network(e)

    private suspend inline fun observe(req: Request, send: (TraceCall.Attempt?) -> RawResponse): RawResponse {
        val wire = req.tag(InferenceRequest::class.java) ?: return send(null)
        val call = currentCoroutineContext()[TraceCall] ?: return send(null)
        val attempt = call.sending(wire) ?: return send(null)
        val response = send(attempt)
        if (response.status !in 200..299) {
            call.finishError(response.body)
        } else if (response.body.isNotEmpty()) {
            attempt.packet(response.body)
            return response.copy(onPacket = attempt::packet)
        }
        return response
    }

    private suspend fun countAttempt(req: Request) {
        if (req.tag(InferenceRequest::class.java) != null) {
            currentCoroutineContext()[ModelHttpAttempts]?.start()
        }
    }

    private suspend fun executeRaw(http: OkHttpClient, req: Request, attempt: TraceCall.Attempt?): RawResponse {
        countAttempt(req)
        return suspendCancellableCoroutine { cont ->
            val call = http.newCall(req)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(networkError(http, req, e))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        attempt?.httpStatus(it.code)
                        try {
                            val raw = RawResponse(it.code, it.header("retry-after"), it.body?.string().orEmpty())
                            if (cont.isActive) cont.resume(raw)
                        } catch (e: IOException) {
                            if (cont.isActive) cont.resumeWithException(ModelError.Network(e))
                        }
                    }
                }
            })
        }
    }

    /**
     * SSE is delivered by event; canceling the coroutine will also cancel the HTTP request. [onEvent] Return true to indicate that the protocol layer has arrived
     * Final state (such as OpenAI's [DONE], Anthropic's message_stop), the read loop ends and the connection is closed——
     * Some servers do not actively shut down the stream after sending the final state (when passing through the tunnel, they silently hang until the read times out).
     * You cannot wait for EOF at this time. The caller still determines whether there is a normal ending according to the respective agreement, and the ending calculation [ModelError.StreamCut] will be confiscated.
     * A successful response that does not have an event and is not in event stream format (for example, the address points to a web page) is counted as [ModelError.BadResponse].
     * The read timeout here is calculated by data: only keep-alive lines (comments, blank lines, event / id / retry will wait for at most one more read timeout, see [SseStallWatch].
     */
    suspend fun stream(http: OkHttpClient, req: Request, onEvent: (String) -> Boolean): RawResponse =
        observe(req) { attempt -> streamRaw(http, req, attempt, onEvent) }.also(::requireProxyAccepted)

    private suspend fun streamRaw(http: OkHttpClient, req: Request, attempt: TraceCall.Attempt?, onEvent: (String) -> Boolean): RawResponse {
        countAttempt(req)
        return suspendCancellableCoroutine { cont ->
            val call = http.newCall(req)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(networkError(http, req, e))
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        attempt?.httpStatus(it.code)
                        try {
                            if (it.code !in 200..299) {
                                val error = RawResponse(it.code, it.header("retry-after"), it.body?.string().orEmpty())
                                if (cont.isActive) cont.resume(error)
                                return
                            }
                            if (it.header("Content-Type")?.contains("application/json", ignoreCase = true) == true) {
                                if (cont.isActive) cont.resume(RawResponse(it.code, it.header("retry-after"), it.body?.string().orEmpty()))
                                return
                            }
                            val source = it.body?.source() ?: throw ModelError.BadResponse("Streaming response has no content")
                            val framer = SseFramer()
                            // The socket's read timeout only looks at bytes; the gateway sends a SSE comment to keep alive while waiting for the upstream, and it will not trigger if the bytes continue.
                            val stall = SseStallWatch(http.readTimeoutMillis.toLong())
                            var events = 0
                            /** Dispatching an event; returning true indicates that the protocol layer has reached the final state (such as [DONE]), and the reading loop ends here without waiting for the connection to be closed. */
                            fun dispatch(event: String?): Boolean {
                                if (event == null) return false
                                events++
                                attempt?.packet(event)
                                return onEvent(event)
                            }
                            while (cont.isActive) {
                                val line = source.readUtf8Line() ?: break
                                if (SseFramer.isData(line)) stall.onData() else stall.stalled()?.let { throw it }
                                if (dispatch(framer.feed(line))) break
                            }
                            if (cont.isActive) {
                                dispatch(framer.flush())
                                val eventStream = it.header("Content-Type")?.contains("event-stream", ignoreCase = true) == true
                                if (events == 0 && !eventStream) throw ModelError.BadResponse("Response is not a stream (Content-Type: ${it.header("Content-Type").orEmpty()})")
                                cont.resume(RawResponse(it.code, it.header("retry-after"), ""))
                            }
                        } catch (e: Exception) {
                            if (cont.isActive) cont.resumeWithException(if (e is IOException) ModelError.Network(e) else e)
                        }
                    }
                }
            })
        }
    }

    private val RETRY_AFTER_BODY = Regex("""(?:try again in|retry after|wait|retry in)\s+(\d+(?:\.\d+)?)\s*(?:s|sec|second)""", RegexOption.IGNORE_CASE)

    fun retryAfterMs(header: String?, body: String? = null): Long? {
        header?.trim()?.toDoubleOrNull()?.let { return (it * 1000).toLong() }
        if (body != null) {
            RETRY_AFTER_BODY.find(body)?.groupValues?.get(1)?.toDoubleOrNull()?.let { return (it * 1000).toLong() }
        }
        return null
    }
}
