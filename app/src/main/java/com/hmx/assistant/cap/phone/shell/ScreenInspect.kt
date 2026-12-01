package com.hmx.assistant.cap.phone.shell

import android.accessibilityservice.AccessibilityServiceInfo
import android.annotation.SuppressLint
import android.app.UiAutomation
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Rect
import android.os.Build
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.Keep
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Read-only shell entry for screen reading: The computer is running with authorized ADB
 * `CLASSPATH=<MAX base.apk> app_process /system/bin com.hmx.assistant.shell.ScreenInspectMain`
 * (Stable entrance, only go here; CLI only recognizes the full name),
 * The standard output prints a line of JSON (the windows and control trees of each display screen, each window has `display_id`).
 *
 * Runs only under identity shell (uid 2000). `UiAutomation` Always use [UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES] to connect:
 * The default connection (flags = 0, which is the system's own `uiautomator dump`) will disconnect other accessibility services such as MAX.
 * If a connection method with flags cannot be obtained, `unsupported` will be reported and the default connection will never be returned. No clicking, no input, no changing settings;
 * The password box does not output text and description, and there is an upper limit on the number and depth of controls (see [ScreenInspectTree]). The entire process does not exceed [WATCHDOG_MS].
 * No logging: The screen content only appears in this line of output.
 */
@Keep
object ScreenInspect {
    private const val WATCHDOG_MS = 15_000L
    private const val IDLE_MS = 300L
    private const val IDLE_TIMEOUT_MS = 2_000L

    @JvmStatic
    fun main(args: Array<String>) {
        if (Process.myUid() != ShellContext.SHELL_UID) {
            finish(failure("shell_required"), 2)
        }
        val done = AtomicBoolean(false)
        // binder When the call is stuck (the system is busy and the application does not respond), it will exit on time without leaving the process.
        Thread {
            try {
                Thread.sleep(WATCHDOG_MS)
            } catch (e: InterruptedException) {
                return@Thread
            }
            if (done.compareAndSet(false, true)) finish(failure("timeout"), 3)
        }.apply { isDaemon = true; name = "mika-screen-inspect-watchdog" }.start()
        val thread = HandlerThread("mika-screen-inspect").apply { start() }
        val result = try {
            inspect(thread.looper)
        } catch (e: Throwable) {
            // The abnormal text may contain screen content, and only the category is reported; when some systems lack methods, it is LinkageError, which is considered unreadable.
            failure("screen_unavailable")
        } finally {
            thread.quitSafely()
        }
        val ok = (result["status"] as? JsonPrimitive)?.content == "ok"
        if (done.compareAndSet(false, true)) finish(result, if (ok) 0 else 1)
        // The watchdog has preemptively outputted and is exiting.
        Thread.sleep(Long.MAX_VALUE)
    }

    private fun inspect(looper: Looper): JsonObject {
        val access = UiAutomationAccess.detect() ?: return failure("unsupported")
        val automation = try {
            access.create(looper)
        } catch (e: Throwable) {
            return failure("unsupported")
        }
        try {
            try {
                access.connect(automation)
            } catch (e: Exception) {
                // Another UiAutomation is connected, or the system refused; do not switch to the default connection retry which will suppress accessibility services
                return failure("connect_failed")
            }
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                    AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            }
            try {
                automation.waitForIdle(IDLE_MS, IDLE_TIMEOUT_MS)
            } catch (e: TimeoutException) {
                // The interface that has been moving will also read the current appearance.
            }
            val budget = InspectBudget()
            val displays = windowsByDisplay(automation)
            val windows = buildJsonArray {
                // The focused and active window is read first. When the total budget is insufficient, the remaining windows are cut off.
                val all = displays.flatMap { (displayId, list) -> list.map { displayId to it } }
                for ((displayId, window) in ScreenInspectTree.windowOrder(all, { it.second.isFocused }, { it.second.isActive })) {
                    add(window(displayId, window, budget))
                }
            }
            return buildJsonObject {
                put("status", "ok")
                put("display_ids", buildJsonArray { for ((id, _) in displays) add(id) })
                put("accessibility_services_suppressed", false)
                put("captured_at_uptime_ms", SystemClock.uptimeMillis())
                put("node_count", budget.nodes)
                put("truncated", budget.truncated)
                put("truncated_by", buildJsonArray { for (reason in budget.truncatedBy) add(reason) })
                put("windows", windows)
            }
        } finally {
            access.disconnect(automation)
        }
    }

    /** Starting from Android 11 (API 30), there is a public getWindowsOnAllDisplays, which can read the virtual screen of MAX; earlier, there was only the default screen. */
    private fun windowsByDisplay(automation: UiAutomation): List<Pair<Int, List<AccessibilityWindowInfo>>> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val all = automation.windowsOnAllDisplays
            (0 until all.size()).map { all.keyAt(it) to all.valueAt(it).orEmpty() }
        } else {
            listOf(Display.DEFAULT_DISPLAY to automation.windows.orEmpty())
        }

    private fun window(displayId: Int, window: AccessibilityWindowInfo, budget: InspectBudget): JsonObject {
        val rect = Rect().also(window::getBoundsInScreen)
        return buildJsonObject {
            put("display_id", displayId)
            put("id", window.id)
            put("type", window.type)
            val title = ScreenInspectTree.plain(window.title, budget)
            put("title", title)
            put("bounds", ScreenInspectTree.bounds(intArrayOf(rect.left, rect.top, rect.right, rect.bottom)))
            put("active", window.isActive)
            put("focused", window.isFocused)
            // The window itself is also included in the total output; if it exceeds the limit, only the window information is retained, and the control tree is not read.
            val room = budget.charge(ScreenInspectTree.NODE_OVERHEAD + ((title as? JsonPrimitive)?.contentOrNull?.length ?: 0))
            val tree = if (room) window.root?.let { ScreenInspectTree.node(A11yInspectNode(it), budget) } else null
            put("root", tree ?: JsonNull)
        }
    }

    private fun failure(code: String) = buildJsonObject {
        put("status", "error")
        put("code", code)
    }

    private fun finish(result: JsonObject, code: Int): Nothing {
        println(result.toString())
        System.out.flush()
        // app_process's binder thread and HandlerThread will not end themselves
        exitProcess(code)
    }
}

