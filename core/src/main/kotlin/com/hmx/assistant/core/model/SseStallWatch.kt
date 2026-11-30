package com.hmx.assistant.core.model

import java.net.SocketTimeoutException

/**
 * The read timeout for streaming replies is based on data, making up for stalls that the socket read timeout does not manage (see [HttpSupport.stream]).
 * The read timeout of the socket only depends on whether bytes arrive: the server (or gateway on the way) periodically sends SSE comments to keep alive while waiting for the upstream. If bytes keep coming, it will never trigger.
 * Here, record the time of the latest line `data:`; compare it with other lines (comments, blank lines, event / id / retry) after that. If it exceeds [limitMs], the socket will be reported.
 * The same exception as read timeout will be handled by the caller according to the network timeout (retry, switch to backup).
 * [limitMs] Take twice the read timeout instead of double: the gateway will also be kept alive during model thinking (the comment of OpenRouter is to prevent the client from timing out),
 * The inference model that has been thought about for a long time cannot be used through this kind of gateway. When the read timeout is 0 (not set), [limitMs] is also 0 and is not checked.
 * Pure logic: The time is given by [now] (monotone, milliseconds), and is changed to a fixed value in the test.
 */
internal class SseStallWatch(
    readTimeoutMs: Long,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val limitMs = readTimeoutMs * KEEP_ALIVE_PATIENCE
    private val readTimeoutSec = readTimeoutMs / 1000
    private var lastDataAt = now()

    /** Adjust after reading a row of data. */
    fun onData() {
        lastDataAt = now()
    }

    /** After reading a row that is not data, call: If the data in the previous row exceeds [limitMs], the exception to be thrown will be returned, otherwise null. */
    fun stalled(): SocketTimeoutException? {
        if (limitMs <= 0) return null
        val withoutDataMs = now() - lastDataAt
        if (withoutDataMs < limitMs) return null
        return SocketTimeoutException(
            "no SSE data for ${withoutDataMs / 1000} s (read timeout ${readTimeoutSec} s, keep-alive lines only)",
        )
    }

    private companion object {
        /** The keep-alive row can wait up to several times the read timeout. */
        const val KEEP_ALIVE_PATIENCE = 2L
    }
}
