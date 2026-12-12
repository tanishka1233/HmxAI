package com.hmx.assistant.core.tool

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * Last line of defence for tool results (R24).
 *
 * Every tool result is a JSON object whose `ok` field decides success. Ports and plugins parse
 * device and web state loosely, so a result can arrive with a string `ok`, without `ok`, or as
 * a failure with nothing the model can act on. The loop would otherwise treat it as an opaque
 * failure and retry blindly.
 *
 * The normalizer repairs only what is unambiguous, and keeps well-formed results exactly as they
 * are, including key order (snapshots and tests compare the JSON). Existing keys are replaced in
 * place; missing ones are appended. Deliberate reports that say `ok: false` with their own
 * detail (`reason`, `status`, `reported`, `subtype`, `error`, `message`) are never rewritten.
 */
internal object ToolResultSchema {
    fun normalize(tool: String, content: JsonObject): JsonObject {
        val okPrim = content["ok"] as? JsonPrimitive
        val ok = okPrim?.let(::flagOf)
        val error = (content["error"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        val message = (content["message"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            // A success: keep the data, repair a string flag into a real boolean in place.
            ok == true && error == null -> if (okPrim?.booleanOrNull == true) content else withOk(content, true)
            // An error field without a flag still tells us the call failed.
            ok == null && error != null -> repairFailure(tool, content, error, message)
            // No flag at all: data means success (the loop already treated it that way).
            ok == null -> if (content.isEmpty()) repairFailure(tool, content, null, message) else withOk(content, true)
            // ok is false (or true with a contradicting error): a failure.
            else -> repairFailure(tool, content, error, message)
        }
    }

    private fun repairFailure(tool: String, content: JsonObject, error: String?, message: String?): JsonObject {
        var out = content
        // A real boolean is left alone; strings and contradictions become a real false.
        if ((content["ok"] as? JsonPrimitive)?.booleanOrNull != false) out = withOk(out, false)
        // Only a failure with nothing to act on gets a message; a tool that reports its own
        // reason/status/subtype already told the model what happened.
        val hasDetail = error != null || message != null || DETAIL_KEYS.any { it in content }
        if (!hasDetail) {
            val text = "\"$tool\" reported a failure without details. The action may not have run; re-read the current screen before retrying."
            out = JsonObject(out + ("message" to JsonPrimitive(text)))
        }
        return out
    }

    /** Replaces `ok` in place so key order is unchanged, and uses a real JSON boolean. */
    private fun withOk(content: JsonObject, value: Boolean): JsonObject = JsonObject(content + ("ok" to JsonPrimitive(value)))

    /** Reads a boolean `ok` from a real boolean or the strings "true"/"false". */
    private fun flagOf(p: JsonPrimitive): Boolean? = when {
        p.isString -> when (p.contentOrNull?.trim()?.lowercase()) {
            "true" -> true
            "false" -> false
            else -> null
        }
        else -> p.booleanOrNull
    }

    /** Keys that already describe a deliberate non-success result. */
    private val DETAIL_KEYS = setOf("reason", "status", "reported", "subtype", "note", "error", "message", "recoverable")
}
