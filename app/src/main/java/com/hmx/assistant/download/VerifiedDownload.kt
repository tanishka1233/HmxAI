package com.hmx.assistant.download

import com.hmx.assistant.about.DownloadPhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

/**
 * A file in the task: download to [target] in the order of [sources], and download each source first through [verify](size, digest, etc.),
 * If it does not pass, the source will be deemed to have failed. [size] is the number of bytes known in advance (written in the list), which is used to calculate the progress of the entire task; if it is not known, it is -1.
 */
data class DownloadFile(
    val target: File,
    val sources: List<String>,
    val verify: (File) -> Unit,
    val size: Long = -1,
)

/** The progress of a task. -1 when [totalBytes] is unknown; [error] is the last failure reason when [DownloadPhase.Failed]. */
data class DownloadProgress(
    val phase: DownloadPhase,
    val doneBytes: Long,
    val totalBytes: Long,
    val error: Throwable? = null,
)

/**
 * A universal downloader with verification, App updates (`about/`) and offline voice packages (`voice/`) are shared, so they are separated into a top-level package.
 *
 * - A task downloads a group of files in order; each file is tried in the order of source, and the entire group is not required to be downloaded from the same source.
 * - Each file is first written to `<target>.part`, and then renamed to the target after it is completed, and then it passes the verification; files that have the target at the beginning and pass the verification are skipped directly.
 * - The existence of the target file with the final name does not mean that it has been verified: the verification is in progress, the verification failed and has not been deleted, or it was interrupted last time.
 * The caller (such as voice package installation) can only use these files in [start] in `onComplete`, or after re-verifying it by itself.
 * - If all sources of a certain file fail (or `onComplete` fails), the entire task fails, and none of the target files of this task are left.
 * Including those initially skipped because they have already been verified. Cancel will only clear the file being downloaded, keep the verified ones, and skip them when trying again.
 * - Tasks are distinguished by key: the same key has only one task at the same time, and different key will not cancel each other.
 * - If the download is not completed after the process is killed, it will be considered a failure. The user can try again. The download only starts when requested by the caller (user click).
 */
