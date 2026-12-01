package com.hmx.assistant.voice.model.adapters

import android.content.Context
import com.hmx.assistant.core.model.TtsCapabilities
import com.hmx.assistant.core.model.TtsModel
import com.hmx.assistant.i18n.AppLanguage
import com.hmx.assistant.voice.AndroidSystemTtsEngine
import com.hmx.assistant.voice.SystemTtsEngine
import com.hmx.assistant.voice.SystemTtsModel
import com.hmx.assistant.voice.model.ResolvedVoiceModel
import com.hmx.assistant.voice.model.TtsProtocol
import com.hmx.assistant.voice.model.VoiceCapability
import com.hmx.assistant.voice.model.VoiceModelError
import java.io.File

/**
 * The built-in Android system TTS: synthesizes a complete WAV at a time, non-streaming, and the capability statement is not handed over to the cloud or a second set of playback paths.
 * Which engine to use to see [com.hmx.assistant.voice.model.TtsBinding.engine](empty = the phone's default engine) in the binding.
 */
class AndroidSystemTtsAdapter(
    private val engineFactory: (context: Context, enginePackage: String?) -> SystemTtsEngine =
        { context, enginePackage -> AndroidSystemTtsEngine(context, enginePackage) },
) : TtsAdapter {
    override val protocol = TtsProtocol.AndroidSystem

    override fun create(context: Context, model: ResolvedVoiceModel, capabilities: TtsCapabilities): TtsModel {
        val binding = model.model.tts ?: throw VoiceModelError.Unsupported(VoiceCapability.TTS)
        if (binding.protocol != protocol) throw VoiceModelError.Unsupported(VoiceCapability.TTS, binding.protocol.name)
        val app = context.applicationContext
        val engine = binding.engine.trim().ifEmpty { null }
        return SystemTtsModel(
            context = app,
            engineFactory = { engineFactory(it, engine) },
            resolvedLanguage = { AppLanguage.resolved(app) },
            outputDir = { File(app.cacheDir, "voice") },
            maxChars = capabilities.maxChars,
        )
    }
}