/**
 * Create a [UiAutomation] in the shell process and connect it with flags. The system does not provide a public construction method for the shell process,
 * These places are all hidden API, and are detected one by one according to the capabilities. If they are missing, the whole thing will be unavailable (reported by the caller `unsupported`), and other connection methods will not be changed:
 * - `android.app.UiAutomationConnection` parameterless structure, `android.app.IUiAutomationConnection`: starting from Android 4.3 (API 18);
 * - `UiAutomation(Looper, IUiAutomationConnection)`:API Starting from 18, the shell package of `uiautomator` in AOSP is built like this (it is in the source code of Android 10–15,
 * Each version of the real machine still needs to be accepted); if you can’t find it, try Android 14 (API 34) `UiAutomation(Context, IUiAutomationConnection)`,
 * The main thread of Context is replaced by our [Looper](connection callbacks are queued on this thread; a main thread that is not running cannot be used);
 * - `connect(int flags)`: Starting from Android 7.0 (API 24); MAX minimum API 29, normal; if not, never adjust `connect()` without parameters (will suppress accessibility services);
 * - `disconnect()`:API 18 onwards.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi")
private class UiAutomationAccess(
    private val connection: Class<*>,
    private val connectionInterface: Class<*>,
    private val connect: java.lang.reflect.Method,
    private val disconnect: java.lang.reflect.Method?,
) {
    fun create(looper: Looper): UiAutomation {
        val instance = connection.getConstructor().newInstance()
        runCatching { UiAutomation::class.java.getConstructor(Looper::class.java, connectionInterface) }.getOrNull()
            ?.let { return it.newInstance(looper, instance) as UiAutomation }
        val byContext = UiAutomation::class.java.getConstructor(Context::class.java, connectionInterface)
        // ShellContext When building ActivityThread by yourself, you must have the main thread Looper; here it is on the main thread
        @Suppress("DEPRECATION")
        if (Looper.getMainLooper() == null) Looper.prepareMainLooper()
        val context = object : ContextWrapper(ShellContext.create()) {
            override fun getMainLooper(): Looper = looper
        }
        return byContext.newInstance(context, instance) as UiAutomation
    }

    fun connect(automation: UiAutomation) {
        try {
            connect.invoke(automation, UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw (e.cause as? Exception) ?: e
        }
    }

    fun disconnect(automation: UiAutomation) {
        runCatching { disconnect?.invoke(automation) }
    }

    companion object {
        fun detect(): UiAutomationAccess? = runCatching {
            val connection = Class.forName("android.app.UiAutomationConnection")
            val connectionInterface = Class.forName("android.app.IUiAutomationConnection")
            val connect = UiAutomation::class.java.getMethod("connect", Int::class.javaPrimitiveType)
            val disconnect = runCatching { UiAutomation::class.java.getMethod("disconnect") }.getOrNull()
            UiAutomationAccess(connection, connectionInterface, connect, disconnect)
        }.getOrNull()
    }
}

/** Give [AccessibilityNodeInfo] to [ScreenInspectTree]. */
internal class A11yInspectNode(private val info: AccessibilityNodeInfo) : InspectNode {
    override val packageName: CharSequence? get() = info.packageName
    override val className: CharSequence? get() = info.className
    override val resourceId: String? get() = info.viewIdResourceName
    override val text: CharSequence? get() = info.text
    override val description: CharSequence? get() = info.contentDescription
    override val isPassword: Boolean get() = info.isPassword
    override val bounds: IntArray get() = Rect().also(info::getBoundsInScreen).let { intArrayOf(it.left, it.top, it.right, it.bottom) }
    override val isClickable: Boolean get() = info.isClickable
    override val isEditable: Boolean get() = info.isEditable
    override val isEnabled: Boolean get() = info.isEnabled
    override val isVisible: Boolean get() = info.isVisibleToUser
    override val childCount: Int get() = info.childCount
    override fun child(index: Int): InspectNode? = info.getChild(index)?.let(::A11yInspectNode)

    @Suppress("DEPRECATION") // From API 33 on, recycling is a no-op; earlier systems must recycle
    override fun release() = info.recycle()
}
