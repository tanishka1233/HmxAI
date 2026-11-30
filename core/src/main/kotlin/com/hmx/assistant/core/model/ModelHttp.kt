package com.hmx.assistant.core.model

import com.hmx.assistant.core.net.jsonObjectOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * In addition to the conversation adapter, the same method should be used to report errors (such as speech-to-text): send a request to convert the HTTP status and error content to [ModelError].
 * The mapping itself is moved from each adapter as it is, and the adapter is changed here to avoid changing the two copies.
 */
object ModelHttp {
    class Reply(val status: Int, val retryAfter: String?, val body: String) {
        val ok: Boolean get() = status in 200..299
    }

    /** Make a request and read the reply; network failure throws [ModelError.Network], and canceling the coroutine will cancel the request. */
    suspend fun send(http: OkHttpClient, request: Request): Reply =
        HttpSupport.execute(http, request).let { Reply(it.status, it.retryAfter, it.body) }

    /**
     * OpenAI Wrong mapping of compatible interfaces (same set of dialogue and transliteration). [model] is the requested model name.
     * HTTP errors (>= 400) without more specific explanations will all be classified as [ModelError.Server](MK-1 Batch 2: Classification is based on status code, not body Can it be parsed?
     * The backup link can survive); only the content of HTTP 200 that cannot be parsed is [ModelError.BadResponse].
     */
    fun openAiError(status: Int, retryAfter: String?, body: String, model: String): ModelError =
        ModelAccessErrors.of(status, body, model) ?: reasoningEffortRejected(status, body) ?: when {
            status == 401 -> ModelError.Auth()
            status == 402 || body.contains("insufficient_quota") -> ModelError.QuotaExceeded()
            status == 429 -> ModelError.RateLimited(HttpSupport.retryAfterMs(retryAfter, body))
            contextTooLong(status, body) -> ModelError.ContextTooLong()
            status == 404 -> ModelError.ModelNotFound(model, ModelAccessErrors.jsonDetail(body))
            status == 403 -> ModelError.Auth()
            else -> fallback(status, body)
        }

    /** The end result when various error mapping companies cannot identify the specific cause: 5xx is a server error, and the rest >= 400 include error details, either error codes or incomprehensible replies. */
    fun fallback(status: Int, body: String): ModelError = when {
        status in 500..599 -> ModelError.Server(status)
        status >= 400 -> ModelError.Server(status, ModelAccessErrors.detail(body))
        else -> ModelError.BadResponse("HTTP $status ${body.take(200)}")
    }

    /** HTTP 200 Error frames in SSE are also handed over to retry and backup according to the HTTP error classification. */
    fun streamError(root: JsonObject): ModelError? {
        val error = root["error"] ?: return null
        val errorObject = error as? JsonObject
        val type = (errorObject?.get("type") as? JsonPrimitive)?.contentOrNull
            ?: (root["type"] as? JsonPrimitive)?.contentOrNull
        val detail = (errorObject?.get("message") as? JsonPrimitive)?.contentOrNull
        return when (type) {
            "rate_limit_error" -> ModelError.RateLimited(null)
            "overloaded_error" -> ModelError.Server(529, detail)
            else -> if (saysContextTooLong(error.toString())) ModelError.ContextTooLong()
            else ModelError.BadResponse(error.toString().take(200))
        }
    }

    /** HTTP The 400 error says that the request exceeds the context of the model (see [saysContextTooLong]). OpenAI compatible, Responses, Anthropic are shared by three interfaces; all three interfaces can be opened for services running on this machine. */
    fun contextTooLong(status: Int, body: String): Boolean = status == 400 && saysContextTooLong(body)

    /** HTTP 400 explicitly states that the thought intensity parameter is invalid. Only recognize parameter names or complete protocol fields, do not guess from any "unsupported" text. */
    fun reasoningEffortRejected(status: Int, body: String): ModelError.ReasoningEffortRejected? {
        if (status != 400) return null
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        val error = root?.get("error") as? JsonObject
        val param = (error?.get("param") as? JsonPrimitive)?.contentOrNull ?: (root?.get("param") as? JsonPrimitive)?.contentOrNull
        val lower = body.lowercase()
        val namesParameter = param in setOf("reasoning.effort", "reasoning_effort") ||
            (param == null && ("reasoning.effort" in lower || "reasoning_effort" in lower))
        val rejected = listOf("invalid", "unsupported", "not supported", "unknown").any { it in lower }
        return if (namesParameter && rejected) ModelError.ReasoningEffortRejected(ModelAccessErrors.detail(body)) else null
    }

    /**
     * The error message states that the request exceeds the context of the model. The original words of each company are different (`context_length_exceeded`, "maximum context length",
     * 「exceeds the available context size」、「is longer than the model's context length」、「exceeds the context window」、
     * "is greater than the context length", "is longer than the maximum model length" with pictures...):
     * Recognize "beyond / longer than / greater than / max" followed shortly (in the same sentence) by the length, size, upper limit, window or model length of the context, regardless of case;
     * The originally recognized `context_length`, "maximum context" are still the same; another recognized version of the local service is "loaded with context length of only".
     * Merely mentioning words like "context window" does not count: the error message may echo the words in the request.
     */
    internal fun saysContextTooLong(text: String): Boolean = CONTEXT_TOO_LONG.containsMatchIn(text)

    private val CONTEXT_TOO_LONG = Regex(
        """(?:exceed|longer than|larger than|greater than|max)[^.\n]{0,40}?(?:context[ _](?:length|size|limit|window)|model[ _]length)|context_length|maximum context|context length of only""",
        RegexOption.IGNORE_CASE,
    )

    private val json = Json { ignoreUnknownKeys = true }

    /** Gemini Error mapping of native interface. */
    fun geminiError(status: Int, retryAfter: String?, body: String, model: String): ModelError {
        val err = json.jsonObjectOrNull(body)?.get("error") as? JsonObject
        val st = (err?.get("status") as? JsonPrimitive)?.contentOrNull.orEmpty()
        val msg = (err?.get("message") as? JsonPrimitive)?.contentOrNull ?: body
        val lower = msg.lowercase()
        ModelAccessErrors.of(status, body, model)?.let { return it }
        return when {
            status == 401 || status == 403 -> ModelError.Auth()
            // The 429 of this model with zero quota have been deemed unusable; the remaining 429 are treated as retryable current limits (its current limit and quota copy are mixed and cannot be reliably distinguished)
            status == 429 || st == "RESOURCE_EXHAUSTED" -> ModelError.RateLimited(HttpSupport.retryAfterMs(retryAfter, msg))
            status == 404 -> ModelError.ModelNotFound(model, ModelAccessErrors.jsonDetail(body))
            status == 413 || (status == 400 && lower.contains("token") &&
                (lower.contains("exceed") || lower.contains("too long") || lower.contains("maximum"))) -> ModelError.ContextTooLong()
            else -> fallback(status, body)
        }
    }
}
