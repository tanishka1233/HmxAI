package com.hmx.assistant.cap.phone.setup

import com.hmx.assistant.cap.drainBounded
import com.hmx.assistant.cap.onDaemonThread
import com.hmx.assistant.core.device.shell.SuAnswer
import com.hmx.assistant.core.device.shell.SuProbe
import java.io.File
import java.io.InputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Find it, ask it, and run processes through su: on your phone. Only judge based on ability (find su files, run out uid), do not identify what kind of root it is.
 * All methods will block (su may be waiting for the user to open the authorization box), and are only raised on the IO thread.
 */
object RootShell {
    /** Full path to su; not found for null. */
    fun su(): String? = SuProbe.find(System.getenv("PATH")) { runCatching { File(it).exists() }.getOrDefault(false) }

    /**
     * Ask su once: run `id` with [uid](0 is root, 2000 is shell), wait at most [timeoutMs](an authorization dialog pops up the first time, so give the user time).
     * Cannot find su for null.
     */
    fun ask(uid: Int, timeoutMs: Long): SuAnswer? {
        val su = su() ?: return null
        val args = if (uid == 0) SuProbe.rootArgs(su, "id") else SuProbe.shellArgs(su, "id")
        val p = runCatching { start(args) }.getOrElse { return SuAnswer.Denied }
        val out = collect(p.inputStream)
        val exited = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        if (!exited) p.destroyForcibly()
        val text = runCatching { out.get(1, TimeUnit.SECONDS) }.getOrDefault("")
        return SuProbe.answer(text, timedOut = !exited, expectUid = uid)
    }

    /** Start a su process; standard error goes to standard output (the su note is there on rejection). */
    fun start(args: List<String>): Process = ProcessBuilder(args).redirectErrorStream(true).start()

    /**
     * Read process output until a line uid is read (return to it), the stream ends (null:su exits without running a command), or [timeoutMs](throws java.util.concurrent.TimeoutException) is reached.
     * The timeout ends the process by the caller.
     */
    fun readUid(p: Process, timeoutMs: Long): Int? {
        val f = onDaemonThread(THREAD) {
            val r = p.inputStream.bufferedReader()
            generateSequence { runCatching { r.readLine() }.getOrNull() }.firstNotNullOfOrNull(SuProbe::uid)
        }
        return f.get(timeoutMs, TimeUnit.MILLISECONDS)
    }

    /** Read [stream] on another thread (up to [max] bytes, any more will be discarded). */
    fun collect(stream: InputStream, max: Int = 16 * 1024): CompletableFuture<String> = onDaemonThread(THREAD) {
        String(drainBounded(stream, max).first, Charsets.UTF_8)
    }

    private const val THREAD = "mika-su"
}
