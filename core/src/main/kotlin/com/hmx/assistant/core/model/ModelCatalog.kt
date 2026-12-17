package com.hmx.assistant.core.model

import com.hmx.assistant.core.net.jsonObjectOrNull
import com.hmx.assistant.core.net.str
import com.hmx.assistant.core.net.ProxyFailure
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * A model listed by the service provider. The capability field is null, which means that the interface is not provided, and the caller uses its own initial value. I won’t guess here.
 *
 * Some service providers have models under Key that use different interface protocols. The protocol and address are written for each model in the list (`api` table).
 * [endpoint] is the one that MAX will say. When calling this model, press it to select the adapter and address; when calling this model, press the interface type of the service provider.
 * [unsupportedApis] is a protocol name that is stated but not mentioned by MAX: such a model call must fail and will not be selected (see [usable]).
 * [chat] is an interface, but it does not say that it is a dialogue model (`type` is chat / embedding / rerank..., or whether there is text in the output modal); it does not say that it is null.
 */
data class ListedModel(
    val id: String,
    val displayName: String = "",
    val toolCalls: Boolean? = null,
    val vision: Boolean? = null,
    val contextTokens: Int? = null,
    val reasoning: Boolean? = null,
    val endpoint: ModelEndpoint? = null,
    val unsupportedApis: List<String> = emptyList(),
    val chat: Boolean? = null,
    /** The listed price is zero for both input and output (OpenCode Zen's free tier). null means the list did not say. */
    val free: Boolean? = null,
    /** The thinking gear clearly given by the service provider; null means unknown, and the empty list means there is no optional gear. Keep the order of service providers. */
    val reasoningEfforts: List<String>? = null,
    /**
     * The service provider specifies the thinking methods accepted by this model (the ones supported in the Anthropic list `capabilities.thinking.types`,
     * Such as `adaptive`, `enabled`, `disabled`); null means nothing is said.
     */
    val thinkingTypes: List<String>? = null,
    /**
     * The interface specifies which protocols this model can use (some aggregation services are given by `supported_endpoints`, such as `/chat/completions`,
     * `/messages`);null means not saying anything. Calling with an interface type that is not among them must fail, see [ModelProtocol.ofPath].
     */
    val protocols: List<ModelProtocol>? = null,
) {
    val usable: Boolean get() = endpoint != null || unsupportedApis.isEmpty()
}

/** `api` in the model list represents the recognized interface protocol; [wire] is the key name in the table. */
enum class ModelProtocol(val wire: String) {
    /** OpenAI Chat Completions, called by [OpenAiCompatModel]. */
    ChatCompletions("chat-completions"),
    /** Anthropic Messages, called by [AnthropicModel]. */
    Messages("messages"),
    /** Gemini generateContent, called by [GeminiModel]. */
    GenerateContent("generate-content"),
    /** OpenAI Responses, called by [ResponsesModel]. Ranked last: the same model has also written the first few, so the first few are still used. */
    Responses("responses");

    companion object {
        fun of(wire: String?): ModelProtocol? = entries.firstOrNull { it.wire == wire }

        /**
         * Recognize the protocol by endpoint path: Some aggregation services use `supported_endpoints` to specify which endpoints each model can reach (`/chat/completions`,
         * `/messages`, `/responses`, `/v1beta/models/{model}:generateContent`), only write the path but not the protocol name. Not recognized as null.
         *
         * Only recognize `…:generateContent` this kind Gemini Generate endpoint: naked `/models` (or `/v1/models`, `/provider/v1/models`)
         * It is the endpoint of the model. Listing it does not mean that it can be adjusted. According to it, determining "can be generated" will cause the model that should not be tested to be tested once, so I would rather not recognize it.
         */
        fun ofPath(path: String?): ModelProtocol? {
            val p = path?.trim()?.trimEnd('/')?.lowercase() ?: return null
            return when {
                p.endsWith("/chat/completions") -> ChatCompletions
                p.endsWith("/messages") -> Messages
                p.endsWith("/responses") -> Responses
                p.endsWith(":generatecontent") -> GenerateContent
                else -> null
            }
        }
    }
}

