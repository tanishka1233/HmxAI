package com.hmx.assistant.cap.phone.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.hmx.assistant.calls.onCallerLabelEvent
import com.hmx.assistant.core.screen.uistate.ScreenEvent
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/** Accessibility service of MAX: operations and events are transferred to the currently connected instance, and tasks holding old instances can also be restored after reconnection. */
open class ScreenAccessibility : AccessibilityService() {

    private class DisplayEvent(val displayId: Int, val event: AccessibilityEvent)


    override fun onServiceConnected() {
        super.onServiceConnected()
        // Many App mark the text controls that display results as "not important for accessibility", so that if you don't read them, you won't be able to see the results; this has been stated in the configuration file,
        // Here, add it again during runtime to prevent the system from using the old service configuration.
        serviceInfo?.let { info ->
            if (info.flags and AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS == 0) {
                info.flags = info.flags or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
                serviceInfo = info
            }
        }
        _instance.value = this
        splash = MainSplashSkip(this) { pkg ->
            val app = application as? com.hmx.assistant.MaxApp
            app != null && com.hmx.assistant.settings.FeatureFlags.get(this).splashSkip() &&
                app.appAccess.current().denial(pkg) == null && !app.phone.smsLogin.privateLoginActive
        }
        // Check it when reading codes and checking on the boot page during pairing; write down one sentence each for connection and disconnection to troubleshoot "it is clearly on but pretending it is not on"
        Log.i(TAG, "accessibility service connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        Log.i(TAG, "accessibility service unbound")
        clearInstance()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clearInstance()
        super.onDestroy()
    }

    private fun clearInstance() {
        _instance.compareAndSet(this, null)
        overlayHost?.closeAll()
        overlayHost = null
        splash?.close()
        splash = null
    }

    /** When the user opens App, the opening screen advertisement will pop up. */
    private var splash: MainSplashSkip? = null

    private var overlayHost: OverlayHost? = null

    /** A host used to draw floating layers on the user screen (only used in the main thread); when the service is disconnected, the windows it adds will be removed together. */
    fun overlays(): OverlayHost = overlayHost ?: OverlayHost(this).also { overlayHost = it }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (instance.value !== this) return
        // Only counts user interactions on the home screen, leaving no text or other content; the lockback task will use this to determine whether the user continues to use the phone.
        if (event.eventType in MAIN_INTERACTIONS && displayOf(event) == Display.DEFAULT_DISPLAY) mainInteractions.incrementAndGet()
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) windowChanges.tryEmit(Unit)
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED || event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            windowGeneration.incrementAndGet()
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && splash != null && displayOf(event) == Display.DEFAULT_DISPLAY) splash?.onWindowState()
        val app = application as? com.hmx.assistant.MaxApp
        // Do not copy local consent fields or privately filled code events into teaching/observers.
        if (app != null && (app.appAccess.sensitiveUi && event.packageName?.toString() == app.packageName ||
                app.phone.smsLogin.isPrivate(event.packageName?.toString()) ||
                app.phone.smsLogin.privateLoginActive && event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED)) return
        val access = app?.appAccess?.current()
        if (access != null && access.denial(event.packageName?.toString()) != null) return
        app?.runningCalls?.onCallerLabelEvent(this, event)
        if (app != null && app.teachReady && app.teach.wantsEvents()) {
            val displayId = displayOf(event)
            if (displayId != Display.INVALID_DISPLAY) {
                com.hmx.assistant.teach.TeachEvents.capture(event, displayId)?.let(app.teach::offer)
            }
        }
        if (event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED && notifications.subscriptionCount.value > 0) {
            val notification = event.parcelableData as? Notification
            val title = notification?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            val body = notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            val text = listOfNotNull(title, body).joinToString(" ").ifBlank { event.text.joinToString(" ") }
            notifications.tryEmit(ScreenEvent("notification", event.packageName?.toString(), text.take(2_000)))
        }
        // If no one subscribes, we won’t copy or check the screen number. The event is very confidential.
        if (events.subscriptionCount.value == 0) return
        val displayId = displayOf(event)
        if (displayId == Display.INVALID_DISPLAY) return
        // API 33 The following system will recycle the event object after the callback returns, and the subscriber will make a copy before asynchronously reading it.
        val copy = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) AccessibilityEvent(event) else @Suppress("DEPRECATION") AccessibilityEvent.obtain(event)
        events.tryEmit(DisplayEvent(displayId, copy))
    }

    override fun onInterrupt() = Unit

    /** Specifies the windows on the screen; the list is empty if there are no windows on the screen (or does not exist). */
    fun windowsOn(displayId: Int): List<AccessibilityWindowInfo> {
        val service = instance.value ?: return emptyList()
        // getWindowsOnAllDisplays is only available since Android 11; earlier systems only have the home screen copy getWindows.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return service.windowsOnAllDisplays[displayId].orEmpty()
        if (displayId != Display.DEFAULT_DISPLAY) return emptyList()
        @Suppress("DEPRECATION")
        val main = service.windows
        return main.orEmpty()
    }

    /** Make a single-finger gesture along [path] on the specified screen; return to true when completed, false when canceled or unable to send (also press true when the system does not respond, see [dispatch]). */
    suspend fun gesture(displayId: Int, path: Path, durationMs: Long): Boolean {
        return gesture(displayId, listOf(path), durationMs)
    }

    suspend fun gesture(displayId: Int, paths: List<Path>, durationMs: Long): Boolean =
        dispatch(displayId, paths.map { GestureDescription.StrokeDescription(it, 0, durationMs.coerceAtLeast(1)) })

    /** To connect [count] points on the same point (several strokes in one gesture): press and hold [holdMs] for each click, and the interval between two clicks is [gapMs]. */
    suspend fun taps(displayId: Int, x: Float, y: Float, count: Int, holdMs: Long, gapMs: Long): Boolean {
        val at = Path().apply { moveTo(x, y) }
        return dispatch(displayId, (0 until count).map { i -> GestureDescription.StrokeDescription(at, i * (holdMs + gapMs), holdMs.coerceAtLeast(1)) })
    }

    private suspend fun dispatch(displayId: Int, strokes: List<GestureDescription.StrokeDescription>): Boolean {
        val service = instance.value ?: return false
        // Gesture designation screen requires Android 11; earlier it can only be done on the home screen
        val builder = GestureDescription.Builder()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) builder.setDisplayId(displayId)
        else if (displayId != Display.DEFAULT_DISPLAY) return false
        val gesture = builder
            .apply { strokes.forEach(::addStroke) }
            .build()
        suspend fun send(): Boolean {
            // The system does not guarantee a certain response (the service is re-bound after the gesture is sent, and the target virtual screen is gone): after the entire gesture plus a margin, it will be processed as sent.
            // Check the screen after the action to determine whether it is successful or not; if you do not press Failure, failure will cause the caller to change channels and inject again.
            val waitMs = gestureResultWaitMs(strokes.map { it.startTime to it.duration })
            val result = awaitSystemCallback(waitMs) { done ->
                val callback = object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription) { done(true) }

                    override fun onCancelled(gestureDescription: GestureDescription) { done(false) }
                }
                if (!service.dispatchGesture(gesture, callback, null)) done(false)
            }
            if (result != null) return result
            Log.w(TAG, "gesture result not reported within $waitMs ms; continuing as delivered")
            return true
        }
        // Injection is to operate other App on the user's screen, not to operate MAX's own floating layer; all single clicks, double clicks and drags are uniformly isolated
        return service.overlayHost?.passInjectedGesturesThrough { send() } ?: send()
    }

    /** The result of taking a screenshot of the user's screen (home screen): there is an anti-screenshot window on the screen, or the screenshot cannot be taken (error code). */
    sealed interface MainShot {
        class Ok(val bitmap: Bitmap) : MainShot
        data object Secure : MainShot
        data class Failed(val code: Int) : MainShot
    }

    /**
     * Take a screenshot of the home screen (the screen the user is looking at, including MAX's own floating layer: it is up to the caller to decide whether to hide it or not). The system limits two screenshots to be taken at least a while apart.
     * If it's too fast, wait a second and try again. The picture is a software bitmap (can read pixels and codes).
     */
    suspend fun takeMainScreenshot(): MainShot {
        val first = screenshotOnce()
        if (first !is MainShot.Failed || first.code != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) return first
        kotlinx.coroutines.delay(SCREENSHOT_INTERVAL_MS)
        return screenshotOnce()
    }

    private suspend fun screenshotOnce(): MainShot {
        val service = instance.value ?: return MainShot.Failed(ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS)
        // takeScreenshot is only available since Android 11; earlier systems treat it as unable to capture and prevent the capsule's screenshot path from collapsing.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return MainShot.Failed(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR)
        // The system does not guarantee a certain response: if the margin is exceeded, the response will not be processed.
        val shot = awaitSystemCallback(SYSTEM_CALLBACK_GRACE_MS) { done ->
            service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val bitmap = runCatching {
                        result.hardwareBuffer.use { buffer ->
                            val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace) ?: return@runCatching null
                            hw.copy(Bitmap.Config.ARGB_8888, false).also { hw.recycle() }
                        }
                    }.getOrNull()
                    val shot: MainShot = bitmap?.let(MainShot::Ok) ?: MainShot.Failed(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR)
                    // No one is using the screen that arrived after waiting (after the time limit). Please return it immediately.
                    if (!done(shot)) (shot as? MainShot.Ok)?.bitmap?.recycle()
                }

                override fun onFailure(errorCode: Int) {
                    // There is an anti-screenshot window on the screen: Android 14 and above has a special error code; earlier systems will show black screenshots, and the caller can judge by looking at the screen.
                    val secure = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
                    done(if (secure) MainShot.Secure else MainShot.Failed(errorCode))
                }
            })
        }
        if (shot != null) return shot
        Log.w(TAG, "screenshot result not reported within $SYSTEM_CALLBACK_GRACE_MS ms")
        return MainShot.Failed(SHOT_TIMED_OUT)
    }

    /**
     * Accessibility events that occur on the specified screen. Channels are retained across instances, and only the currently connected service publishes events.
     */
    fun eventsFor(displayId: Int): Flow<AccessibilityEvent> =
        events.filter { it.displayId == displayId }.map { it.event }

    fun notificationEvents(): Flow<ScreenEvent> = notifications

    /** Signal that the window has changed (see [windowChanges]); the channel is retained across service instances. */
    fun windowChanges(): Flow<Unit> = windowChanges

    /**
     * The screen where the event occurs. API 33 events have their own screen numbers; earlier systems search for each screen window according to the window number of the event.
     * If it cannot be found (such as a notification event without a window number), it is discarded.
     */
    private fun displayOf(event: AccessibilityEvent): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return event.displayId
        val windowId = event.windowId
        if (windowId == -1) return Display.INVALID_DISPLAY
        // Android 11 only has "windows for each screen"; earlier systems only have one copy of the home screen, and can only be found on the home screen.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            @Suppress("DEPRECATION")
            val main = windows
            return if (main.any { it.id == windowId }) Display.DEFAULT_DISPLAY else Display.INVALID_DISPLAY
        }
        val all = windowsOnAllDisplays
        for (i in 0 until all.size()) {
            if (all.valueAt(i).any { it.id == windowId }) return all.keyAt(i)
        }
        return Display.INVALID_DISPLAY
    }

    companion object {
        private const val EVENT_BUFFER = 64
        /** The system-required interval between two screenshots (the original Android version is one second). */
        private const val SCREENSHOT_INTERVAL_MS = 1_000L
        /** The code used when the screenshot result cannot be waited for: the system does not have a timeout error code, which is separate from its own error code. It can be seen in the log that there is no response. */
        private const val SHOT_TIMED_OUT = -1

        // Maintain hot flow: The caller uses UNDISPATCHED to subscribe first and then operate, and do not introduce an asynchronous subscription window due to service switching.
        // Events are only for observation. If the subscriber cannot handle them, the oldest ones will be discarded without blocking system callbacks.
        private val events = MutableSharedFlow<DisplayEvent>(
            extraBufferCapacity = EVENT_BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
        /** The window has changed (added, removed, moved, including input method pop-up and collapse): it is just a signal, the subscriber can read the window by himself. */
        private val windowChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        private val windowGeneration = java.util.concurrent.atomic.AtomicLong()

        /** Add one every time a window is added, removed, or paged (anything on the screen counts); it is only used to determine whether the window has changed since the last time. The value itself has no meaning. */
        fun windowGeneration(): Long = windowGeneration.get()

        /** The number of times the user has moved their hands on the home screen (click, long press, scroll, change word, touch to start); the event content is not retained, only the number of times is counted. */
        private val mainInteractions = java.util.concurrent.atomic.AtomicLong()
        private val MAIN_INTERACTIONS = setOf(
            AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED, AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
        )

        /** The current count of home screen interactions; it is only used to determine whether the user has moved the home screen since the last time. The value itself has no meaning. */
        fun mainInteractionCount(): Long = mainInteractions.get()
        private val notifications = MutableSharedFlow<ScreenEvent>(
            extraBufferCapacity = EVENT_BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

        private const val TAG = "MaxA11y"
        private val _instance = MutableStateFlow<ScreenAccessibility?>(null)
        /** Connected service instance; null when the service is not started or disconnected. */
        val instance: StateFlow<ScreenAccessibility?> = _instance.asStateFlow()
    }
}
