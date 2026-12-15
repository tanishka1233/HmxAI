package com.hmx.assistant.voice.wake

import android.content.Context
import com.hmx.assistant.voice.model.VoiceModelEnvironment
import com.hmx.assistant.voice.ondevice.InstalledVoicePack
import com.hmx.assistant.voice.ondevice.OnDeviceSttException
import com.hmx.assistant.voice.ondevice.VoicePackCatalog
import com.hmx.assistant.voice.ondevice.VoicePackEntry
import com.hmx.assistant.voice.ondevice.VoicePackStore
import java.io.File

/**
 * The wake-word model pack, kept apart from the offline speech-recognition packs on purpose.
 *
 * Its `family` (`kws_zipformer`) is not an STT family, so the STT catalog filter drops it and it
 * never shows up as a recognition model. Wake-word code looks it up through this object instead.
 * Like every other pack it is downloaded and hash-verified by [VoicePackStore]; nothing here
 * downloads or installs.
 */
object WakePack {
    const val ID = "wake-word-zipformer-en"
    const val FAMILY = "kws_zipformer"

    /** Generated next to the model files; a plain file so the native spotter can read it by path. */
    const val KEYWORDS = "keywords.txt"

    /** The catalog entry, or null when this build ships without the wake pack. */
    fun entry(context: Context): VoicePackEntry? =
        // Accept every family here: the STT filter is exactly what hides this pack from the catalog.
        VoicePackCatalog.load(context) { _, _ -> true }.entry(ID)?.takeIf { it.family == FAMILY }

    /** The installed pack on this device, or null when it was never downloaded. */
    fun installed(context: Context): InstalledVoicePack? {
        val entry = entry(context) ?: return null
        val store = VoicePackStore(File(context.filesDir, VoiceModelEnvironment.VOICE_PACK_DIR))
        return store.installedAny(entry)
    }

    /**
     * Write the phrase line the spotter reads, next to the pack's model files, and return it.
     *
     * The line is derived from the pack's own `tokens.txt` (see [WakeKeywords]) every time, so a
     * re-exported model cannot leave a stale hand-written token line behind. Returns null when the
     * pack has no tokens file or the phrase cannot be encoded against it: the caller must then keep
     * hands-free off and say why, never guess an encoding.
     */
    fun keywords(pack: InstalledVoicePack): File? {
        val tokens = try {
            pack.file("tokens")
        } catch (_: OnDeviceSttException) {
            return null
        }
        if (!tokens.isFile) return null
        val content = WakeKeywords.content(WakeKeywords.vocab(tokens.readText())) ?: return null
        val file = File(pack.dir, KEYWORDS)
        if (!file.isFile || file.readText() != content) file.writeText(content)
        return file
    }
}
