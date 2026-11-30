package com.hmx.assistant.core.model

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

/**
 * OpenAI Speech Compatible interface: `POST {base}/audio/speech`, returns binary audio.
 * It also covers volcano, silicon-based flow and other services that provide TTS in this shape; the timbre and format are verified by the capability table/service provider.
 */
class OpenAiSpeechModel(
    baseUrl: String,
    private val apiKey: String?,
    private val model: String,
    override val capabilities: TtsCapabilities,
    private val http: OkHttpClient,
    private val headers: Map<String, String> = emptyMap(),
) : StreamingTtsModel {
    override val name: String get() = model
    /** When the address is illegal, the null: construct is not thrown, and the reason is stated when requesting (see [endpointOf]). */
    private val endpoint: HttpUrl? = endpointOf(baseUrl)
    private val json = "application/json".toMediaType()

    override suspend fun synthesize(request: TtsRequest): TtsResponse {
        val format = request.format.lowercase()
        return executeCancellable(speechRequest(request, format)) { response ->
            if (!response.isSuccessful) {
                throw ModelHttp.openAiError(response.code, response.header("retry-after"), response.body?.string().orEmpty(), model)
            }
            response.readBufferedAudio(format)
        }
    }

    override fun streamAudio(request: TtsRequest): Flow<TtsAudioPart> = channelFlow {
        if ("pcm" in capabilities.formats && (request.speed == null || request.speed == 1f)) {
            val emittedAudio = executeCancellable(speechRequest(request, "pcm", streaming = true)) { response ->
                response.readPlayback { send(it) }
            }
            if (emittedAudio) return@channelFlow
        }
        send(TtsAudioPart.Complete(synthesize(request)))
    }.buffer(Channel.RENDEZVOUS)

    private fun Response.readBufferedAudio(format: String): TtsResponse {
        val audio = body ?: throw TtsError.BadAudio("empty response")
        val declared = audio.contentLength()
        if (declared > MAX_TTS_BYTES) throw TtsError.TooLarge(declared)
        val source = audio.source()
        if (source.request(MAX_TTS_BYTES.toLong() + 1)) throw TtsError.TooLarge(source.buffer.size)
        val bytes = source.readByteArray()
        if (format == "pcm") {
            return TtsResponse(wrapPcm16Wav(bytes, 24_000), "audio/wav", 24_000)
        }
        val mime = audioMimeOrBad(bytes, header("Content-Type"))
        if (mime == "audio/wav") finalizeStreamingWavHeader(bytes)
        return TtsResponse(bytes, mime)
    }

    private suspend fun <T> executeCancellable(req: Request, read: suspend (Response) -> T): T = coroutineScope {
        val call = http.newCall(req)
        val reader = async(Dispatchers.IO) {
            try {
                call.execute().use { read(it) }
            } catch (e: IOException) {
                ensureActive()
                throw HttpSupport.networkError(http, req, e)
            }
        }
        // Blocking reading will not respond to coroutine cancellation by itself, and the HTTP request that is still reading needs to be closed.
        try {
            reader.await()
        } finally {
            if (!reader.isCompleted) call.cancel()
        }
    }

    private fun speechRequest(request: TtsRequest, format: String, streaming: Boolean = false): Request {
        val text = request.text.trim()
        if (text.isEmpty()) throw TtsError.Unsupported("text is empty")
        if (text.length > capabilities.maxChars) throw TtsError.Unsupported("text is longer than ${capabilities.maxChars} characters")
        if (format !in capabilities.formats) throw TtsError.Unsupported("format $format is not supported")
        val endpoint = endpoint ?: throw TtsError.Unsupported("invalid base URL")
        val requestedVoice = request.voice?.trim()?.takeIf { it.isNotEmpty() }
        val official = endpoint.isHttps && endpoint.host == "api.openai.com" && endpoint.port == 443
        val voice = if (official && (requestedVoice == null || requestedVoice == "default")) {
            "alloy"
        } else {
            requestedVoice ?: capabilities.voices?.firstOrNull() ?: throw TtsError.Unsupported("voice is required")
        }
        capabilities.voices?.let { if (voice !in it) throw TtsError.Unsupported("voice $voice is not supported") }
        val payload = buildJsonObject {
            put("model", model)
            put("input", text)
            put("voice", voice)
            put("response_format", format)
            if (streaming) put("stream_format", "audio")
            request.speed?.let { put("speed", it) }
        }
        return Request.Builder().url(endpoint)
            .withHeaders(headers)
            .apply { if (!apiKey.isNullOrEmpty()) headerOrReject("Authorization", "Bearer $apiKey") }
            .post(payload.toString().toRequestBody(json))
            .build()
    }

    /** When false is returned, the audio has not yet been delivered and can be rolled back with a normal composition request. */
    private suspend fun Response.readPlayback(emit: suspend (TtsAudioPart) -> Unit): Boolean {
        if (!isSuccessful) {
            val error = body?.let { peekBody(16 * 1024L).string() }.orEmpty()
            if (streamRejected(code, error)) return false
            throw ModelHttp.openAiError(code, header("retry-after"), error, model)
        }

        val audio = body ?: throw TtsError.BadAudio("empty response")
        val mime = audio.contentType()
        if (mime?.type != "audio" || mime.subtype != "pcm") {
            val source = audio.source()
            source.request(12)
            val prefix = source.peek().readByteArray(minOf(12L, source.buffer.size))
            val declared = mime?.let { "${it.type}/${it.subtype}" }
            if (sniffAudioMime(prefix) == null && declared !in BUFFERED_AUDIO_TYPES) return false
            emit(TtsAudioPart.Complete(readBufferedAudio("wav")))
            return true
        }

        val rateHeader = header("x-audio-sample-rate")
        val channelsHeader = header("x-audio-channels")
        val responseUrl = request.url
        // OpenAI Headless PCM for official interfaces is fixed at 24 kHz mono, compatible interfaces provide their own format headers.
        val useOpenAiDefaults = rateHeader == null && channelsHeader == null &&
            responseUrl.isHttps && responseUrl.host == "api.openai.com" && responseUrl.port == 443
        val sampleRate = if (useOpenAiDefaults) 24_000 else rateHeader?.toIntOrNull()
        val channels = if (useOpenAiDefaults) 1 else channelsHeader?.toIntOrNull()
        if (sampleRate == null || sampleRate !in 4_000..192_000 || channels == null || channels !in 1..2) return false
        readPcm(sampleRate, channels, emit)
        return true
    }

    private suspend fun Response.readPcm(
        sampleRate: Int,
        channels: Int,
        emit: suspend (TtsAudioPart.Pcm) -> Unit,
    ) {
        val audio = checkNotNull(body)
        val declared = audio.contentLength()
        if (declared > MAX_TTS_BYTES) throw TtsError.TooLarge(declared)

        val source = audio.byteStream()
        val buffer = ByteArray(8 * 1024)
        val frameSize = channels * 2
        var remaining = 0
        var total = 0L
        while (true) {
            val count = source.read(buffer, remaining, buffer.size - remaining)
            if (count == -1) break
            total += count
            if (total > MAX_TTS_BYTES) throw TtsError.TooLarge(total)

            // HTTP Data blocks can be broken into a PCM frame. Leave the trailing bytes for the next read.
            val available = remaining + count
            val aligned = available - available % frameSize
            if (aligned > 0) emit(TtsAudioPart.Pcm(buffer.copyOf(aligned), sampleRate, channels))
            buffer.copyInto(buffer, 0, aligned, available)
            remaining = available - aligned
        }
        if (total == 0L) throw TtsError.BadAudio("empty PCM stream")
        if (remaining > 0) throw TtsError.BadAudio("PCM stream ended in an incomplete frame")
    }

    private fun streamRejected(status: Int, body: String): Boolean {
        if (status == 501) return true
        if (status != 400 && status != 422) return false
        val detail = ModelAccessErrors.detail(body).lowercase()
        val denied = STREAMING_DENIALS.any { it in detail }
        return PLAYBACK_FORMAT_PARAM.containsMatchIn(body) ||
            "stream_format" in detail ||
            (denied && ("streaming" in detail || "stream format" in detail)) ||
            (PCM_WORD.containsMatchIn(detail) &&
                ("response_format" in detail || "response format" in detail || (denied && "format" in detail)))
    }

    companion object {
        /** `{base}/audio/speech`; The illegal address is null, and the caller does not build a model accordingly. */
        fun endpointOf(baseUrl: String): HttpUrl? = (baseUrl.trim().trimEnd('/') + "/audio/speech").toHttpUrlOrNull()

        private val BUFFERED_AUDIO_TYPES = setOf(
            "audio/wav", "audio/x-wav", "audio/mpeg", "audio/mp3", "audio/ogg", "audio/opus", "audio/aac", "audio/flac",
        )
        private val STREAMING_DENIALS = listOf("not supported", "does not support", "unsupported", "not available", "unavailable")
        private val PLAYBACK_FORMAT_PARAM = Regex(""""param"\s*:\s*"(?:stream_format|response_format)"""")
        private val PCM_WORD = Regex("""\bpcm\b""")
    }
}