class VerifiedDownload(
    private val http: OkHttpClient,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private class Run(val files: List<DownloadFile>) {
        lateinit var job: Job
        @Volatile var call: Call? = null
        @Volatile var current: File? = null
        /** The reason why the task failed; it is empty and the task did not end normally or was canceled. */
        @Volatile var failure: Throwable? = null
        /** The downloaded bytes and total bytes of each file; the total bytes are taken first [DownloadFile.size], the response length is obtained during downloading, and the actual length is updated after downloading. */
        val done = LongArray(files.size)
        val sizes = LongArray(files.size) { files[it].size }
    }

    private val runs = mutableMapOf<String, Run>()
    /** The latest task for each key; the new task for the same key will not start until it is completely completed (the connection is disconnected and half of the file is cleared). */
    private val last = mutableMapOf<String, Job>()
    private val flows = mutableMapOf<String, MutableStateFlow<DownloadProgress>>()

    /**
     * Start downloading [files];[key] Do nothing while there is already a task running and return to false.
     * When [client] is empty, use [http](goes through the app proxy) given during construction; run [onComplete](e.g. moving the file to the install location) first after all passes,
     * It also counts as [DownloadPhase.Ready] if it succeeds, and fails if it throws an error.
     *
     * [prepare] When running in a task before downloading the first file (such as creating an empty target directory on a background thread), an error calculation will fail.
     * [onEnd] is called once after the task is completely completed, regardless of success, failure, or cancellation, and regardless of whether scope was canceled before the task started;
     * It becomes final before progress, and the caller cleans up its stuff inside (relinquishing staging, releasing the lock). It shouldn't throw it wrongly, and it should only swallow it if it throws it.
     */
    @Synchronized
    fun start(
        key: String,
        files: List<DownloadFile>,
        client: OkHttpClient? = null,
        prepare: suspend () -> Unit = {},
        onEnd: () -> Unit = {},
        onComplete: suspend () -> Unit = {},
    ): Boolean {
        require(files.isNotEmpty()) { "nothing to download" }
        require(files.all { it.sources.isNotEmpty() }) { "no download source" }
        if (key in runs) return false
        val run = Run(files)
        val previous = last[key]
        runs[key] = run
        flow(key).value = progress(run, DownloadPhase.Downloading)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            previous?.join()
            try {
                prepare()
                download(key, run, client ?: http)
                onComplete()
            } catch (e: Throwable) {
                // Real cancellation (the task itself is no longer running) is processed as cancelled; anything else will be considered a failure, including Error,
                // And CancellationException (such as timeout) appears in verify/onComplete while the task is still running.
                if (e is CancellationException && !isActive) throw e
                run.failure = e
                files.forEach { it.target.delete() }
                // Virtual machine errors such as memory exhaustion are still thrown after cleaning and are not treated as ordinary failures; other failures are only recorded in the progress.
                if (e is VirtualMachineError) throw e
            }
        }
        run.job = job
        last[key] = job
        // The ending is placed in the completion callback: scope When the task is canceled before it starts, not a single line of the task body will be executed, so key must be released.
        job.invokeOnCompletion { cause ->
            try {
                runCatching(onEnd)
            } finally {
                finish(key, run, cause)
            }
        }
        job.start()
        return true
    }

    @Synchronized
    private fun finish(key: String, run: Run, cause: Throwable?) {
        if (last[key] === run.job) last.remove(key)
        // It had already been taken off and sent Idle when it was stopped by [cancel].
        if (runs[key] !== run) return
        runs.remove(key)
        val failure = run.failure
        flow(key).value = when {
            failure != null -> progress(run, DownloadPhase.Failed, failure)
            cause == null -> progress(run, DownloadPhase.Ready)
            else -> DownloadProgress(DownloadPhase.Idle, 0, -1)
        }
    }

    @Synchronized
    fun progress(key: String): StateFlow<DownloadProgress> = flow(key).asStateFlow()

    /**
     * Wait for the [key] latest task to be completely completed (including disconnection after [cancel], half file clearing, `onComplete` completion); if not, return immediately.
     * The caller needs to use it when cleaning up his own things after the task (such as staging of the voice package). He cannot just look at the progress: when canceling, the progress immediately returns to Idle, and the task may not have stopped yet.
     */
    suspend fun join(key: String) {
        val job = synchronized(this) { last[key] }
        job?.join()
    }

    /** Stop the task of [key]: cut off the connection and wait until the whole part is read; delete half of the file being downloaded, and return the progress to [DownloadPhase.Idle]. */
    @Synchronized
    fun cancel(key: String) {
        val run = runs.remove(key) ?: return
        run.job.cancel()
        run.call?.cancel()
        run.call = null
        run.current?.let { File(it.path + PART).delete() }
        flow(key).value = DownloadProgress(DownloadPhase.Idle, 0, -1)
    }

    private suspend fun download(key: String, run: Run, client: OkHttpClient) {
        for ((index, file) in run.files.withIndex()) {
            coroutineContext.ensureActive()
            if (alreadyVerified(file)) {
                update(key, run) { run.sizes[index] = file.target.length(); run.done[index] = run.sizes[index] }
                continue
            }
            run.current = file.target
            var failure: Exception? = null
            for (url in file.sources) {
                coroutineContext.ensureActive()
                // When changing sources, this file is calculated from scratch.
                update(key, run) { run.done[index] = 0; run.sizes[index] = file.size }
                try {
                    fetch(client, url, file.target, onCall = { next ->
                        synchronized(this) {
                            if (runs[key] === run && run.job.isActive) run.call = next else next.cancel()
                        }
                    }) { done, size ->
                        update(key, run) {
                            run.done[index] = done
                            if (file.size < 0) run.sizes[index] = size
                        }
                    }
                    coroutineContext.ensureActive()
                    file.verify(file.target)
                    coroutineContext.ensureActive()
                    failure = null
                    break
                } catch (e: CancellationException) {
                    file.target.delete()
                    throw e
                } catch (e: Exception) {
                    // Connection exceptions caused by cancellation cannot trigger the next source.
                    file.target.delete()
                    coroutineContext.ensureActive()
                    failure = e
                }
            }
            failure?.let { throw it }
            update(key, run) { run.sizes[index] = file.target.length(); run.done[index] = run.sizes[index] }
        }
        run.current = null
    }

    private fun alreadyVerified(file: DownloadFile): Boolean {
        if (!file.target.isFile) return false
        return try {
            file.verify(file.target)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            file.target.delete()
            false
        }
    }

    /** Only the progress of the task that is still running is modified; late callbacks after being canceled or replaced do not overwrite the new status. */
    private inline fun update(key: String, run: Run, change: () -> Unit) {
        synchronized(this) {
            if (runs[key] !== run) return
            change()
            flow(key).value = progress(run, DownloadPhase.Downloading)
        }
    }

    private fun progress(run: Run, phase: DownloadPhase, error: Throwable? = null) = DownloadProgress(
        phase,
        run.done.sum(),
        if (run.sizes.any { it < 0 }) -1 else run.sizes.sum(),
        error,
    )

    private fun flow(key: String) = flows.getOrPut(key) { MutableStateFlow(DownloadProgress(DownloadPhase.Idle, 0, -1)) }

    companion object {
        private const val PART = ".part"

        /** Download [url] to [file]: report the progress while downloading (downloaded, total, not sure the total is -1); if it is not 2xx, or the download is not complete, an error will be thrown, and the target file will not be left. */
        suspend fun fetch(http: OkHttpClient, url: String, file: File, onCall: (Call) -> Unit = {}, progress: (Long, Long) -> Unit) {
            val part = File(file.path + PART)
            try {
                val call = http.newCall(Request.Builder().url(url).build())
                onCall(call)
                coroutineContext.ensureActive()
                call.execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    val body = resp.body ?: throw IOException("empty body")
                    val size = body.contentLength()
                    var done = 0L
                    progress(0, size)
                    body.byteStream().use { input ->
                        part.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                progress(done, size)
                            }
                        }
                    }
                    if (size >= 0 && done != size) throw IOException("incomplete download")
                }
                coroutineContext.ensureActive()
                if (!part.renameTo(file)) throw IOException("cannot move download")
            } finally {
                part.delete()
            }
        }
    }
}
