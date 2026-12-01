package com.hmx.assistant.cap.phone.a11y

import com.hmx.assistant.i18n.AppLanguage
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.util.Log
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo
import android.graphics.Rect
import android.view.KeyEvent
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import android.view.Display
import com.hmx.assistant.capsule.CapsuleAppBounds
import com.hmx.assistant.capsule.CapsuleFullscreen
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import android.widget.FrameLayout
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlin.coroutines.resume
import kotlin.math.hypot
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Where to place the floating layer window: [gravity] uses the combination of [android.view.Gravity], [x]/[y] is the pixel away from that edge.
 * The coordinates are calculated based on the entire screen (including the status bar, notch and bottom gesture bar), and the place to avoid is determined by the caller by pressing [OverlayArea].
 */
data class OverlayPlacement(val gravity: Int, val x: Int = 0, val y: Int = 0)

/** The width and height of the screen at this moment (according to the current orientation), and the pixels occupied by the status bar, notch, navigation bar or gesture bar on all four sides. */
data class OverlayArea(
    val width: Int, val height: Int,
    val insetLeft: Int = 0, val insetTop: Int = 0, val insetRight: Int = 0, val insetBottom: Int = 0,
)

/**
 * Dragging the window: After pressing and moving your finger across the system's touch threshold, it is considered dragging. At this time, the button being pressed in the window is canceled and will no longer be regarded as a click.
 * You can make only one part of the window (handle, see [OverlayWindow.draggable] draggable, and slide elsewhere as usual to the content inside (such as scrolling).
 * [move]/[[end] gives you how many pixels the finger has moved on the screen since it was pressed (calculated according to screen coordinates, the window will not shake as the finger moves).
 */
interface OverlayDrag {
    fun start()
    fun move(dx: Float, dy: Float)
    fun end(dx: Float, dy: Float)
}

/**
 * Long press: When the finger is pressed and does not move (has not moved past the touch threshold), it is considered a long press. The first move past the threshold is dragging, and then it is no longer considered a long press (see [HoldGesture].
 * After the long press starts, the window does not follow the dragging, and the position of the finger on the screen (screen coordinates) is handed over here; the button being pressed in the window is canceled at this time, and the click is no longer established.
 */
interface OverlayHold {
    fun start(rawX: Float, rawY: Float)
    fun move(rawX: Float, rawY: Float)
    fun end(rawX: Float, rawY: Float)
    /** The system took away this series of touches (for example, the window was removed, the call came in): this long press does not count. */
    fun cancel()
}

/**
 * Whether a series of touches counts as clicks, drags or long presses (pure logic, the clock is controlled by the calling party): [down] followed by [Kind.Tap](which may also be a tap);
 * When the finger is farther than [slopPx] from the pressing point, it is [Kind.Drag]; when it is Tap, it reaches the point ([timeout]), which is [Kind.Hold]. It will not change after dragging or long-pressing it, and it will start again next time [down].
 */
class HoldGesture(private val slopPx: Float) {
    enum class Kind { Tap, Drag, Hold }

    var kind = Kind.Tap
        private set

    fun down(): Kind {
        kind = Kind.Tap
        return kind
    }

    /** The finger is now [dist] pixels away from where it was pressed. */
    fun move(dist: Float): Kind {
        if (kind == Kind.Tap && dist > slopPx) kind = Kind.Drag
        return kind
    }

    fun timeout(): Kind {
        if (kind == Kind.Tap) kind = Kind.Hold
        return kind
    }
}

/**
 * Use accessibility services to draw a floating layer on the user's screen (home screen): the window type is an accessible floating layer and does not require the "Show on top of other applications" permission.
 * Regardless of the mechanism: adding windows, changing positions, dragging, switching whether to accept the keyboard, and tearing down windows; what is drawn is determined by the Compose content given by the caller.
 * The window is only as big as the content, and the areas other than the content are left to App below as usual.
 * When the service is disconnected, [ScreenAccessibility] calls [closeAll], and the window will be removed accordingly. Only used on the main thread.
 */
class OverlayHost internal constructor(private val service: ScreenAccessibility) {
    private val windows = mutableListOf<OverlayWindow>()
    private val injectedGestures = InjectedGestures { isolate ->
        forEachGestureWindow(windows.toList()) { it.isolateInjectedGestures(isolate) }
    }

