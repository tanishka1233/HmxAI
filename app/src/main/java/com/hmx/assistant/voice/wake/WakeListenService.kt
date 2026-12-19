package com.hmx.assistant.voice.wake

import android.Manifest
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import com.hmx.assistant.MaxApp
import com.hmx.assistant.R
import com.hmx.assistant.enterForeground
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.task.TaskService
import com.hmx.assistant.ui.MainActivity
import com.hmx.assistant.voice.PcmRecorder
import com.hmx.assistant.voice.SpeechEvent
import com.hmx.assistant.voice.ondevice.EngineOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException

/**
 * What the listener is doing right now. A switch that is on says only that the user asked for
 * hands-free: it does not prove that Android let the service run, that the microphone was available
 * or that MAX was off screen. The settings row reads this so it can tell the truth.
 */
sealed interface WakeState {
    data object Off : WakeState
    data object Starting : WakeState

    /** MAX is on screen, so the microphone is released; listening resumes when it is not. */
    data object Paused : WakeState

    /** The microphone is busy or the model is still arriving; the loop keeps retrying. */
    data object Waiting : WakeState

    /** The microphone is open and the spotter is running. */
    data object Listening : WakeState

    /** Android refused to start or promote us, or the loop failed: [reason] says why. */
    data class Failed(val reason: String) : WakeState
}

/**
 * Hands-free "Hey MAX": a microphone foreground service that runs the wake-word spotter in the
 * background and starts one ordinary MAX request when the phrase is heard.
 *
 * Privacy (Option A): microphone frames only ever go to [SherpaWakeSpotter]. Nothing is written to
 * disk, transcribed or sent before a detection; the only audio that leaves this loop is the one
 * utterance the user speaks *after* the phrase, and that is handled by the same
 * [com.hmx.assistant.voice.VoiceInput] session the interface uses.
 *
 * Mic ownership: listening is paused while MAX's own interface is visible (the user can talk to the
 * app directly, and in-app voice input keeps the microphone) and while the system silences us (a
 * call or another capture client). It resumes when the screen is off again. A microphone foreground
 * service can only be started while MAX is visible, so the switch and the settings page call
 * [sync]; the service never starts itself from the background.
 */
class WakeListenService : Service() {

