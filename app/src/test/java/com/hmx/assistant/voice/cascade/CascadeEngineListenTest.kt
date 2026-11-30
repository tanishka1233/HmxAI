package com.hmx.assistant.voice.cascade

import android.content.ContextWrapper
import com.hmx.assistant.voice.model.MemoryVoiceCatalogBackend
import com.hmx.assistant.voice.model.SttSelection
import com.hmx.assistant.voice.model.VoiceCatalogStore
import com.hmx.assistant.voice.model.adapters.testPackEntry
import com.hmx.assistant.voice.model.voiceTestEnvironment
import com.hmx.assistant.voice.ondevice.OnDeviceCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CascadeEngineListenTest {
    @Test fun callsNeverListenWithOnDevice() {
        val catalog = VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)
        catalog.installVoicePack(testPackEntry("sense"))
        val pack = OnDeviceCatalog.ref("sense")
        catalog.setSttSelection(SttSelection.Model(pack))
        catalog.setPhoneVoice(engine = null, stt = pack, tts = null, ttsVoice = "")
        val engine = CascadeEngine(ContextWrapper(null), voiceTestEnvironment(catalog))

        // The first version of the call does not use the native voice package (the delay is too high), and the result is "no dictation model" just like using the phone's built-in recognition.
        assertNull(engine.listenRef(CallUse.InApp))
        assertNull(engine.listenRef(CallUse.Phone))
        assertEquals(StandardBlocker.NoListenModel, engine.blocker(CallUse.InApp))
        assertEquals(StandardBlocker.NoListenModel, engine.blocker(CallUse.Phone))
    }
}
