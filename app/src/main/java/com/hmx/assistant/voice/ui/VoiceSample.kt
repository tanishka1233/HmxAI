package com.hmx.assistant.voice.ui

import android.content.Context
import android.content.res.Configuration
import com.hmx.assistant.R
import com.hmx.assistant.i18n.AppLanguage
import com.hmx.assistant.i18n.tr
import java.util.Locale

/** The interface has translations in this language: the audition sentences can be said in the timbre's own language. */
internal fun hasUiTranslation(locale: Locale): Boolean {
    val code = AppLanguage.modernCode(locale.language)
    return code.isNotEmpty() && AppLanguage.entries.any { it.language == code }
}

/**
 * A sentence used for audition/testing, from string resource voice_try_sample. When the sound has a language and the interface has a translation in this language, use that language.
 * Otherwise (no language is given, the interface does not have such a language), the current interface language is used, and no sentences are written in the code for any language.
 */
internal fun voiceSample(context: Context, voiceLocale: Locale? = null): String {
    val locale = voiceLocale?.takeIf(::hasUiTranslation) ?: return tr(R.string.voice_try_sample)
    val config = Configuration(context.resources.configuration).apply { setLocale(locale) }
    return context.createConfigurationContext(config).getString(R.string.voice_try_sample)
}
