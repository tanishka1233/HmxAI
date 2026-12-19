package com.hmx.assistant.opencode

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** One OpenCode session as the app lists it. */
data class OpenCodeSession(
    val id: String,
    val title: String,
    val updated: Long,
    val cost: Double,
    val tokensIn: Long,
    val tokensOut: Long,
)

/** A chat model the running server offers. [free] is true when every price is zero (the Zen free tier). */
data class OpenCodeModel(
    /** The catalog identity used in `Model.Ref` (`Model.Info.id`). */
    val id: String,
    /** The upstream model id the provider expects (`Model.Info.modelID`); usually the same as [id]. */
    val modelID: String = id,
    val providerID: String,
    val name: String,
    val free: Boolean,
    val context: Long,
)

/** One stored OpenCode integration credential; the secret itself is reduced to a fingerprint and never retained. */
data class OpenCodeCredential(
    val id: String,
    val integrationID: String,
    val label: String,
    val active: Boolean,
    val type: String,
    val keyFingerprint: String? = null,
)

data class OpenCodeToolRun(val name: String, val status: String, val summary: String)

/** A user or assistant message flattened for the chat list. */
data class OpenCodeMessage(
    val id: String,
    val role: String,
    val text: String,
    val reasoning: String,
    val tools: List<OpenCodeToolRun>,
    val error: String?,
    val created: Long,
)

data class OpenCodePermission(
    val id: String,
    val sessionID: String,
    val action: String,
    val resources: List<String>,
    val message: String?,
)

data class OpenCodeFormOption(val value: String, val label: String)

data class OpenCodeFormField(
    val key: String,
    val type: String,
    val title: String,
    val description: String,
    val required: Boolean,
    val options: List<OpenCodeFormOption>,
    val default: String?,
)

data class OpenCodeForm(
    val id: String,
    val sessionID: String,
    val title: String,
    val fields: List<OpenCodeFormField>,
)

data class OpenCodeDiff(
    val file: String,
    val patch: String,
    val additions: Int,
    val deletions: Int,
    val status: String,
)

/** One server-sent event; only the fields MAX shows are decoded, [data] keeps the rest. */
data class OpenCodeEvent(
    val type: String,
    val sessionID: String?,
    val assistantMessageID: String?,
    val delta: String?,
    val data: JsonObject,
)

/** Parsing helpers shared by the HTTP client and its tests; the v2 API wraps almost everything in `data`. */
object OpenCodeJson {
    fun parseObject(text: String): JsonObject? = runCatching { parseElement(text) as? JsonObject }.getOrNull()

    fun parseElement(text: String): JsonElement? = runCatching {
        kotlinx.serialization.json.Json.parseToJsonElement(text)
    }.getOrNull()

    fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
    fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    fun JsonObject.num(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
    fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.let { if (it.isString) null else it.content.toBooleanStrictOrNull() }

    fun session(json: JsonObject): OpenCodeSession {
        val time = json.obj("time")
        val tokens = json.obj("tokens")
        return OpenCodeSession(
            id = json.str("id").orEmpty(),
            title = json.str("title").orEmpty(),
            updated = time?.num("updated")?.toLong() ?: time?.num("created")?.toLong() ?: 0L,
            cost = json.num("cost") ?: 0.0,
            tokensIn = tokens?.num("input")?.toLong() ?: 0L,
            tokensOut = tokens?.num("output")?.toLong() ?: 0L,
        )
    }

    fun model(json: JsonObject): OpenCodeModel? {
        if (json.bool("enabled") == false) return null
        val type = json.str("type")
        if (type != null && type != "chat") return null
        val costs = json.arr("cost").orEmpty()
        val free = costs.isEmpty() || costs.all { cost ->
            val c = cost as? JsonObject ?: return@all false
            (c.num("input") ?: 0.0) == 0.0 && (c.num("output") ?: 0.0) == 0.0
        }
        val modelID = json.str("modelID")?.takeIf { it.isNotBlank() } ?: return null
        val providerID = json.str("providerID")?.takeIf { it.isNotBlank() } ?: return null
        return OpenCodeModel(
            id = json.str("id")?.takeIf { it.isNotBlank() } ?: modelID,
            modelID = modelID,
            providerID = providerID,
            name = json.str("name") ?: modelID,
            free = free,
            context = json.obj("limit")?.num("context")?.toLong() ?: 0L,
        )
    }

    fun credential(json: JsonObject): OpenCodeCredential? {
        val id = json.str("id")?.takeIf { it.isNotBlank() } ?: return null
        val integrationID = json.str("integrationID")?.takeIf { it.isNotBlank() } ?: return null
        val value = json.obj("value")
        val type = value?.str("type").orEmpty()
        val fingerprint = if (type == "key") {
            value?.str("key")?.takeIf { it.isNotEmpty() }?.let(OpenCodeSecret::fingerprint)
        } else null
        return OpenCodeCredential(
            id = id,
            integrationID = integrationID,
            label = json.str("label").orEmpty(),
            active = json.bool("active") ?: false,
            type = type,
            keyFingerprint = fingerprint,
        )
    }

    fun message(json: JsonObject): OpenCodeMessage? {
        val type = json.str("type") ?: return null
        val time = json.obj("time")
        return when (type) {
            "user" -> OpenCodeMessage(
                id = json.str("id").orEmpty(),
                role = "user",
                text = json.str("text").orEmpty(),
                reasoning = "",
                tools = emptyList(),
                error = null,
                created = time?.num("created")?.toLong() ?: 0L,
            )
            "assistant" -> {
                val texts = mutableListOf<String>()
                val reasoning = mutableListOf<String>()
                val tools = mutableListOf<OpenCodeToolRun>()
                for (part in json.arr("content").orEmpty()) {
                    val p = part as? JsonObject ?: continue
                    when (p.str("type")) {
                        "text" -> p.str("text")?.takeIf { it.isNotBlank() }?.let(texts::add)
                        "reasoning" -> p.str("text")?.takeIf { it.isNotBlank() }?.let(reasoning::add)
                        "tool" -> {
                            val state = p.obj("state")
                            val status = state?.str("status") ?: ""
                            tools += OpenCodeToolRun(
                                name = p.str("name").orEmpty(),
                                status = status,
                                summary = state?.let(::toolSummary).orEmpty(),
                            )
                        }
                    }
                }
                OpenCodeMessage(
                    id = json.str("id").orEmpty(),
                    role = "assistant",
                    text = texts.joinToString("\n\n"),
                    reasoning = reasoning.joinToString("\n\n"),
                    tools = tools,
                    error = json.obj("error")?.let { it.str("message") ?: it.str("type") },
                    created = time?.num("created")?.toLong() ?: 0L,
                )
            }
            else -> null
        }
    }

    fun permission(json: JsonObject): OpenCodePermission = OpenCodePermission(
        id = json.str("id").orEmpty(),
        sessionID = json.str("sessionID").orEmpty(),
        action = json.str("action").orEmpty(),
        resources = json.arr("resources").orEmpty().mapNotNull { (it as? JsonPrimitive)?.content },
        message = json.str("message"),
    )

    fun form(json: JsonObject): OpenCodeForm = OpenCodeForm(
        id = json.str("id").orEmpty(),
        sessionID = json.str("sessionID").orEmpty(),
        title = json.str("title").orEmpty(),
        fields = json.arr("fields").orEmpty().mapNotNull { (it as? JsonObject)?.let(::formField) },
    )

    fun formField(json: JsonObject): OpenCodeFormField {
        val type = json.str("type").orEmpty()
        val default = (json["default"] as? JsonPrimitive)?.let { if (it.isString) it.content else it.content }
        return OpenCodeFormField(
            key = json.str("key").orEmpty(),
            type = type,
            title = json.str("title") ?: json.str("key").orEmpty(),
            description = json.str("description").orEmpty(),
            required = json.bool("required") ?: false,
            options = json.arr("options").orEmpty().mapNotNull { option ->
                val o = option as? JsonObject ?: return@mapNotNull null
                val value = o.str("value") ?: o.str("id") ?: return@mapNotNull null
                OpenCodeFormOption(value, o.str("label") ?: o.str("title") ?: value)
            },
            default = default,
        )
    }

    fun diff(json: JsonObject): OpenCodeDiff = OpenCodeDiff(
        file = json.str("file").orEmpty(),
        patch = json.str("patch").orEmpty(),
        additions = json.int("additions") ?: 0,
        deletions = json.int("deletions") ?: 0,
        status = json.str("status").orEmpty(),
    )

    fun event(json: JsonObject): OpenCodeEvent? {
        val type = json.str("type") ?: return null
        val data = json.obj("data") ?: JsonObject(emptyMap())
        return OpenCodeEvent(
            type = type,
            sessionID = data.str("sessionID") ?: data.obj("form")?.str("sessionID"),
            assistantMessageID = data.str("assistantMessageID"),
            delta = data.str("delta"),
            data = data,
        )
    }

    private fun toolSummary(state: JsonObject): String {
        val input = state.obj("input")
        val command = input?.str("command") ?: input?.str("filePath") ?: input?.str("path") ?: input?.str("pattern")
        if (!command.isNullOrBlank()) return command.take(120)
        val content = state.arr("content").orEmpty().firstOrNull() as? JsonObject
        return content?.str("text")?.lineSequence()?.firstOrNull()?.take(120).orEmpty()
    }
}

/** Picks the model for the OpenCode agent screen: keep the current one if the list still has it, otherwise prefer a free Zen model. */
object OpenCodeModelChoice {
    /** Models the catalog still lists but the upstream gateway has retired; never choose or offer them. */
    val STALE_IDS: Set<String> = setOf("tidepool-alpha-free")

    fun isStale(id: String): Boolean = id.trim().lowercase() in STALE_IDS

    fun choose(current: OpenCodeModel?, models: List<OpenCodeModel>): OpenCodeModel? {
        val usable = models.filterNot { isStale(it.id) }
        val kept = current?.let { c -> usable.firstOrNull { it.id == c.id && it.providerID == c.providerID } }
        return kept
            ?: usable.firstOrNull { it.free && it.id == "big-pickle" }
            ?: usable.firstOrNull { it.free }
            ?: usable.firstOrNull()
    }

    /** The next free model after [current], skipping [current] and any ids in [exclude]. */
    fun nextFree(current: OpenCodeModel?, models: List<OpenCodeModel>, exclude: Set<String> = emptySet()): OpenCodeModel? {
        val currentId = current?.let { it.providerID to it.id }
        return models.firstOrNull {
            it.free && !isStale(it.id) && (it.providerID to it.id) != currentId && it.id !in exclude
        }
    }
}