/**
 * An interface specified separately by a model: protocol, the address given in the list ([baseUrl], is the root of this protocol, such as `…/anthropic/v1`),
 * And in which field the compatible interface places the thinking content ([reasoningField], such as `reasoning_content`; not mentioned as null).
 */
data class ModelEndpoint(val protocol: ModelProtocol, val baseUrl: String, val reasoningField: String? = null) {
    /**
     * Base URL handed to the adapter. The adapter itself connects to the version path: [AnthropicModel] to `/v1/messages`, [GeminiModel] to
     * `/v1beta/models/…`, so remove the paragraph at the end of the list address to avoid duplication; Chat Completions only accept `/chat/completions`,
     * Responses Only connect `/responses` and use it as is.
     */
    val adapterBaseUrl: String
        get() {
            val url = baseUrl.trim().trimEnd('/')
            return when (protocol) {
                ModelProtocol.ChatCompletions, ModelProtocol.Responses -> url
                ModelProtocol.Messages -> url.removeSuffix("/v1")
                ModelProtocol.GenerateContent -> url.removeSuffix("/v1beta")
            }
        }
}

/** Why the column model fails; [text] is the reason for people to see. */
enum class ListFailure(val text: String) {
    BadUrl("接口地址不对,要以 http:// 或 https:// 开头"),
    Auth("API Key 无效或没有权限"),
    /** The pasted Key contains characters that cannot fit into the HTTP header. The request was not sent. */
    IllegalKey("API Key 含有无法使用的字符，请只粘贴密钥本身"),
    Quota("账户额度已用完"),
    RateLimited("请求太频繁,请稍后再试"),
    Network("连不上这个地址,请检查网络和接口地址"),
    ProxyUnreachable("连不上网络代理,或代理没有转发这个请求;请检查设置 › 网络代理"),
    ProxyAuth("网络代理拒绝了账号或密码,请检查设置 › 网络代理"),
    NotSupported("这个服务不提供模型列表"),
    Server("服务暂时出错,请稍后再试"),
    BadResponse("返回的内容看不懂,请检查接口地址和接口类型"),
    ;

    companion object {
        /** The request was not sent: The question about the agency part is true, and the rest cannot be connected. */
        fun of(e: Throwable): ListFailure = when ((e as? ModelError.Proxy)?.failure) {
            ProxyFailure.Unreachable -> ProxyUnreachable
            ProxyFailure.AuthFailed -> ProxyAuth
            null -> Network
        }
    }
}

sealed interface ModelListResult {
    data class Ok(val models: List<ListedModel>) : ModelListResult
    data class Failed(val reason: ListFailure, val detail: String = "") : ModelListResult {
        val message: String get() = if (detail.isEmpty()) reason.text else "${reason.text}($detail)"
    }
}

/**
 * Use the public "list model" interface to get the available models:
 * - OpenAI Compatible with: `GET {base}/models`(Bearer). Only return true for id; with `context_length`,
 * `architecture.input_modalities`, `supported_parameters` and other fields (some aggregation services will provide) can only be filled in.
 * Also recognize another way of writing: `capabilities.tools.supported`, `capabilities.reasoning.supported`, `limit.context`,
 * `modalities.input` (you can see the picture if you have `image/…`), and the `api` table of addresses according to the protocol (see [ListedModel.endpoint]).
 * Listed with the ChatGPT account is the `models` table: the name is in `slug`, the display name is in `display_name`, only `visibility` is left as `list`, and the order of the server is maintained;
 * Provided responses to `input_modalities`, `context_window`, `supported_reasoning_levels`.
 * - Anthropic:`GET {base}/v1/models`, press `after_id` to turn the page; `max_input_tokens` is the context,
 * `capabilities.image_input` / `capabilities.thinking` is looking at pictures and reasoning. Does not give tool call information.
 * Fill in the thinking gears one by one according to `capabilities.effort` and `capabilities.thinking.types` (see [anthropicEfforts]).
 * - Gemini:`GET {base}/v1beta/models`, press `pageToken` to turn the page; only those that can `generateContent` are left,
 * `inputTokenLimit` is context, `thinking` is inference. It does not provide tool calling and image viewing information, nor does it provide thinking gear.
 */
