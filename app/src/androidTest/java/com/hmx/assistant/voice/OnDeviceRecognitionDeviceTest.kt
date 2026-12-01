package com.hmx.assistant.voice

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hmx.assistant.voice.ondevice.OnDeviceBackends
import com.hmx.assistant.voice.ondevice.OnDeviceEngines
import com.hmx.assistant.voice.ondevice.SherpaOnnxBackend
import com.hmx.assistant.voice.ondevice.VoicePackCatalog
import com.hmx.assistant.voice.ondevice.VoicePackStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real machine: Use real sherpa-onnx and SenseVoice voice packets to recognize a built-in English recording of more than 3 seconds (`assets/ondevice/en-weather.wav`,
 * macOS `say` Synthesized "Hello, the weather is really nice today. Let's go for a walk.",16 kHz mono 16-bit),
 * Note the loading and recognition times (logcat tag `OnDeviceSttTest`).
 *
 * The voice package is not installed with the test and will be skipped if not installed (assumeTrue). Installation method: Download SenseVoice Small in the voice package interface of App,
 * Or manually put it into the installation directory of the debugging package `files/voice-models/sensevoice-small-int8/<version in the manifest>/` (determined by [VoicePackStore]),
 * The file name and size must be consistent with catalog.json, and the license file `LICENSE` must also be there, otherwise [VoicePackStore.installed] will not recognize it.
 * (`-PdevInstall` The package name when building is `com.hmx.assistant.dev`):
 * ```
 * adb push model.int8.onnx tokens.txt LICENSE /data/local/tmp/sv/
 * adb shell run-as com.hmx.assistant mkdir -p files/voice-models/sensevoice-small-int8/1
 * adb shell run-as com.hmx.assistant cp /data/local/tmp/sv/model.int8.onnx /data/local/tmp/sv/tokens.txt \
 *     /data/local/tmp/sv/LICENSE files/voice-models/sensevoice-small-int8/1/
 * ```
 * Non-arm64 devices are also skipped (this backend only carries the arm64-v8a library).
 */
@RunWith(AndroidJUnit4::class)
class OnDeviceRecognitionDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun transcribesFixture() = runBlocking {
        assumeTrue("needs arm64-v8a", SherpaOnnxBackend().abiSupported())
        val backends = OnDeviceBackends()
        val entry = VoicePackCatalog.load(context, backends::supports).entry(PACK)!!
        val store = VoicePackStore(File(context.filesDir, "voice-models"))
        val pack = store.installed(entry)
        assumeTrue("voice pack ${entry.id} v${entry.version} not installed (${store.status(entry)})", pack != null)

        val wav = InstrumentationRegistry.getInstrumentation().context.assets.open(FIXTURE).use { it.readBytes() }
        val pcm = Wav.decode(wav)
        val audioMs = pcm.size * 1000L / Wav.RATE
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val engines = OnDeviceEngines(backends, scope)
        try {
            val t0 = SystemClock.elapsedRealtime()
            val engine = engines.engine(pack!!)
            val loadMs = SystemClock.elapsedRealtime() - t0

            val t1 = SystemClock.elapsedRealtime()
            val forced = engine.transcribe(pcm, "en")
            val decodeMs = SystemClock.elapsedRealtime() - t1

            val t2 = SystemClock.elapsedRealtime()
            val auto = engine.transcribe(pcm, null)
            val autoMs = SystemClock.elapsedRealtime() - t2

            Log.i(TAG, "audio=${audioMs}ms load=${loadMs}ms decode(en)=${decodeMs}ms decode(auto)=${autoMs}ms en='$forced' auto='$auto'")
            assertTrue(forced, forced.lowercase().contains("weather"))
            assertTrue(auto, auto.lowercase().contains("weather"))
        } finally {
            engines.release()
            scope.cancel()
        }
    }

    private companion object {
        const val TAG = "OnDeviceSttTest"
        const val PACK = "sensevoice-small-int8"
        const val FIXTURE = "ondevice/en-weather.wav"
    }
}
