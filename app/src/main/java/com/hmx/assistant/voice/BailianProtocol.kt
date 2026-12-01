package com.hmx.assistant.voice

import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Alibaba Cloud Bailian real-time speech recognition WebSocket protocol (fun-asr-realtime, paraformer-realtime-v2, etc. use the same set of run-task instructions):
 * After connecting, send `run-task`, wait for `task-started` and then send 16 kHz mono PCM16 binary frames;
 * `sentence` in `result-generated` press `sentence_id` to completely replace the same sentence. When `sentence_end` is true, the sentence is determined;
 * After sending the audio, send `finish-task` and wait for `task-finished` to complete (the last sentence will be lost if you don't wait); `task-failed` is an error and the connection will be closed.
 */
internal class BailianProtocol(private val model: String, private val language: AsrLanguage = AsrLanguage.Auto) : LiveAsrProtocol {
    private val taskId = UUID.randomUUID().toString().replace("-", "")
    private val sentences = sortedMapOf<Int, String>()
    private val ended = mutableSetOf<Int>()

    // Official example: 100 ms for one pack, 100 ms for one shot; catch up with the audio saved at twice the speed
    override val packetGapMs = 50L

    override fun opening() = listOf(buildJsonObject {
        putJsonObject("header") {
            put("action", "run-task"); put("task_id", taskId); put("streaming", "duplex")
        }
        putJsonObject("payload") {
            put("task_group", "audio"); put("task", "asr"); put("function", "recognition"); put("model", model)
            putJsonObject("parameters") {
                put("format", "pcm"); put("sample_rate", 16000)
                // Only give one when specifying the language (fun-asr-realtime only recognizes the first one)
                if (language != AsrLanguage.Auto) put("language_hints", kotlinx.serialization.json.buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(language.code)) })
                // The Tongyi dictation message version does not provide intermediate results by default. Only when you open it can you produce words while speaking.
                if (model.startsWith("qwen-audio")) put("intermediate_result_enabled", true)
                // Press and hold to speak without capping, and when you pause to think about it, the silence will be longer: happy, the server will not be disconnected due to long silence (the heartbeat result will be skipped in read)
                else put("heartbeat", true)
            }
            putJsonObject("input") {}
        }
    }.toString())

    override fun closing() = listOf(buildJsonObject {
        putJsonObject("header") {
            put("action", "finish-task"); put("task_id", taskId); put("streaming", "duplex")
        }
        putJsonObject("payload") { putJsonObject("input") {} }
    }.toString())

    override fun read(message: String): LiveAsrUpdate {
        val root = Json.parseToJsonElement(message).jsonObject
        val header = root["header"] as? JsonObject ?: return LiveAsrUpdate.None
        return when (header["event"]?.jsonPrimitive?.contentOrNull) {
            "task-started" -> LiveAsrUpdate.Started
            "task-finished" -> LiveAsrUpdate.Ended(joinAsr(sentences.values.toList()))
            "task-failed" -> {
                val code = header["error_code"]?.jsonPrimitive?.contentOrNull ?: "unknown"
                // Only the error code is left: the original words of the server may contain the words spoken
                throw LiveAsrError(code, auth = AUTH_CODES.any { code.contains(it, ignoreCase = true) })
            }
            "result-generated" -> sentence(root)
            else -> LiveAsrUpdate.None
        }
    }

    private fun sentence(root: JsonObject): LiveAsrUpdate {
        val s = root["payload"]?.jsonObject?.get("output")?.jsonObject?.get("sentence") as? JsonObject ?: return LiveAsrUpdate.None
        if (s["heartbeat"]?.jsonPrimitive?.booleanOrNull == true) return LiveAsrUpdate.None
        val text = s["text"]?.jsonPrimitive?.contentOrNull?.trim() ?: return LiveAsrUpdate.None
        // Those that are not numbered are connected to the last sentence.
        val id = s["sentence_id"]?.jsonPrimitive?.intOrNull ?: (sentences.keys.lastOrNull() ?: 1)
        if (id in ended && s["sentence_end"]?.jsonPrimitive?.booleanOrNull != true) return LiveAsrUpdate.None
        sentences[id] = text
        if (s["sentence_end"]?.jsonPrimitive?.booleanOrNull == true) ended += id
        val open = sentences.keys.filter { it !in ended }
        return LiveAsrUpdate.Text(
            joinAsr(sentences.filterKeys { it in ended }.values.toList()),
            joinAsr(open.map { sentences.getValue(it) }),
        )
    }

    companion object {
        const val DEFAULT_MODEL = "fun-asr-realtime"

        /** Several are listed on the settings page; you can also manually fill in other models with the same protocol. */
        val MODELS = listOf("fun-asr-realtime", "paraformer-realtime-v2", "qwen-audio-3.1-asr-flash-message")

        private val AUTH_CODES = listOf("ApiKey", "Access", "Arrearage", "Unauthorized", "Forbidden", "Permission")

        /**
         * The business space ID is standardized as the segment in the host name: remove the white space at both ends, convert it to lowercase, and add it if there is no `llm-` prefix (the space ID in the console starts with it,
         * It can be used even if you copy only the second half); an empty string means no business space is used. Can only be letters, numbers and hyphens, otherwise null is returned.
         */
        fun workspace(input: String): String? {
            val raw = input.trim().lowercase()
            if (raw.isEmpty()) return ""
            if (!raw.matches(Regex("[a-z0-9-]{1,63}")) || raw.startsWith("-") || raw.endsWith("-")) return null
            val id = if (raw.startsWith("llm-")) raw else "llm-$raw"
            return id.takeIf { it.length <= 63 && it != "llm-" }
        }

        /** The model name is spelled into JSON, only common characters are accepted. */
        fun validModel(model: String): Boolean = model.trim().matches(Regex("[A-Za-z0-9._-]{1,80}"))
    }
}

/**
 * Bailian's regions: API Key in Beijing and Singapore are not universal and must be in the same region as the access point. What is saved is the name and can only be added later.
 * [endpoint] is a universal access point (used when the service space ID is not filled in); [maas] is a regional segment in the service space exclusive access point.
 */
enum class BailianRegion(val endpoint: String, val maas: String) {
    Beijing("wss://dashscope.aliyuncs.com/api-ws/v1/inference", "cn-beijing"),
    Singapore("wss://dashscope-intl.aliyuncs.com/api-ws/v1/inference", "ap-southeast-1");

    /**
     * Where to connect this time: Fill in the business space ID and use its dedicated access point `wss://<workspace>.<region>.maas.aliyuncs.com/api-ws/v1/inference` (recommended by the document),
     * Universal access point is not filled in (still available). [workspace] is first regulated by [BailianProtocol.workspace].
     */
    fun endpoint(workspace: String): String =
        if (workspace.isEmpty()) endpoint else "wss://$workspace.$maas.maas.aliyuncs.com/api-ws/v1/inference"
}