    /**
     * Add a floating window that wraps the size of the content. Normally, places that do not grab the focus and cannot be clicked will be handed over to the App below;
     * [onOutside] When given, pressing outside the window will notify it (used to close the card). When [touchable] is false, the window only draws and does not accept touch (pressing on the top is equivalent to pressing on the App below).
     * When [allowOffscreen] is true, the window can be moved outside the screen, and the system will no longer clamp it back into the screen; it is only used for windows that really want to be semi-exposed outside the screen (capsule welt), and the rest of the floating layer retains this layer of protection.
     * If it cannot be added (the service has been disconnected and the system does not allow it), it will return null and no error will be thrown.
     */
    fun open(
        placement: OverlayPlacement,
        onOutside: (() -> Unit)? = null,
        touchable: Boolean = true,
        secure: Boolean = false,
        allowOffscreen: Boolean = false,
        content: @Composable () -> Unit,
    ): OverlayWindow? {
        val owners = OverlayOwners()
        val frame = OverlayFrame(service).apply {
            setViewTreeLifecycleOwner(owners)
            setViewTreeSavedStateRegistryOwner(owners)
            setViewTreeViewModelStoreOwner(owners)
            addView(
                ComposeView(AppLanguage.wrap(service)).apply { setContent(content) },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            this.onOutside = onOutside
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                // When attaching the capsule, move the entire window out and leave only a semicircle, and ask the system not to clip it back into the screen.
                (if (allowOffscreen) WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS else 0) or
                (if (touchable && !injectedGestures.isolated) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) or
                (if (secure) WindowManager.LayoutParams.FLAG_SECURE else 0),
            PixelFormat.TRANSLUCENT,
        ).apply {
            // Press the entire screen to prevent the system from squeezing the window into the status bar and navigation bar: where to avoid is determined by the caller by pressing area().
            // fitInsetsTypes is only available since Android 11; earlier systems did not have this feature, and the windows were originally placed on the entire screen.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fitInsetsTypes = 0
            // To reach into the bangs, use ALWAYS (starting from Android 11); in earlier systems, use SHORT_EDGES, and the bangs area can also be drawn in portrait mode.
            layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            place(placement)
        }
        val window = OverlayWindow(this, frame, params, owners, touchable)
        owners.start()
        return try {
            wm().addView(frame, params)
            windows += window
            window
        } catch (e: RuntimeException) {
            // The window token has expired when the service was just disconnected, or the system does not allow this type of window: it is treated as if there is no floating layer
            Log.w(TAG, "overlay unavailable", e)
            owners.destroy()
            null
        }
    }

    /** At this moment, the size of the screen and the part of the four sides occupied by the system bar and bangs (will change after the screen is turned). Return to the display size when it cannot be read, leaving a common height for the status bar at the top and bottom. */
    fun area(): OverlayArea = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) fallbackArea() else runCatching {
        val m = wm().currentWindowMetrics
        val i = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        OverlayArea(m.bounds.width(), m.bounds.height(), i.left, i.top, i.right, i.bottom)
    }.getOrElse { fallbackArea() }

    private fun fallbackArea(): OverlayArea {
        val d = service.resources.displayMetrics
        val bar = (FALLBACK_INSET_DP * d.density).toInt()
        return OverlayArea(d.widthPixels, d.heightPixels, insetTop = bar, insetBottom = bar)
    }

    /**
     * The top edge of the input method on the user's screen (screen coordinates); when it does not pop up, it is null. No matter which App the input method is played against (including MAX's own floating layer),
     * Capsules and cards get out of the way accordingly. It will be re-read as soon as the window changes. If the window cannot be read, it will be regarded as not popping up.
     */
    fun imeTop(): Flow<Int?> = service.windowChanges().onStart { emit(Unit) }
        .map { readImeTop() }
        .distinctUntilChanged()

