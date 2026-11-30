package com.hmx.assistant.voice.model

import android.content.ContextWrapper
import com.hmx.assistant.core.model.StreamingTtsModel
import com.hmx.assistant.core.model.TtsAudioPart
import com.hmx.assistant.core.model.TtsCapabilities
import com.hmx.assistant.core.model.TtsRequest
import com.hmx.assistant.settings.KeyCipher
import com.hmx.assistant.settings.Provider
import com.hmx.assistant.voice.SpeechEngineSpec
import com.hmx.assistant.voice.Transcriber
import com.hmx.assistant.voice.Wav
import com.hmx.assistant.voice.model.adapters.OpenAiSpeechTtsAdapter
import com.hmx.assistant.voice.model.adapters.ProviderSttAdapter
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The unencrypted address saved in the "OpenAI Compatible Service" form (the service I run on the LAN) goes all the way to the request: from the input of the form to the directory,
 * Adapter for account parsing, reading and converting text, the request is sent to the http address, with the Key filled in.
 */
class OpenAiCompatibleLocalServiceTest {
    private val server = MockWebServer().apply { start() }
    private val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
    private val credentials = VoiceCredentialStore(
        object : VoiceCredentialBackend {
            val values = mutableMapOf<String, String>()
            override fun read(secretId: String): String? = values[secretId]
            override fun write(secretId: String, value: String): Boolean { values[secretId] = value; return true }
            override fun delete(secretId: String) { values.remove(secretId) }
        },
        object : KeyCipher {
            override fun encrypt(plain: ByteArray): ByteArray = plain.reversedArray()
            override fun decrypt(data: ByteArray): ByteArray = data.reversedArray()
        },
    )
    private val noChatAccounts = object : VoiceProviderAccountSource {
        override fun provider(id: String): Provider? = null
        override fun activeApiKey(id: String): String? = null
        override fun hasKey(id: String): Boolean = false
        override fun keyRevision(id: String): Long = 0L
        override fun headers(provider: Provider): Map<String, String> = emptyMap()
    }
    private val resolver = VoiceAccountResolver(noChatAccounts, credentials)

    @After fun stop() = server.shutdown()

    /** Fill in the address, Key and model name in the form, save it into the directory, and then parse it out as it is during runtime. */
    private fun saved(sttModel: String = "", ttsModel: String = "", ttsVoice: String = ""): ResolvedVoiceModel {
        val address = server.url("/v1").toString()
        assertTrue(address, address.startsWith("http://"))
        val plan = VoicePresets.plan(VoicePreset.OpenAiCompatible("", address, "lan-key", sttModel = sttModel, ttsModel = ttsModel, ttsVoice = ttsVoice))
        val ref = VoicePresets.apply(VoiceAccountManager(catalog, credentials), catalog, plan).single()
        val snapshot = catalog.state.value
        val model = snapshot.models.single { it.serviceId == ref.serviceId && it.id == ref.modelId }
        return resolver.resolve(snapshot.services.single { it.id == ref.serviceId }, model)
    }

    @Test fun `read aloud reaches the plain http address with the key`() = runBlocking {
        val wav = ByteArray(44).also {
            "RIFF".toByteArray().copyInto(it, 0)
            "WAVE".toByteArray().copyInto(it, 8)
        }
        server.enqueue(MockResponse().setHeader("Content-Type", "audio/wav").setBody(Buffer().write(wav)))

        val tts = OpenAiSpeechTtsAdapter(http = OkHttpClient())
            .create(ContextWrapper(null), saved(ttsModel = "speak"), TtsCapabilities(formats = setOf("wav")))
        val part = (tts as StreamingTtsModel).streamAudio(TtsRequest("hello", voice = "tester", format = "wav")).single()

        assertEquals("audio/wav", (part as TtsAudioPart.Complete).response.mime)
        val request = server.takeRequest()
        assertFalse(request.requestUrl!!.isHttps)
        assertEquals("/v1/audio/speech", request.path)
        assertEquals("Bearer lan-key", request.getHeader("Authorization"))
        assertTrue(request.body.readUtf8().contains("\"model\":\"speak\""))
    }

    private fun wavReply() = MockResponse().setHeader("Content-Type", "audio/wav").setBody(
        Buffer().write(ByteArray(44).also {
            "RIFF".toByteArray().copyInto(it, 0)
            "WAVE".toByteArray().copyInto(it, 8)
        }),
    )

    private fun speaker(model: ResolvedVoiceModel) = OpenAiSpeechTtsAdapter(http = OkHttpClient())
        .create(ContextWrapper(null), model, TtsCapabilities(formats = setOf("wav")))

    @Test fun `a test or a reading with no voice picked uses the voice entered with the service`() = runBlocking {
        val tts = speaker(saved(ttsModel = "speak", ttsVoice = " zh_female "))
        // "Save and Test" and "Audio" send requests without timbre.
        server.enqueue(wavReply())
        tts.synthesize(TtsRequest("hello"))
        assertTrue(server.takeRequest().body.readUtf8().contains("\"voice\":\"zh_female\""))
        // Streaming reading takes another entrance and is also supplemented.
        server.enqueue(wavReply())
        (tts as StreamingTtsModel).streamAudio(TtsRequest("hello", voice = "")).single()
        assertTrue(server.takeRequest().body.readUtf8().contains("\"voice\":\"zh_female\""))
        // If the user has selected the timbre on the reading page, it will be treated as the user selected.
        server.enqueue(wavReply())
        tts.synthesize(TtsRequest("hello", voice = "picked"))
        assertTrue(server.takeRequest().body.readUtf8().contains("\"voice\":\"picked\""))
    }

    @Test fun `without a voice anywhere the request is refused before it is sent`() = runBlocking {
        val tts = speaker(saved(ttsModel = "speak"))
        val error = runCatching { tts.synthesize(TtsRequest("hello")) }.exceptionOrNull()
        assertTrue(error.toString(), error is VoiceModelError)
        assertEquals(0, server.requestCount)
    }

    @Test fun `speech to text reaches the plain http address with the key`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"text":"你好"}"""))

        val model = saved(sttModel = "listen")
        val spec = ProviderSttAdapter(SttProtocol.AudioTranscriptions).spec(model) as SpeechEngineSpec.Provider
        // It is written according to the connection method when pressing and speaking (that part needs to be recorded, so I will not run it here): the address is taken from the service provider given by the adapter, Key is taken from the parsed account number
        val text = Transcriber(OkHttpClient())
            .transcribe(spec.provider, model.account.credentials.apiKey.ifBlank { null }, spec.model, spec.method, Wav.silence(100), null)

        assertEquals("你好", text)
        val request = server.takeRequest()
        assertFalse(request.requestUrl!!.isHttps)
        assertEquals("/v1/audio/transcriptions", request.path)
        assertEquals("Bearer lan-key", request.getHeader("Authorization"))
    }
}
