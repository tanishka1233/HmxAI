package com.hmx.assistant.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.webkit.MimeTypeMap
import com.hmx.assistant.cap.sandbox.SandboxDirs
import com.hmx.assistant.core.cap.video.SavedVideo
import com.hmx.assistant.core.cap.video.VideoError
import com.hmx.assistant.core.cap.video.VideoFrame
import com.hmx.assistant.core.cap.video.VideoInfo
import com.hmx.assistant.core.cap.video.VideoPort
import com.hmx.assistant.core.workspace.SandboxPaths
import com.hmx.assistant.core.workspace.GatedFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Mobile phone implementation of video capabilities: Use MediaMetadataRetriever([VideoProbe]) to read the metadata/extract frames of the video in the workspace, and use [VideoExporter] to save the video library.
 * In order to avoid "check and then use the path" from being replaced in the sandbox, decoding directly reads the handle that has been verified by the workspace gate; it is not copied to the cache, and the entire segment is not read into the memory.
 */
class AndroidVideoPort(
    private val context: Context,
    private val conversationId: String,
) : VideoPort {
    private val dirs by lazy { SandboxDirs(context) }
    private val workspace: File by lazy { dirs.workspace(com.hmx.assistant.chat.WorkspaceResolver.resolveFor(context, conversationId)) }

    override suspend fun info(path: String): VideoInfo = probe(path) { g, r ->
        val m = VideoProbe.meta(r)
        VideoInfo(path, m.durationMs, m.width, m.height, mimeOf(path.substringAfterLast('.', "")), g.size, m.hasAudio)
    }

    override suspend fun frames(path: String, count: Int): List<VideoFrame> {
        val job = currentCoroutineContext()[Job]
        return probe(path) { _, r ->
            val duration = VideoProbe.meta(r).durationMs ?: 0L
            VideoProbe.sampleTimes(duration, count).mapNotNull { atMs ->
                job?.ensureActive()
                VideoProbe.frameJpeg(r, atMs, FRAME_SIDE)?.let { VideoFrame(atMs, it) }
            }
        }
    }

    /** The cover of the chat card: one frame near the beginning, within [maxSide] on the long side; it cannot be read as null. */
    suspend fun poster(path: String, maxSide: Int): Bitmap? =
        runCatching { probe(path) { _, r -> VideoProbe.frameBitmap(r, 0, maxSide) } }
            .getOrElse { if (it is CancellationException) throw it else null }

    override suspend fun saveToMovies(path: String, name: String?): SavedVideo {
        val rel = relative(path) ?: throw VideoError.Unsupported("the path must be under ${SandboxPaths.WORKSPACE}")
        return dirs.tree.shared {
            withContext(Dispatchers.IO) {
                dirs.gate.openRead(workspace, rel).use { g ->
                    if (g.size > MAX_BYTES) throw VideoError.TooLarge(g.size)
                    val mime = mimeOf(path.substringAfterLast('.', ""))
                    VideoExporter(context).save(g.input(), mime, name ?: path.substringAfterLast('/'))
                }
            }
        }
    }

    /** Opened via workspace gate [path], decoded on the same handle. */
    private suspend fun <T> probe(path: String, block: (GatedFile, MediaMetadataRetriever) -> T): T {
        val rel = relative(path) ?: throw VideoError.Unsupported("the path must be under ${SandboxPaths.WORKSPACE}")
        return dirs.tree.shared {
            withContext(Dispatchers.IO) {
                dirs.gate.openRead(workspace, rel).use { g ->
                    try {
                        VideoProbe.open(g) { r -> block(g, r) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: VideoError) {
                        throw e
                    } catch (e: Exception) {
                        throw VideoError.BadVideo(e.message ?: "cannot decode this video")
                    }
                }
            }
        }
    }

    private fun relative(path: String): String? {
        val prefix = SandboxPaths.WORKSPACE + "/"
        val p = path.trim()
        if (!p.startsWith(prefix)) return null
        val rel = p.removePrefix(prefix)
        if (rel.isEmpty() || rel.split('/').any { it.isEmpty() || it == "." || it == ".." }) return null
        return rel
    }

    private fun mimeOf(ext: String): String = when (ext.lowercase()) {
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "mov" -> "video/quicktime"
        "3gp" -> "video/3gpp"
        "m4v" -> "video/x-m4v"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase())?.takeIf { it.startsWith("video/") } ?: "video/mp4"
    }

    companion object {
        /** The upper limit for saving and sharing a workspace video. */
        const val MAX_BYTES = 1024L * 1024 * 1024
        /** The longer side of the frame to show the model. */
        private const val FRAME_SIDE = 1280
    }
}