    /** Enabled only for the optional fullscreen preference. No screenshots, text or app content. */
    fun fullscreenChanges(): Flow<Boolean> = flow {
        while (currentCoroutineContext().isActive) {
            // Reading window size and status bar visibility require Android 11; earlier systems do not recognize full screen
            emit(if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) false else runCatching {
                val metrics = wm().currentWindowMetrics
                val windows = service.windowsOn(Display.DEFAULT_DISPLAY)
                val app = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.maxByOrNull { it.layer }
                val bounds = app?.let { Rect().also(it::getBoundsInScreen) }
                val safe = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout())
                CapsuleFullscreen.matches(metrics.bounds.width(), metrics.bounds.height(),
                    metrics.windowInsets.isVisible(WindowInsets.Type.statusBars()),
                    bounds?.let { CapsuleAppBounds(it.left, it.top, it.right, it.bottom) },
                    safe.bottom, safe.left, safe.top, safe.right)
            }.getOrDefault(false))
            delay(500)
        }
    }.distinctUntilChanged()

    private fun readImeTop(): Int? = runCatching {
        service.windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            ?.let { w -> Rect().also(w::getBoundsInScreen) }
            ?.takeIf { !it.isEmpty }?.top
    }.getOrNull()

    /**
     * During the execution of the self-injected gesture, all floating layers are not touched, and the position where the gesture falls on the capsule or card is also handed over to App below.
     * After completion, each window's original ability to be touched will be restored; panels that were not originally touchable will not be mistakenly changed to touchable. Nested gestures are only restored when the outer layer ends.
     * When the caller cancels the coroutine, it also waits for the system gesture to finish before resuming: canceling the wait will not remove the touch that has been injected into the system.
     */
    suspend fun <T> passInjectedGesturesThrough(block: suspend () -> T): T = injectedGestures.passThrough(block)

    /** Remove all floating layers (when service is disconnected). */
    fun closeAll() {
        windows.toList().forEach(OverlayWindow::close)
    }

    internal fun wm(): WindowManager = service.getSystemService(WindowManager::class.java)

    internal fun forget(window: OverlayWindow) {
        windows.remove(window)
    }

    private companion object {
        const val TAG = "MaxOverlay"
        const val FALLBACK_INSET_DP = 24
    }
}

/** [OverlayHost.open] A window added. After tearing it down and calling it again, it will do nothing. */
class OverlayWindow internal constructor(
    private val host: OverlayHost,
    private val frame: OverlayFrame,
    private val params: WindowManager.LayoutParams,
    private val owners: OverlayOwners,
    private val touchable: Boolean,
) {
    var isOpen = true
        private set

    /** The width and height (pixels) of the window at the moment; it is 0 before typesetting. */
    val width: Int get() = frame.width
    val height: Int get() = frame.height

    /** Change position. */
    fun place(placement: OverlayPlacement) {
        if (!isOpen || params.gravity == placement.gravity && params.x == placement.x && params.y == placement.y) return
        params.place(placement)
        update()
    }

    /**
     * When it can be dragged, it is [drag], but when it cannot be dragged, it is null. [handle] means dragging only when you click on this area (pixel coordinates in the window, such as the title bar of the card),
     * When it is null, it can be dragged anywhere; when it is empty, it cannot be dragged anywhere.
     */
    fun draggable(drag: OverlayDrag?, handle: Rect? = null) {
        if (!isOpen) return
        frame.drag = drag
        frame.handle = handle?.let(::Rect)
    }

    /**
     * You can press and hold [hold], but you cannot press and hold null: for [holdMs] milliseconds. It is a long press (and [draggable] are mutually exclusive for dragging. The first move is the dragging.
     * Long press and start with a slight vibration, and the button in the window will be cancelled.
     */
    fun holdable(hold: OverlayHold?, holdMs: Long = 400) {
        if (!isOpen) return
        frame.setHold(hold, holdMs)
    }

    /**
     * Fill the entire screen (such as pressing and holding to darken the layer behind you while speaking), or return to a size that wraps the content. Usually the empty window will have no size if it wraps the content.
     * It does not occupy a full-screen canvas; it is filled when it is full (the window system that wraps the content will first be based on the width of the dialog box, and the content will not fill the entire screen).
     */
    fun setFullScreen(full: Boolean) {
        if (!isOpen) return
        val size = if (full) WindowManager.LayoutParams.MATCH_PARENT else WindowManager.LayoutParams.WRAP_CONTENT
        if (params.width == size && params.height == size) return
        params.width = size
        params.height = size
        update()
    }

    /** When the keyboard can be received (see [setFocusable]) the user presses the return key; when the input method is open, the return key first closes the input method, not here. */
    fun onBack(onBack: (() -> Unit)?) {
        if (isOpen) frame.onBack = onBack
    }

    /** When you press inside the window (no matter where you press it), adjust [onTouch]: the caller restores the transparency accordingly and reads the landing point and source of the real touch. */
    fun onTouch(onTouch: ((MotionEvent) -> Unit)?) {
        if (isOpen) frame.onTouch = onTouch
    }

    /** Temporarily do not accept touch during the injection gesture; when it ends, press [touchable] to restore when this window was created. */
    internal fun isolateInjectedGestures(isolate: Boolean) {
        if (!isOpen) return
        val flags = if (touchable && !isolate) params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            else params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        if (flags == params.flags) return
        params.flags = flags
        update()
    }

    /** When the content size changes (capsules are replaced by cards, rearranged after screen rotation), [onResize] is adjusted, and the caller repositions it accordingly. */
    fun onResize(onResize: (() -> Unit)?) {
        if (isOpen) frame.onResize = onResize
    }

    /**
     * Show or hide the entire window. Just clearing the content of Compose will wait for the next typesetting and frame change, and the old frame may still remain on the system's window canvas;
     * When closing or alternating two windows, the visibility must be explicitly switched, and empty content cannot be treated as no longer visible.
     */
    fun setVisible(visible: Boolean) {
        if (!isOpen) return
        frame.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }

    /**
     * Whether it can receive the keyboard: it must be opened when typing in the floating layer (the input method will pop up facing it), closed immediately when closed, and the focus returned to App below.
     */
    fun setFocusable(focusable: Boolean) {
        if (!isOpen) return
        val flags = if (focusable) params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            else params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (flags == params.flags) return
        params.flags = flags
        params.softInputMode = if (focusable) {
            WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        } else WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED
        update()
    }

    /**
     * Hide the things in the window first, wait until it really goes off the screen, then do [block](e.g. capturing the user's screen), and then display it after it is done.
     * "It's really gone": After the hidden frame is drawn and handed over to the system (frame submission callback), wait for [GONE_FRAMES] refreshes before the synthesizer replaces this frame;
     * If the frame submission callback does not come (the window is not drawn at this time), the maximum wait is [GONE_WAIT_MS]. The window itself remains (the position and status remain unchanged), but it is transparent during this period.
     */
    suspend fun <T> hiddenWhile(block: suspend () -> T): T {
        val content = frame.getChildAt(0)
        if (!isOpen || content == null) return block()
        content.visibility = View.INVISIBLE
        try {
            withTimeoutOrNull(GONE_WAIT_MS) {
                suspendCancellableCoroutine { cont ->
                    frame.viewTreeObserver.registerFrameCommitCallback { if (cont.isActive) cont.resume(Unit) }
                    frame.invalidate()
                }
            }
            repeat(GONE_FRAMES) {
                suspendCancellableCoroutine { cont -> Choreographer.getInstance().postFrameCallback { if (cont.isActive) cont.resume(Unit) } }
            }
            return block()
        } finally {
            if (isOpen) content.visibility = View.VISIBLE
        }
    }

    fun close() {
        if (!isOpen) return
        isOpen = false
        frame.release()
        host.forget(this)
        runCatching { host.wm().removeViewImmediate(frame) }
        owners.destroy()
    }

    private fun update() {
        runCatching { host.wm().updateViewLayout(frame, params) }.onFailure { close() }
    }

    private companion object {
        /** The hidden frame is handed over to the system and waits for a few refreshes: the compositor replaces it at the next refresh. */
        const val GONE_FRAMES = 2
        const val GONE_WAIT_MS = 300L
    }
}

