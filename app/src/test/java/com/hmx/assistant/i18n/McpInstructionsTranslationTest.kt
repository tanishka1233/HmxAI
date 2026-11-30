package com.hmx.assistant.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The entire description copied from the two "Copy" buttons on the "Connect to Computer" page (`mcp_cli_install_prompt` installation guide, `mcp_usb_client_instructions`
 * MCP Client Configuration Instructions) are for Agent on the computer and are output by interface language; translations are required in each non-English language. The number of entries and placeholders match,
 * When the content is the original English sentence, [StringResourcesTest] cannot be found, and the four language directories have English.
 */
class McpInstructionsTranslationTest {
    private val names = listOf("mcp_cli_install_prompt", "mcp_usb_client_instructions")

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

    private val en = ResFileTexts.english

    @Test
    fun computerLinkInstructionsAreTranslatedEverywhere() {
        assertTrue(names.all { it in en.strings })
        val leftInEnglish = others.flatMap { (folder, locale) ->
            val texts = ResFileTexts(folder, locale)
            names.filter { name -> texts.strings[name] == en.strings[name] }.map { name -> "$folder/$name" }
        }
        assertEquals(emptyList<String>(), leftInEnglish)
    }
}
