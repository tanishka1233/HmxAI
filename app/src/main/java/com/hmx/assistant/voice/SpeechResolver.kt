package com.hmx.assistant.voice

import com.hmx.assistant.settings.Provider

/**
 * The mobile phone has its own recognition capability: the system says whether it has ([available]), whether it is recognized on the local machine (not connected to the Internet),
 * And when we tried it on this phone, we were ignored ([responsive]; the system said it was available and the request was sent but no callback was given, so it was recorded as false).
 */
data class SystemCapability(val available: Boolean, val onDevice: Boolean, val responsive: Boolean = true) {
    /** It can really be used for dictation: the system has it and it is not recorded as unresponsive. */
    val usable get() = available && responsive
}

/** The recognition engine actually used this time; if the selected thing is no longer available, [Unavailable] and the reason will be given, and the interface will prompt. */
sealed interface SpeechEngineSpec {
    data class System(val onDevice: Boolean) : SpeechEngineSpec
    data class Provider(val provider: com.hmx.assistant.settings.Provider, val model: String, val method: TranscribeMethod) : SpeechEngineSpec
    data class Doubao(val resourceId: String) : SpeechEngineSpec
    data class FunAsr(val url: String, val language: AsrLanguage = AsrLanguage.Auto) : SpeechEngineSpec
    data class Bailian(val model: String, val region: BailianRegion, val workspace: String = "", val language: AsrLanguage = AsrLanguage.Auto) : SpeechEngineSpec
    /** A vendor's own recognition API (upload per utterance). */
    data class Vendor(val model: String) : SpeechEngineSpec
    /** This machine recognizes offline and uses the installed voice package [packId]. */
    data class OnDevice(val packId: String) : SpeechEngineSpec
    data class Unavailable(val why: Why) : SpeechEngineSpec
    /**
     * [SystemNoResponse]: The built-in identification system of the mobile phone says it has it, but there has been no response after sending the request (it has been noted down and will be cleared when the user selects it again).
     * [SystemFailed]: The built-in recognition of the mobile phone failed to start, you can try again; it is not assumed that the service does not exist or the microphone is occupied.
     * [VoicePackMissing]: The selected local voice package is not installed (for example, after restoring from backup). It can be used without re-selecting after downloading.
     * [OnDeviceUnsupported]: This device cannot run native recognition (the processor architecture does not support it), or it cannot be used in situations such as making calls.
     */
    enum class Why {
        Off, NoSystemNoModel, SystemGone, SystemNoResponse, SystemFailed, ProviderGone, DoubaoNotConfigured, BailianNotConfigured,
        VoicePackMissing, OnDeviceUnsupported,
    }
}

/** Compare the user's choices, mobile phone capabilities and existing service providers to figure out which engine to use this time. Pure function, does not touch the system. */
object SpeechResolver {
    /**
     * [autoPack] is an installed voice package that can be "automatically" returned to (see [com.hmx.assistant.voice.ondevice.OnDeviceAuto]);
     * Use it only when the built-in recognition on the phone cannot be used, otherwise don't look at it.
     */
    fun resolve(
        choice: SpeechChoice,
        system: SystemCapability,
        providers: List<Provider>,
        autoPack: String? = null,
    ): SpeechEngineSpec = when (choice) {
        SpeechChoice.Off -> SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.Off)
        is SpeechChoice.Doubao -> if (choice.resourceId in DoubaoProtocol.resources) SpeechEngineSpec.Doubao(choice.resourceId)
            else SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.DoubaoNotConfigured)
        is SpeechChoice.FunAsr -> SpeechEngineSpec.FunAsr(choice.url, choice.language)
        // Whether Key is saved or not? Check again when opening a session by VoiceInput (Key does not enter the selection), here just press the selection button
        is SpeechChoice.Bailian -> SpeechEngineSpec.Bailian(choice.model, choice.region, choice.workspace, choice.language)
        // If the built-in recognition is available, use it (you can pronounce words while speaking); if it cannot be used, fall back to the installed voice package; if not, just tell the truth and set it up.
        // Don’t quietly switch to a service provider model that costs money
        SpeechChoice.Auto -> when {
            system.usable -> SpeechEngineSpec.System(system.onDevice)
            autoPack != null -> SpeechEngineSpec.OnDevice(autoPack)
            system.available -> SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.SystemNoResponse)
            else -> SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.NoSystemNoModel)
        }
        SpeechChoice.System -> when {
            system.usable -> SpeechEngineSpec.System(system.onDevice)
            system.available -> SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.SystemNoResponse)
            else -> SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.SystemGone)
        }
        is SpeechChoice.Provider -> {
            val p = providers.firstOrNull { it.id == choice.providerId }
            when {
                p == null -> SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.ProviderGone)
                else -> SpeechEngineSpec.Provider(p, choice.model, choice.method)
            }
        }
    }
}
