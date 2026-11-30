package com.hmx.assistant.cap.root

import android.os.SystemClock
import android.util.Base64
import com.hmx.assistant.cap.drainBounded
import com.hmx.assistant.cap.onDaemonThread
import com.hmx.assistant.core.cap.root.RootCommandClass
import com.hmx.assistant.core.cap.root.RootPort
import com.hmx.assistant.core.cap.root.RootRun
import com.hmx.assistant.core.device.shell.RootCommandSession
import com.hmx.assistant.core.device.shell.SuAnswer
import com.hmx.assistant.core.device.shell.SuProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.InputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Agent's root command: Run root via `su -c`, standard output and standard error will be collected separately (maximum 1 for each MB), until the time limit ends.
 * The command is first compiled into base64 and then unpacked in root in sh and handed over to `sh -c`: the outer line is always legal sh, and the quotation marks and line breaks in the command arrive unchanged.
 * The wrong command is reported by the inner layer sh, which is separated from "su rejected" (the outer layer first marks a line, if the mark cannot be obtained, it means su did not run).
 * Root side independently supervises the command process group. App Closes the standard input when the time limit is reached or cancels, and notifies the Root side to end the process group.
 * [allowed] Recheck before each execution: When the task is installed with a port, the user turns off the settings, and subsequent calls cannot be started again su.
 * [su] gives the full path of su (cannot be found as null); su is reported by [refused] when this command is not run (null is su and is no longer there). Note it down and turn off this item from the settings.
 */
class RootCommands(
    private val su: () -> String?,
    private val allowed: () -> Boolean,
    private val refused: (SuAnswer?) -> Unit,
) : RootPort {
    override suspend fun run(command: String, timeoutMs: Long): RootRun = runInterruptible(Dispatchers.IO) {
        // The settings can be changed while the task is running; the port is only the assembly result, not a long-term valid authorization credential.
        if (!allowed()) return@runInterruptible RootRun.Denied
        val su = su() ?: return@runInterruptible RootRun.Unavailable.also { refused(null) }
        val started = SystemClock.elapsedRealtime()
        val p = runCatching { ProcessBuilder(SuProbe.rootArgs(su, script(command))).start() }
            .getOrElse { return@runInterruptible RootRun.Denied.also { refused(SuAnswer.Denied) } }
        val out = onDaemonThread(THREAD) { drain(p.inputStream) }
        val err = onDaemonThread(THREAD) { drain(p.errorStream) }
        val exited = try {
            p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        } finally {
            stop(p)
        }
        val duration = SystemClock.elapsedRealtime() - started
        val (stdout, outDropped) = awaitOutput(out)
        val (stderr, errDropped) = awaitOutput(err)
        if (!stdout.startsWith(MARK)) {
            // The mark was not printed: su This command was not run.
            val a = if (!exited) SuAnswer.NoAnswer else SuAnswer.Denied
            refused(a)
            return@runInterruptible if (a == SuAnswer.NoAnswer) RootRun.NoAnswer else RootRun.Denied
        }
        val exit = if (exited) p.exitValue() else -1
        RootRun.Done(exit, !exited, stdout.removePrefix(MARK).removePrefix("\n"), stderr, outDropped + errDropped, duration)
    }

    private fun stop(p: Process) {
        // Even if su is a client of the daemon, closing the pipe will notify the Root side that actually executed the command.
        runCatching { p.outputStream.close() }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(STOP_GRACE_MS)
        var interrupted = false
        try {
            while (p.isAlive) {
                val remaining = deadline - System.nanoTime()
                if (remaining <= 0) {
                    p.destroyForcibly()
                    return
                }
                try {
                    if (p.waitFor(remaining, TimeUnit.NANOSECONDS)) return
                } catch (_: InterruptedException) {
                    // Give the supervisory script time to process EOF to avoid killing su that has not yet started monitoring.
                    interrupted = true
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    private fun script(command: String): String {
        val b64 = Base64.encodeToString(command.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val path = if (RootCommandClass.classify(command) == RootCommandClass.Kind.ReadOnly) {
            "export PATH=${RootCommandClass.SYSTEM_COMMAND_PATH}; "
        } else ""
        return path + "echo $MARK; c=\"\$(echo $b64 | base64 -d)\"; " +
            RootCommandSession.androidScript
    }

    private fun awaitOutput(output: CompletableFuture<Pair<String, Long>>): Pair<String, Long> = try {
        output.get(2, TimeUnit.SECONDS)
    } catch (e: InterruptedException) {
        throw e
    } catch (_: Exception) {
        "" to 0L
    }

    /** After reading a stream, at most [MAX_BYTES] will be retained, and more will be discarded as they are counted. */
    private fun drain(stream: InputStream): Pair<String, Long> =
        drainBounded(stream, MAX_BYTES).let { (kept, dropped) -> String(kept, Charsets.UTF_8) to dropped }

    private companion object {
        const val MARK = "__mika_root_ok__"
        const val MAX_BYTES = 1 shl 20
        const val STOP_GRACE_MS = 2_000L
        const val THREAD = "mika-root"
    }
}
