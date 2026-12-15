package com.hmx.assistant.voice.ondevice

import android.content.Context
import android.net.ConnectivityManager
import com.hmx.assistant.MaxApp
import com.hmx.assistant.about.ApkIntegrity
import com.hmx.assistant.about.MirrorSettings
import com.hmx.assistant.about.UpdateMirrors
import com.hmx.assistant.core.net.NetProxy
import com.hmx.assistant.download.DownloadFile
import com.hmx.assistant.download.DownloadProgress
import com.hmx.assistant.download.DownloadUrls
import com.hmx.assistant.download.VerifiedDownload
import com.hmx.assistant.voice.model.VoiceCatalogStore
import com.hmx.assistant.voice.model.VoiceModelEnvironment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import kotlin.coroutines.coroutineContext

/**
 * To download, manually import and delete voice packs, adjust it through the voice pack card on the settings page (it has no interface itself).
 *
 * - **There is only one operation for the same package at the same time**: download and import are mutually exclusive, the second request is not queued, `download` returns false, `import` returns [ImportResult.Busy];
 * [busy] can be used to judge the interface. Deletion is not considered a second request: it first cancels the running download, waits for the task to be completely completed (or waits for the ongoing import to complete), and then deletes it.
 * - Both downloading and importing have gone through [VoicePackStore] to create staging, and after all passes [VoicePackStore.commit] it will take effect once, and then write the model into the voice directory
 * ([VoiceCatalogStore.installVoicePack]). [VoicePackStore.abandon],staging will not be retained in case of failure or cancellation; when the submission fails, the old version will be used and the directory will remain unchanged.
 * `commit` An error may occur when deleting the old version after the new version has been renamed. In this case, take a look again. [VoicePackStore.installed]: Even if it is installed, it is successful.
 * (The remaining old versions will be cleared by `cleanup` at the next startup).
 * - The download only starts when the user clicks ([download] will not be automatically called elsewhere); it uses the application proxy and does not bind Wi-Fi. Before starting, adjust the interface to [preflight].
 * - Hashes and file reads and writes are on [io].
 */
