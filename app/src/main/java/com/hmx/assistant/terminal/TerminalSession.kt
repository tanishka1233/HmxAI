package com.hmx.assistant.terminal

import com.hmx.assistant.core.cap.sandbox.SandboxShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Ring buffer: keep the most recent [cap] bytes, UI and rebuild the picture from here when reattaching. */
class TerminalRingBuffer(private val cap: Int) {
    private val buf = ByteArray(cap)
    private var start = 0
    private var size = 0
    private var dropped = 0L

    @Synchronized
    fun append(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        if (bytes.size >= cap) {
            bytes.copyInto(buf, 0, bytes.size - cap)
            start = 0
            size = cap
            dropped += bytes.size.toLong() - cap
            return
        }
        val overflow = size + bytes.size - cap
        if (overflow > 0) {
            start = (start + overflow) % cap
            size -= overflow
            dropped += overflow
        }
        val end = (start + size) % cap
        val first = minOf(bytes.size, cap - end)
        bytes.copyInto(buf, end, 0, first)
        if (first < bytes.size) bytes.copyInto(buf, 0, first, bytes.size)
        size += bytes.size
    }

    @Synchronized
    fun snapshot(): ByteArray {
        val out = ByteArray(size)
        val first = minOf(size, cap - start)
        buf.copyInto(out, 0, start, start + first)
        if (first < size) buf.copyInto(out, first, 0, size - first)
        return out
    }

    /** The oldest number of bytes that were discarded; 0 means everything from the beginning of the session is still there. */
    @Synchronized
    fun droppedBytes(): Long = dropped
}

/**
 * A user terminal session: shell processes, output buffers, input, and history.
 * Output goes to both the ring buffer (for reattached interfaces) and [output](to the interface currently watching).
 */
class TerminalSession internal constructor(
    val conversationId: String,
    val title: String?,
    /** The network status is frozen when the session starts; changing settings midway only affects new sessions. */
    val network: Boolean,
    private val shell: SandboxShell,
    scope: CoroutineScope,
) {
    enum class Phase { Running, Exited, Revoked, Closed }

    private val _phase = MutableStateFlow(Phase.Running)
    val phase: StateFlow<Phase> = _phase.asStateFlow()

    private val _exitCode = MutableStateFlow<Int?>(null)
    val exitCode: StateFlow<Int?> = _exitCode.asStateFlow()

    private val ring = TerminalRingBuffer(1 shl 20)
    // Wait on this side of the read output when the interface temporarily fails to keep up, without losing blocks: missing blocks will leave a section of the screen missing, and may also cut off escape sequences or half a UTF-8 word.
    // While waiting, the output pipe is full and the sandbox stops. Input and window size changes have to wait for the interface to catch up before processing. When there is no interface when viewing, emit does not wait, only enters the ring buffer
    private val _output = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    val output: kotlinx.coroutines.flow.SharedFlow<ByteArray> = _output

    /** Lines entered by the user in this session; only in memory, not written to disk. */
    val history = ArrayDeque<String>()

    /** PTY Echo by yourself, do not draw the input again in the interface. */
    val echoInput = false

    private val shellClosed = AtomicBoolean()
    /** See [writeBytes]; built before [lifecycle], this thread should be closed when it ends. */
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "mika-terminal-write").apply { isDaemon = true } }
    private val lifecycle = scope.launch {
        try {
            val revocations = launch {
                shell.revoked.collect { revoked ->
                    if (revoked) _phase.compareAndSet(Phase.Running, Phase.Revoked)
                }
            }
            val reader = launch(Dispatchers.IO) { drainOutput() }
            val code = shell.exited.await()
            _exitCode.value = code
            _phase.update {
                when {
                    it != Phase.Running -> it
                    shell.revoked.value -> Phase.Revoked
                    else -> Phase.Exited
                }
            }
            revocations.cancel()
            reader.join()
        } finally {
            releaseShell()
        }
    }

    private suspend fun drainOutput() {
        val buf = ByteArray(16 * 1024)
        try {
            shell.output.use { input ->
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    val chunk = buf.copyOf(n)
                    ring.append(chunk)
                    _output.emit(chunk)
                }
            }
        } catch (_: IOException) {
            // A closed pipe can race with exit, revocation or an explicit close.
        }
    }

    fun write(line: String) {
        if (line.isNotEmpty()) {
            history.addLast(line)
            while (history.size > 200) history.removeFirst()
        }
        writeBytes((line + "\n").toByteArray())
    }

    /**
     * The words written into shell are given to the session's own thread for writing in order, and the caller does not wait: when the interface is lagging behind, the sandbox does not read the input, and the input pipe will be full.
     * Writing directly on the main thread will block the main thread, and it is also the main thread that receives the output, and both sides wait for each other. Those that cannot be written in (the session is closed) are discarded.
     */
    fun writeBytes(bytes: ByteArray) {
        runCatching { writer.execute { runCatching { shell.input.write(bytes); shell.input.flush() } } }
    }

    /** The interface size has changed (screen rotation, font change, split screen); mikarun will write the new number of rows and columns into pty. */
    fun resize(cols: Int, rows: Int) {
        if (cols !in 1..1000 || rows !in 1..1000) return
        runCatching { shell.resize(cols, rows) }
    }

    /** Output from the beginning of the session to the present (the oldest over-buffered portion has been discarded). */
    fun snapshot(): ByteArray = ring.snapshot()

    fun droppedBytes(): Long = ring.droppedBytes()

    fun close() {
        _phase.value = Phase.Closed
        lifecycle.cancel()
        releaseShell()
    }

    private fun releaseShell() {
        if (shellClosed.compareAndSet(false, true)) {
            writer.shutdownNow()
            // Pipe cleanup can block. It must outlive cancellation of the session's coroutine.
            thread(isDaemon = true, name = "mika-terminal-close") { runCatching { shell.close() } }
        }
    }
}
