package com.hmx.assistant.cap.sandbox

import android.content.Context
import android.content.Intent
import android.util.Log
import com.hmx.assistant.core.cap.sandbox.SandboxStatus
import com.hmx.assistant.sandbox.SandboxService
import com.hmx.assistant.settings.FeatureFlags
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Prepare the running environment in the background: App at startup, MAX after upgrade, after reset, when the task is to be used but is not ready yet.
 * Invisible to the user, only a low priority neutral notification ([SandboxForeground]) during preparation. Not connected to the Internet.
 */
object RuntimePreparer {
    private const val TAG = "RuntimePreparer"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var job: Job? = null
    /** Preparation has failed in this process: App will no longer automatically retry when starting, and the task will take ([ensure] retryFailed) before trying again. */
    @Volatile private var failed = false

    /** Preparation in progress; nothing for null. */
    val current: Job? get() = job?.takeIf { it.isActive }

    /** If preparation is needed, start and return to this preparation (return to the one that is already being prepared); there is no need to return null. */
    @Synchronized
    fun ensure(context: Context, retryFailed: Boolean = false): Job? {
        if (FeatureFlags.get(context).quitRequested()) return null
        current?.let { return it }
        val app = context.applicationContext
        val state = SandboxState.get(app)
        if (!needsWork(state.status.value, state.installedVersion, BundledRuntime.VERSION, skipBroken = failed && !retryFailed)) return null
        val j = scope.launch {
            try {
                RootfsInstaller.create(app).install { _, _ -> }
                failed = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
                Log.w(TAG, "runtime preparation failed", e)
            }
        }
        job = j
        // The foreground service prevents the process from being recycled during the preparation period and displays a neutral notification; in the background, the system does not allow the foreground service to be started and only prepares the process in the process.
        try {
            SandboxForeground.start(app)
        } catch (e: Exception) {
            Log.i(TAG, "preparing without the foreground notification: $e")
        }
        return j
    }

    /** Complete exit: cancel the unpacking and remove the preparation notification; the progress file is still retained by the installer according to atomic writing rules, and can be prepared again next time it is opened. */
    @Synchronized
    fun stop(context: Context) {
        job?.cancel()
        job = null
        context.applicationContext.stopService(Intent(context.applicationContext, SandboxService::class.java))
    }

    /** Do you need to prepare: not installed, installed an old version (MAX upgraded), error (unless [skipBroken]). Unsupported or ongoing immobility. */
    internal fun needsWork(status: SandboxStatus, installed: String?, bundled: String, skipBroken: Boolean): Boolean = when (status) {
        is SandboxStatus.Unsupported, is SandboxStatus.Installing -> false
        is SandboxStatus.Ready -> installed != bundled
        SandboxStatus.NotInstalled -> true
        is SandboxStatus.Broken -> !skipBroken
    }
}
