package com.hmx.assistant.voice.ui

import android.content.Context
import com.hmx.assistant.MaxApp
import com.hmx.assistant.about.DownloadPhase
import com.hmx.assistant.about.UpdateMirrorStore
import com.hmx.assistant.download.DownloadProgress
import com.hmx.assistant.i18n.AppLanguage
import com.hmx.assistant.voice.model.VoiceModelEnvironment
import com.hmx.assistant.voice.model.VoiceModelRef
import com.hmx.assistant.voice.ondevice.OnDeviceCatalog
import com.hmx.assistant.voice.ondevice.OnDeviceLanguage
import com.hmx.assistant.voice.ondevice.VoicePackCatalog
import com.hmx.assistant.voice.ondevice.VoicePackEntry
import com.hmx.assistant.voice.ondevice.VoicePackInstaller
import com.hmx.assistant.voice.ondevice.VoicePackInstaller.ImportInput
import com.hmx.assistant.voice.ondevice.VoicePackInstaller.ImportResult
import com.hmx.assistant.voice.ondevice.VoicePackInstaller.Preflight
import com.hmx.assistant.voice.ondevice.VoicePackStatus
import com.hmx.assistant.voice.ondevice.VoicePackStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A voice pack card. [progress] only appears when downloading, or when the last download failed (not yet installed); [importing] means importing from a file.
 */
data class VoicePackCard(
    val entry: VoicePackEntry,
    val status: VoicePackStatus,
    val progress: DownloadProgress?,
    val recommended: Boolean,
    val importing: Boolean = false,
)

/** User confirmation is required before downloading. */
sealed interface VoicePackPrompt {
    /** Network billed by traffic: indicate the size, and the user confirms before downloading. */
    data class Metered(val entry: VoicePackEntry, val bytes: Long) : VoicePackPrompt
}

/** A result prompt (the latest one) above the card. */
sealed interface VoicePackNotice {
    data class NoSpace(val needed: Long, val free: Long) : VoicePackNotice
    data object Unsupported : VoicePackNotice
    /** There is already a download or import in progress, or there is no available source. */
    data object NotStarted : VoicePackNotice
    data class Imported(val result: ImportResult) : VoicePackNotice
    data object DeleteFailed : VoicePackNotice
    data object Copied : VoicePackNotice
    /** The "Download via mirror" switch is not enabled. */
    data object MirrorSaveFailed : VoicePackNotice
}

/** The installation operation required for the voice pack card; App is [VoicePackInstaller] plus [VoicePackStore], and replace it with a fake one for testing. */
interface VoicePackOps {
    /** Packages in the manifest (engines and model families recognized by the current version). */
    val packs: List<VoicePackEntry>
    /** Can this device run this package (the engine recognizes this model family and the processor architecture supports it). */
    fun runnable(entry: VoicePackEntry): Boolean
    fun status(entry: VoicePackEntry): VoicePackStatus
    fun preflight(entry: VoicePackEntry): Preflight
    fun download(entry: VoicePackEntry): Boolean
    fun progress(entry: VoicePackEntry): StateFlow<DownloadProgress>
    fun cancel(entry: VoicePackEntry)
    suspend fun delete(entry: VoicePackEntry)
    suspend fun import(entry: VoicePackEntry, inputs: List<ImportInput>): ImportResult
    fun downloadUrls(entry: VoicePackEntry): String
    /** Download the image first (the same setting as "Use image download" on the about page, App updates and voice packs are shared). */
    val mirrorEnabled: StateFlow<Boolean>
    /** Change this switch; return false if not saved. Can write files, do not call it on the main thread. */
    fun setMirrorEnabled(on: Boolean): Boolean
}

/**
 * The status and actions of the "Offline Voice Pack" section in the settings. [recommended] is the package recommended for the current interface language (see [OnDeviceLanguage.recommended]),
 * Be at the top. When the device cannot run a single packet, [visible] is false, and the entire section is not displayed.
 * The download only starts when the user clicks: [download] Go through [VoicePackOps.preflight] first. If there is not enough space, you will only be prompted. You will be billed by traffic ([prompt]).
 * The status of the card depends on the file (not pushed): when the download progress changes, the import and deletion is completed, and [refresh](the page returns to the foreground), it is recalculated and counted on [io].
 */