    // A coroutine failure here must never reach the default handler: that kills the process, and the
    // switch would still be on at the next start, so MAX would crash on every open. [fail] reports it.
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> fail(e) },
    )
    private var listening: Job? = null
    private val gate = WakeWordGate()

    private val app get() = application as? MaxApp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        runCatching { reportLastExit() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // The notification's own "stop" is a user decision about the feature, not a pause: the
            // switch goes off too, so the next visible start does not bring the listener back.
            FeatureFlags.get(this).setHandsFreeWake(false)
            setState(WakeState.Off)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (listening?.isActive == true) return START_NOT_STICKY
        val restoredInBackground = intent?.action == ACTION_RESTORE
        // Acknowledge the start before deciding anything. A service started with
        // startForegroundService() must call startForeground(), and stopping without it makes Android
        // kill the whole process with ForegroundServiceDidNotStartInTimeException (device log,
        // 2026-12-15). The switch-off and notifications-off paths below stop the service, so they have
        // to promote first.
        setState(WakeState.Starting)
        var refused: Throwable? = null
        val promoted = enterForeground(
            NOTIFICATION_ID,
            type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
            typeSince = Build.VERSION_CODES.R,
            onFailure = { refused = it },
        ) { notification(getString(R.string.wake_listening), getString(R.string.wake_listening_hint)) }
        if (!promoted) {
            if (restoredInBackground) {
                // Brought back without a visible activity (for example the accessibility service
                // after the user swiped MAX out of recents): Android may refuse a microphone
                // foreground start from the background. Keep the switch on and stay quiet; the next
                // visible start retries and reports anything still wrong.
                Log.w(TAG, "background restart of hands-free was refused", refused)
                setState(WakeState.Failed(refused?.toString()?.take(REASON_MAX) ?: getString(R.string.wake_unavailable)))
                stopSelf(startId)
                return START_NOT_STICKY
            }
            // Android refused the foreground start (or the microphone type). Nothing may run without
            // the persistent indicator the switch promises, and silence here is exactly what made a
            // working-looking switch do nothing: say why instead.
            reportRefused(refused)
            return START_NOT_STICKY
        }
        if (!FeatureFlags.get(this).handsFreeWake()) {
            // The switch was turned off while we were not running: nothing to host.
            setState(WakeState.Off)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (notificationsBlocked(this)) {
            // Android would keep the persistent "MAX sun raha hai" sign out of the shade, and listening
            // without any visible sign is exactly what the switch promises never to do. The switch
            // stays on: granting notifications makes it work again at the next visible start.
            Log.w(TAG, "notifications are blocked, so hands-free stays quiet")
            setState(WakeState.Failed(getString(R.string.wake_state_notify_off)))
            stopSelf(startId)
            return START_NOT_STICKY
        }
        listening = scope.launch { listenLoop() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        listening?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    /**
     * The wake loop: as long as the switch is on, listen in the background, hand one utterance to the
     * normal voice input after a detection, then go back to listening.
     *
     * Everything that can go wrong here is reported, never thrown: a microphone that disappears, a
     * model that cannot be loaded and even an unexpected runtime failure must leave MAX running with
     * a notification that says what happened. A crash here would also crash the app on every start,
     * because the switch is still on.
     */
    private suspend fun listenLoop() {
        var spotter: SherpaWakeSpotter? = null
        // How long the model has been missing in a row; a slow download must not look like a bug.
        var missingFor = 0L
        try {
            while (currentCoroutineContext().isActive) {
                if (!enabled()) {
                    // The switch went off: drop the persistent notification and stop quietly.
                    return
                }
                if (appVisible()) {
                    // MAX is on screen: the user talks to the app directly, and the in-app voice
                    // input owns the microphone. Keep the notification, free the microphone, and do
                    // not load the model until it is actually needed. The notification says the
                    // microphone is off rather than claiming to listen.
                    setState(WakeState.Paused)
                    notify(getString(R.string.wake_paused_title), getString(R.string.wake_state_paused))
                    delay(PAUSE_MS)
                    continue
                }
                if (spotter == null) {
                    // The model is either missing or still being downloaded by the switch. Wait for
                    // it instead of failing: turning the switch on downloads it in parallel with this
                    // visible start, and an early "not installed" notification would only confuse.
                    when (val load = loadSpotter()) {
                        is Load.Ready -> {
                            spotter = load.spotter
                            missingFor = 0
                        }
                        Load.Failed -> return
                        is Load.Missing -> {
                            missingFor += MODEL_RETRY_MS
                            if (missingFor > MODEL_WAIT_MS) {
                                finish(getString(R.string.wake_model_missing))
                                return
                            }
                            // The row says exactly what is missing while the download finishes; the
                            // switch is not turned off, because the download is probably still running.
                            setState(WakeState.Failed(getString(R.string.wake_model_missing)))
                            delay(MODEL_RETRY_MS)
                            continue
                        }
                    }
                }
                val open = spotter ?: return
                val recorder = PcmRecorder(streaming = true, unbounded = true)
                if (!recorder.start()) {
                    // Microphone busy or unavailable right now; try again shortly.
                    setState(WakeState.Waiting)
                    delay(RETRY_MS)
                    continue
                }
                setState(WakeState.Listening)
                // Back to the normal sign after a request: the previous attempt may have left
                // "I heard you" or "I didn't catch that" in the shade, and a stale title would claim
                // the wrong thing while the microphone is listening again.
                notify(getString(R.string.wake_listening), getString(R.string.wake_listening_hint))
                var heard = false
                var lost = false
                try {
                    try {
                        for (chunk in recorder.chunks) {
                            if (!currentCoroutineContext().isActive || appVisible() || !enabled()) break
                            if (open.accept(chunk)) {
                                heard = true
                                gate.onDetected(SystemClock.elapsedRealtime())
                                break
                            }
                        }
                    } catch (_: IOException) {
                        // The microphone went away mid-listen (a call, another recorder, the system
                        // silencing us). The stream closes with that reason; listen again shortly
                        // instead of taking the whole app down.
                        lost = true
                    }
                } finally {
                    // Even when the service is being stopped the microphone must be handed back now:
                    // a cancelled coroutine would otherwise skip this and leave AudioRecord reading.
                    withContext(NonCancellable + Dispatchers.IO) { recorder.stop() }
                }
                if (lost) {
                    // Do not spin on a microphone that refuses us: wait before trying again.
                    setState(WakeState.Waiting)
                    delay(RETRY_MS)
                    continue
                }
                // Only a detection that is still inside its window may open a request; a spotter hit
                // that took too long to reach us is dropped and listening simply resumes.
                if (heard && gate.isOpen(SystemClock.elapsedRealtime())) onWake()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            fail(e)
        } finally {
            runCatching { spotter?.close() }
        }
    }

    /** What one attempt at loading the spotter found. */
    private sealed interface Load {
        class Ready(val spotter: SherpaWakeSpotter) : Load

        /** No model on disk: usually the download that the switch started is still running. */
        data object Missing : Load

        /** There is a model, but this device cannot use it. A notification already said so. */
        data object Failed : Load
    }

    /**
     * Load the spotter on first real listen. Every failure mode is named: a model that is still
     * arriving is not a failure, and a model this device cannot load stops listening instead of
     * retrying forever.
     */
    private suspend fun loadSpotter(): Load {
        val pack = withContext(Dispatchers.IO) { runCatching { WakePack.installed(this@WakeListenService) }.getOrNull() }
        val keywords = pack?.let { p -> withContext(Dispatchers.IO) { runCatching { WakePack.keywords(p) }.getOrNull() } }
        if (pack == null || keywords == null) return Load.Missing
        return try {
            Load.Ready(SherpaWakeSpotter.load(pack, keywords, EngineOptions.default().threads))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Throwable, not Exception: a broken native library reports an Error, and that must not
            // take the process down either.
            Log.w(TAG, "wake spotter could not be loaded", e)
            finish(getString(R.string.wake_model_unusable))
            Load.Failed
        }
    }

    /**
     * Listening failed for a reason it cannot recover from. Say so, turn the switch off (so the next
     * visible start does not crash the app again) and stop. [Throwable.toString] is shown on purpose:
     * it is the only crash report this device leaves behind without a connected debugger.
     */
    private fun fail(error: Throwable) {
        if (error is CancellationException) return
        Log.e(TAG, "hands-free listening stopped", error)
        runCatching { FeatureFlags.get(this).setHandsFreeWake(false) }
        setState(WakeState.Failed(error.toString().take(REASON_MAX)))
        notice(getString(R.string.wake_unavailable), error.toString())
        stopSelf()
    }

    /**
     * If the previous run of MAX died in a crash, say so once. With no debugger attached this is the
     * only trace the phone leaves behind, and it separates a Java failure (which the loop now reports
     * itself) from a native one in the model loader (which no Kotlin code can catch).
     */
    private fun reportLastExit() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val manager = getSystemService(ActivityManager::class.java) ?: return
        val last = manager.getHistoricalProcessExitReasons(packageName, 0, 5).firstOrNull {
            it.reason == ApplicationExitInfo.REASON_CRASH || it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE
        } ?: return
        val marker = File(noBackupFilesDir, "wake/last-exit")
        if (marker.isFile && marker.readText().trim() == last.timestamp.toString()) return
        runCatching {
            marker.parentFile?.mkdirs()
            marker.writeText(last.timestamp.toString())
        }
        val kind = if (last.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) "native" else "Java"
        val detail = listOfNotNull(last.processName, "$kind crash", last.description).joinToString(", ")
        notice(getString(R.string.wake_unavailable), getString(R.string.wake_last_exit, detail))
    }

    /** The user said the phrase: confirm, listen for one request through the normal voice input, then run it. */
    private suspend fun onWake() {
        notify(getString(R.string.wake_heard), getString(R.string.wake_heard_hint))
        vibrate()
        try {
            val goal = hear()
            if (goal.isNullOrBlank()) {
                notify(getString(R.string.wake_nothing_heard), getString(R.string.wake_nothing_heard_hint))
                return
            }
            // TaskService is a foreground service too; start it defensively so a refused start becomes a
            // notification instead of a crash. The notification tap is a user action, so it is allowed.
            val started = runCatching { TaskService.start(this, goal) }.isSuccess
            if (started) notify(getString(R.string.wake_listening), getString(R.string.wake_listening_hint)) else notice(getString(R.string.wake_task_pending_title), goal)
        } finally {
            gate.close()
        }
    }

    /**
     * One request, recorded by the app's normal voice input (system recognition, provider streaming
     * or the offline pack — whatever the user already chose). The session ends on its own when the
     * engine hears the end of speech; the timeout is only a safety net.
     */
    private suspend fun hear(): String? = withContext(Dispatchers.Main.immediate) {
        val voice = app?.voice ?: return@withContext null
        val session = try {
            voice.start()
        } catch (_: Exception) {
            return@withContext null
        }
        var text: String? = null
        fun on(event: SpeechEvent) {
            if (event is SpeechEvent.Final) text = event.text.ifBlank { null }
        }
        try {
            val ended = withTimeoutOrNull(HEAR_MS) {
                session.events.collect { on(it) }
                true
            }
            if (ended == null) {
                // The engine did not decide by itself (some providers stream until told to wrap up):
                // ask for the final text, then give it a moment. Cancelling still throws it away.
                session.release()
                withTimeoutOrNull(WIND_DOWN_MS) { session.events.collect { on(it) } }
            }
        } finally {
            session.cancel()
        }
        text
    }

    private fun enabled() = FeatureFlags.get(this).handsFreeWake()

    private fun appVisible() = app?.foreground?.visible?.value == true

    private fun vibrate() {
        val effect = VibrationEffect.createOneShot(VIBRATE_MS, VibrationEffect.DEFAULT_AMPLITUDE)
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            legacyVibrator()
        }
        runCatching { vibrator?.vibrate(effect) }
    }

    @Suppress("DEPRECATION")
    private fun legacyVibrator(): Vibrator? = getSystemService(Vibrator::class.java)

    /** A one-off explanation that must outlive the service: shown as a normal, dismissible notification. */
    private fun notice(title: String, text: String) {
        runCatching {
            val open = PendingIntent.getActivity(
                this, 0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val n = Notification.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            getSystemService(NotificationManager::class.java)?.notify(NOTICE_ID, n)
        }
    }

    private fun finish(text: String) {
        setState(WakeState.Failed(text.take(REASON_MAX)))
        notice(getString(R.string.wake_unavailable), text)
        stopSelf()
    }

    /**
     * Android refused to start or promote the microphone service. This used to stop silently: the
     * switch stayed on and nothing said that the listener never ran.
     */
    private fun reportRefused(error: Throwable?) {
        val reason = error?.toString() ?: getString(R.string.wake_unavailable)
        Log.w(TAG, "microphone foreground service refused", error)
        setState(WakeState.Failed(reason.take(REASON_MAX)))
        // Keep the switch in step with reality, but only after telling the user why.
        runCatching { FeatureFlags.get(this).setHandsFreeWake(false) }
        notice(getString(R.string.wake_unavailable), reason)
        stopSelf()
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.wake_channel), NotificationManager.IMPORTANCE_LOW).apply {
                description = getString(R.string.wake_channel_description)
                setShowBadge(false)
            },
        )
    }

    private var shownText: String? = null

    /**
     * The persistent sign. The listen loop asks for the same "MAX is listening" title on every
     * attempt, so an unchanged title must not re-post the notification (Android would treat each
     * post as an update and churn the shade).
     */
    private fun notify(title: String, text: String) {
        val marker = "$title\n$text"
        if (marker == shownText) return
        shownText = marker
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification(title, text))
        }
    }

    private fun notification(title: String, text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, WakeListenService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        builder.addAction(
            Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_notification),
                getString(R.string.wake_stop),
                stop,
            ).build(),
        )
        return builder.build()
    }

    companion object {
        private val _state = MutableStateFlow<WakeState>(WakeState.Off)

        /** Same process as the settings row, so a plain shared flow is enough. */
        val state: StateFlow<WakeState> = _state.asStateFlow()

        private fun setState(next: WakeState) {
            _state.value = next
        }

        private const val TAG = "MaxWake"
        private const val CHANNEL = "max_wake_word"
        private const val NOTIFICATION_ID = 90_121
        private const val NOTICE_ID = 90_122
        private const val ACTION_STOP = "com.hmx.assistant.voice.wake.STOP"
        private const val ACTION_RESTORE = "com.hmx.assistant.voice.wake.RESTORE"

        /** How long one request may take after the phrase; the engine normally ends much sooner. */
        private const val HEAR_MS = 20_000L

        /** Extra wait for the final text after the engine was told to wrap up. */
        private const val WIND_DOWN_MS = 4_000L

        /** Poll interval while MAX's interface is visible (microphone stays closed). */
        private const val PAUSE_MS = 1_000L

        /** Retry delay when the microphone could not be opened. */
        private const val RETRY_MS = 3_000L
        /** A settings row shows one caption line; a stack trace does not belong there. */
        private const val REASON_MAX = 200
        private const val MODEL_RETRY_MS = 5_000L
        /** How long a missing model is waited for before listening gives up: a slow download is not a bug. */
        private const val MODEL_WAIT_MS = 10 * 60_000L

        private const val VIBRATE_MS = 120L

        /**
         * Whether the persistent "MAX sun raha hai" notification can actually be shown. Without it the
         * feature must not pretend to listen: Android hides a foreground-service notification when
         * notifications are denied, and the user's only proof of the microphone would be gone.
         */
        fun notificationsBlocked(context: Context): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return true
            }
            val manager = context.getSystemService(NotificationManager::class.java) ?: return true
            if (!manager.areNotificationsEnabled()) return true
            return manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE
        }

        /**
         * Make the running service match the switch. Call only while MAX is visible: a microphone
         * foreground service cannot be created from the background on Android 14+.
         */
        fun sync(context: Context) {
            val intent = Intent(context, WakeListenService::class.java)
            if (!FeatureFlags.get(context).handsFreeWake()) {
                runCatching { context.stopService(intent) }
                setState(WakeState.Off)
                return
            }
            // Refuse here, before startForegroundService(): a service started that way must call
            // startForeground(), and neither of these two cases could promote. Starting and stopping
            // instead would kill the process (ForegroundServiceDidNotStartInTimeException).
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                Log.w(TAG, "no microphone permission: hands-free is not started")
                setState(WakeState.Failed(context.getString(R.string.wake_state_mic_denied)))
                return
            }
            if (notificationsBlocked(context)) {
                Log.w(TAG, "notifications are blocked: hands-free is not started")
                setState(WakeState.Failed(context.getString(R.string.wake_state_notify_off)))
                return
            }
            runCatching { context.startForegroundService(intent) }
                .onFailure { setState(WakeState.Failed(it.toString().take(REASON_MAX))) }
        }

        /** Stop listening now (the switch stays on; [sync] starts it again on the next visible start). */
        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, WakeListenService::class.java)) }
        }

        /**
         * Put listening back after the process was (re)started without a visible MAX, which is how a
         * swipe from recents ends on phones whose accessibility service or built-in helper wakes MAX
         * again: the task is gone but the capsule keeps working. Android may refuse a microphone
         * foreground start from the background; the service handles that quietly and the next
         * visible start retries. Does nothing when the switch is off or MAX was explicitly exited.
         */
        fun restore(context: Context) {
            val flags = FeatureFlags.get(context)
            if (!flags.handsFreeWake() || flags.quitRequested()) return
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            if (notificationsBlocked(context)) return
            val intent = Intent(context, WakeListenService::class.java).setAction(ACTION_RESTORE)
            runCatching { context.startForegroundService(intent) }
                .onFailure { Log.w(TAG, "could not restore hands-free listening after a process restart", it) }
        }
    }
}
