package com.hmx.assistant.opencode

import com.hmx.assistant.opencode.OpenCodeJson.arr
import com.hmx.assistant.opencode.OpenCodeJson.bool
import com.hmx.assistant.opencode.OpenCodeJson.long
import com.hmx.assistant.opencode.OpenCodeJson.num
import com.hmx.assistant.opencode.OpenCodeJson.obj
import com.hmx.assistant.opencode.OpenCodeJson.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

class OpenCodeApiException(val status: Int, message: String) : Exception(message)

/** The reply of `POST /api/session/{id}/generate`: visible text plus the step's token usage. */
data class OpenCodeGenerateResult(
    val text: String,
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val cachedInputTokens: Int = 0,
    val reasoningTokens: Int = 0,
    val cacheReported: Boolean = false,
    val cost: Double = 0.0,
)

/**
 * The v2 HTTP API of one `opencode serve` process (Basic auth on loopback).
 *
 * Every call starts the server through [server] first, so the UI never has to sequence "install → serve → request"
 * itself. The event stream is a cold [Flow] over `/api/event`; it ends when the caller cancels or the server closes it.
 */
class OpenCodeClient(
    private val server: OpenCodeServer?,
    private val http: OkHttpClient,
    private val fixed: OpenCodeEndpoint? = null,
) {
    /**
     * Called after resolving the current server endpoint and before a normal API request. The OpenCode bridge uses this
     * to keep the local server's credential in sync, including after a server restart changed the loopback endpoint.
     * Credential-management calls themselves bypass this hook.
     */
    var beforeRequest: (suspend (OpenCodeEndpoint) -> Unit)? = null

    private suspend fun endpoint(): OpenCodeEndpoint = fixed ?: server!!.ensure()

    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMedia = "application/json".toMediaType()

    /** Stored integration credentials; secret values are immediately reduced to fingerprints by [OpenCodeJson.credential]. */
    suspend fun credentials(): List<OpenCodeCredential> {
        val body = get("/api/credential", notify = false)
        return body?.arr("data").orEmpty()
            .mapNotNull { OpenCodeJson.parseElement(it.toString()) as? JsonObject }
            .mapNotNull(OpenCodeJson::credential)
    }

    /** Official key-connect endpoint: stores the key as a credential and makes it active. Never logs or echoes the key. */
    suspend fun connectKey(integrationID: String, key: String, label: String? = null) {
        val payload = buildJsonObject {
            put("key", key)
            if (!label.isNullOrBlank()) put("label", label)
        }
        post("/api/integration/${encode(integrationID)}/connect/key", payload, notify = false, secret = key)
    }

    suspend fun activateCredential(credentialID: String) {
        post("/api/credential/${encode(credentialID)}/activate", buildJsonObject { }, notify = false)
    }

    suspend fun removeCredential(credentialID: String) {
        delete("/api/credential/${encode(credentialID)}", notify = false)
    }

    suspend fun sessions(): List<OpenCodeSession> {
        val body = get("/api/session")
        return body?.arr("data").orEmpty().mapNotNull { (OpenCodeJson.parseElement(it.toString()) as? JsonObject)?.let(OpenCodeJson::session) }
    }

    suspend fun createSession(
        title: String? = null,
        agent: String? = null,
        model: OpenCodeModel? = null,
    ): OpenCodeSession {
        val payload = buildJsonObject {
            if (!title.isNullOrBlank()) put("title", title)
            if (!agent.isNullOrBlank()) put("agent", agent)
            if (model != null) put("model", modelRef(model))
        }
        val body = post("/api/session", payload)
        return OpenCodeJson.session(body?.obj("data") ?: throw OpenCodeApiException(0, "The server returned no session."))
    }

    suspend fun deleteSession(sessionID: String) {
        delete("/api/session/${encode(sessionID)}")
    }

    /** Attach one string entry to the session instructions (`/api/experimental/session/{id}/instructions/entries/{key}`). */
    suspend fun putInstructionEntry(sessionID: String, key: String, value: String) {
        put("/api/experimental/session/${encode(sessionID)}/instructions/entries/${encode(key)}", buildJsonObject { put("value", value) })
    }

    suspend fun removeInstructionEntry(sessionID: String, key: String) {
        delete("/api/experimental/session/${encode(sessionID)}/instructions/entries/${encode(key)}")
    }

    /** Run one stateless generation step on a session with the given prompt; returns the visible text and token usage. */
    suspend fun generate(sessionID: String, prompt: String): OpenCodeGenerateResult {
        val body = post("/api/session/${encode(sessionID)}/generate", buildJsonObject { put("prompt", prompt) })
        val data = body?.obj("data") ?: throw OpenCodeApiException(0, "OpenCode returned no generation result.")
        val tokens = data.obj("tokens")
        val cache = tokens?.obj("cache")
        // OpenCode reports non-cached input separately from cache reads/writes, and visible output separately from
        // reasoning. MAX's Usage uses the provider total for input and output (including thinking).
        val input = tokens?.long("input") ?: 0L
        val cacheRead = cache?.long("read") ?: 0L
        val cacheWrite = cache?.long("write") ?: 0L
        val output = tokens?.long("output") ?: 0L
        val reasoning = tokens?.long("reasoning") ?: 0L
        fun int(value: Long): Int = value.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        return OpenCodeGenerateResult(
            text = data.str("text").orEmpty(),
            inputTokens = int(input + cacheRead + cacheWrite),
            outputTokens = int(output + reasoning),
            cachedInputTokens = int(cacheRead),
            reasoningTokens = int(reasoning),
            cacheReported = cache != null,
            cost = data.num("cost") ?: 0.0,
        )
    }

    suspend fun messages(sessionID: String): List<OpenCodeMessage> {
        val body = get("/api/session/${encode(sessionID)}/message")
        return body?.arr("data").orEmpty()
            .mapNotNull { OpenCodeJson.parseElement(it.toString()) as? JsonObject }
            .mapNotNull(OpenCodeJson::message)
    }

    suspend fun prompt(sessionID: String, text: String, queue: Boolean = false) {
        val payload = buildJsonObject {
            put("text", text)
            if (queue) put("delivery", "queue")
        }
        post("/api/session/${encode(sessionID)}/prompt", payload)
    }

    suspend fun interrupt(sessionID: String) {
        post("/api/session/${encode(sessionID)}/interrupt", buildJsonObject { })
    }

    suspend fun models(): List<OpenCodeModel> {
        val body = get("/api/model")
        return body?.arr("data").orEmpty()
            .mapNotNull { OpenCodeJson.parseElement(it.toString()) as? JsonObject }
            .mapNotNull(OpenCodeJson::model)
            .sortedWith(compareByDescending<OpenCodeModel> { it.free }.thenBy { it.providerID }.thenBy { it.name })
    }

    suspend fun selectModel(sessionID: String, model: OpenCodeModel) {
        val payload = buildJsonObject { put("model", modelRef(model)) }
        post("/api/session/${encode(sessionID)}/model", payload)
    }

    private fun modelRef(model: OpenCodeModel) = buildJsonObject {
        put("id", model.id)
        put("providerID", model.providerID)
    }

    suspend fun permissions(sessionID: String): List<OpenCodePermission> {
        val body = get("/api/session/${encode(sessionID)}/permission")
        return body?.arr("data").orEmpty()
            .mapNotNull { OpenCodeJson.parseElement(it.toString()) as? JsonObject }
            .map(OpenCodeJson::permission)
    }

    /** [decision] is `once`, `always` or `reject`. */
    suspend fun replyPermission(sessionID: String, requestID: String, decision: String) {
        val payload = buildJsonObject { put("decision", decision) }
        post("/api/session/${encode(sessionID)}/permission/${encode(requestID)}/reply", payload)
    }

    suspend fun forms(sessionID: String): List<OpenCodeForm> {
        val body = get("/api/session/${encode(sessionID)}/form")
        return body?.arr("data").orEmpty()
            .mapNotNull { OpenCodeJson.parseElement(it.toString()) as? JsonObject }
            .map(OpenCodeJson::form)
    }

    suspend fun replyForm(sessionID: String, formID: String, answer: JsonObject) {
        post("/api/session/${encode(sessionID)}/form/${encode(formID)}/reply", buildJsonObject { put("answer", answer) })
    }

    suspend fun diff(sessionID: String): List<OpenCodeDiff> {
        val body = get("/api/session/${encode(sessionID)}/diff")
        return body?.arr("data").orEmpty()
            .mapNotNull { OpenCodeJson.parseElement(it.toString()) as? JsonObject }
            .map(OpenCodeJson::diff)
    }

    /** Stage "undo to before this message"; the files are only touched by [commitRevert]. */
    suspend fun stageRevert(sessionID: String, messageID: String) {
        post("/api/session/${encode(sessionID)}/revert/stage", buildJsonObject { put("messageID", messageID) })
    }

    suspend fun commitRevert(sessionID: String) {
        post("/api/session/${encode(sessionID)}/revert/commit", buildJsonObject { })
    }

    suspend fun clearRevert(sessionID: String) {
        delete("/api/session/${encode(sessionID)}/revert")
    }

    /** `/api/event` SSE; each data line is an event object with `type` and `data`. */
    fun events(): Flow<OpenCodeEvent> = flow {
        val endpoint = endpoint()
        val client = http.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
        val request = Request.Builder()
            .url(endpoint.baseUrl + "/api/event")
            .header("Authorization", Credentials.basic("opencode", endpoint.password))
            .header("Accept", "text/event-stream")
            .build()
        val call = client.newCall(request)
        currentCoroutineContext()[Job]?.invokeOnCompletion { call.cancel() }
        val response = withContext(Dispatchers.IO) { call.execute() }
        response.use { r ->
            if (!r.isSuccessful) throw OpenCodeApiException(r.code, "The event stream failed (HTTP ${r.code}).")
            val source = r.body?.source() ?: return@use
            while (currentCoroutineContext().isActive) {
                val line = withContext(Dispatchers.IO) { source.readUtf8Line() } ?: break
                if (!line.startsWith("data:")) continue
                val payload = line.removePrefix("data:").trim()
                if (payload.isEmpty() || payload == "[DONE]") continue
                val event = OpenCodeJson.parseObject(payload)?.let(OpenCodeJson::event) ?: continue
                emit(event)
            }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun get(path: String, notify: Boolean = true): JsonObject? = call("GET", path, null, notify = notify)

    private suspend fun post(
        path: String,
        payload: JsonObject,
        notify: Boolean = true,
        secret: String? = null,
    ): JsonObject? = call("POST", path, payload, notify = notify, secret = secret)

    private suspend fun put(path: String, payload: JsonObject): JsonObject? = call("PUT", path, payload)

    private suspend fun delete(path: String, notify: Boolean = true): JsonObject? = call("DELETE", path, null, notify = notify)

    private suspend fun call(
        method: String,
        path: String,
        payload: JsonObject?,
        notify: Boolean = true,
        secret: String? = null,
    ): JsonObject? {
        val endpoint = endpoint()
        if (notify) beforeRequest?.invoke(endpoint)
        val builder = Request.Builder()
            .url(endpoint.baseUrl + path)
            .header("Authorization", Credentials.basic("opencode", endpoint.password))
            .header("Accept", "application/json")
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            else -> builder.method(method, (payload?.toString() ?: "{}").toRequestBody(jsonMedia))
        }
        return withContext(Dispatchers.IO) {
            http.newCall(builder.build()).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val message = OpenCodeJson.parseObject(text)?.let { body ->
                        body.str("message") ?: body.obj("error")?.str("message")
                            ?: body.str("error") ?: body.obj("error")?.str("type")
                            ?: body.str("_tag")
                    } ?: text.take(300)
                    val safe = if (secret != null) OpenCodeSecret.safeText(message, secret) else message
                    throw OpenCodeApiException(response.code, safe.ifBlank { "OpenCode answered HTTP ${response.code}." })
                }
                if (text.isBlank()) null else OpenCodeJson.parseObject(text)
            }
        }
    }

    private fun encode(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    @Suppress("unused")
    private fun array(value: JsonElement?): List<JsonElement> = (value as? JsonArray)?.toList().orEmpty()
}
