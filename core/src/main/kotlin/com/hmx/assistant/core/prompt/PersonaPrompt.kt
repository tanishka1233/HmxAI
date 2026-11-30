package com.hmx.assistant.core.prompt

import com.hmx.assistant.core.model.TokenEstimate

/**
 * Personality prompt word layer: a fixed sentence corresponding to the interface option ([PersonaStyle]) plus a text written by the user, after the identity, guidelines, and general rules, and before the description of each ability.
 * Fixed head and tail at `prompts/persona/layer.md`: It explains what the personality can and cannot be changed, and makes it clear that the personality is not the user’s information.
 * No actions can be authorized. Tag-like text in the text will be escaped, control characters and bidi control characters will be removed, and the length is limited to token.
 * The zero-width connector is retained (used for Persian writing and emoticon combinations), so invisible characters are allowed to be sandwiched between letters when recognizing tags.
 *
 * When the personality is not selected, or the options in the personality are all default values ​​and the text is empty, [layer] returns null, and the system prompt word is the same byte by byte as without this function.
 */
object PersonaPrompt {
    const val MAX_NAME = 40
    /** The assistant calls itself by default. */
    const val DEFAULT_NICKNAME = "MAX"
    /** The title can have up to this many characters (according to code points). */
    const val MAX_NICKNAME = 16
    const val MAX_PROMPT_CHARS = 4_000
    /** There is a hard upper limit for spelling prompt words into the text; the storage layer is limited again by character to prevent bypassing. */
    const val MAX_PROMPT_TOKENS = 3_000

    private val NEWLINES = Regex("[\\r\\n]+")
    /** `persona` Seven letters, formatting characters (zero-width spaces, zero-width connectors, soft hyphens...) are allowed between two adjacent ones. */
    private const val SPLIT_WORD = """p\p{Cf}*e\p{Cf}*r\p{Cf}*s\p{Cf}*o\p{Cf}*n\p{Cf}*a"""
    /** Label-like text: half-width or full-width angle brackets, there can be spaces before and after slashes, and words can be separated by invisible characters. */
    private val TAG_LIKE = Regex("""(?i)[<\uFF1C]\s*/?[\s\p{Cf}]*$SPLIT_WORD(?![\p{L}\p{N}_])[^>\uFF1E]*[>\uFF1E]""")
    /** Control symbols for changing the display direction: ALM, LRM, RLM, embedded/overwritten (U+202A–202E), isolated (U+2066–2069). */
    private val BIDI = Regex("[\\u061C\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]")

    /** Fixed sentence of option: key → original text (`prompts/persona/style.md`, the format is the same as feedback file). */
    private val styleText: Map<String, String> by lazy { Feedback.parse(Prompts.read("persona/style.md")).toMap() }

    /**
     * The assembled layer. The sentence of the option comes first (each line is one line, add "-" in front), the text written by the user comes last, and there is a blank line in the middle;
     * When there is only text, it is the same byte by byte as before adding options. If the options are all defaulted and the text is empty and there is nothing to spell, null will be returned.
     */
    fun layer(
        name: String, body: String, style: PersonaStyle = PersonaStyle.DEFAULT, assistant: String = DEFAULT_NICKNAME,
    ): String? {
        val n = escapeName(name)
        val own = content(body, style)
        if (own.isBlank()) return null
        return Prompts.fill(Prompts.read("persona/layer.md"), mapOf("name" to n, "body" to own, "assistant" to nickname(assistant)))
    }

    /**
     * The paragraph in the personality block that belongs to this set of personalities: the sentence of the option plus the text written by the user (cleaned), and it is exactly the same as what was put in [layer].
     * Use it to color this section and the fixed head and tail separately during interface preview. If there is neither, it is an empty string.
     */
    fun content(body: String, style: PersonaStyle = PersonaStyle.DEFAULT): String =
        listOf(styleLines(style), cleanBody(body)).filter { it.isNotBlank() }.joinToString("\n\n")

    /**
     * Title: The assistant’s self-proclaimed name, which enters a fixed identity sentence (outside the fence of the personality block), so only the characters that should be in the name are left:
     * Letters, numbers, combination marks, spaces, as well as hyphens, spaces and zero-width non-hyphen used in Persian; all other characters are removed.
     * Continuous blanks are combined into one space, up to [MAX_NICKNAME] words; if it is empty after cleaning, use [DEFAULT_NICKNAME].
     */
    fun nickname(raw: String?): String {
        val kept = StringBuilder()
        var i = 0
        val text = raw.orEmpty()
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            when {
                Character.isLetterOrDigit(cp) || cp in NICKNAME_MARKS -> kept.appendCodePoint(cp)
                Character.getType(cp).toByte() in COMBINING -> kept.appendCodePoint(cp)
                Character.isWhitespace(cp) -> kept.append(' ')
            }
        }
        val collapsed = kept.toString().replace(Regex(" +"), " ").trim()
        val clipped = if (collapsed.codePointCount(0, collapsed.length) <= MAX_NICKNAME) collapsed
        else collapsed.substring(0, collapsed.offsetByCodePoints(0, MAX_NICKNAME)).trim()
        return clipped.ifEmpty { DEFAULT_NICKNAME }
    }

    /** Can the title entered by the user be used as it is? You can leave it blank (which is the default), otherwise it must be the same before and after cleaning (no words are removed or truncated). The interface prompts accordingly. */
    fun nicknameAccepted(raw: String): Boolean = raw.isBlank() || nickname(raw) == raw.trim().replace(Regex("\\s+"), " ")

    private val NICKNAME_MARKS = setOf('-'.code, '·'.code, '・'.code, 0x200C)
    private val COMBINING = setOf(Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK)

    /** The lines corresponding to the options are all empty strings by default. The sentences are the code's own and have not been cleaned. */
    internal fun styleLines(style: PersonaStyle): String =
        style.keys().joinToString("\n") { key -> "- " + checkNotNull(styleText[key]) { "missing persona style $key" } }

    /** All keys in style.md (check for testing: each option value has one sentence, no redundant). */
    internal val styleKeys: Set<String> get() = styleText.keys

    /** Enter the name into the `name="…"` attribute: first remove line breaks, control characters and bidi control characters, limit the length, and then escape to avoid truncated entities remaining in the attribute. */
    internal fun escapeName(name: String): String = name.trim()
        .replace(NEWLINES, " ")
        .filterNot { it.isISOControl() }
        .replace(BIDI, "")
        .take(MAX_NAME)
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    /** Text: Remove the control characters and bidi control characters, escape the label-like text, and then press token for safe truncation. */
    internal fun cleanBody(body: String): String {
        val text = body.trim()
            .filterNot { it.isISOControl() && it != '\n' && it != '\t' }
            .replace(BIDI, "")
            .replace(TAG_LIKE) { m -> m.value.replace(Regex("[<\uFF1C]"), "&lt;").replace(Regex("[>\uFF1E]"), "&gt;") }
        return TokenEstimate.clip(text, MAX_PROMPT_TOKENS)
    }
}
