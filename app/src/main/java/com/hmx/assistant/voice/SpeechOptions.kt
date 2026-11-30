package com.hmx.assistant.voice

import com.hmx.assistant.R
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.settings.Provider

/**
 * The pure logic used in "speech to text" in Settings › Model: how to group service providers on the selection page, and what to write on the right side of the usage card.
 * It does not touch the interface and network, so it can be tested directly.
 */
object SpeechOptions {
    /**
     * Select a group in the page: [models] Only put the ones like speech models. There is another manual entry under each group (the interface is responsible):
     * Service providers' model lists are often incomplete, and voice models are especially easy to miss, or they may not provide a list at all.
     */
    data class Group(val provider: Provider, val models: List<String>)

    /** There are one group of service providers that can do transliteration; the models are listed according to the list given by the service provider, and the purpose is not guessed by name. */
    fun groups(providers: List<Provider>): List<Group> =
        providers.filter(Transcriber::supports).map { provider ->
            Group(provider, provider.models.orEmpty().map { it.id })
        }

    /** The two lines on the right side of the card: [title] indicates what was selected, [sub] indicates supplements (maybe none), and when [subOk] is true, supplements are marked with "available" green. */
    data class Summary(val title: String, val sub: String?, val subOk: Boolean)

    fun summary(choice: SpeechChoice, system: SystemCapability, providers: List<Provider>): Summary {
        val unset = Summary(tr(R.string.settings_not_set), null, false)
        // The system says yes, but no response after trying
        val silent = Summary(tr(R.string.speech_system), tr(R.string.speech_system_silent), false)
        return when (choice) {
            SpeechChoice.Off -> Summary(tr(R.string.models_off), null, false)
            is SpeechChoice.Doubao -> Summary(tr(R.string.speech_doubao_model), tr(R.string.speech_doubao_provider), false)
            is SpeechChoice.FunAsr -> Summary(tr(R.string.speech_funasr_model), FunAsrProtocol.hostOf(choice.url), false)
            is SpeechChoice.Bailian -> Summary(
                choice.model,
                tr(R.string.speech_bailian_provider) + " · " + tr(if (choice.region == BailianRegion.Singapore) R.string.speech_bailian_singapore else R.string.speech_bailian_beijing),
                false,
            )
            SpeechChoice.Auto -> when {
                system.usable -> systemSummary(system)
                system.available -> silent
                else -> unset
            }
            SpeechChoice.System -> when {
                // I clearly chose to bring it with my phone, but now I can’t use it: tell the truth and don’t quietly change it to another one
                system.usable -> systemSummary(system)
                system.available -> silent
                else -> Summary(tr(R.string.speech_system), tr(R.string.speech_system_gone), false)
            }
            is SpeechChoice.Provider -> {
                val p = providers.firstOrNull { it.id == choice.providerId } ?: return unset
                Summary(choice.model, p.name, false)
            }
        }
    }

    /** This is what you would say when a service that transfers while talking fails to connect in the settings page; it does not include the original words of the server. */
    fun probeFailure(e: Throwable): String = when {
        e is ModelError.Auth || e is LiveAsrError && e.auth -> tr(R.string.speech_live_auth)
        e is LiveAsrError -> tr(R.string.speech_live_refused, e.code)
        e is ModelError.RateLimited -> tr(R.string.speech_live_refused, "429")
        else -> tr(R.string.speech_live_unreachable)
    }

    private fun systemSummary(system: SystemCapability) = Summary(
        tr(R.string.speech_system),
        tr(if (system.onDevice) R.string.speech_system_offline else R.string.speech_system_online),
        subOk = system.onDevice,
    )
}
