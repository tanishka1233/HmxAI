package com.hmx.assistant.voice.ui

import com.hmx.assistant.settings.FeatureFlagsCapsuleTest
import com.hmx.assistant.settings.VoiceSettings
import com.hmx.assistant.voice.model.MemoryVoiceCatalogBackend
import com.hmx.assistant.voice.model.TtsBinding
import com.hmx.assistant.voice.model.TtsProtocol
import com.hmx.assistant.voice.model.VoiceAccount
import com.hmx.assistant.voice.model.VoiceCapability
import com.hmx.assistant.voice.model.VoiceCatalogStore
import com.hmx.assistant.voice.model.VoiceModel
import com.hmx.assistant.voice.model.VoiceModelRef
import com.hmx.assistant.voice.model.VoiceService
import com.hmx.assistant.voice.model.voiceTestEnvironment
import org.junit.Assert.assertEquals
import org.junit.Test

/** When changing the reading model, the timbre will return to the new model's default ([selectReadAloud]); reselecting the same one will not change it. */
class ReadAloudSelectionTest {
    private val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true).apply {
        upsertService(VoiceService("a", "A", VoiceAccount.None))
        upsertService(VoiceService("b", "B", VoiceAccount.None))
        upsertModel(VoiceModel("a", "m", "M", tts = TtsBinding(TtsProtocol.OpenAiSpeech, endpoint = "http://a/v1")))
        upsertModel(VoiceModel("b", "m", "M", tts = TtsBinding(TtsProtocol.OpenAiSpeech, endpoint = "http://b/v1", voice = "own")))
    }
    private val environment = voiceTestEnvironment(catalog)
    private val settings = VoiceSettings(FeatureFlagsCapsuleTest.MemoryPrefs())
    private val a = VoiceModelRef("a", "m", VoiceCapability.TTS)
    private val b = VoiceModelRef("b", "m", VoiceCapability.TTS)

    @Test fun `picking another model drops the voice chosen for the previous one`() {
        selectReadAloud(environment, settings, a)
        settings.setVoice("alloy")

        selectReadAloud(environment, settings, a)
        assertEquals("alloy", settings.state.value.voice)

        selectReadAloud(environment, settings, b)
        assertEquals(b, catalog.state.value.selections.tts)
        assertEquals("", settings.state.value.voice)
    }

    @Test fun `while the old settings are still in charge the voice is left alone`() {
        // The migration was not successful: the reading was still based on the timbre recorded in the old selection. Nothing should be selected here to clear it.
        val legacy = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = false).apply {
            upsertService(VoiceService("a", "A", VoiceAccount.None))
            upsertModel(VoiceModel("a", "m", "M", tts = TtsBinding(TtsProtocol.OpenAiSpeech, endpoint = "http://a/v1")))
        }
        settings.setVoice("mine")

        selectReadAloud(voiceTestEnvironment(legacy), settings, a)

        assertEquals("mine", settings.state.value.voice)
    }

    @Test fun `a failed catalog write keeps the old model and its voice`() {
        val backend = object : com.hmx.assistant.voice.model.VoiceCatalogBackend {
            var value: String? = null
            var fail = false
            override fun read(): String? = value
            override fun write(value: String): Boolean {
                if (fail) return false
                this.value = value
                return true
            }
        }
        val store = VoiceCatalogStore(backend, migrated = true).apply {
            upsertService(VoiceService("a", "A", VoiceAccount.None))
            upsertService(VoiceService("b", "B", VoiceAccount.None))
            upsertModel(VoiceModel("a", "m", "M", tts = TtsBinding(TtsProtocol.OpenAiSpeech, endpoint = "http://a/v1")))
            upsertModel(VoiceModel("b", "m", "M", tts = TtsBinding(TtsProtocol.OpenAiSpeech, endpoint = "http://b/v1")))
        }
        val env = voiceTestEnvironment(store)
        selectReadAloud(env, settings, a)
        settings.setVoice("alloy")
        backend.fail = true

        val error = runCatching { selectReadAloud(env, settings, b) }.exceptionOrNull()

        org.junit.Assert.assertTrue(error is IllegalStateException)
        assertEquals(a, store.state.value.selections.tts)
        assertEquals("alloy", settings.state.value.voice)
    }
}
