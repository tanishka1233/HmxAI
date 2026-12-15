package com.hmx.assistant.voice.wake

import android.content.Context
import com.hmx.assistant.about.DownloadPhase
import com.hmx.assistant.download.DownloadProgress
import com.hmx.assistant.voice.ondevice.VoicePackInstaller
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Getting the wake-word model onto the device.
 *
 * The pack deliberately stays out of the offline speech-recognition catalog (its family is not an
 * STT family), so the recognition list cannot download it. The hands-free switch is the one place
 * that needs it, and turning the switch on is a user action, which is exactly the consent the
 * downloader wants: no background downloading, no surprise traffic.
 */
object WakeSetup {

    /** Newest download that still makes sense: the pack is ~5 MB, ten minutes is already generous. */
    private const val DOWNLOAD_MS = 10 * 60_000L

    /**
     * Make sure the wake pack is installed, downloading it when it is missing.
     *
     * [onPercent] is called with 0..100 while the bytes flow (null when the size is not known yet)
     * so the settings row can say what is happening. Returns true when the pack is ready to use, and
     * false when the device cannot run it, there is no space, or the download failed — the caller
     * must then leave hands-free off and explain.
     */
    suspend fun ensure(context: Context, onPercent: (Int?) -> Unit = {}): Boolean {
        if (WakePack.installed(context) != null) return true
        val entry = WakePack.entry(context) ?: return false
        val installer = VoicePackInstaller.get(context)
        when (installer.preflight(entry)) {
            // The user just asked for this: a metered connection is not a reason to refuse, but a
            // device that cannot run the model or a full disk is.
            is VoicePackInstaller.Preflight.NoSpace,
            is VoicePackInstaller.Preflight.UnsupportedDevice,
            -> return false
            else -> Unit
        }
        val started = withContext(Dispatchers.IO) { installer.download(entry, register = false) }
        if (!started && WakePack.installed(context) == null) return false
        val last = withTimeoutOrNull(DOWNLOAD_MS) {
            installer.progress(entry)
                .onEach { p ->
                    if (p.phase == DownloadPhase.Downloading) {
                        onPercent(p.percent())
                    }
                }
                .first { it.phase == DownloadPhase.Ready || it.phase == DownloadPhase.Failed }
        }
        return WakePack.installed(context) != null && last?.phase != DownloadPhase.Failed
    }

    /** 0..100, or null while the total size is unknown. */
    private fun DownloadProgress.percent(): Int? =
        if (totalBytes > 0) ((doneBytes.toDouble() / totalBytes) * 100).toInt().coerceIn(0, 100) else null
}