/**
 * The root of the floating window contains the contents of Compose. Press to close the window ([onOutside]); when dragging ([drag]), press the finger inside the handle ([handle], if not, the entire window),
 * If you move past the touch threshold, the series of touches will be intercepted, and the buttons inside will be cancelled. Dragging is calculated according to screen coordinates.
 * When you can press and hold ([hold], press and start timing. If you don't move until the time limit is reached, cut off the series of touches and give them to [hold](neither tap nor drag applies any more).
 */
internal class OverlayFrame(context: Context) : FrameLayout(context) {
    var onOutside: (() -> Unit)? = null
    var onResize: (() -> Unit)? = null
    var onBack: (() -> Unit)? = null
    var onTouch: ((MotionEvent) -> Unit)? = null
    var drag: OverlayDrag? = null
    var handle: Rect? = null
    private var hold: OverlayHold? = null
    private var holdMs = 400L
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val gesture = HoldGesture(slop.toFloat())
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var tracking = false
    private var dragging = false
    private var holding = false
    /** Cancel the content sent by yourself when long pressing: it does not become the system's cancellation when it passes [track]. */
    private var ownCancel = false
    private val holdTimer = Runnable(::holdReached)
    /** Long press the timer to run Handler of the main thread, otherwise View.postDelayed:. The latter will wait until the window is hung up before running. */
    private val timer = Handler(Looper.getMainLooper())

