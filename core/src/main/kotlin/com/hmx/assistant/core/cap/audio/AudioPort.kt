package com.hmx.assistant.core.cap.audio

import com.hmx.assistant.core.model.SavedAudio
import com.hmx.assistant.core.model.StoredAudio
import com.hmx.assistant.core.model.TtsCapabilities
import com.hmx.assistant.core.model.TtsRequest
import com.hmx.assistant.core.model.TtsResponse

/**
 * The App side of the audio capability is implemented: adjust TTS, write the synthesis results into the workspace, and save the workspace audio into the music library.
 * Path normalization, symbolic link checking, and file handle verification are all done by the App side; the core only recognizes `/workspace/...`.
 */
interface AudioPort {
    val modelName: String
    val capabilities: TtsCapabilities

    /** Synthesize a paragraph; if failed, throw [com.hmx.assistant.core.model.ModelError] or [com.hmx.assistant.core.model.TtsError]. */
    suspend fun synthesize(request: TtsRequest): TtsResponse

    /** Write the synthesis result into the work area `/workspace/out/audio/` and return the final path; write it into the work area gate. */
    suspend fun store(response: TtsResponse, nameHint: String?, text: String): StoredAudio

    /** Save the audio in the workspace to `Music/MAX` (MediaStore.Audio). */
    suspend fun saveToMusic(path: String, name: String?): SavedAudio

    /** Synthesize and play a paragraph on the local machine (does not drop into the workspace and does not send); the same error will be thrown when it fails. */
    suspend fun speak(request: TtsRequest)
}
