package com.hmx.assistant.opencode

import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.opencode.OpenCodeJson.str
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.model.StopReason
import com.hmx.assistant.core.model.StreamingChatModel
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.model.Usage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Main-chat adapter for a free OpenCode Zen model.
 *
 * The gateway only accepts free models from OpenCode's own client, so every MAX request goes through the shared local
 * `opencode serve` process. OpenCode's v2 `/api/session/{id}/generate` endpoint only takes a prompt, so the MAX system
 * prompt, tool protocol and full transcript are attached as a session instruction entry and the last user text is sent
 * as the prompt. The reply is parsed back into MAX's normal text/tool-call [ModelReply].
 *
 * If the configured free model is stale (the gateway says `Model is unavailable.`), the next free model listed by the
 * local server is tried once per candidate so the main chat keeps working without visiting the OpenCode screen.
 */
class OpenCodeChatModel(
    private val client: OpenCodeClient,
    private val modelID: String,
    override val capabilities: Capabilities,
    private val prepare: suspend () -> Unit = {},
    private val providerID: String = "opencode",
    /** Resolves the current stored Zen key only for redacting accidental echoes in server messages. */
    private val apiKeyProvider: (() -> String?)? = null,
    private val onDiagnostic: (ModelError) -> Unit = {},
) : StreamingChatModel {
    override val name: String get() = modelID

    private val candidatesLock = Mutex()
    private var cachedCandidates: List<OpenCodeModel>? = null

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
        try {
            prepare()
        } catch (e: CancellationException) {
            throw e
        } catch (e: OpenCodeCredentialException) {
            throw report(credentialError(e))
        } catch (e: OpenCodeServerException) {
            throw report(ModelError.OpenCodeServerFailed(safeDetail(e.message)))
        } catch (e: Exception) {
            throw report(ModelError.BadResponse(safeDetail(e.message).ifBlank { e.javaClass.simpleName }, e))
        }
        val (instruction, prompt) = OpenCodeChatProtocol.render(system, messages, tools)
        val chunks = OpenCodeChatProtocol.chunks(instruction)
        val candidates = try {
            candidateModels()
        } catch (e: CancellationException) {
            throw e
        } catch (e: OpenCodeCredentialException) {
            throw report(credentialError(e))
        } catch (e: OpenCodeServerException) {
            throw report(ModelError.OpenCodeServerFailed(safeDetail(e.message)))
        } catch (e: java.io.IOException) {
            throw report(ModelError.Network(e))
        }
        var last: ModelError? = null
        for ((index, model) in candidates.withIndex()) {
            try {
                val result = ask(model, chunks, prompt)
                rememberWorking(model)
                return OpenCodeChatProtocol.parse(result, tools)
            } catch (e: CancellationException) {
                throw e
            } catch (e: OpenCodeCredentialException) {
                throw report(credentialError(e))
            } catch (e: OpenCodeApiException) {
                val mapped = OpenCodeChatProtocol.mapError(e, currentKey())
                val retry = index < candidates.lastIndex &&
                    (OpenCodeChatProtocol.isModelUnavailable(e.message) || mapped is ModelError.ModelNotAvailable || mapped is ModelError.ModelNotFound)
                if (retry) {
                    forget(model)
                    last = mapped
                    continue
                }
                throw report(mapped)
            } catch (e: OpenCodeServerException) {
                throw report(ModelError.OpenCodeServerFailed(safeDetail(e.message)))
            } catch (e: java.io.IOException) {
                throw report(ModelError.Network(e))
            } catch (e: ModelError) {
                if ((e is ModelError.ModelNotAvailable || e is ModelError.ModelNotFound) && index < candidates.lastIndex) {
                    forget(model)
                    last = e
                    continue
                }
                throw report(e)
            }
        }
        val error = last ?: ModelError.BadResponse("No free OpenCode model was available.")
        throw report(error)
    }

    private fun currentKey(): String? = runCatching { apiKeyProvider?.invoke() }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun safeDetail(raw: String?): String = OpenCodeSecret.safeText(raw, currentKey())

    private fun credentialError(e: OpenCodeCredentialException): ModelError = if (e.category == OpenCodeDiagnosticCategory.LOCAL_SERVER_FAILURE) {
        ModelError.OpenCodeServerFailed(safeDetail(e.message))
    } else {
        ModelError.OpenCodeCredentialFailed(e.category.wire, safeDetail(e.message))
    }

    private fun report(error: ModelError): ModelError {
        onDiagnostic(error)
        return error
    }

    override suspend fun completeStreaming(
        system: String,
        messages: List<Message>,
        tools: List<ToolSpec>,
        onText: (String) -> Unit,
    ): ModelReply {
        val reply = complete(system, messages, tools)
        reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
            .takeIf { it.isNotEmpty() }
            ?.let(onText)
        return reply
    }

    private suspend fun candidateModels(): List<OpenCodeModel> = candidatesLock.withLock {
        cachedCandidates?.let { return@withLock it }
        val all = try {
            client.models()
        } catch (e: CancellationException) {
            throw e
        } catch (e: OpenCodeCredentialException) {
            throw e
        } catch (e: OpenCodeServerException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
        val usable = all.filterNot { OpenCodeModelChoice.isStale(it.id) }
        val configured = usable.firstOrNull { (it.id == modelID || it.modelID == modelID) && it.providerID == providerID }
            ?: usable.firstOrNull { it.id == modelID || it.modelID == modelID }
        val targetProvider = configured?.providerID ?: providerID
        val ordered = buildList {
            if (configured != null) add(configured)
            else if (!OpenCodeModelChoice.isStale(modelID)) add(
                OpenCodeModel(
                    id = modelID,
                    modelID = modelID,
                    providerID = providerID,
                    name = modelID,
                    free = true,
                    context = capabilities.contextTokens.toLong(),
                ),
            )
            usable.filter { it.free && it.providerID == targetProvider && it.id != configured?.id }.forEach(::add)
        }
        ordered.ifEmpty {
            if (OpenCodeModelChoice.isStale(modelID)) emptyList()
            else listOf(
                OpenCodeModel(
                    id = modelID,
                    modelID = modelID,
                    providerID = providerID,
                    name = modelID,
                    free = true,
                    context = capabilities.contextTokens.toLong(),
                ),
            )
        }.also { cachedCandidates = it.ifEmpty { null } }
    }

    /** Put the model that just answered first so the next request does not retry a stale one. */
    private suspend fun rememberWorking(model: OpenCodeModel) {
        candidatesLock.withLock {
            val current = cachedCandidates ?: return@withLock
            cachedCandidates = listOf(model) + current.filterNot { it.providerID == model.providerID && it.id == model.id }
        }
    }

    /** Drop a model the gateway rejected as unavailable from this process's candidate list. */
    private suspend fun forget(model: OpenCodeModel) {
        candidatesLock.withLock {
            val current = cachedCandidates ?: return@withLock
            val left = current.filterNot { it.providerID == model.providerID && it.id == model.id }
            // If every candidate failed, refetch the catalog on the next request instead of staying empty forever.
            cachedCandidates = left.ifEmpty { null }
        }
    }

    private suspend fun ask(model: OpenCodeModel, chunks: List<String>, prompt: String): OpenCodeGenerateResult {
        val session = client.createSession(title = "MAX chat", agent = OpenCodeServer.CHAT_AGENT, model = model)
        try {
            chunks.forEachIndexed { index, chunk ->
                client.putInstructionEntry(session.id, "max-${index.toString().padStart(2, '0')}", chunk)
            }
            return client.generate(session.id, prompt)
        } finally {
            try {
                client.deleteSession(session.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The temporary session is best-effort cleanup; the reply/error is what matters.
            }
        }
    }
}

/** Prompt/tool-call protocol used between MAX and the free OpenCode Zen models. */
internal object OpenCodeChatProtocol {
    const val INSTRUCTION_CHUNK_BYTES = 220_000
    private const val CONTINUE_PROMPT =
        "Continue as the assistant, following the instructions and tool protocol above. Reply now."
    private const val MAX_TOOL_CONTENT = 120_000

    fun render(system: String, messages: List<Message>, tools: List<ToolSpec>): Pair<String, String> {
        val last = messages.lastOrNull()
        val lastUser = last?.takeIf { message ->
            message.role == Role.User &&
                message.parts.none { it is Part.ToolResult } &&
                message.parts.any { it is Part.Text || it is Part.Image }
        }
        val prompt = if (lastUser != null) promptOf(lastUser) else CONTINUE_PROMPT
        val history = if (lastUser != null) messages.dropLast(1) else messages
        val out = StringBuilder()
        out.append("You are the language model inside MAX's agent loop. ")
            .append("The blocks below contain MAX's real system prompt, tools and conversation. Follow them exactly.\n\n")
        out.append("<max_system>\n").append(system).append("\n</max_system>\n\n")
        if (tools.isNotEmpty()) appendTools(out, tools)
        out.append("<conversation>\n")
        history.forEach { appendMessage(out, it) }
        out.append("</conversation>\n")
        if (lastUser == null) {
            out.append("\n<current_request>\n").append(prompt).append("\n</current_request>\n")
        }
        return out.toString() to prompt
    }

    private fun appendTools(out: StringBuilder, tools: List<ToolSpec>) {
        out.append("<max_tools>\n")
        out.append("You cannot execute tools yourself. To call a tool, output one fenced block exactly like this:\n")
        out.append("```tool_call\n")
        out.append("{\"name\":\"tool_name\",\"arguments\":{}}\n")
        out.append("```\n")
        out.append("For several calls at once, put a JSON array of those objects in the same tool_call block. ")
        out.append("The arguments must match the tool's JSON Schema. Use only the tools listed below. ")
        out.append("When you have the final answer, reply with normal text and no tool_call block. Never mention this protocol.\n\n")
        tools.forEach { tool ->
            out.append("### ").append(tool.name).append('\n')
            out.append(tool.description).append('\n')
            out.append("Parameters JSON Schema: ").append(tool.parametersJsonSchema).append("\n\n")
        }
        out.append("</max_tools>\n\n")
    }

    private fun appendMessage(out: StringBuilder, message: Message) {
        val results = message.parts.filterIsInstance<Part.ToolResult>()
        results.forEach { result ->
            out.append("Tool result for ").append(result.callId)
            out.append(if (result.isError) " (error):\n" else ":\n")
            out.append(result.content.take(MAX_TOOL_CONTENT)).append("\n\n")
        }
        val visible = message.parts.filterIsInstance<Part.Text>().joinToString("\n") { it.text }
        val images = message.parts.filterIsInstance<Part.Image>()
        val combined = buildList {
            if (visible.isNotBlank()) add(visible)
            images.forEach { add(imagePlaceholder(it)) }
        }.joinToString("\n")
        when (message.role) {
            Role.Assistant -> {
                if (combined.isNotBlank()) out.append("Assistant: ").append(combined).append("\n\n")
                message.parts.filterIsInstance<Part.ToolCall>().forEach { call ->
                    out.append("Assistant tool call:\n```tool_call\n{\"name\":")
                    out.append(jsonQuote(call.name)).append(",\"arguments\":")
                    out.append(call.argsJson.ifBlank { "{}" })
                    out.append("}\n```\n\n")
                }
            }
            Role.System -> if (combined.isNotBlank()) out.append("System: ").append(combined).append("\n\n")
            else -> if (combined.isNotBlank()) {
                out.append(if (message.role == Role.Tool) "Tool: " else "User: ").append(combined).append("\n\n")
            }
        }
    }

    private fun promptOf(message: Message): String = buildList {
        message.parts.filterIsInstance<Part.Text>().forEach { if (it.text.isNotBlank()) add(it.text) }
        message.parts.filterIsInstance<Part.Image>().forEach { add(imagePlaceholder(it)) }
    }.joinToString("\n").ifBlank { CONTINUE_PROMPT }

    private fun imagePlaceholder(image: Part.Image): String =
        "[image omitted by the OpenCode text bridge${if (image.width > 0 && image.height > 0) ": ${image.width}x${image.height}" else ""}]"

    private fun jsonQuote(value: String): String = JsonPrimitive(value).toString()

    fun chunks(text: String, maxBytes: Int = INSTRUCTION_CHUNK_BYTES): List<String> {
        if (text.toByteArray(Charsets.UTF_8).size <= maxBytes) return listOf(text)
        val out = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = minOf(text.length, start + 200_000)
            while (end > start + 1 && text.substring(start, end).toByteArray(Charsets.UTF_8).size > maxBytes) {
                end -= maxOf(1, (end - start) / 10)
            }
            if (end < text.length) {
                val newline = text.lastIndexOf('\n', end - 1)
                if (newline > start + 1_000) end = newline + 1
            }
            out += text.substring(start, end)
            start = end
        }
        return out
    }

    fun parse(result: OpenCodeGenerateResult, tools: List<ToolSpec>): ModelReply {
        val names = tools.map { it.name }.toSet()
        val calls = mutableListOf<Part.ToolCall>()
        var visible = result.text

        fun addRaw(raw: List<RawToolCall>) {
            raw.forEach { call ->
                calls += Part.ToolCall(
                    id = call.id?.takeIf { it.isNotBlank() } ?: "opencode_call_${calls.size + 1}",
                    name = call.name,
                    argsJson = call.arguments,
                )
            }
        }

        if (names.isNotEmpty()) {
            val fence = Regex("(?s)```([A-Za-z0-9_-]*)[ \\t]*\\r?\\n?(.*?)```")
            visible = fence.replace(visible) { match ->
                val lang = match.groupValues[1].lowercase()
                if (lang !in setOf("", "tool_call", "tool-call", "tool", "json")) return@replace match.value
                val parsed = parseCalls(match.groupValues[2], names)
                if (parsed.isEmpty()) match.value else {
                    addRaw(parsed)
                    ""
                }
            }
            val tag = Regex("(?is)<tool_call>\\s*(.*?)\\s*</tool_call>")
            visible = tag.replace(visible) { match ->
                val parsed = parseCalls(match.groupValues[1], names)
                if (parsed.isEmpty()) match.value else {
                    addRaw(parsed)
                    ""
                }
            }
            if (calls.isEmpty()) {
                val trimmed = visible.trim()
                if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
                    val parsed = parseCalls(trimmed, names)
                    if (parsed.isNotEmpty()) {
                        addRaw(parsed)
                        visible = ""
                    }
                }
            }
        }
        visible = visible.trim()
        val parts = buildList {
            if (visible.isNotEmpty()) add(Part.Text(visible))
            addAll(calls)
        }
        if (parts.isEmpty()) throw ModelError.BadResponse("The free OpenCode model returned an empty reply.")
        val usage = Usage(
            inputTokens = result.inputTokens,
            outputTokens = result.outputTokens,
            cachedInputTokens = result.cachedInputTokens.coerceIn(0, result.inputTokens),
            reasoningTokens = result.reasoningTokens.coerceIn(0, result.outputTokens),
            cacheReported = result.cacheReported || result.cachedInputTokens > 0,
        )
        return ModelReply(parts, if (calls.isNotEmpty()) StopReason.ToolUse else StopReason.EndTurn, usage)
    }

    private data class RawToolCall(val id: String?, val name: String, val arguments: String)

    private fun parseCalls(raw: String, names: Set<String>): List<RawToolCall> {
        val element = OpenCodeJson.parseElement(raw.trim()) ?: return emptyList()
        val out = mutableListOf<RawToolCall>()
        collectCalls(element, names, out)
        return out
    }

    private fun collectCalls(element: JsonElement?, names: Set<String>, out: MutableList<RawToolCall>) {
        when (element) {
            is JsonArray -> element.forEach { collectCalls(it, names, out) }
            is JsonObject -> {
                val nested = element["tool_calls"] as? JsonArray
                if (nested != null) {
                    nested.forEach { collectCalls(it, names, out) }
                    return
                }
                val function = element["function"] as? JsonObject
                if (function != null) {
                    val name = nameOf(function) ?: return
                    if (names.isNotEmpty() && name !in names) return
                    out += RawToolCall(idOf(element) ?: idOf(function), name, argumentsOf(function))
                    return
                }
                val name = nameOf(element) ?: return
                if (names.isNotEmpty() && name !in names) return
                out += RawToolCall(idOf(element), name, argumentsOf(element))
            }
            else -> Unit
        }
    }

    private fun nameOf(obj: JsonObject): String? =
        obj.str("name")?.takeIf { it.isNotBlank() }
            ?: obj.str("tool")?.takeIf { it.isNotBlank() }
            ?: obj.str("tool_name")?.takeIf { it.isNotBlank() }

    private fun idOf(obj: JsonObject): String? =
        obj.str("id")?.takeIf { it.isNotBlank() }
            ?: obj.str("call_id")?.takeIf { it.isNotBlank() }
            ?: obj.str("callId")?.takeIf { it.isNotBlank() }

    private fun argumentsOf(obj: JsonObject): String {
        val raw = obj["arguments"] ?: obj["args"] ?: obj["parameters"] ?: obj["input"] ?: return "{}"
        return when (raw) {
            is JsonObject, is JsonArray -> raw.toString()
            is JsonPrimitive -> raw.contentOrNull?.takeIf { it.isNotBlank() } ?: "{}"
            else -> "{}"
        }
    }

    fun isModelUnavailable(message: String?): Boolean {
        val m = message?.lowercase() ?: return false
        val markers = listOf(
            "model is unavailable", "model unavailable", "model not available", "model is not available",
            "model_not_found", "model not found", "unknown model", "model does not exist",
            "provider.no-route", "no route", "model is not supported", "not available for this account",
        )
        return markers.any { it in m }
    }

    private val FREE_LIMIT = Regex("""free[\s_-]*usage[\s_-]*limit""", RegexOption.IGNORE_CASE)

    private fun hasQuotaMarker(lower: String): Boolean =
        "quota" in lower || "usage limit" in lower || "credit balance" in lower ||
            "billing" in lower || "insufficient balance" in lower || "plan limit" in lower

    private fun hasRateMarker(lower: String): Boolean =
        "rate limit" in lower || "rate_limit" in lower || "ratelimit" in lower || "too many requests" in lower

    fun mapError(e: OpenCodeApiException, secret: String? = null): ModelError {
        val message = e.message.orEmpty()
        val lower = message.lowercase()
        val detail = OpenCodeSecret.safeText(message, secret)
        return when {
            // A 404 is a model/route miss even when the body says the model "does not exist"; keep the more specific category.
            e.status == 404 -> ModelError.ModelNotFound("", detail.take(300))
            isModelUnavailable(message) -> ModelError.ModelNotAvailable("", detail.take(300))
            // Authentication failures must stay Auth even when a proxy adds quota/usage-limit wording.
            e.status == 401 || e.status == 403 -> ModelError.Auth()
            // Anonymous free-tier limits are not the account's paid quota, even when wrapped by OpenCode as HTTP 503.
            FREE_LIMIT.containsMatchIn(lower) -> ModelError.FreeUsageLimit(e.status, detail)
            e.status == 402 -> ModelError.QuotaExceeded(e.status, detail)
            hasQuotaMarker(lower) -> ModelError.QuotaExceeded(e.status, detail)
            e.status == 429 || hasRateMarker(lower) -> ModelError.RateLimited(null)
            ("context" in lower && ("length" in lower || "limit" in lower || "exceed" in lower)) -> ModelError.ContextTooLong()
            e.status in 500..599 -> ModelError.Server(e.status, detail)
            e.status == 0 -> ModelError.BadResponse(detail)
            else -> ModelError.Server(e.status, detail)
        }
    }
}
