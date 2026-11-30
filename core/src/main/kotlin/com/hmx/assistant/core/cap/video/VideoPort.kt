package com.hmx.assistant.core.cap.video

/** Metadata for workspace videos. When it cannot be read out, it is 0/null. */
class VideoInfo(
    val path: String,
    val durationMs: Long?,
    val width: Int,
    val height: Int,
    val mime: String,
    val bytes: Long,
    val hasAudio: Boolean,
)

/** A frame taken from the video;JPEG has been reduced to the size that the model can see. */
class VideoFrame(val atMs: Long, val jpeg: ByteArray)

/** A video saved in the video library. */
class SavedVideo(val savedAs: String, val uri: String, val bytes: Long)

/**
 * App side implementation of video capabilities: read the metadata of the video in the workspace, extract frames for the model to see, and save the video into the video library.
 * Path normalization, symbolic link checking, and media decoding are all done by the App side; the core only recognizes `/workspace/...`.
 */
interface VideoPort {
    suspend fun info(path: String): VideoInfo

    /** Take [count] frames (1-12) evenly; skip frames that cannot be taken. */
    suspend fun frames(path: String, count: Int): List<VideoFrame>

    suspend fun saveToMovies(path: String, name: String?): SavedVideo
}

/** The video's own error; can't be read/unpacked/too big. */
sealed class VideoError(message: String) : Exception(message) {
    class Unsupported(message: String) : VideoError(message)
    class TooLarge(val bytes: Long) : VideoError("video is too large")
    class BadVideo(message: String) : VideoError(message)
}
