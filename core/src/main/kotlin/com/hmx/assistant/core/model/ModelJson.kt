package com.hmx.assistant.core.model

import com.hmx.assistant.core.net.jsonObjectOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Read the JSON returned by the read model as required (verification conclusions, route matching, memory changes...). Different models have different styles of submission: code blocks, a few sentences before and after,
 * Think of a paragraph before giving it, an object is followed by a description with curly braces, the key name is in different case or writing. These are uniformly tolerated here;
 * If you really can’t pronounce it, ask again and make sure it only requires JSON([completeParsed]).
 */
object ModelJson {
    private val lenient = Json { isLenient = true; ignoreUnknownKeys = true }

    /** The first balanced bracket fragment in the reply that can be read as a JSON object (parentheses in the string do not count); not null. */
    fun firstObject(text: String): JsonObject? {
        var from = text.indexOf('{')
        while (from >= 0) {
            val end = balancedEnd(text, from)
            if (end > from) {
                val obj = lenient.jsonObjectOrNull(text.substring(from, end + 1))
                if (obj != null) return obj
            }
            from = text.indexOf('{', from + 1)
        }
        return null
    }

    /** Position from [start] to where the `{` is balanced; -1 if unbalanced. */
    private fun balancedEnd(s: String, start: Int): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until s.length) {
            val c = s[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> if (--depth == 0) return i
            }
        }
        return -1
    }

    /** Remove uppercase and lowercase letters, underscores, hyphens, and spaces before key name comparison (differences in writing in verdict, Verdict, and final_verdict. */
    private fun key(k: String) = k.lowercase().filter { it.isLetterOrDigit() }

    /** Press [names] to search in order (different writing methods will be recognized); none of them are null. */
    fun JsonObject.field(vararg names: String): JsonElement? {
        for (n in names) {
            this[n]?.let { return it }
            val want = key(n)
            entries.firstOrNull { key(it.key) == want }?.let { return it.value }
        }
        return null
    }

    /** I made up a sentence when I couldn't read it the first time. */
    const val JSON_ONLY = "The previous reply could not be parsed as JSON. Output only one JSON object: no code fences, no other text, and follow the format in the system prompt."

    /**
     * Adjust the model once and use [parse] to read the reply; if you can’t read it out, just follow that reply with [JSON_ONLY] and ask again. Neither time behaves null.
     * Model errors (exceptions) are thrown to the caller as usual.
     */
    suspend fun <T : Any> completeParsed(model: ChatModel, system: String, messages: List<Message>, parse: (String) -> T?): T? {
        val first = model.complete(system, messages, emptyList())
        val firstText = first.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        parse(firstText)?.let { return it }
        val retry = messages + Message(Role.Assistant, listOf(Part.Text(firstText.ifBlank { "(empty)" })), Author.MAX) +
            Message(Role.User, listOf(Part.Text(JSON_ONLY)), Author.MAX)
        val second = model.complete(system, retry, emptyList())
        return parse(second.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
    }
}