class ModelCatalog(private val http: OkHttpClient) {
    // The headers: header of each method is included in each request (see [ClientHeaders]); the Key header is added here.
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun openAiCompat(baseUrl: String, apiKey: String?, headers: Map<String, String> = emptyMap()): ModelListResult = run {
        if (isCloudflareWorkersAi(baseUrl)) {
            val cfResult = cloudflareWorkersAi(baseUrl, apiKey, headers)
            if (cfResult is ModelListResult.Ok && cfResult.models.isNotEmpty()) {
                return@run cfResult
            }
        }
        val url = endpoint(baseUrl, "/models") ?: return@run badUrl()
        val req = buildRequest {
            Request.Builder().url(url).get().withHeaders(headers)
                .apply { if (!apiKey.isNullOrEmpty()) headerOrReject("Authorization", "Bearer $apiKey") }.build()
        } ?: return@run illegalKey()
        val root = fetch(req).getOrElse { return@run it.asFailure() }
        val data = (root["data"] ?: root["models"]) as? JsonArray ?: return@run ModelListResult.Failed(ListFailure.BadResponse)
        ModelListResult.Ok(data.mapNotNull { (it as? JsonObject)?.let(::openAiModel) }.distinctBy { it.id })
    }

    suspend fun anthropic(baseUrl: String, apiKey: String, headers: Map<String, String> = emptyMap()): ModelListResult = run {
        val base = endpoint(baseUrl, "/v1/models") ?: return@run badUrl()
        val all = mutableListOf<ListedModel>()
        var after: String? = null
        repeat(MAX_PAGES) {
            val url = base.newBuilder().addQueryParameter("limit", "1000")
                .apply { if (after != null) addQueryParameter("after_id", after) }.build()
            val req = buildRequest {
                Request.Builder().url(url).get().withHeaders(headers)
                    .headerOrReject("x-api-key", apiKey).header("anthropic-version", "2023-06-01").build()
            } ?: return@run illegalKey()
            val root = fetch(req).getOrElse { return@run it.asFailure() }
            val data = root["data"] as? JsonArray ?: return@run ModelListResult.Failed(ListFailure.BadResponse)
            all += data.mapNotNull { (it as? JsonObject)?.let(::anthropicModel) }
            after = root.str("last_id")
            if (root.bool("has_more") != true || after == null) return@run ModelListResult.Ok(all.distinctBy { it.id })
        }
        ModelListResult.Ok(all.distinctBy { it.id })
    }

    suspend fun gemini(baseUrl: String, apiKey: String, headers: Map<String, String> = emptyMap()): ModelListResult = run {
        val base = endpoint(baseUrl, "/v1beta/models") ?: return@run badUrl()
        val all = mutableListOf<ListedModel>()
        var token: String? = null
        repeat(MAX_PAGES) {
            val url = base.newBuilder().addQueryParameter("pageSize", "1000")
                .apply { if (token != null) addQueryParameter("pageToken", token) }.build()
            val req = buildRequest {
                Request.Builder().url(url).get().withHeaders(headers).headerOrReject("x-goog-api-key", apiKey).build()
            } ?: return@run illegalKey()
            val root = fetch(req).getOrElse { return@run it.asFailure() }
            val data = root["models"] as? JsonArray ?: JsonArray(emptyList())
            all += data.mapNotNull { (it as? JsonObject)?.let(::geminiModel) }
            token = root.str("nextPageToken")?.takeIf { it.isNotEmpty() }
            if (token == null) return@run ModelListResult.Ok(all.distinctBy { it.id })
        }
        ModelListResult.Ok(all.distinctBy { it.id })
    }

