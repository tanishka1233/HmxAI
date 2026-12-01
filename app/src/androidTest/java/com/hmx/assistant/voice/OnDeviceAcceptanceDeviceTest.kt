package com.hmx.assistant.voice

import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hmx.assistant.voice.ondevice.OnDeviceBackends
import com.hmx.assistant.voice.ondevice.OnDeviceEngines
import com.hmx.assistant.voice.ondevice.OnDeviceLanguage
import com.hmx.assistant.voice.ondevice.SherpaOnnxBackend
import com.hmx.assistant.voice.ondevice.VoicePackCatalog
import com.hmx.assistant.voice.ondevice.VoicePackStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real machine acceptance measurement: Record the loading time, 5-second speech recognition time, memory, and sentence-by-sentence recognition results for each installed voice package (scoring is done on the computer).
 * The accuracy is not asserted, only the data is output; it is skipped when there is no audio test, and the entire set of instrument tests will not be affected.
 *
 * The audio is placed in the cache directory `cache/stt-eval/` of App (the debug package can be copied into `adb shell run-as <package name>` from `/data/local/tmp`;
 * shell Push files in external file directory App cannot be read):
 * - `utt/<UI language>/<language>/<index>.wav`: sentence-by-sentence audio, `<language>` is the language part that identifies the language tag (such as `zh`);
 * - `5s/<language>.wav`: A period of about 5 seconds, used for speed measurement.
 * The results are written to `results-<package id>.json` in the same directory, and the summary is printed in logcat (label `OnDeviceAcceptance`).
 *
 * Parameters (`am instrument -e`): `packs` Comma-separated packages id (all installed by default); `holdMs` How long to continue to recognize after the test is completed,
 * For the computer, `dumpsys meminfo` retrieves the memory being recognized (default 0); `runs` performs voice recognition several times for each segment of 5 seconds (default 3).
 */
@RunWith(AndroidJUnit4::class)
class OnDeviceAcceptanceDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val args = InstrumentationRegistry.getArguments()

    @Test
    fun measureInstalledPacks() = runBlocking {
        assumeTrue("needs arm64-v8a", SherpaOnnxBackend().abiSupported())
        val root = File(context.cacheDir, "stt-eval")
        assumeTrue("no eval audio in $root", File(root, "utt").isDirectory)
        val backends = OnDeviceBackends()
        val catalog = VoicePackCatalog.load(context, backends::supports)
        val store = VoicePackStore(File(context.filesDir, "voice-models"))
        val wanted = args.getString("packs")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
        val holdMs = args.getString("holdMs")?.toLongOrNull() ?: 0L
        val runs = args.getString("runs")?.toIntOrNull() ?: 3

        for (entry in catalog.packs) {
            if (wanted != null && entry.id !in wanted) continue
            val pack = store.installed(entry)
            if (pack == null) {
                Log.i(TAG, "${entry.id}: not installed")
                continue
            }
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val engines = OnDeviceEngines(backends, scope)
            try {
                System.gc()
                val before = memory()
                val t0 = SystemClock.elapsedRealtime()
                val engine = engines.engine(pack)
                val loadMs = SystemClock.elapsedRealtime() - t0
                val loaded = memory()

                val latency = JSONArray()
                File(root, "5s").listFiles().orEmpty().sortedBy { it.name }.forEach { wav ->
                    val lang = wav.nameWithoutExtension
                    if (lang !in entry.languages) return@forEach
                    val pcm = Wav.decode(wav.readBytes())
                    val times = JSONArray()
                    var text = ""
                    repeat(runs) {
                        val t = SystemClock.elapsedRealtime()
                        text = engine.transcribe(pcm, lang)
                        times.put(SystemClock.elapsedRealtime() - t)
                    }
                    latency.put(JSONObject().put("lang", lang).put("audioMs", pcm.size * 1000L / Wav.RATE).put("ms", times).put("text", text))
                    Log.i(TAG, "${entry.id} 5s/$lang ms=$times")
                }
                val afterDecode = memory()

                val rows = JSONArray()
                File(root, "utt").listFiles().orEmpty().sortedBy { it.name }.forEach { tagDir ->
                    val langDir = tagDir.listFiles().orEmpty().firstOrNull { it.isDirectory } ?: return@forEach
                    if (langDir.name !in entry.languages) return@forEach
                    // The same as the adapter: the recognition language is specified in the language table of the model, otherwise it is automatically
                    val lang = OnDeviceLanguage.pick(langDir.name, entry.languages)
                    langDir.listFiles().orEmpty().sortedBy { it.nameWithoutExtension.toInt() }.forEach { wav ->
                        val pcm = Wav.decode(wav.readBytes())
                        val t = SystemClock.elapsedRealtime()
                        val hyp = engine.transcribe(pcm, lang)
                        rows.put(
                            JSONObject().put("tag", tagDir.name).put("i", wav.nameWithoutExtension.toInt())
                                .put("hyp", hyp).put("ms", SystemClock.elapsedRealtime() - t).put("audioMs", pcm.size * 1000L / Wav.RATE),
                        )
                    }
                }

                var hold: JSONObject? = null
                if (holdMs > 0) {
                    val clip = File(root, "5s").listFiles().orEmpty().sortedBy { it.name }.firstOrNull { it.nameWithoutExtension in entry.languages }
                    if (clip != null) {
                        val pcm = Wav.decode(clip.readBytes())
                        Log.i(TAG, "${entry.id} HOLD start")
                        val end = SystemClock.elapsedRealtime() + holdMs
                        var n = 0
                        var peak = memory()
                        while (SystemClock.elapsedRealtime() < end) {
                            engine.transcribe(pcm, clip.nameWithoutExtension)
                            n++
                            val m = memory()
                            if (m.getLong("pssKb") > peak.getLong("pssKb")) peak = m
                        }
                        Log.i(TAG, "${entry.id} HOLD end")
                        hold = JSONObject().put("decodes", n).put("peak", peak)
                    }
                }

                val out = JSONObject().put("pack", entry.id).put("threads", minOf(Runtime.getRuntime().availableProcessors(), 4))
                    .put("loadMs", loadMs).put("memBefore", before).put("memLoaded", loaded).put("memAfterDecode", afterDecode)
                    .put("latency", latency).put("rows", rows).put("hold", hold)
                File(root, "results-${entry.id}.json").writeText(out.toString(1))
                Log.i(TAG, "${entry.id} load=${loadMs}ms memBefore=$before memLoaded=$loaded rows=${rows.length()}")
            } finally {
                engines.release()
                scope.cancel()
            }
        }
    }

    /** The memory of this process: PSS, RSS, native heap (KB), and `dumpsys meminfo` are from the same source. */
    private fun memory(): JSONObject {
        val mi = Debug.MemoryInfo().also(Debug::getMemoryInfo)
        val rssKb = File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmRSS:") }
            ?.split(Regex("\\s+"))?.getOrNull(1)?.toLongOrNull() ?: -1L
        return JSONObject().put("pssKb", mi.totalPss.toLong()).put("rssKb", rssKb)
            .put("nativeHeapKb", mi.getMemoryStat("summary.native-heap")?.toLongOrNull() ?: -1L)
    }

    private companion object {
        const val TAG = "OnDeviceAcceptance"
    }
}