    init {
        addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) onResize?.invoke()
        }
    }

    /**
     * Change the recipient of the long press ([hold] is null, so long press is no longer possible. If the same receiver is installed again (it will be installed every time it is redrawn), nothing will change;
     * When it is replaced or removed, the ongoing long press will first notify the old one of cancellation, and the lifting after this series of touches will no longer be handed over to anyone - otherwise the old one will never wait for the end.
     */
    fun setHold(hold: OverlayHold?, holdMs: Long) {
        this.holdMs = holdMs
        if (hold === this.hold) return
        val old = this.hold
        this.hold = hold
        timer.removeCallbacks(holdTimer)
        if (holding) {
            holding = false
            tracking = false
            old?.cancel()
        }
    }

    fun release() {
        timer.removeCallbacks(holdTimer)
        hold = null
        holding = false
        drag = null
        handle = null
        onResize = null
        onOutside = null
        onBack = null
        onTouch = null
        tracking = false
        dragging = false
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            val outside = onOutside ?: return false
            outside()
            return true
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) onTouch?.invoke(e)
        return super.dispatchTouchEvent(e)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val back = onBack
        if (back != null && e.keyCode == KeyEvent.KEYCODE_BACK) {
            if (e.action == KeyEvent.ACTION_UP && !e.isCanceled) back()
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean = track(e) && (dragging || holding)

    /** You can drag even if there is nothing in the content to connect to. */
    @SuppressLint("ClickableViewAccessibility") // Dragging only moves the position; when reading the screen, use "Move to the other side" on the capsule
    override fun onTouchEvent(e: MotionEvent): Boolean = track(e)

    /** Follow this string of touches; return to true to indicate that you want to continue to close (when you can drag or long press). */
    private fun track(e: MotionEvent): Boolean {
        if (ownCancel) return true
        val d = drag
        val h = hold
        if (d == null && h == null) {
            timer.removeCallbacks(holdTimer)
            tracking = false
            dragging = false
            holding = false
            return false
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.rawX
                downY = e.rawY
                lastX = e.rawX
                lastY = e.rawY
                tracking = handle?.contains(e.x.toInt(), e.y.toInt()) ?: true
                dragging = false
                holding = false
                gesture.down()
                timer.removeCallbacks(holdTimer)
                if (tracking && h != null) timer.postDelayed(holdTimer, holdMs)
            }
            MotionEvent.ACTION_MOVE -> if (tracking) {
                lastX = e.rawX
                lastY = e.rawY
                val dx = e.rawX - downX
                val dy = e.rawY - downY
                if (holding) {
                    hold?.move(e.rawX, e.rawY)
                } else if (gesture.move(hypot(dx, dy)) == HoldGesture.Kind.Drag) {
                    timer.removeCallbacks(holdTimer)
                    if (d != null) {
                        if (!dragging) {
                            dragging = true
                            d.start()
                        }
                        d.move(dx, dy)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                timer.removeCallbacks(holdTimer)
                val up = e.actionMasked == MotionEvent.ACTION_UP
                if (holding) {
                    if (up) hold?.end(e.rawX, e.rawY) else hold?.cancel()
                } else if (dragging) d?.end(e.rawX - downX, e.rawY - downY)
                tracking = false
                dragging = false
                holding = false
            }
        }
        return tracking
    }

    /** If the time limit is reached after pressing and not moving: it becomes a long press. The button being pressed inside is immediately canceled (without waiting for the next touch event), and neither tap nor double-click is valid anymore. */
    private fun holdReached() {
        val h = hold ?: return
        if (!tracking || dragging || gesture.timeout() != HoldGesture.Kind.Hold) return
        holding = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        val now = SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        ownCancel = true
        try {
            super.dispatchTouchEvent(cancel)
        } finally {
            ownCancel = false
            cancel.recycle()
        }
        h.start(lastX, lastY)
    }
}

private fun WindowManager.LayoutParams.place(p: OverlayPlacement) {
    gravity = p.gravity
    x = p.x
    y = p.y
}

/** Compose In addition to Activity, you need to configure your own life cycle, state preservation and ViewModel hosts; when the window is added, it enters RESUMED, and when it is removed, it is destroyed. */
internal class OverlayOwners : SavedStateRegistryOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    override val viewModelStore = ViewModelStore()

    fun start() {
        saved.performRestore(null)
        registry.currentState = Lifecycle.State.RESUMED
    }

    fun destroy() {
        if (registry.currentState == Lifecycle.State.DESTROYED) return
        // Those that have never been started (failed before adding a window) must first enter CREATED before they can be destroyed.
        if (registry.currentState == Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.CREATED
        registry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}
