package com.hmx.assistant.voice.wake

import android.os.Build
import com.hmx.assistant.voice.ondevice.InstalledVoicePack
import com.hmx.assistant.voice.ondevice.OnDeviceSttException
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Device-local sherpa-onnx keyword spotter behind the hands-free wake phrase.
 *
 * This runs *before* any real listening: microphone frames go in, a detection comes out, and every
 * other frame is discarded by the caller (see [WakeWordGate]). Nothing here records, stores or sends
 * audio. The native spotter holds one streaming decoder, so feed it from a single thread and [close]
 * it when the service stops — not thread-safe by design, like the offline recogniser.
 *
 * The model is the sherpa-onnx zipformer-gigaspeech 3.3M KWS pack, resolved by file *role*
 * (`encoder`/`decoder`/`joiner`/`tokens`) so a re-export with different file names keeps working.
 */
class SherpaWakeSpotter(
    private val spotter: KeywordSpotter,
    private val stream: OnlineStream,
) : AutoCloseable {

    private val lock = Any()
    private var closed = false

    /** Last phrase sherpa reported, kept for logs and the device test checklist. Never persisted. */
    @Volatile
    var lastKeyword: String? = null
        private set

    /**
     * Feed one 16 kHz mono PCM frame. True exactly when this frame completed the wake phrase.
     *
     * The keywords file holds a single phrase, so any non-blank result is our wake word: sherpa
     * reports either the `@phrase` text or the decoded BPE pieces, and both mean the same hit here.
     * The stream is reset on a hit so each utterance is a fresh detection rather than a repeat.
     */
    fun accept(pcm: ShortArray): Boolean = synchronized(lock) {
        if (closed) throw OnDeviceSttException(OnDeviceSttException.Kind.Failed, "wake spotter closed")
        stream.acceptWaveform(toFloat(pcm), SAMPLE_RATE)
        var detected = false
        while (spotter.isReady(stream)) {
            spotter.decode(stream)
            val keyword = spotter.getResult(stream).keyword
            if (keyword.isNotBlank()) {
                lastKeyword = keyword
                detected = true
                spotter.reset(stream)
                break
            }
        }
        detected
    }

    override fun close() = synchronized(lock) {
        if (!closed) {
            closed = true
            stream.release()
            spotter.release()
        }
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val ABI = "arm64-v8a"

        /** sherpa-onnx KWS defaults; the miss/false-wake tradeoff is tuned on hardware, not here. */
        const val DEFAULT_SCORE = 1.0f
        const val DEFAULT_THRESHOLD = 0.25f

        fun abiSupported(): Boolean = ABI in Build.SUPPORTED_ABIS

        /**
         * Load the spotter from an installed KWS pack. [keywords] is our generated keywords file and
         * must live inside the pack directory. Throws [OnDeviceSttException] with a typed kind so the
         * caller can explain the problem instead of crashing.
         */
        suspend fun load(
            pack: InstalledVoicePack,
            keywords: File,
            threads: Int,
        ): SherpaWakeSpotter =
            withContext(Dispatchers.Default) {
                if (!abiSupported()) throw OnDeviceSttException(
                    OnDeviceSttException.Kind.Unsupported, "wake-word model needs $ABI",
                )
                if (!keywords.isFile) throw OnDeviceSttException(
                    OnDeviceSttException.Kind.Missing, "wake-word keywords file is missing",
                )
                val model = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = pack.file("encoder").path,
                        decoder = pack.file("decoder").path,
                        joiner = pack.file("joiner").path,
                    ),
                    tokens = pack.file("tokens").path,
                    numThreads = threads,
                    provider = "cpu",
                )
                val config = KeywordSpotterConfig(
                    featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
                    modelConfig = model,
                    keywordsFile = keywords.absolutePath,
                    keywordsScore = DEFAULT_SCORE,
                    keywordsThreshold = DEFAULT_THRESHOLD,
                )
                val spotter = try {
                    // No AssetManager: the pack lives in files/voice-models, and sherpa's native
                    // loader aborts the whole process (`F/sherpa-onnx ... Read binary file ... failed`)
                    // when an AssetManager is handed in together with absolute file paths. Passing
                    // null selects the newFromFile path, which is the one that can read these files.
                    KeywordSpotter(config = config)
                } catch (e: Exception) {
                    throw OnDeviceSttException(
                        OnDeviceSttException.Kind.Corrupt, "wake-word model could not be built", e,
                    )
                }
                SherpaWakeSpotter(spotter, spotter.createStream())
            }

        internal fun toFloat(pcm: ShortArray) = FloatArray(pcm.size) { pcm[it] / 32768f }
    }
}

/**
 * Builds the keywords file for the wake phrase from the pack's own `tokens.txt`, so no hand-kept
 * token table can drift from the model.
 *
 * A sherpa-onnx KWS line is the phrase encoded as sentencepiece pieces separated by spaces, e.g.
 * `▁HE Y ▁S I RI`, optionally followed by `:boosting` and `#threshold`. We encode greedily against
 * the pack vocabulary (longest piece wins), which reproduces sentencepiece's own segmentation for
 * this pack: `" HEY MAX"` -> `▁HE Y ▁MA X`. Doing it here needs no native sentencepiece dependency.
 */
object WakeKeywords {
    /** The phrase the decoder reports back; kept in surface form for [WakeWordGate]. */
    const val PHRASE = "HEY MAX"

    /**
     * Encode [phrase] into vocab pieces: a leading space becomes `▁` (sentencepiece convention) and
     * the rest is split greedily by longest vocabulary match. Null when any part of the phrase is not
     * in the vocabulary — the caller must then refuse to enable hands-free instead of guessing.
     */
    fun pieces(phrase: String, vocab: Set<String>): List<String>? {
        val text = "▁" + phrase.uppercase().replace(' ', '▁')
        val out = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            var matched: String? = null
            for (end in text.length downTo i + 1) {
                val slice = text.substring(i, end)
                if (slice in vocab) {
                    matched = slice
                    break
                }
            }
            if (matched == null) return null
            out += matched
            i += matched.length
        }
        return out
    }

    /** Full keywords-file content (one line, no scoring override), or null when not encodable. */
    fun content(vocab: Set<String>): String? = pieces(PHRASE, vocab)?.joinToString(" ")

    /** Parse a pack `tokens.txt` ("piece id" per line); the keys are the encoder vocabulary. */
    fun vocab(text: String): Set<String> = parseTokens(text).keys

    /** Parse a pack `tokens.txt` into piece -> id, mostly for tests. */
    fun parseTokens(text: String): Map<String, Int> {
        val out = LinkedHashMap<String, Int>()
        for (line in text.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val split = trimmed.lastIndexOf(' ')
            if (split <= 0) continue
            val id = trimmed.substring(split + 1).trim().toIntOrNull() ?: continue
            out[trimmed.substring(0, split).trim()] = id
        }
        return out
    }
}
