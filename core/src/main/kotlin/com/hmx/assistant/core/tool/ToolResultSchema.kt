package com.hmx.assistant.core.tool

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Last line of defence for tool results (R24).
 *
 * Every tool result is a JSON object whose `ok` field decides success. Ports and plugins parse
 * device and web state loosely, so a result can arrive without `ok`, with a string `ok`, or as
 * a failure without `error`/`message`. The loop would otherwise treat it as an opaque failure
 * and retry blindly. This normalizer repairs what is unambiguous and turns the rest into an
 * actionable error, so the model always gets a readable outcome.
 */
internal object ToolResultSchema {
    const val MALFORMED = "malformed_result"

    fun normalize(tool: String, content: JsonObject): JsonObject {
        val flag = (content["ok"] as? JsonPrimitive)?.let { p ->
            when {
                p.isString -> p.contentOrNull?.lowercase()?.let { if (it == "true") true else if (it == "false") false else null }
                else -> p.booleanOrNull
            }
        }
        val error = (content["error"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            // Success stays as it is; the tool may carry its own optional fields.
            flag == true && error == null -> content
            // A failure, or a contradictory "ok": keep the reported reason and fill what is missing.
            flag != null -> failure(tool, content, error ?: MALFORMED)
            // No boolean flag: an error field still tells us the call failed.
            error != null -> failure(tool, content, error)
            // Nothing to go on. Do not pretend it worked.
            content.isEmpty() -> failure(tool, content, MALFORMED)
            // A result with data but no flag is treated as success, and the flag is filled for the loop.
            else -> JsonObject(content + ("ok" to JsonPrimitive(true)))
        }
    }

    private fun failure(tool: String, content: JsonObject, error: String): JsonObject {
        val message = (content["message"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (error == MALFORMED) {
                "\"$tool\" returned a result without a usable ok flag. The action may not have run; re-read the current screen before retrying."
            } else {
                "\"$tool\" reported \"$error\" without details. Re-read the current state, then retry or choose another approach."
            }
        return buildJsonObject {
            content.forEach { (k, v) -> if (k !in setOf("ok", "error", "message", "recoverable")) put(k, v) }
            put("ok", false)
            put("error", error)
            put("message", message)
            put("recoverable", (content["recoverable"] as? JsonPrimitive)?.booleanOrNull ?: true)
        }
    }
}