class VoicePacksViewModel(
    private val ops: VoicePackOps,
    private val recommended: VoicePackEntry?,
    private val scope: CoroutineScope,
    private val copy: (String) -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val packs = ops.packs.filter(ops::runnable)
        .sortedBy { if (it.id == recommended?.id) 0 else 1 }

    val visible: Boolean get() = packs.isNotEmpty()

    private val tick = MutableStateFlow(0)
    private val importing = MutableStateFlow(emptySet<String>())

    private val _prompt = MutableStateFlow<VoicePackPrompt?>(null)
    val prompt: StateFlow<VoicePackPrompt?> = _prompt.asStateFlow()

    private val _notice = MutableStateFlow<VoicePackNotice?>(null)
    val notice: StateFlow<VoicePackNotice?> = _notice.asStateFlow()

    val cards: StateFlow<List<VoicePackCard>> =
        if (packs.isEmpty()) MutableStateFlow(emptyList())
        else combine(combine(packs.map(ops::progress)) { it.toList() }, tick, importing) { progress, _, busy -> progress to busy }
            .map { (progress, busy) -> build(progress, busy) }
            .flowOn(io)
            .stateIn(scope, SharingStarted.Eagerly, build(packs.map { ops.progress(it).value }, emptySet()))

    private fun build(progress: List<DownloadProgress>, busy: Set<String>): List<VoicePackCard> =
        packs.mapIndexed { i, entry ->
            val status = ops.status(entry)
            val p = progress[i]
            val shown = when (p.phase) {
                DownloadPhase.Downloading, DownloadPhase.Paused -> p
                // Download failed: prompts until installation, you can try again
                DownloadPhase.Failed -> p.takeIf { status != VoicePackStatus.Installed }
                DownloadPhase.Idle, DownloadPhase.Ready -> null
            }
            VoicePackCard(entry, status, shown, entry.id == recommended?.id, importing = entry.id in busy)
        }

    /** When the page returns to the foreground, the file may have been deleted or installed elsewhere. */
    fun refresh() = tick.update { it + 1 }

    fun download(entry: VoicePackEntry) {
        _notice.value = null
        when (val p = ops.preflight(entry)) {
            Preflight.Ready -> start(entry)
            is Preflight.ConfirmMetered -> _prompt.value = VoicePackPrompt.Metered(entry, p.bytes)
            is Preflight.NoSpace -> _notice.value = VoicePackNotice.NoSpace(p.needed, p.free)
            Preflight.UnsupportedDevice -> _notice.value = VoicePackNotice.Unsupported
        }
    }

    fun confirmMetered() {
        val p = _prompt.value as? VoicePackPrompt.Metered ?: return
        _prompt.value = null
        start(p.entry)
    }

    fun dismissPrompt() {
        _prompt.value = null
    }

    private fun start(entry: VoicePackEntry) {
        if (!ops.download(entry)) _notice.value = VoicePackNotice.NotStarted
    }

    fun cancel(entry: VoicePackEntry) {
        ops.cancel(entry)
        refresh()
    }

    fun delete(entry: VoicePackEntry) {
        _notice.value = null
        scope.launch {
            try {
                ops.delete(entry)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _notice.value = VoicePackNotice.DeleteFailed
            }
            refresh()
        }
    }

    fun import(entry: VoicePackEntry, inputs: List<ImportInput>) {
        _notice.value = null
        importing.update { it + entry.id }
        scope.launch {
            val result = try {
                ops.import(entry, inputs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ImportResult.Failed(e)
            } finally {
                importing.update { it - entry.id }
            }
            _notice.value = VoicePackNotice.Imported(result)
            refresh()
        }
    }

    /** Download the image first: GitHub Use it when it is very slow or cannot be connected. */
    val mirrorEnabled: StateFlow<Boolean> get() = ops.mirrorEnabled

    fun setMirrorEnabled(on: Boolean) {
        scope.launch(io) {
            if (!ops.setMirrorEnabled(on)) _notice.value = VoicePackNotice.MirrorSaveFailed
        }
    }

    fun copyUrls(entry: VoicePackEntry) {
        copy(ops.downloadUrls(entry))
        _notice.value = VoicePackNotice.Copied
    }

    companion object {
        /** One copy in App: The list, storage and installer are all shared among the processes; it is recommended to use the current interface language. */
        fun forApp(context: Context, scope: CoroutineScope, copy: (String) -> Unit): VoicePacksViewModel {
            val ops = AppVoicePackOps.from(context)
            val recommended = ops.catalog?.let { OnDeviceLanguage.recommended(it, AppLanguage.current(context)) }
            return VoicePacksViewModel(ops, recommended, scope, copy)
        }
    }
}

/** [VoicePackOps] implementation of App. When the list cannot be read, there is no package (the entire section is not displayed). */
internal class AppVoicePackOps(
    val catalog: VoicePackCatalog?,
    private val store: VoicePackStore?,
    private val environment: VoiceModelEnvironment,
    private val installer: () -> VoicePackInstaller,
    private val mirrors: UpdateMirrorStore,
) : VoicePackOps {
    override val packs: List<VoicePackEntry> = catalog?.packs.orEmpty()
    override fun runnable(entry: VoicePackEntry) = environment.runsVoicePack(entry)
    override fun status(entry: VoicePackEntry) = store?.status(entry) ?: VoicePackStatus.NotInstalled
    override fun preflight(entry: VoicePackEntry) = installer().preflight(entry)
    override fun download(entry: VoicePackEntry) = installer().download(entry)
    override fun progress(entry: VoicePackEntry) = installer().progress(entry)
    override fun cancel(entry: VoicePackEntry) = installer().cancel(entry)
    override suspend fun delete(entry: VoicePackEntry) = installer().delete(entry)
    override suspend fun import(entry: VoicePackEntry, inputs: List<ImportInput>) = installer().import(entry, inputs)
    override fun downloadUrls(entry: VoicePackEntry) = installer().downloadUrls(entry)
    override val mirrorEnabled: StateFlow<Boolean> get() = mirrors.enabled
    override fun setMirrorEnabled(on: Boolean) = mirrors.setEnabled(on) == null

    companion object {
        fun from(context: Context): AppVoicePackOps {
            val env = VoiceModelEnvironment.get(context)
            val mirrors = (context.applicationContext as MaxApp).updateMirrors.also { it.ensureLoaded() }
            return AppVoicePackOps(env.voicePackCatalogOrNull(), env.voicePacks, env, { VoicePackInstaller.get(context) }, mirrors)
        }
    }
}

/** List; when there is no voice package environment (test) or the list cannot be read, it is null. */
internal fun VoiceModelEnvironment.voicePackCatalogOrNull(): VoicePackCatalog? = try {
    voicePackCatalog?.invoke()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

/** Whether this device can run [entry]: It has its engine, engine recognition model family, and processor architecture support. */
internal fun VoiceModelEnvironment.runsVoicePack(entry: VoicePackEntry): Boolean =
    voicePackBackends?.find(entry.backend)?.let { it.supports(entry.family) && it.abiSupported() } == true

/** There is a voice pack that can run on this device: the "Offline Voice Pack" section, the entrance to the selection page, and the "Download Offline Voice Pack" prompt are all displayed by clicking on it. */
internal fun VoiceModelEnvironment.hasRunnableVoicePacks(): Boolean =
    voicePackCatalogOrNull()?.packs?.any(::runsVoicePack) == true

/**
 * This item in the selection list is the local voice package, but the file is not there (restored from backup, deleted): mark "Requires download", select to keep it, and do not need to re-select it after downloading.
 * It only checks whether the file is present (older versions also count and can still be used), not the checksum.
 */
internal fun VoiceModelEnvironment.voicePackNeedsDownload(ref: VoiceModelRef): Boolean {
    if (!OnDeviceCatalog.isOnDevice(ref)) return false
    val store = voicePacks ?: return false
    val entry = voicePackCatalogOrNull()?.entry(ref.modelId) ?: return true
    return store.installedAny(entry) == null
}
