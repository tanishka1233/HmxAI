package com.hmx.assistant.core.model

/** Video generation model: Submit an asynchronous task, poll for results, and return downloadable videos. */
interface VideoModel {
    val name: String
    val capabilities: VideoCapabilities

    /**
     * Submit and wait until downloadable; task is scheduled every further [onProgress](the App side turns it into a short sentence in the user's language and shows it on the task card).
     * On failure, throw [ModelError](service provider HTTP) or [VideoModelError]. When canceled while waiting, try to cancel the service provider tasks that have not yet started.
     */
    suspend fun generate(request: VideoRequest, onProgress: suspend (VideoJobStage) -> Unit = {}): VideoOutput
}

/** What step has the asynchronous video task taken? */
enum class VideoJobStage { Submitted, Queued, Running }

/**
 * What a video model can do. Each company's [VideoBackend.capabilities] declares it model by model according to the service provider's documents; the tools and settings pages only look at it and do not recognize the service provider.
 * [firstFrameKeepsAspect]: When the first frame is included, the output follows the aspect ratio of the first frame, and the aspect ratio in the request does not take effect (the adapter does not send it).
 * [supportsAudio]: can generate sound synchronized with the picture (the adapter requires sound accordingly); the uncertain model is false, which is left to the service provider for default.
 */
data class VideoCapabilities(
    val durations: IntRange = 4..15,
    val aspects: Set<String> = setOf("16:9", "9:16", "1:1"),
    val resolutions: Set<String> = setOf("480p", "720p"),
    val supportsFirstFrame: Boolean = true,
    val firstFrameKeepsAspect: Boolean = false,
    val supportsAudio: Boolean = false,
)

/** A request is generated once; the reference image is read from the workspace into bytes by the App side, and the core is only responsible for sending. */
data class VideoRequest(
    val prompt: String,
    val durationSec: Int,
    val aspect: String,
    val resolution: String,
    val firstFrame: ByteArray? = null,
    val firstFrameMime: String? = null,
)

/** The result is either inline bytes or an expired download address (the caller must download immediately). */
class VideoOutput(
    val bytes: ByteArray? = null,
    val url: String? = null,
    val mime: String = "video/mp4",
    val jobId: String? = null,
    val durationMs: Long? = null,
)

/**
 * The video model's own errors; HTTP/ service provider errors still use [ModelError].
 * [Failed] means that the service provider clearly reports that the task failed or was canceled (no output); [Timeout] means that the local wait is too long or the service provider reports that the task has expired;
 * [Unconfirmed] The connection was disconnected after the submission request was sent. I don’t know if the service provider has created a task (may still be billed): the caller cannot treat it as if it has not been submitted and try again.
 */
sealed class VideoModelError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Unsupported(message: String) : VideoModelError(message)
    class BadResponse(message: String) : VideoModelError(message)
    class Timeout(message: String) : VideoModelError(message)
    class Failed(message: String) : VideoModelError(message)
    class Unconfirmed(cause: Throwable) : VideoModelError("could not confirm whether the video job was created", cause)
}
