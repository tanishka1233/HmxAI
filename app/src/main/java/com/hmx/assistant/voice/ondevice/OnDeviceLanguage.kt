package com.hmx.assistant.voice.ondevice

import com.hmx.assistant.i18n.AppLanguage
import java.util.Locale

/** Correspondence between speech recognition language tags and offline model language codes, and recommendation of voice packages by interface language. */
object OnDeviceLanguage {

    /** Some models (Whisper) still use the old code: Hebrew iw, Javanese jw. */
    private val modelAliases = mapOf("he" to "iw", "jv" to "jw")

    /** For the language part in the language tag (removing the writing system and region), replace the old code with the current code: `zh-Hans-CN` → `zh`, `in-ID` → `id`. */
    fun languagePart(speechTag: String?): String? {
        if (speechTag.isNullOrBlank()) return null
        return Locale.forLanguageTag(speechTag).language.takeIf { it.isNotEmpty() }?.let(AppLanguage::modernCode)
    }

    /** The language code used by the model; when the model does not support this language or does not provide a language, it returns null, indicating that the model can make its own decisions. */
    fun pick(speechTag: String?, languages: List<String>): String? {
        val code = languagePart(speechTag) ?: return null
        if (code in languages) return code
        return modelAliases[code]?.takeIf { it in languages }
    }

    /** Recommended voice packs based on interface language; press [system] when following the system to convert to a supported interface language (English is not supported). */
    fun recommended(catalog: VoicePackCatalog, app: AppLanguage, system: Locale = Locale.getDefault()): VoicePackEntry? {
        val tag = (if (app == AppLanguage.System) appLanguageFor(system) else app).tag ?: return null
        return catalog.packs.firstOrNull { tag in it.recommendedFor }
    }

    /**
     * The interface language corresponding to [system] is consistent with the result when [AppLanguage.resolved] follows the system, but does not require Context and does not depend on ICU:
     * When there is no written writing system for Chinese, Taiwan, Hong Kong, and Macao use Traditional Chinese, and the rest use Simplified Chinese.
     */
    internal fun appLanguageFor(system: Locale): AppLanguage =
        AppLanguage.fromTag(system.toLanguageTag()) { tag ->
            if (Locale.forLanguageTag(tag).country in setOf("TW", "HK", "MO")) "Hant" else "Hans"
        }
}