    private fun openAiModel(o: JsonObject): ListedModel? {
        // When using the ChatGPT account column model (`models` table) the name is in `slug` and the display name is in `display_name`, leaving only `visibility` as list
        o.str("visibility")?.let { if (it != "list") return null }
        val id = (o.str("id") ?: o.str("slug"))?.takeIf { it.isNotBlank() } ?: return null
        val arch = o["architecture"] as? JsonObject
        val inputs = (arch?.get("input_modalities") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val modality = arch?.str("modality")?.substringBefore("->")
        val outputs = ((arch?.get("output_modalities") ?: o.obj("modalities")?.get("output")) as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?: arch?.str("modality")?.takeIf { "->" in it }?.substringAfter("->")?.split('+')
        val params = (o["supported_parameters"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val caps = o["capabilities"] as? JsonObject
        val modalIn = ((o.obj("modalities")?.get("input") ?: o["input_modalities"]) as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        // The list of DeepSeek is written in `effort.supported_levels` (there is also `default_level`, which is not used here)
        val reasoningLevels = (o["supported_reasoning_levels"] ?: caps?.obj("reasoning")?.get("effort")
            ?: o.obj("effort")?.get("supported_levels")) as? JsonArray
        val efforts = reasoningLevels?.mapNotNull { level ->
            (((level as? JsonObject)?.get("effort") ?: level) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
                ?.trim()?.takeIf { it.isNotEmpty() }
        }?.distinct()
        val api = o.obj("api")
        // Some aggregation services do not provide `api` tables and instead use `supported_endpoints`. Which endpoints can be used to write this model?
        val protocols = (o["supported_endpoints"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(ModelProtocol::ofPath) }
            ?.distinct()
            ?.takeIf { it.isNotEmpty() }
        // A model may write several protocols: choose the first one in the order of Chat Completions, Messages, generateContent, Responses
        val endpoint = api?.let { a ->
            ModelProtocol.entries.firstNotNullOfOrNull { p ->
                val e = a.obj(p.wire) ?: return@firstNotNullOfOrNull null
                val url = e.str("base_url")?.takeIf { it.isNotBlank() } ?: return@firstNotNullOfOrNull null
                ModelEndpoint(p, url, e.obj("compatibility")?.str("reasoning_field"))
            }
        }
        return ListedModel(
            id = id,
            displayName = (o.str("name") ?: o.str("display_name")).orEmpty(),
            toolCalls = params?.let { "tools" in it } ?: caps?.obj("tools")?.bool("supported")
                ?: caps?.bool("function_calling") ?: caps?.bool("tool_calls"),
            vision = inputs?.let { "image" in it } ?: modalIn?.let { m -> m.any { it == "image" || it.startsWith("image/") } }
                ?: modality?.let { "image" in it } ?: o.bool("supports_image_in") ?: caps?.bool("vision"),
            contextTokens = o.int("context_length") ?: o.int("context_window") ?: o.int("max_context_length")
                ?: o.obj("limit")?.int("context"),
            reasoning = params?.let { "reasoning" in it || "include_reasoning" in it } ?: caps?.obj("reasoning")?.bool("supported")
                ?: o.bool("supports_reasoning") ?: reasoningLevels?.let { it.isNotEmpty() },
            endpoint = endpoint,
            free = listedFree(o),
            reasoningEfforts = efforts,
            unsupportedApis = if (endpoint == null) api?.keys?.toList().orEmpty() else emptyList(),
            protocols = protocols,
            chat = when (o.str("type")?.lowercase()) {
                in CHAT_TYPES -> true
                in NON_CHAT_TYPES -> false
                // Those that only produce pictures and sounds are not dialogue models; those that produce text are not separately recorded.
                else -> outputs?.takeIf { "text" !in it }?.let { false }
            },
        )
    }

    /**
     * Whether the list says both input and output are free. OpenCode Zen writes `cost.text.input.price` (new) or
     * `cost: [{input, output}]` (older); an absent price is unknown, not free.
     */
    private fun listedFree(o: JsonObject): Boolean? {
        fun price(value: JsonElement?): Double? = when (value) {
            is JsonObject -> (value["price"] as? JsonPrimitive)?.doubleOrNull
            is JsonPrimitive -> value.doubleOrNull
            else -> null
        }
        val cost = o["cost"] ?: return null
        if (cost is JsonArray) {
            if (cost.isEmpty()) return null
            var said = false
            for (entry in cost) {
                val c = entry as? JsonObject ?: return null
                val input = (c["input"] as? JsonPrimitive)?.doubleOrNull ?: return null
                val output = (c["output"] as? JsonPrimitive)?.doubleOrNull ?: return null
                said = true
                if (input != 0.0 || output != 0.0) return false
            }
            return said
        }
        val text = (cost as? JsonObject)?.obj("text") ?: return null
        val input = price(text["input"]) ?: return null
        val output = price(text["output"]) ?: return null
        return input == 0.0 && output == 0.0
    }

    private fun anthropicModel(o: JsonObject): ListedModel? {
        val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return null
        val caps = o["capabilities"] as? JsonObject
        val thinking = caps?.obj("thinking")
        val types = thinking?.obj("types")?.supportedKeys()
        return ListedModel(
            id = id,
            displayName = o.str("display_name").orEmpty(),
            vision = (caps?.get("image_input") as? JsonObject)?.bool("supported"),
            contextTokens = o.int("max_input_tokens"),
            reasoning = thinking?.bool("supported"),
            reasoningEfforts = types?.let { anthropicEfforts(caps?.obj("effort"), it) },
            thinkingTypes = types,
        )
    }

    /**
     * Anthropic Optional thinking gear of the model: only given when it accepts adaptive thinking (`adaptive`, the gear is `output_config.effort`),
     * The supported levels are marked in `capabilities.effort`; turning off thinking (`disabled`) is also accepted, with a `none` in front.
     * Only those who think based on budget (`enabled` + `budget_tokens`) or regardless of grades are accepted, and there are no optional grades.
     */
    private fun anthropicEfforts(effort: JsonObject?, types: List<String>): List<String> {
        val levels = effort?.takeIf { it.bool("supported") == true }?.supportedKeys().orEmpty()
            .sortedBy { EFFORT_ORDER.indexOf(it).takeIf { i -> i >= 0 } ?: EFFORT_ORDER.size }
        if ("adaptive" !in types || levels.isEmpty()) return emptyList()
        return listOfNotNull("none".takeIf { "disabled" in types }) + levels
    }

    /** Supported subkeys are marked in `{"a":{"supported":true},"b":{"supported":false},"supported":true}`: `[a]`. */
    private fun JsonObject.supportedKeys(): List<String> = keys.filter { (this[it] as? JsonObject)?.bool("supported") == true }

    private fun geminiModel(o: JsonObject): ListedModel? {
        val id = o.str("name")?.removePrefix("models/")?.takeIf { it.isNotBlank() } ?: return null
        val methods = (o["supportedGenerationMethods"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        if (methods != null && "generateContent" !in methods) return null
        return ListedModel(
            id = id,
            displayName = o.str("displayName").orEmpty(),
            contextTokens = o.int("inputTokenLimit"),
            reasoning = o.bool("thinking"),
        )
    }

    private fun isCloudflareWorkersAi(baseUrl: String): Boolean {
        val trimmed = baseUrl.trim()
        return trimmed.contains("/accounts/", ignoreCase = true) &&
            (trimmed.contains("api.cloudflare.com", ignoreCase = true) || trimmed.contains("/ai", ignoreCase = true))
    }

    private suspend fun cloudflareWorkersAi(baseUrl: String, apiKey: String?, headers: Map<String, String>): ModelListResult = run {
        val trimmed = baseUrl.trim().trimEnd('/')
        val searchUrl = trimmed.removeSuffix("/v1").trimEnd('/') + "/models/search?task=Text%20Generation"
        val url = searchUrl.toHttpUrlOrNull() ?: return@run badUrl()
        val req = buildRequest {
            Request.Builder().url(url).get().withHeaders(headers)
                .apply { if (!apiKey.isNullOrEmpty()) headerOrReject("Authorization", "Bearer $apiKey") }.build()
        } ?: return@run illegalKey()
        val root = fetch(req).getOrElse { return@run it.asFailure() }
        val result = root["result"] as? JsonArray ?: return@run ModelListResult.Failed(ListFailure.BadResponse)
        val models = result.mapNotNull { (it as? JsonObject)?.let(::cloudflareModel) }
            .sortedWith(compareByDescending<ListedModel> { it.toolCalls == true }.thenBy { it.id })
            .distinctBy { it.id }
        ModelListResult.Ok(models)
    }

    private fun cloudflareModel(o: JsonObject): ListedModel? {
        val id = (o.str("name") ?: o.str("id"))?.takeIf { it.isNotBlank() } ?: return null
        val props = (o["properties"] as? JsonArray)?.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val pid = obj.str("property_id") ?: return@mapNotNull null
            pid to obj["value"]
        }?.toMap().orEmpty()

        if (props.containsKey("planned_deprecation_date")) return null

        fun propStr(pid: String): String? = (props[pid] as? JsonPrimitive)?.contentOrNull
        fun propBool(pid: String): Boolean? = propStr(pid)?.toBooleanStrictOrNull()

        val context = propStr("context_window")?.toIntOrNull()
        val tools = propBool("function_calling")
        val vision = propBool("vision")
        val reasoning = propBool("reasoning")

        val efforts = (props["reasoning_effort"] as? JsonObject)?.obj("value")?.let { effortObj ->
            (effortObj["supported_efforts"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        }

        return ListedModel(
            id = id,
            displayName = id.removePrefix("@cf/"),
            toolCalls = tools,
            vision = vision,
            contextTokens = context,
            reasoning = reasoning,
            reasoningEfforts = efforts,
            chat = true,
        )
    }

    private class Failure(val result: ModelListResult.Failed) : Exception(result.message)

    private fun Throwable.asFailure(): ModelListResult.Failed =
        (this as? Failure)?.result ?: ModelListResult.Failed(ListFailure.Network)

    private suspend fun fetch(req: Request): Result<JsonObject> {
        val raw = try {
            HttpSupport.execute(http, req)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return Result.failure(Failure(ModelListResult.Failed(ListFailure.of(e))))
        }
        if (raw.status !in 200..299) return Result.failure(Failure(failureFor(raw.status, raw.body)))
        val root = json.jsonObjectOrNull(raw.body)
            ?: return Result.failure(Failure(ModelListResult.Failed(ListFailure.BadResponse)))
        return Result.success(root)
    }

    private fun failureFor(status: Int, body: String): ModelListResult.Failed = when {
        status == 401 -> ModelListResult.Failed(ListFailure.Auth)
        // 403 with insufficient_quota means the quota has been exhausted, not Key which is invalid; and [ModelHttp.openAiError] maintain the same order (the quota precedes 403).
        status == 402 || body.contains("insufficient_quota") -> ModelListResult.Failed(ListFailure.Quota)
        // Gemini is invalid for Key and returns 400 INVALID_ARGUMENT. The reason is written in the content.
        status == 400 && (body.contains("API_KEY_INVALID") || body.contains("API key not valid")) -> ModelListResult.Failed(ListFailure.Auth)
        status == 429 -> ModelListResult.Failed(ListFailure.RateLimited)
        status == 404 || status == 405 || status == 501 -> ModelListResult.Failed(ListFailure.NotSupported)
        status in 500..599 -> ModelListResult.Failed(ListFailure.Server, "HTTP $status")
        status == 403 -> ModelListResult.Failed(ListFailure.Auth)
        else -> ModelListResult.Failed(ListFailure.BadResponse, "HTTP $status")
    }

    private fun badUrl() = ModelListResult.Failed(ListFailure.BadUrl)

    private fun illegalKey() = ModelListResult.Failed(ListFailure.IllegalKey)

    /**
     * Construct the request. When the head value cannot be placed in OkHttp, it returns null and does not allow [IllegalArgumentException] to escape.
     * (The original text with the header in that unusual message).
     */
    private fun buildRequest(build: () -> Request): Request? = try {
        build()
    } catch (e: ModelError.IllegalHeader) {
        null
    } catch (e: IllegalArgumentException) {
        null
    }

    private fun endpoint(baseUrl: String, path: String) = (baseUrl.trim().trimEnd('/') + path).toHttpUrlOrNull()

    private fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
    private fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.booleanOrNull
    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }

    private companion object {
        /** Page turning upper limit: prevent the server from always giving the next page. */
        const val MAX_PAGES = 10
        /** Anthropic and `capabilities.effort` are arranged alphabetically; the interfaces are arranged from shallower to deeper, and the unfamiliar ones are ranked last. */
        val EFFORT_ORDER = listOf("low", "medium", "high", "xhigh", "max")
        /** The way to write `type` in the list: it is a dialogue model, and it is not (vector, rearrangement, drawing, speech, review). */
        val CHAT_TYPES = setOf("chat", "llm", "language", "text", "vlm", "code")
        val NON_CHAT_TYPES = setOf(
            "embedding", "embeddings", "rerank", "reranker", "image", "images", "video", "audio", "tts", "stt", "asr",
            "speech", "transcription", "moderation", "decision", "realtime", "systemone",
        )
    }
}
