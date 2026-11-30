package com.hmx.assistant.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import com.hmx.assistant.core.model.TtsCapabilities
import com.hmx.assistant.core.model.TtsModel
import com.hmx.assistant.core.model.TtsRequest
import com.hmx.assistant.core.model.TtsResponse
import com.hmx.assistant.i18n.AppLanguage
import com.hmx.assistant.voice.model.VoiceErrorCategory
import com.hmx.assistant.voice.model.VoiceModelError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale

/**
 * Synthesize a complete WAV non-streaming sound model with system [TextToSpeech]. Each synthesis creates a new engine and synthesizes it into a temporary file after initialization.
 * Wait for the completion callback of [SystemTtsEngine.setOnUtteranceProgressListener] before reading the bytes. Completion, error or cancellation will be stop/shutdown.
 * After returning [TtsResponse], it will be played by the existing [VoicePlayer] without opening a new play path or background service. Initialization and synthesis each have upper limits,
 * Pressing timeout fails when the engine does not respond or dies midway. Which engine to use is determined by [engineFactory] (the adapter is built according to [com.hmx.assistant.voice.model.TtsBinding.engine] in the directory).
 */
class SystemTtsModel(
    private val context: Context,
    private val engineFactory: (Context) -> SystemTtsEngine,
    private val resolvedLanguage: () -> AppLanguage,
    private val outputDir: () -> File,
    private val maxChars: Int = TtsCapabilities().maxChars,
    private val initTimeoutMs: Long = INIT_TIMEOUT_MS,
    private val synthesisTimeoutMs: Long = SYNTHESIS_TIMEOUT_MS,
) : TtsModel {
    override val name: String = "system-tts"
    override val capabilities: TtsCapabilities = TtsCapabilities(voices = null, maxChars = maxChars, formats = setOf("wav"))

    override suspend fun synthesize(request: TtsRequest): TtsResponse {
        val engine = engineFactory(context)
        return try {
            val ready = CompletableDeferred<Int>()
            engine.init { ready.complete(it) }
            // The engine does not respond (the process cannot start or is killed) and does not wait forever.
            val status = withTimeoutOrNull(initTimeoutMs) { ready.await() }
                ?: throw VoiceModelError.Protocol(
                    VoiceErrorCategory.TIMEOUT, "System text-to-speech engine did not respond",
                )
            if (status != TextToSpeech.SUCCESS) {
                throw VoiceModelError.Protocol(
                    VoiceErrorCategory.SYSTEM_UNAVAILABLE, "System text-to-speech engine is unavailable",
                )
            }

            // The timbre selected by the user has its own language. Once you use it, you no longer need to select the interface language; this engine does not have it (the engine has been changed, the name of other timbres left over from the old setting,
            // When the timbre data is deleted), the engine's default timbre will be used according to the interface language.
            val voiceName = request.voice?.trim().orEmpty()
            val voiceApplied = voiceName.isNotEmpty() && when (engine.setVoice(voiceName)) {
                SystemVoiceResult.Applied -> true
                SystemVoiceResult.NotOffered -> false
                SystemVoiceResult.Failed -> throw VoiceModelError.Protocol(
                    VoiceErrorCategory.SYSTEM_UNAVAILABLE, "System text-to-speech could not use the selected voice",
                )
            }
            if (!voiceApplied) {
                val locale = resolvedLanguage().speechTag?.let(Locale::forLanguageTag) ?: Locale.getDefault()
                when (engine.setLanguage(locale)) {
                    TextToSpeech.LANG_MISSING_DATA -> throw VoiceModelError.Protocol(
                        VoiceErrorCategory.SYSTEM_UNAVAILABLE, "System text-to-speech language data is missing",
                    )
                    TextToSpeech.LANG_NOT_SUPPORTED -> throw VoiceModelError.Protocol(
                        VoiceErrorCategory.SYSTEM_UNAVAILABLE, "System text-to-speech does not support this language",
                    )
                }
            }
            engine.setSpeechRate(request.speed ?: 1f)

            val dir = outputDir()
            dir.mkdirs()
            val file = File(dir, "mika-tts-${System.nanoTime()}.wav")
            val utteranceId = "mika-tts-${System.nanoTime()}"

            try {
                val complete = CompletableDeferred<Unit>()
                engine.setOnUtteranceProgressListener(
                    onDone = { complete.complete(Unit) },
                    onError = {
                        complete.completeExceptionally(
                            VoiceModelError.Protocol(
                                VoiceErrorCategory.SYSTEM_UNAVAILABLE, "System text-to-speech synthesis failed",
                            ),
                        )
                    },
                )
                if (engine.synthesizeToFile(request.text, file, utteranceId) != TextToSpeech.SUCCESS) {
                    throw VoiceModelError.Protocol(
                        VoiceErrorCategory.SYSTEM_UNAVAILABLE, "System text-to-speech synthesis failed",
                    )
                }
                // When the engine dies during synthesis, the progress callback will not come again.
                withTimeoutOrNull(synthesisTimeoutMs) { complete.await() }
                    ?: throw VoiceModelError.Protocol(
                        VoiceErrorCategory.TIMEOUT, "System text-to-speech engine stopped responding",
                    )

                val bytes = runCatching { file.readBytes() }.getOrDefault(ByteArray(0))
                if (bytes.isEmpty()) {
                    throw VoiceModelError.Protocol(
                        VoiceErrorCategory.PROTOCOL_ERROR, "System text-to-speech produced no audio",
                    )
                }
                TtsResponse(bytes, "audio/wav")
            } finally {
                runCatching { file.delete() }
            }
        } finally {
            runCatching { engine.stop() }
            runCatching { engine.shutdown() }
        }
    }

    companion object {
        const val INIT_TIMEOUT_MS = 10_000L
        const val SYNTHESIS_TIMEOUT_MS = 60_000L
    }
}
