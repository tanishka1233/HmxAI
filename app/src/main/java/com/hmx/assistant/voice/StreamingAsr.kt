package com.hmx.assistant.voice

import com.hmx.assistant.core.model.ModelError
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

/**
 * Streaming recognition (Doubao, self-built Fun-ASR, Bailian) share a client, which means there is only one connection pool.
 * Independent of the dialogue model, client: does not follow redirects (credentials are only sent to the address filled in), does not set a timeout for reading (there may be no results for a long time when speaking), and does not automatically retry.
 */
internal val streamingAsrHttp: OkHttpClient = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(0, TimeUnit.MILLISECONDS).followRedirects(false).followSslRedirects(false)
    .retryOnConnectionFailure(false).build()

/** When the connection is good, WebSocket:, the server message enters the bounded [incoming], and when the connection is broken, it is closed (with a reason when the connection is abnormally disconnected). */
internal class AsrWebSocket<T>(val incoming: Channel<T>, private val socket: WebSocket) {
    fun sendText(text: String) { if (!socket.send(text)) throw IOException("ASR send failed") }

    /** If the sending queue backlog exceeds 256 KiB (the network is stuck), it will be considered a failure and the audio will not be saved indefinitely. */
    fun sendBinary(data: ByteArray) {
        if (socket.queueSize() > MAX_QUEUE || !socket.send(data.toByteString())) throw IOException("ASR send failed")
    }

    fun close() { socket.cancel(); incoming.cancel() }

    private companion object { const val MAX_QUEUE = 256 * 1024L }
}

/**
 * It will return when connected; when the handshake fails, 401/403 will be reported [ModelError.Auth], 429 will be reported [ModelError.RateLimited], and the rest are network errors, without the original words of the server.
 * The received message is converted into [T](may throw IOException to reject) through [fromText]/[fromBytes]; if a single message exceeds 1 MiB([size] or the buffer is full, it will be disconnected.
 */
internal suspend fun <T> openAsrWebSocket(
    client: OkHttpClient,
    request: Request,
    capacity: Int,
    fromText: (String) -> T,
    fromBytes: (ByteString) -> T,
    size: (T) -> Int,
): AsrWebSocket<T> {
    val ready = CompletableDeferred<Unit>()
    val messages = Channel<T>(capacity)
    val socket = client.newWebSocket(request, object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { ready.complete(Unit) }
        override fun onMessage(webSocket: WebSocket, text: String) { offer(webSocket) { fromText(text) } }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) { offer(webSocket) { fromBytes(bytes) } }
        private inline fun offer(webSocket: WebSocket, read: () -> T) {
            val message = try { read() } catch (e: IOException) { messages.close(e); webSocket.cancel(); return }
            if (size(message) > MAX_MESSAGE || messages.trySend(message).isFailure) {
                messages.close(IOException("ASR response buffer exceeded")); webSocket.cancel()
            }
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            messages.close(); webSocket.close(code, null)
        }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { messages.close() }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val error = when (response?.code) {
                401, 403 -> ModelError.Auth()
                429 -> ModelError.RateLimited(null)
                else -> ModelError.Network()
            }
            response?.close()
            ready.completeExceptionally(error)
            messages.close(error)
        }
    })
    try { ready.await() } catch (e: Throwable) { socket.cancel(); messages.cancel(); throw e }
    return AsrWebSocket(messages, socket)
}

private const val MAX_MESSAGE = 1024 * 1024

/**
 * What a streaming identification protocol does in a session: connect, start, wait to start, read results, send audio, and end. A new instance (can be stateful) per session.
 * Recording, uploading and receiving results in parallel, time limits for each period, and how to report errors are all managed by [StreamingAsrSession].
 */
internal interface AsrStream {
    /** How many samples are in one pack? */
    val packetSamples: Int

    /** The minimum number of milliseconds between two packets of audio; 0 means that the number that comes is given. */
    val packetGapMs: Long

    /** The last packet must be sent even if it is empty (the protocol relies on it to mark the end of the audio); otherwise, it will not be sent if there is no remaining audio. */
    val sendsEmptyLast: Boolean get() = false

    /** The upper limit of the entire session (connected to the final result); null is not set. */
    val totalTimeoutMs: Long? get() = null

    /** I don’t understand what the server said in its reply to the Times. */
    val invalidResponse: String

    /** What is the protocol's own error (the error code reported by the server)? If this type of error is not returned null. */
    fun serviceError(e: Exception): ModelError?

    suspend fun connect()

    /** Message sent first after connecting. */
    fun open()

    /**
     * Wait for the server to confirm that the audio can be sent (within the connection time limit); the text in the middle is handed over by [partial].
     * Returning non-null means that the server has given the final result and will no longer send audio.
     */
    suspend fun awaitStart(partial: (stable: String, tail: String) -> Unit): String?

