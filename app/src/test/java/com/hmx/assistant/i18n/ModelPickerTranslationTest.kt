package com.hmx.assistant.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The copy of the "Main Model of this Dialogue" panel (`chat_model_*`), "Model Group" page (`models_group*`) and backup model (`main_fallback_*`),
 * There must be a translation in every non-English language: when the number of entries and placeholders are correct, but the content is the original English text, [StringResourcesTest] cannot be found,
 * The Turkish and Persian catalogs were once entirely in English. Entries that have the same English spelling are listed in [sameSpelling].
 */
class ModelPickerTranslationTest {
    private val prefixes = listOf("chat_model_", "models_group", "main_fallback_")

    private val others = listOf(
        "values-zh" to Locale.SIMPLIFIED_CHINESE,
        "values-b+zh+Hant" to Locale.TRADITIONAL_CHINESE,
        "values-ja" to Locale.JAPANESE,
        "values-ko" to Locale.KOREAN,
        "values-es" to Locale.forLanguageTag("es"),
        "values-pt" to Locale.forLanguageTag("pt"),
        "values-ru" to Locale.forLanguageTag("ru"),
        "values-tr" to Locale.forLanguageTag("tr"),
        "values-ar" to Locale.forLanguageTag("ar"),
        "values-fa" to Locale.forLanguageTag("fa"),
        // The Indonesian resource folder follows Android's old language code in
        "values-in" to Locale.forLanguageTag("id"),
        "values-vi" to Locale.forLanguageTag("vi"),
    )

    /** Language folder/entry name: The spelling in this language is inherently the same as in English. */
    private val sameSpelling = setOf(
        "values-tr/chat_model_chip_model",
        "values-in/chat_model_chip_model",
        "values-in/models_group_edit",
    )

    private val en = ResFileTexts.english

    @Test
    fun modelPickerTextsAreTranslatedEverywhere() {
        val names = en.strings.keys.filter { name -> prefixes.any { name.startsWith(it) } }
        assertTrue(names.size > 40)
        val leftInEnglish = others.flatMap { (folder, locale) ->
            val texts = ResFileTexts(folder, locale)
            names.filter { name -> "$folder/$name" !in sameSpelling && texts.strings[name] == en.strings[name] }
                .map { name -> "$folder/$name" }
        }
        assertEquals(emptyList<String>(), leftInEnglish)
    }
}
