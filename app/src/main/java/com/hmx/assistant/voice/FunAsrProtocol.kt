package com.hmx.assistant.voice

import java.net.URI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Protocol for self-built Fun-ASR real-time service (`serve_realtime_ws.py` in Fun-ASR warehouse:
 * Text `START` starts a recognition (returns to `{"event":"started"}`), and then sends 16 kHz mono PCM16 binary frames;
 * The server returns the full text of the current moment approximately every half second `{"sentences":[{"text",...}],"partial":"...","is_final":false}`,
 * Each copy is a complete replacement (`sentences` is the final sentence, `partial` is the sentence that is still changing);
 * Text `STOP` ends: first return `is_final` as the final result of true, and then return `{"event":"stopped"}`.
 * When specifying the recognition language, first send `LANGUAGE:<Chinese language name>` (the server returns `language_set`), then `START`, and the response to confirm the language is ranked before "Start".
 * When a sentence is long (there is no pause in the middle, VAD has not yet been cut into sentences), the server only uses the last 15 seconds (`--partial-window-sec`) to solve `partial`,
 * The previous words fell out of `partial`, and you have to wait until the paragraph is finished before putting the whole paragraph into `sentences`. So when the window is moved back
 * (`partial_start_ms` has become larger, `sentences` has not changed), here is the full text of `partial` up to this moment ([PartialStitch]):
 * The retained words are regarded as final and attached to the end of the sentence; when the server puts this paragraph into `sentences` (or gives the final result), it will be discarded. The final result is only used on the server side.
 * Each time you press and hold to speak, a new connection is used and is not reused.
 *
 * This set of messages is not limited to the model of Fun-ASR: other models (such as Qwen3-ASR) put a layer in front of them to describe the services of this set of messages, and they can be used by filling in the same column. There is no distinction here.
 */
internal class FunAsrProtocol(private val language: AsrLanguage = AsrLanguage.Auto) : LiveAsrProtocol {
    private var final: String? = null
    private var lockedCount = 0
    /** The words in the current paragraph (that have not been put into `sentences`) up to this moment. */
    private val stitch = PartialStitch()

    override fun opening() = listOfNotNull(language.takeIf { it != AsrLanguage.Auto }?.let { "LANGUAGE:${it.funAsrName}" }, "START")
    override fun closing() = listOf("STOP")

    override fun read(message: String): LiveAsrUpdate {
        val root = Json.parseToJsonElement(message).jsonObject
        when (root["event"]?.jsonPrimitive?.contentOrNull) {
            "started" -> return LiveAsrUpdate.Started
            // If no audio has been sent, the server will not give the final result and will directly reply stopped: as if it was not heard clearly.
            "stopped" -> return LiveAsrUpdate.Ended(final ?: "")
            null -> Unit
            else -> return LiveAsrUpdate.None // Confirmations such as hotwords_set and language_set
        }
        val sentences = (root["sentences"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.get("text")?.jsonPrimitive?.contentOrNull?.trim() }
        val stable = joinAsr(sentences)
        if (root["is_final"]?.jsonPrimitive?.booleanOrNull == true) {
            final = stable
            return LiveAsrUpdate.Text(stable, "")
        }
        val partial = root["partial"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (sentences.size != lockedCount) {
            // This entire paragraph has been put into sentences:, and the remaining words will be carried by it; the next partial is a new paragraph and is not aligned with this paragraph.
            lockedCount = sentences.size
            stitch.reset()
        }
        stitch.feed(
            partial,
            root["partial_start_ms"]?.jsonPrimitive?.contentOrNull?.toLongOrNull(),
            root["duration_ms"]?.jsonPrimitive?.contentOrNull?.toLongOrNull(),
        )
        return LiveAsrUpdate.Text(joinAsr(listOf(stable, stitch.carried)), if (partial.isEmpty()) "" else stitch.tail)
    }

    companion object {
        /** How to deploy self-built services (Fun-ASR-Nano real-time services, Qwen3-ASR + vLLM) is written in this document; open it in the "Deployment Instructions" on the settings page. */
        const val DEPLOY_GUIDE = "https://github.com/tanishka1233/HmxAI/blob/main/docs/dev/live-asr.md"

        /** Server default port. */
        const val DEFAULT_PORT = 10095

        /** Only the host and port are written in the card and diagnosis, but the path and parameters are not written. */
        fun hostOf(url: String): String = runCatching { URI(url).let { u -> u.host + if (u.port > 0) ":${u.port}" else "" } }.getOrDefault(url)

        /**
         * The service address filled in by the user is standardized as ws(s) Address: If the protocol is not written, ws, http(s) should be replaced by ws(s), if the port is not written, [DEFAULT_PORT];
         * It is not a legal address (no host, incorrect protocol, with account and password) and returns null.
         */
        fun normalize(input: String): String? {
            val raw = input.trim()
            if (raw.isEmpty() || raw.any(Char::isWhitespace)) return null
            val withScheme = if ("://" in raw) raw else "ws://$raw"
            val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
            val scheme = when (uri.scheme?.lowercase()) {
                "ws", "http" -> "ws"
                "wss", "https" -> "wss"
                else -> return null
            }
            val host = uri.host ?: return null
            if (uri.userInfo != null) return null
            val port = if (uri.port > 0) uri.port else if (scheme == "ws" && "://" !in raw) DEFAULT_PORT else -1
            val hostPart = if (':' in host && !host.startsWith("[")) "[$host]" else host
            val path = uri.rawPath.orEmpty().trimEnd('/')
            val query = uri.rawQuery?.let { "?$it" }.orEmpty()
            return "$scheme://$hostPart${if (port > 0) ":$port" else ""}$path$query"
        }
    }
}
