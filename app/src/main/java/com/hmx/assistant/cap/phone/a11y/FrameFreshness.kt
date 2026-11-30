package com.hmx.assistant.cap.phone.a11y

/**
 * Agent The freshness of the screen (frame time, see [AgentDisplay.lastFrameAt]): The screen handed to the model after starting a App must come from the rendering frame after the start.
 * Compare the timestamp of the virtual screen producer with the homologous monotonic clock (nanoseconds) recorded at startup to avoid releasing old frames that have been enqueued before startup and read after startup.
 * The wait budget is individually timed in milliseconds.
 * The clock, wait, and latest frame time are all injected by the caller to facilitate testing on JVM (same as [StillFrameRead]).
 */
internal object FrameFreshness {
    /** The upper limit of the first frame after this startup when the startup is finished: most of the first frame of cold startup and startup page animation are within this. */
    const val FRAME_WAIT_MS = 1_500L
    const val POLL_MS = 60L

    /** Wait until the frame is later than [since] and return true; when [timeoutMs] is still not (or there has been no frame), return false. */
    suspend fun awaitNewFrame(
        now: () -> Long, sleep: suspend (Long) -> Unit, frameAt: () -> Long?, since: Long, timeoutMs: Long = FRAME_WAIT_MS,
    ): Boolean {
        val deadline = now() + timeoutMs
        while (true) {
            if ((frameAt() ?: 0L) > since) return true
            if (now() >= deadline) return false
            sleep(minOf(POLL_MS, deadline - now()))
        }
    }

    /** Can you hand over the latest existing frame to the model at this moment: [Fresh] Yes; [Guarded] There is no new frame after startup, so the old frame will not be given. */
    fun serve(frameAt: () -> Long?, since: Long?): Serve = when {
        since == null || (frameAt() ?: 0L) > since -> Serve.Fresh
        else -> Serve.Guarded
    }

    enum class Serve { Fresh, Guarded }
}
