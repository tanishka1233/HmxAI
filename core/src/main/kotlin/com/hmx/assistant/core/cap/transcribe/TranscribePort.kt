package com.hmx.assistant.core.cap.transcribe

/** Convert a workspace audio to text. */
interface TranscribePort {
    /** The path is `/workspace/...`; reading files, selecting service providers, and sending requests are all done by App. */
    suspend fun transcribe(path: String, language: String?): Transcript
}

/** Transcription result; [language] is the language given by the service provider/settings, I don’t know it is null. */
class Transcript(val text: String, val language: String? = null)

/** Translate your own errors; service provider errors of HTTP are still written as [com.hmx.assistant.core.model.ModelError]. */
sealed class TranscribeError(message: String) : Exception(message) {
    class Unsupported(message: String) : TranscribeError(message)
    class TooLarge(val bytes: Long) : TranscribeError("audio is too large")
    class BadAudio(message: String) : TranscribeError(message)
}
