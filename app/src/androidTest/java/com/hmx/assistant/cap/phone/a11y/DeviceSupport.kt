package com.hmx.assistant.cap.phone.a11y

import android.app.UiAutomation
import android.os.ParcelFileDescriptor
import androidx.test.platform.app.InstrumentationRegistry
import com.hmx.assistant.cap.phone.display.AgentDisplay
import com.hmx.assistant.cap.phone.display.LazyAgentDisplay
import com.hmx.assistant.shell.IMikaShell
import com.hmx.assistant.cap.phone.shell.ShellBinding
import com.hmx.assistant.cap.phone.PhoneServices
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import com.hmx.assistant.a11y.MaxAccessibilityService

/** Real device testing shares: shell connection, accessibility service, AndroidScreen on virtual screen. Requires built-in assistant running (paired, wireless debugging on) and MAX accessibility services turned on. */
object DeviceSupport {
    const val SETTINGS = "com.android.settings"
    const val TEST_PACKAGE = "com.hmx.assistant.test"
    private var connection: ShellBinding? = null
    private val phone get() = PhoneServices.of(InstrumentationRegistry.getInstrumentation().targetContext)

    /**
     * The shell connection in the shared process with App is always occupied: binding and then unbinding each other will cause the party that unbinds first to end the shell service.
     * The binder in the other party's hand becomes invalid.
     */
    @Synchronized
    fun shell(): IMikaShell {
        val c = connection ?: phone.sharedShell.acquire().also {
            connection = it
            rebindAccessibility()
        }
        return awaitShell(c)
    }

    /** Wait for the connection to get the live assistant; if it cannot wait, it will fail with the current status and prompt to pair first. It takes a while for the watchdog to restart after the assistant is killed, and the dead binder may still be held before the disconnect callback arrives. */
    fun awaitShell(c: ShellBinding, timeoutMs: Long = 30_000): IMikaShell = runBlocking {
        withTimeoutOrNull(timeoutMs) { c.shell.filterNotNull().first { it.asBinder().pingBinder() } }
    } ?: error(
        "Mika's phone helper is not running (status=${phone.shellControl.status.value}): " +
            "pair it once in Mika (设置手机操作) with Wireless debugging on, keep Wireless debugging on, then rerun",
    )

    /** When the service goes offline (the previous test ended the binding of this process, etc.), first prompt the system to rebind, and then wait for it to connect. */
    fun service(): ScreenAccessibility {
        if (ScreenAccessibility.instance.value == null) rebindAccessibility()
        return runBlocking {
            withTimeoutOrNull(10_000) { ScreenAccessibility.instance.filterNotNull().first() }
        } ?: error("Mika accessibility service is not enabled")
    }

    class Agent(val display: AgentDisplay, val screen: AndroidScreen) {
        fun release() = display.release()
    }

    fun newAgent(): Agent {
        val shell = shell()
        val d = AgentDisplay(shell, 720, 1600, 320, InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(android.hardware.display.DisplayManager::class.java))
        return Agent(d, AndroidScreen(service(), shell, ready(d)))
    }

    /** Already built screen: To test, build the screen first (you may also put App up first), and you don’t have to wait for phone_launch_app to read the screen. */
    fun ready(d: AgentDisplay): LazyAgentDisplay = LazyAgentDisplay(d.width, d.height) { d }.also { runBlocking { it.get() } }

    /**
     * When starting the test, the system will forcefully stop App, and the accessibility service will be recorded as crashed and will no longer be automatically reconnected.
     * When it is enabled, take it off the open list and then put it back to prompt the system to rebind; it will not move if it is not enabled.
     */
    private fun rebindAccessibility() {
        if (ScreenAccessibility.instance.value != null) return
        val key = "enabled_accessibility_services"
        val pkg = InstrumentationRegistry.getInstrumentation().targetContext.packageName
        val full = "$pkg/${MaxAccessibilityService::class.java.name}"
        // There are two ways to write component names: "package name/.class name" and complete class name; App own recovery (PermissionCommands.accessibilityService) is written in the short form, both must be recognized, otherwise the rebinding will be skipped
        val short = "$pkg/" + MaxAccessibilityService::class.java.name.removePrefix("$pkg.")
        val enabled = sh("settings get secure $key").trim().split(':')
        if (enabled.none { it == full || it == short }) return
        try {
            sh("settings put secure $key ${enabled.filter { it != full && it != short }.joinToString(":").ifEmpty { "\"\"" }}")
            Thread.sleep(500)
        } finally {
            sh("settings put secure $key ${enabled.joinToString(":")}")
        }
    }

    fun sh(cmd: String): String {
        // Do not suppress other accessibility services, otherwise MAX's services will be suspended during testing
        val ua = InstrumentationRegistry.getInstrumentation()
            .getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val pfd = ua.executeShellCommand(cmd)
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).bufferedReader().use { it.readText() }
    }

    /** Open the page in the test package on the virtual screen (given by category, the category name is consistent with the one registered in the list). */
    fun startTestActivity(displayId: Int, activity: Class<out android.app.Activity>) {
        sh("am start --display $displayId -n $TEST_PACKAGE/${activity.name}")
    }

    /**
     * Home screen status: the top focus screen of the system, the focus window and focus Activity of screen 0, and the top task on the home screen.
     * Agent These should not change when doing anything on the virtual screen.
     */
    fun mainScreenState(shell: IMikaShell): String {
        val topDisplay = sh("dumpsys window").lines().map { it.trim() }
            .firstOrNull { it.startsWith("mTopFocusedDisplayId=") }
        checkNotNull(topDisplay) { "mTopFocusedDisplayId not found in dumpsys window" }
        val section = sh("dumpsys window displays").substringAfter("Display: mDisplayId=0", "")
            .substringBefore("Display: mDisplayId=").lines().map { it.trim() }
        val focus = section.firstOrNull { it.startsWith("mCurrentFocus=") }
        checkNotNull(focus) { "mCurrentFocus not found for display 0" }
        val focusedApp = section.firstOrNull { it.startsWith("mFocusedApp=") }
            ?.let { Regex("u0 (\\S+)").find(it)?.groupValues?.get(1) }
        return "$topDisplay $focus focusedApp=$focusedApp topTask=${shell.topTaskId(android.view.Display.DEFAULT_DISPLAY)}"
    }

    fun <T : Any> pollUntil(timeoutMs: Long, block: () -> T?): T? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            block()?.let { return it }
            Thread.sleep(100)
        }
        return block()
    }
}
