package com.hmx.assistant.core.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Take it out when the field is JSON; numbers, Boolean, null, objects, and arrays are not counted. */
internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

/** When the field is any JSON original value, its text is taken (numbers and Boolean are also counted, and whether it is a string is not checked); null, object, and array are not counted. */
internal fun JsonObject.scalar(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

/** Use this [Json] configuration to parse it into a JSON object; if it is not a legal JSON, or the top level is not an object, null will be returned. */
internal fun Json.jsonObjectOrNull(text: String): JsonObject? =
    try { parseToJsonElement(text) as? JsonObject } catch (e: Exception) { null }