class VoicePackInstaller(
    private val catalog: VoicePackCatalog,
    private val store: VoicePackStore,
    private val download: VerifiedDownload,
    private val mirrors: () -> MirrorSettings,
    /** Whether the current network is billed by traffic; in the product, it is `ConnectivityManager.isActiveNetworkMetered()`. */
    private val metered: () -> Boolean,
    private val voiceCatalog: VoiceCatalogStore,
    private val engines: OnDeviceEngines,
    private val backends: OnDeviceBackends = OnDeviceBackends(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    /** The results of the pre-download check; the order is not supported by the device → not enough space → billing by traffic needs to be confirmed. */
    sealed interface Preflight {
        data object Ready : Preflight
        /** Pay-per-traffic network: first tell the user to download [bytes] bytes, and then [download] after confirmation. */
        data class ConfirmMetered(val bytes: Long) : Preflight
        data class NoSpace(val needed: Long, val free: Long) : Preflight
        data object UnsupportedDevice : Preflight
    }

    /** An input for import: a file selected by the user (single model file, or the entire package zip). [name] is the display name, [open] is read from the beginning every time it is called. */
    data class ImportInput(val name: String, val open: () -> InputStream)

    sealed interface ImportResult {
        data object Installed : ImportResult
        /** The files in the list are not among the selected files. */
        data class Missing(val files: List<String>) : ImportResult
        /** The file size or SHA-256 does not match the manifest. */
        data class Mismatch(val file: String) : ImportResult
        /** This package is being downloaded or imported. */
        data object Busy : ImportResult
        data class NoSpace(val needed: Long, val free: Long) : ImportResult
        data object UnsupportedDevice : ImportResult
        /** Unable to read (the file cannot be opened, zip is broken) or cannot be written. */
        data class Failed(val error: Throwable) : ImportResult
    }

    /** One lock for each package: hold it from the beginning of the download to the end of the task, from the beginning to the end of the import, and when deleting. */
    private val locks = ConcurrentHashMap<String, Mutex>()

    private fun lock(entry: VoicePackEntry) = locks.getOrPut(entry.id) { Mutex() }

    /** This package is being downloaded or imported. */
    fun busy(entry: VoicePackEntry): Boolean = lock(entry).isLocked

    /**
     * The download source of a file, in order: user's mirror (the order of users when it is on) + Release address, official Release address, upstream fixed submission address.
     * Each one has passed [DownloadUrls.requireTrusted]; if it is unqualified (for example, the user filled in a mirror that is not HTTPS), do not use it.
     */
    fun sources(entry: VoicePackEntry, file: VoicePackFile): List<String> {
        val settings = mirrors()
        val release = catalog.releaseUrl(entry, file)
        val upstream = catalog.upstreamUrl(entry, file)
        val candidates = UpdateMirrors.candidates(release, settings).map { it to release } + (upstream to upstream)
        return candidates.filter { (url, official) ->
            try {
                DownloadUrls.requireTrusted(url, official, settings.mirrors, null)
                true
            } catch (_: IllegalArgumentException) {
                false
            }
        }.map { it.first }.distinct()
    }

    /** "Copy download address": The official Release address of each file, one per line. */
    fun downloadUrls(entry: VoicePackEntry): String = entry.files.joinToString("\n") { catalog.releaseUrl(entry, it) }

    /**
     * [checkFamily] is false for a pack that no speech backend loads: the wake-word pack is installed
     * by the keyword spotter and its family is therefore absent from every backend's list, but the
     * device question that still matters is the ABI, which keeps its check.
     */
    fun preflight(entry: VoicePackEntry, checkFamily: Boolean = true): Preflight {
        if (!supported(entry, checkFamily)) return Preflight.UnsupportedDevice
        space(entry)?.let { (needed, free) -> return Preflight.NoSpace(needed, free) }
        if (metered()) return Preflight.ConfirmMetered(entry.totalBytes)
        return Preflight.Ready
    }

    /**
     * Start downloading (after the user clicks "Download", [preflight]. This package has already been downloaded or imported. Do nothing while in progress and return false;
     * Also returns false when there is no available source. See [progress] for progress.
     *
     * On the calling thread, only take the lock and calculate the address of this package (the mirror settings will be read for the first time), and do not touch staging: to create staging (the last remnant will be deleted) in the download task.
     * Do it on a background thread. The lock is held until the task is completely completed; give up staging, release the lock and hang it on the end of the task itself ([VerifiedDownload.start]'s onEnd),
     * It does not rely on a new coroutine, so scope will not be missed even if it is canceled.
     */
    fun download(entry: VoicePackEntry, register: Boolean = true): Boolean {
        val lock = lock(entry)
        if (!lock.tryLock()) return false
        var started = false
        try {
            val sources = entry.files.map { sources(entry, it) }
            if (sources.any { it.isEmpty() }) return false
            val staging = store.stagingPath(entry)
            val files = entry.files.mapIndexed { i, f ->
                DownloadFile(File(staging, f.name), sources[i], verify = { verify(it, f) }, size = f.size)
            }
            started = download.start(
                key(entry), files,
                prepare = {
                    // An empty new directory is registered as in use; only the locked operation will touch it.
                    check(store.stagingDir(entry) == staging) { "unexpected staging dir" }
                },
                onEnd = {
                    // When successful, staging has been renamed, and this step does nothing; when failed, staging is cleared and registration is cancelled.
                    try {
                        store.abandon(entry)
                    } finally {
                        lock.unlock()
                    }
                },
            ) { install(entry, staging, register) }
        } finally {
            // Not started (no source, key occupied, start error thrown): staging Not built yet, only unlocked
            if (!started) lock.unlock()
        }
        return started
    }

    fun progress(entry: VoicePackEntry): StateFlow<DownloadProgress> = download.progress(key(entry))

    /** Cancel the download; staging is cleared after the task is completely stopped, and then [busy] changes back to false. */
    fun cancel(entry: VoicePackEntry) = download.cancel(key(entry))

    /**
     * Import from the file selected by the user: [inputs] It can be several separate files, or it can be zip (the entry can have a layer of `<pack id>/` directories), or a mixture of them.
     * File names are matched according to list names, Release and attachment names `<pack id>--<file name>` are also recognized; files that are not in the list are ignored.
     * zip entries only recognize "file name" or "`<pack id>/`file name". `..`, absolute paths, and other subdirectories will be skipped, and only the list file names in staging will be written.
     * Each file can be written up to the list size, and will stop reporting [ImportResult.Mismatch](prevents zip bombs) if it exceeds the size of the list. Submit only if all sizes match SHA-256.
     */
    suspend fun import(entry: VoicePackEntry, inputs: List<ImportInput>): ImportResult {
        val lock = lock(entry)
        if (!lock.tryLock()) return ImportResult.Busy
        try {
            if (!supported(entry)) return ImportResult.UnsupportedDevice
            return withContext(io) {
                space(entry)?.let { (needed, free) -> return@withContext ImportResult.NoSpace(needed, free) }
                try {
                    val staging = store.stagingDir(entry)
                    importInto(entry, staging, inputs)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Can't open (the file is gone, no permissions), zip is broken, the entry name is not encoded correctly, and cannot be written in
                    ImportResult.Failed(e)
                } finally {
                    // When successful, staging has been renamed and nothing is done here.
                    runCatching { store.abandon(entry) }
                }
            }
        } finally {
            lock.unlock()
        }
    }

    /**
     * Delete this package: cancel the download first and wait for it to stop completely, and wait for it to finish importing; then release the loaded model, delete the file, and remove it from the voice directory
     * (Voice input returns to "Auto" when it is selected). If there is an error in deleting the file, it will still be removed from the directory, and the error will be thrown out.
     */
    suspend fun delete(entry: VoicePackEntry) {
        download.cancel(key(entry))
        val lock = lock(entry)
        lock.lock()
        try {
            download.join(key(entry))
            engines.release(entry.id)
            withContext(io) {
                try {
                    store.abandon(entry)
                    store.delete(entry.id)
                } finally {
                    voiceCatalog.removeVoicePack(entry.id)
                }
            }
        } finally {
            lock.unlock()
        }
    }

    private suspend fun importInto(entry: VoicePackEntry, staging: File, inputs: List<ImportInput>): ImportResult {
        val manifest = entry.files.associateBy { it.name }
        val written = HashSet<String>()
        val mismatched = HashSet<String>()

        /** Write a stream as [file] in the list; if there is already a matching stream, skip it. */
        fun accept(file: VoicePackFile, input: InputStream) {
            if (file.name in written) return
            val target = File(staging, file.name)
            if (copyVerified(input, target, file)) {
                written += file.name
                mismatched -= file.name
            } else {
                target.delete()
                mismatched += file.name
            }
        }

        for (input in inputs) {
            coroutineContext.ensureActive()
            val direct = packFileName(input.name, entry.id, allowDir = false)?.let(manifest::get)
            if (direct != null) {
                input.open().use { accept(direct, it) }
                continue
            }
            if (!isZip(input)) continue
            ZipInputStream(input.open().buffered()).use { zip ->
                while (true) {
                    coroutineContext.ensureActive()
                    val item = zip.nextEntry ?: break
                    if (item.isDirectory) continue
                    val file = packFileName(item.name, entry.id, allowDir = true)?.let(manifest::get) ?: continue
                    accept(file, zip)
                }
            }
        }
        entry.files.firstOrNull { it.name in mismatched }?.let { return ImportResult.Mismatch(it.name) }
        val missing = entry.files.map { it.name }.filter { it !in written }
        if (missing.isNotEmpty()) return ImportResult.Missing(missing)
        install(entry, staging, register = true)
        return ImportResult.Installed
    }

    /**
     * Submit staging and write it into the voice directory, and then release the loaded model of this package (the old model will not remain in the memory when the version is changed, and the new one will be loaded next time).
     * When submitting an error, staging is no longer there (the name change has taken effect) and the new version is fully installed. This means that an error occurred after deleting the old version, and it is considered a success;
     * Otherwise, it will be thrown out, and the old version and directory will not be moved. When the same version is re-downloaded, the name change fails. The old copy will be moved back to its original place. `installed` is not empty either.
     * So just looking at `installed` is not enough, you need to see whether staging is still there.
     */
    private fun install(entry: VoicePackEntry, staging: File, register: Boolean) {
        try {
            store.commit(entry, staging)
        } catch (e: IOException) {
            if (staging.exists() || store.installed(entry) == null) throw e
        }
        // A wake-word pack is not a recognition model: it must never be registered in the voice
        // catalog, or it would be offered as a speech model that cannot transcribe.
        if (register) voiceCatalog.installVoicePack(entry)
        engines.release(entry.id)
    }

    /** The content of the stream is written into [target], and the maximum write list size plus one byte stops; the size and SHA-256 are both matched and return true. */
    private fun copyVerified(input: InputStream, target: File, file: VoicePackFile): Boolean {
        val sha = MessageDigest.getInstance("SHA-256")
        var total = 0L
        target.outputStream().use { out ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val room = (file.size - total + 1).coerceAtMost(buf.size.toLong()).toInt()
                val n = input.read(buf, 0, room)
                if (n < 0) break
                total += n
                if (total > file.size) return false
                out.write(buf, 0, n)
                sha.update(buf, 0, n)
            }
        }
        return total == file.size && sha.digest().joinToString("") { "%02x".format(it) }.equals(file.sha256, ignoreCase = true)
    }

    private fun isZip(input: ImportInput): Boolean = input.open().use { s ->
        val head = ByteArray(4)
        var read = 0
        while (read < 4) {
            val n = s.read(head, read, 4 - read)
            if (n < 0) break
            read += n
        }
        read == 4 && head.contentEquals(ZIP_MAGIC)
    }

    private fun verify(file: File, manifest: VoicePackFile) = ApkIntegrity.verify(file, manifest.size, "sha256:" + manifest.sha256)

    private fun supported(entry: VoicePackEntry, checkFamily: Boolean = true): Boolean =
        backends.find(entry.backend)?.let { (it.supports(entry.family) || !checkFamily) && it.abiSupported() } == true

    /** Returns (required, available) when there is not enough space. */
    private fun space(entry: VoicePackEntry): Pair<Long, Long>? {
        val needed = entry.totalBytes + VoicePackStore.SPACE_MARGIN
        val free = store.freeBytes()
        return if (free < needed) needed to free else null
    }

    companion object {
        private val ZIP_MAGIC = byteArrayOf(0x50, 0x4b, 0x03, 0x04)

        fun key(entry: VoicePackEntry) = "voice-pack:${entry.id}"

        /**
         * Which file name in the list corresponds to the name given by the user: remove the `<pack id>/` directory (only for [allowDir], zip entries) or Release attachments
         * `<pack id>--` prefix. Other paths (`..`, absolute paths, deeper directories, backslashes) always return null.
         */
        internal fun packFileName(name: String, id: String, allowDir: Boolean): String? {
            val parts = name.split('/')
            val base = when {
                parts.size == 1 -> parts[0]
                allowDir && parts.size == 2 && parts[0] == id -> parts[1]
                else -> return null
            }
            val plain = base.removePrefix("$id--")
            return plain.takeIf { VoicePackCatalog.isSafeName(it) }
        }

        /**
         * App When starting, [VoicePackStore.cleanup] and then adjust (background thread): the file is installed (any version will work), but there is no package registration of the model in the voice directory.
         * This will happen if the process is killed after the new version is submitted and the rename takes effect but before it is written into the voice directory; if you do not fix it, it will be packaged but cannot be selected. The registered ones do not move or write.
         */
        fun restoreInstalled(catalog: VoicePackCatalog, store: VoicePackStore, voiceCatalog: VoiceCatalogStore) {
            voiceCatalog.restoreVoicePacks(catalog.packs.filter { store.installedAny(it) != null })
        }

        @Volatile
        private var shared: VoicePackInstaller? = null

        /** App (shares the same [VoicePackStore], list and voice directory as [VoiceModelEnvironment]. */
        fun get(context: Context): VoicePackInstaller = shared ?: synchronized(this) {
            shared ?: create(context.applicationContext).also { shared = it }
        }

        private fun create(context: Context): VoicePackInstaller {
            val env = VoiceModelEnvironment.get(context)
            val app = context as MaxApp
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            return VoicePackInstaller(
                catalog = env.voicePackCatalog!!(),
                store = env.voicePacks!!,
                // Use application proxy (including SOCKS), do not bind Wi-Fi: and the download will only start when the user clicks
                download = VerifiedDownload(NetProxy.shared.client(OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS))),
                mirrors = app.updateMirrors::snapshot,
                // If you can't get the network information, it will be handled as billed. I'd rather ask one more time.
                metered = { connectivity?.isActiveNetworkMetered ?: true },
                voiceCatalog = env.catalog,
                engines = OnDeviceEngines.shared,
            )
        }
    }
}
