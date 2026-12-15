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

    /** Why hands-free could not be switched on. The row says this instead of guessing. */
    sealed interface Result {
        data object Ready : Result

        /** The phone cannot run the model at all (32-bit only, or a build without the pack). */
        data object Unsupported : Result

        /** Not enough free space for the download plus its staging copy. */
        data class NoSpace(val needed: Long, val free: Long) : Result

        /** The download started but failed (network, or a file that did not match its hash). */
        data object Failed : Result
    }

    /**
     * Make sure the wake pack is installed, downloading it when it is missing.
     *
     * [onPercent] is called with 0..100 while the bytes flow (null when the size is not known yet)
     * so the settings row can say what is happening. The caller must leave hands-free off unless
     * this returns [Result.Ready], and explain [Result.Unsupported] and [Result.NoSpace] as what they
     * are: retrying those will not help.
     */
    suspend fun ensure(context: Context, onPercent: (Int?) -> Unit = {}): Result {
        if (WakePack.installed(context) != null) return Result.Ready
        val entry = WakePack.entry(context) ?: return Result.Unsupported
        val installer = VoicePackInstaller.get(context)
        // checkFamily = false: the wake pack's family is deliberately not an STT family (that is
        // what keeps it out of the speech-model list), but the pack is still installed by the same
        // store, so the device's ABI is the support question that matters here.
        when (val check = installer.preflight(entry, checkFamily = false)) {
            is VoicePackInstaller.Preflight.NoSpace -> return Result.NoSpace(check.needed, check.free)
            VoicePackInstaller.Preflight.UnsupportedDevice -> return Result.Unsupported
            // The user just asked for this: a metered connection is not a reason to refuse.
            else -> Unit
        }
        val started = withContext(Dispatchers.IO) { installer.download(entry, register = false) }
        if (!started && WakePack.installed(context) == null) return Result.Failed
        val last = withTimeoutOrNull(DOWNLOAD_MS) {
            installer.progress(entry)
                .onEach { p ->
                    if (p.phase == DownloadPhase.Downloading) {
                        onPercent(p.percent())
                    }
                }
                .first { it.phase == DownloadPhase.Ready || it.phase == DownloadPhase.Failed }
        }
        return if (WakePack.installed(context) != null && last?.phase != DownloadPhase.Failed) {
            Result.Ready
        } else {
            Result.Failed
        }
    }

    /** 0..100, or null while the total size is unknown. */
    private fun DownloadProgress.percent(): Int? =
        if (totalBytes > 0) ((doneBytes.toDouble() / totalBytes) * 100).toInt().coerceIn(0, 100) else null
}
