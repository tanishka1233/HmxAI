package com.hmx.assistant.core.tool

import com.hmx.assistant.core.model.TokenEstimate
import com.hmx.assistant.core.model.ToolSpec
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** A tool is given to the definition of the model; the parameter table is used both to generate schema and to reject unknown fields. */
internal class ToolDef(
    val name: String,
    val description: String,
    val props: Map<String, JsonObject> = emptyMap(),
    val required: List<String> = emptyList(),
) {
    val allowed: Set<String> = props.keys + "reason"
    /** reason in the parameters are the tool's own fields (such as the reason for the takeover), not additional instructions. */
    val ownReason = "reason" in props

    fun spec() = ToolSpec(name, description, schema(compact = false))

    /**
     * The description actually sent to the model. Long guidance is moved behind tool help; the schema (parameters, types,
     * required fields) is untouched, so the model can still call the tool from the short form alone.
     */
    fun sent() = ToolSpec(name, compactDescription(description), schema(compact = true))

    private fun schema(compact: Boolean) = buildJsonObject {
        put("type", "object")
        put("properties", buildJsonObject {
            props.forEach { (k, v) ->
                val description = v["description"]?.jsonPrimitive?.contentOrNull
                put(k, if (compact && description != null)
                    JsonObject(v + ("description" to JsonPrimitive(compactPropertyDescription(description))))
                else v)
            }
            if (!ownReason) put("reason", str(REASON_NOTE))
        })
        put("required", JsonArray(required.map { JsonPrimitive(it) }))
        put("additionalProperties", false)
    }.toString()
}

internal fun str(d: String, enum: List<String>? = null) = buildJsonObject {
    put("type", "string"); put("description", d)
    enum?.let { put("enum", JsonArray(it.map(::JsonPrimitive))) }
}

internal fun int(d: String, min: Int? = null, max: Int? = null) = buildJsonObject {
    put("type", "integer"); put("description", d)
    min?.let { put("minimum", it) }; max?.let { put("maximum", it) }
}

internal fun num(d: String, min: Double? = null, max: Double? = null) = buildJsonObject {
    put("type", "number"); put("description", d)
    min?.let { put("minimum", it) }; max?.let { put("maximum", it) }
}

internal fun bool(d: String) = buildJsonObject { put("type", "boolean"); put("description", d) }

internal fun strArray(d: String, max: Int) = buildJsonObject {
    put("type", "array"); put("description", d); put("maxItems", max)
    put("items", buildJsonObject { put("type", "string") })
}

/**
 * reason (intention description) attached to each tool. The complete semantics (why, showing it to the user, using the user language) has been written once in principles,
 * There is only a short pointer here that connects the field to the "label of this step" to prevent the same paragraph from being repeated in schema in dozens of tools.
 */
internal const val REASON_NOTE = "Short note shown to the user as the step label."

/**
 * Token ceiling for the one-line tool description sent with every request. The full text stays available through tool_help;
 * this keeps the per-request tool surface small without removing parameters or changing how a tool is called.
 */
internal const val COMPACT_TOOL_TOKENS = 44

/** Keep each parameter's complete first sentence: unlike general guidance, this sentence defines how to form valid arguments. */
private fun compactPropertyDescription(full: String): String {
    val flat = full.replace(Regex("\\s+"), " ").trim()
    if (flat.isEmpty()) return flat
    val end = (0 until flat.length - 1).firstOrNull { flat[it] in ".!?。！？" && flat[it + 1].isWhitespace() }
    return if (end == null) flat else flat.substring(0, end + 1)
}

/** First sentence of [full], flattened to one line and clipped to [COMPACT_TOOL_TOKENS]. */
internal fun compactDescription(full: String, maxTokens: Int = COMPACT_TOOL_TOKENS): String {
    val flat = full.replace(Regex("\\s+"), " ").trim()
    if (flat.isEmpty()) return flat
    var end = flat.length
    for (i in 0 until flat.length - 1) {
        if (flat[i] in ".!?。！？" && flat[i + 1].isWhitespace()) { end = i + 1; break }
    }
    val one = flat.substring(0, end).trim()
    return if (TokenEstimate.of(one) <= maxTokens) one else TokenEstimate.clip(one, maxTokens, "…")
}

internal const val COORD = "Normalized 0-999 (0,0 is top-left, 999,999 is bottom-right) over the latest screen."
internal const val REF = "Element ref such as @e3 from the latest read of this screen; must be paired with its snapshotId."
internal const val SNAP = "snapshotId of the screen read that produced the ref. A mismatch returns ref_expired."