    /** After reading until the server says it is finished, the final text is returned; if the connection is broken first, IOException is thrown. */
    suspend fun awaitFinal(partial: (stable: String, tail: String) -> Unit): String

    /** Send the first [count] samples of [pcm]; [last] is the last packet after the recording ends. */
    fun sendAudio(pcm: ShortArray, count: Int, last: Boolean)

    /** A closing message to be sent after all the audio has been sent. */
    fun endAudio() {}

    /** Disconnected; it can be adjusted even if it is not connected. */
    fun close()
}

/**
 * Press and hold once to speak: recording, uploading, and receiving results are performed at the same time; release the remaining audio and final message to send Final after the server says it is finished.
 * Disconnection and timeout are considered failures, and the unfinished intermediate results are not handed over as the final text (the handed over words will then be sent to the model).
 * There are time limits for connecting, waiting for start, and waiting for final result; the upper limit of the entire session depends on the protocol ([AsrStream.totalTimeoutMs]).
 */
internal class StreamingAsrSession(
    private val recorder: StreamingRecorder,
    private val stream: AsrStream,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val connectTimeoutMs: Long = 10_000,
    private val finalTimeoutMs: Long = 10_000,
    override val unlimited: Boolean = false,
) : SpeechSession {
    private val out = SessionEvents()
    override val events: Flow<SpeechEvent> = out.flow
    override val live = true
    private var work: Job? = null
    private var levels: Job? = null
    private var stopping: Job? = null
    private var released = false

    init {
        if (!recorder.start()) out.finish(SpeechEvent.Failed(SpeechFailure.MicUnavailable))
        else {
            levels = scope.launch { recorder.level.collect { out.send(SpeechEvent.Level(it)) } }
            work = scope.launch { runSession() }
        }
    }

    private fun partial(stable: String, tail: String) = out.send(SpeechEvent.Partial(stable, tail))

    private suspend fun runSession() {
        try {
            val total = stream.totalTimeoutMs
            if (total == null) converse() else withTimeout(total) { converse() }
        } catch (e: TimeoutCancellationException) {
            out.finish(SpeechEvent.Failed(SpeechFailure.Network))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            out.finish(SpeechEvent.Failed(failure(e)))
        } finally {
            stream.close()
            levels?.cancel()
            recorder.cancel()
        }
    }

    private fun failure(e: Exception): SpeechFailure = stream.serviceError(e)?.let(SpeechFailure::Provider) ?: when (e) {
        is ModelError -> SpeechFailure.Provider(e)
        is IOException -> SpeechFailure.Network
        else -> SpeechFailure.Provider(ModelError.BadResponse(stream.invalidResponse))
    }

    private suspend fun converse() {
        withTimeout(connectTimeoutMs) { stream.connect() }
        stream.open()
        // The server does not send audio before confirmation; the recording during this period remains in the recorder's queue.
        val early = withTimeout(connectTimeoutMs) { stream.awaitStart(::partial) }
        if (early != null) { out.finish(SpeechEvent.Final(early)); return }
        coroutineScope {
            val result = async { stream.awaitFinal(::partial) }
            val audioEnded = CompletableDeferred<Unit>()
            val sender = launch {
                val buffer = ShortArray(stream.packetSamples)
                var size = 0
                var next = 0L
                suspend fun send(count: Int, last: Boolean) {
                    val wait = next - System.nanoTime()
                    if (wait > 0) delay((wait + 999_999) / 1_000_000)
                    stream.sendAudio(buffer, count, last)
                    next = System.nanoTime() + stream.packetGapMs * 1_000_000
                }
                for (chunk in recorder.chunks) {
                    var offset = 0
                    while (offset < chunk.size) {
                        val count = minOf(buffer.size - size, chunk.size - offset)
                        chunk.copyInto(buffer, size, offset, offset + count)
                        size += count; offset += count
                        if (size == buffer.size) { send(size, last = false); size = 0 }
                    }
                }
                if (size > 0 || stream.sendsEmptyLast) send(size, last = true)
                stream.endAudio()
                audioEnded.complete(Unit)
            }
            try {
                val finalText = select<String> {
                    result.onAwait { it }
                    audioEnded.onAwait { withTimeout(finalTimeoutMs) { result.await() } }
                }
                out.finish(SpeechEvent.Final(finalText))
            } finally { sender.cancelAndJoin() }
        }
    }

    @Synchronized override fun release() {
        if (released || out.finished || out.cancelled) return
        released = true
        out.send(SpeechEvent.Converting)
        levels?.cancel()
        stopping = scope.launch { recorder.stop() }
    }

    @Synchronized override fun cancel() {
        if (!out.cancel()) return
        work?.cancel(); levels?.cancel(); stopping?.cancel()
        recorder.cancel()
    }
}
