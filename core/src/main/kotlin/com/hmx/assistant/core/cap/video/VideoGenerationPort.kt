package com.hmx.assistant.core.cap.video

import com.hmx.assistant.core.model.VideoCapabilities
import com.hmx.assistant.core.model.VideoJobStage

/** A generated video: workspace path, size/duration, cover (JPEG, can be empty). */
class VideoTake(
    val path: String,
    val durationMs: Long?,
    val width: Int,
    val height: Int,
    val poster: ByteArray? = null,
)

/** A request is generated once; firstFramePath is the workspace path, which is read into bytes by App and handed to the model. */
class VideoGenerationRequest(
    val prompt: String,
    val durationSec: Int,
    val aspect: String,
    val resolution: String,
    val firstFramePath: String? = null,
)

/**
 * The App side of the generation capability is implemented: adjust VideoModel, download to the workspace, and extract a frame as the cover; the progress is reported to the task card by the port itself.
 * The port does not recognize the service provider: which provider and protocol are determined by [com.hmx.assistant.core.model.VideoBackend].
 */
interface VideoGenerationPort {
    val modelName: String
    val capabilities: VideoCapabilities

    /**
     * Submit, wait until it can be downloaded, and save it into the workspace. Throw ModelError/VideoModelError/VideoError on failure.
     * Each step of the task is also reported to [onStage]: The tool knows that the service provider has accepted it (starts billing) according to [VideoJobStage.Submitted], and the credit will not be refunded if it fails after that.
     */
    suspend fun generate(request: VideoGenerationRequest, onStage: suspend (VideoJobStage) -> Unit = {}): VideoTake
}
