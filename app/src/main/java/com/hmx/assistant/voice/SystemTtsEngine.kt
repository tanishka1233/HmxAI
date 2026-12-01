package com.hmx.assistant.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.util.Locale

/** The result of setting the timbre by name: it is used, this timbre does not exist in this engine (or the timbre data is not installed), and the engine error occurs. */
enum class SystemVoiceResult { Applied, NotOffered, Failed }

/**
 * A one-time facade for system [TextToSpeech]. Each synthesis operation creates a new engine, which is [shutdown] when used.
 * So the engine is made into an injectable interface: JVM The test uses a fake engine to drive the synthetic state machine, and the real machine touches [TextToSpeech].
 * The interface only uses the JVM type (Locale/File/ function), the callback is an ordinary lambda, and no Android listener appears in the interface.
 */
interface SystemTtsEngine {
    /** Asynchronous initialization; callback once [onInit](TextToSpeech.SUCCESS or TextToSpeech.ERROR) after completion. */
    fun init(onInit: (status: Int) -> Unit)

    /** Returns TextToSpeech.LANG_AVAILABLE / LANG_MISSING_DATA / LANG_NOT_SUPPORTED. */
    fun setLanguage(locale: Locale): Int

    fun setSpeechRate(rate: Float): Int

    /** Press [android.speech.tts.Voice.getName] to set the tone. */
    fun setVoice(voiceName: String): SystemVoiceResult

    /** Register the synthesis progress callback; [onError] only takes utteranceId, and the error code is normalized by the real engine. */
    fun setOnUtteranceProgressListener(onDone: (utteranceId: String) -> Unit, onError: (utteranceId: String) -> Unit)

    /** Synthesizes to [file]; returns TextToSpeech.SUCCESS or TextToSpeech.ERROR. */
    fun synthesizeToFile(text: String, file: File, utteranceId: String): Int

    fun stop()

    fun shutdown()
}

/**
 * Real implementation: Each instance holds its own [TextToSpeech], and the caller is guaranteed to shut down after one synthesis.
 * [enginePackage] If empty, the default engine of the phone will be used; if the specified engine is not installed, [TextToSpeech] will connect to the default engine.
 * When the connection is connected but the initialization fails, return to the default engine and try again.
 */
class AndroidSystemTtsEngine(
    context: Context,
    private val enginePackage: String? = null,
) : SystemTtsEngine {
    private val context = context.applicationContext
    private var tts: TextToSpeech? = null

    override fun init(onInit: (status: Int) -> Unit) {
        val engine = enginePackage?.takeIf { it.isNotBlank() }
        if (engine == null) {
            tts = TextToSpeech(context) { status -> onInit(status) }
            return
        }
        tts = TextToSpeech(context, { status ->
            if (status == TextToSpeech.SUCCESS) {
                onInit(status)
            } else {
                runCatching { tts?.shutdown() }
                tts = TextToSpeech(context) { fallback -> onInit(fallback) }
            }
        }, engine)
    }

    override fun setLanguage(locale: Locale): Int = tts?.setLanguage(locale) ?: TextToSpeech.ERROR

    override fun setVoice(voiceName: String): SystemVoiceResult {
        val t = tts ?: return SystemVoiceResult.Failed
        return try {
            val voice = t.voices?.firstOrNull { it.name == voiceName && !it.notInstalled() }
                ?: return SystemVoiceResult.NotOffered
            if (t.setVoice(voice) == TextToSpeech.SUCCESS) SystemVoiceResult.Applied else SystemVoiceResult.Failed
        } catch (e: RuntimeException) {
            // When the engine process dies getVoices/setVoice may be thrown directly
            SystemVoiceResult.Failed
        }
    }

    override fun setSpeechRate(rate: Float): Int = tts?.setSpeechRate(rate) ?: TextToSpeech.ERROR

    override fun setOnUtteranceProgressListener(onDone: (String) -> Unit, onError: (String) -> Unit) {
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) {}
            override fun onDone(utteranceId: String) = onDone(utteranceId)
            override fun onError(utteranceId: String) = onError(utteranceId)
            override fun onError(utteranceId: String, errorCode: Int) = onError(utteranceId)
        })
    }

    override fun synthesizeToFile(text: String, file: File, utteranceId: String): Int =
        tts?.synthesizeToFile(text, null, file, utteranceId) ?: TextToSpeech.ERROR

    override fun stop() {
        runCatching { tts?.stop() }
    }

    override fun shutdown() {
        runCatching { tts?.shutdown() }
        tts = null
    }
}

/** The engine says that the data for this sound has not yet been downloaded to the phone. */
internal fun android.speech.tts.Voice.notInstalled(): Boolean =
    features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) == true
