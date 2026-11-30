package com.hmx.assistant.voice.ondevice

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A file in the voice package. [url] is the upstream absolute address of this file (such as the original license text). If not, the upstream address is the package [VoicePackEntry.upstream] plus the file name. */
@Serializable
data class VoicePackFile(
    val name: String,
    val role: String,
    val size: Long,
    val sha256: String,
    val url: String? = null,
)

@Serializable
data class VoicePackLicense(val name: String, val file: String, val attribution: String)

/** A downloadable offline speech recognition package. [backend] + [family] determines which recognition engine loads it. */
@Serializable
data class VoicePackEntry(
    val id: String,
    val version: Int,
    val backend: String,
    val family: String,
    val displayName: String,
    val languages: List<String>,
    val recommendedFor: List<String>,
    val files: List<VoicePackFile>,
    val license: VoicePackLicense,
    val upstream: String,
) {
    /** The total number of bytes of all files (download volume, space occupied). */
    val totalBytes: Long get() = files.sumOf { it.size }
}

/**
 * The voice package list (`assets/voice-models/catalog.json`) that comes with APK. Only the engines and model families recognized by the current version are left.
 * The additional packages and fields in the new version of the list will not affect parsing.
 */
class VoicePackCatalog(val release: String, val packs: List<VoicePackEntry>) {

    fun entry(id: String): VoicePackEntry? = packs.firstOrNull { it.id == id }

    /** The files in the address: Release on the publishing page are stored in tiles according to the "package id-- file name". Download here first. */
    fun releaseUrl(entry: VoicePackEntry, file: VoicePackFile): String = release + entry.id + "--" + file.name

    /** Upstream original address: Use it when the file has its own absolute address, otherwise it is the upstream directory of the package plus the file name. Release Return here if you can't get it. */
    fun upstreamUrl(entry: VoicePackEntry, file: VoicePackFile): String = file.url ?: (entry.upstream + file.name)

    @Serializable
    private data class Manifest(val schema: Int, val release: String, val packs: List<VoicePackEntry>)

    companion object {
        const val SCHEMA = 1
        const val ASSET = "voice-models/catalog.json"

        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Parse list; [supported] Determines whether a certain engine/model family can currently run, and packages that cannot run are not listed.
         * When the package id or a file name is not a safe single-segment name ([isSafeName]), the package will not be listed: id and the file name will be spelled directly.
         * The installation directory and the path for downloading and importing; only this one package is hidden, other packages can be used as usual.
         * The list is sent together with APK. If the structure version does not match, it is a packaging error and [IllegalStateException] will be thrown directly.
         */
        fun parse(json: String, supported: (backend: String, family: String) -> Boolean): VoicePackCatalog {
            val m = this.json.decodeFromString<Manifest>(json)
            check(m.schema == SCHEMA) { "voice-pack catalog schema ${m.schema}, expected $SCHEMA" }
            return VoicePackCatalog(m.release, m.packs.filter { p ->
                supported(p.backend, p.family) && isSafeName(p.id) && p.files.all { isSafeName(it.name) }
            })
        }

        /** A name that can be used directly as a path: not empty, not `.` or `..`, not containing `/` and `\`. */
        fun isSafeName(name: String): Boolean =
            name.isNotEmpty() && name != "." && name != ".." && '/' !in name && '\\' !in name

        fun load(context: Context, supported: (backend: String, family: String) -> Boolean): VoicePackCatalog =
            parse(context.assets.open(ASSET).bufferedReader().use { it.readText() }, supported)
    }
}
