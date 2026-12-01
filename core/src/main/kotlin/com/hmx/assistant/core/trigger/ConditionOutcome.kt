package com.hmx.assistant.core.trigger

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** The machine result of the condition check; neither failure to parse nor execution failure can be regarded as the condition not being met. */
sealed interface ConditionOutcome {
    /** [value] is the key value for comparison next time (such as "minimum ¥620"), and when the check is not given, it is null. */
    data class Checked(val met: Boolean, val evidence: String?, val value: String? = null) : ConditionOutcome
    data class Error(val reason: String) : ConditionOutcome

    companion object {
        const val VALUE_MAX = 80
        private const val EVIDENCE_MAX = 500

        fun parse(answer: String): ConditionOutcome {
            val raw = answer.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val body = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
                ?: return Error("The condition check returned no readable result")
            val met = (body["met"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
                ?: return Error("The condition check result is missing the met status")
            val evidence = text(body["evidence"])?.take(EVIDENCE_MAX)
            val value = text(body["value"])?.let(::normalize)?.ifEmpty { null }
            return Checked(met, evidence, value)
        }

        /** Strings, numbers, and Boolean are treated as they are; JSON null, objects, and arrays are treated as nothing. */
        private fun text(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content

        private val FORMAT = Regex("\\p{Cf}")
        // Android's regex (ICU) does not recognize inline tags such as (?U); use \p{Z} to accept full-width spaces, non-newline spaces and line/paragraph separators
        private val BLANK = Regex("[\\s\\p{Cc}\\p{Z}]+")

        /** The observed values will be entered into the planning page and the next inspection instructions: remove the format characters, combine the blanks and control characters into one space, and cut off by characters (code points) to [VALUE_MAX]. */
        private fun normalize(raw: String): String {
            val flat = raw.replace(FORMAT, "").replace(BLANK, " ").trim()
            if (flat.codePointCount(0, flat.length) <= VALUE_MAX) return flat
            return flat.substring(0, flat.offsetByCodePoints(0, VALUE_MAX)).trimEnd()
        }
    }
}
