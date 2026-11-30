package com.hmx.assistant.cap.phone.display

import android.hardware.display.DisplayManager
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.os.Build
import android.view.Display
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hmx.assistant.cap.phone.a11y.DeviceSupport
import com.hmx.assistant.cap.phone.a11y.AndroidScreen
import com.hmx.assistant.shell.IMikaShell
import com.hmx.assistant.cap.phone.PhoneServices
import com.hmx.assistant.cap.phone.shell.BuiltinShellConnection
import com.hmx.assistant.cap.phone.shell.ShellService
import com.hmx.assistant.task.AppMuter
import com.hmx.assistant.task.AudioMute
import com.hmx.assistant.task.MarkerStore
import com.hmx.assistant.task.PrefsMarker
import com.hmx.assistant.task.ShellAudio
import com.hmx.assistant.core.screen.uistate.ActionResult
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith

/** Real machine test: The built-in assistant needs to be running (paired, wireless debugging is on). */
@RunWith(AndroidJUnit4::class)
class AgentDisplayTest {
    // The entire test class shares one connection, which is consistent with the usage of holding a connection for a long time in App
    companion object {
        private const val SETTINGS = "com.android.settings"
        private const val SHELL_PROCESS = "com.hmx.assistant:helper"
        private lateinit var connection: BuiltinShellConnection

        @BeforeClass
        @JvmStatic
        fun bindShell() {
            val phone = PhoneServices.of(InstrumentationRegistry.getInstrumentation().targetContext)
            connection = BuiltinShellConnection(phone.hub) { phone.shellManager.engine.need() }
            InstrumentationRegistry.getInstrumentation().runOnMainSync { connection.bind() }
            awaitShell()
        }

        @AfterClass
        @JvmStatic
        fun unbindShell() {
            InstrumentationRegistry.getInstrumentation().runOnMainSync { connection.unbind() }
        }

        private fun awaitShell(): IMikaShell =
            DeviceSupport.awaitShell(connection)
    }

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val shell: IMikaShell get() = awaitShell()
    private var display: AgentDisplay? = null

    @After
    fun tearDown() {
        display?.release()
    }

    private fun newDisplay() = AgentDisplay(shell, 720, 1600, 320, InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(android.hardware.display.DisplayManager::class.java)).also { display = it }

    @Test
    fun createsVersionAppropriatePublicDisplay() {
        val d = newDisplay()
        val dm = context.getSystemService(DisplayManager::class.java)
        val shown = dm.getDisplay(d.displayId)
        assertNotNull("display ${d.displayId} not visible to the app", shown)
        assertEquals(0, shown.flags and Display.FLAG_PRIVATE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            assertTrue("display is not trusted", shown.flags and displayFlagTrusted() != 0)
        }
    }

    @Test
    fun startsSettingsOnDisplay() {
        val d = newDisplay()
        assertEquals(ShellService.START_OK, shell.startApp(d.displayId, SETTINGS))
        val task = pollUntil(5_000) { shell.topTaskId(d.displayId).takeIf { it != -1 } }
        assertNotNull("no task on display ${d.displayId}", task)
    }

    @Test
    fun startAppRefusesAppVisibleOnMainScreen() {
        val d = newDisplay()
        shellCommand("am start -W -a android.settings.SETTINGS --display 0")
        try {
            val mainTop = pollUntil(5_000) { shell.topTaskId(Display.DEFAULT_DISPLAY).takeIf { it != -1 } }
            assertEquals(ShellService.START_IN_USE_ON_MAIN, shell.startApp(d.displayId, SETTINGS))
            Thread.sleep(1_000)
            assertEquals("main screen top task changed", mainTop, shell.topTaskId(Display.DEFAULT_DISPLAY))
            assertEquals(-1, shell.topTaskId(d.displayId))
        } finally {
            // Test the settings you open on the home screen: go back to the desktop and end it, so that the "home screen is visible" during the closing animation will not affect subsequent use cases.
            shellCommand("input -d 0 keyevent KEYCODE_HOME")
            shellCommand("am force-stop $SETTINGS")
        }
    }

    @Test
    fun frameArrives() {
        val d = newDisplay()
        shell.startApp(d.displayId, SETTINGS)
        val png = pollUntil(2_000) { d.latestFramePng() }
        assertNotNull(png)
        // PNG File header
        assertEquals(0x89.toByte(), png!![0])
        assertEquals('P'.code.toByte(), png[1])
    }

    @Test
    fun screenshotIsIsolatedFromDifferentMainDisplayContent() {
        shellCommand("am start -W -a android.settings.SETTINGS --display 0")
        try {
            val d = newDisplay()
            val screen = AndroidScreen(DeviceSupport.service(), shell, DeviceSupport.ready(d))
            val testPackage = InstrumentationRegistry.getInstrumentation().context.packageName
            shellCommand("am start -W --display ${d.displayId} -n $testPackage/${RotationTestActivity::class.java.name} --ei orientation ${ActivityInfo.SCREEN_ORIENTATION_PORTRAIT}")
            assertNotNull("settings did not open on main", pollUntil(5_000) {
                shell.topTaskId(Display.DEFAULT_DISPLAY).takeIf { it != -1 }
            })
            val mainState = DeviceSupport.mainScreenState(shell)
            val image = pollUntil(5_000) {
                val png = runBlocking { screen.screenshotPng() } ?: return@pollUntil null
                val bitmap = BitmapFactory.decodeByteArray(png, 0, png.size)
                if (bitmap.width == 720 && bitmap.height == 1600 && uprightCorners(bitmap)) bitmap
                else {
                    bitmap.recycle()
                    null
                }
            }
            assertNotNull("task screenshot did not contain the task display's color markers", image)
            image!!.recycle()
            assertEquals("capturing the task display changed main-screen focus", mainState, DeviceSupport.mainScreenState(shell))
        } finally {
            shellCommand("input -d 0 keyevent KEYCODE_HOME")
            shellCommand("am force-stop $SETTINGS")
        }
    }

    @Test
    fun openingAnotherAppNeverScreenshotsThePreviousAppsFrame() {
        val d = newDisplay()
        val screen = AndroidScreen(DeviceSupport.service(), shell, DeviceSupport.ready(d))
        val testPackage = InstrumentationRegistry.getInstrumentation().context.packageName
        // First leave an old frame with four clear color blocks, and then cold start another App through the production entrance.
        shellCommand("am start -W --display ${d.displayId} -n $testPackage/${RotationTestActivity::class.java.name} --ei orientation ${ActivityInfo.SCREEN_ORIENTATION_PORTRAIT}")
        val previous = pollUntil(5_000) {
            d.latestFramePng()?.takeIf { png ->
                val image = BitmapFactory.decodeByteArray(png, 0, png.size)
                try { uprightCorners(image) } finally { image.recycle() }
            }
        }
        assertNotNull("the previous app's frame never arrived", previous)

        val opened = runBlocking { screen.openApp(SETTINGS, cold = true) }
        assertTrue("openApp: $opened", opened is ActionResult.Ok)
        // Without waiting for another frame: After the production portal returns, the first screenshot cannot be the color block page before startup.
        val png = runBlocking { screen.screenshotPng() }
        assertNotNull("the newly opened app has no servable frame", png)
        val image = BitmapFactory.decodeByteArray(png, 0, png!!.size)
        try {
            assertFalse("screenshot still contains the previous app's color markers", uprightCorners(image))
        } finally { image.recycle() }
    }

    @Test
    fun framesFlowEmits() = runBlocking {
        val d = newDisplay()
        shell.startApp(d.displayId, SETTINGS)
        val frame = withTimeoutOrNull(2_000) { d.frames.filterNotNull().first() }
        assertNotNull("no preview frame within 2s", frame)
        assertTrue("preview width ${frame!!.width} > 360", frame.width <= 360)    }

    @Test
    fun releaseClearsFrames() = runBlocking {
        val d = newDisplay()
        shell.startApp(d.displayId, SETTINGS)
        withTimeout(2_000) { d.frames.filterNotNull().first() }
        d.release()
        assertEquals(null, d.frames.value)
    }

    @Test
    fun appOrientationUpdatesPreviewScreenshotAndScreenCoordinates() = runBlocking {
        val d = newDisplay()
        val main = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val mainRotation = main.rotation
        val mainState = DeviceSupport.mainScreenState(shell)
        val screen = AndroidScreen(DeviceSupport.service(), shell, DeviceSupport.ready(d))
        val testPackage = InstrumentationRegistry.getInstrumentation().context.packageName
        for (orientation in listOf(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)) {
            shellCommand("am start -W --display ${d.displayId} -f 0x30000000 " +
                "-n $testPackage/${RotationTestActivity::class.java.name} --ei orientation $orientation")
            val landscape = orientation == ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE ||
                orientation == ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
            val width = if (landscape) 1600 else 720
            val height = if (landscape) 720 else 1600
            val previewWidth = if (landscape) 800 else 360
            val preview = pollUntil(5_000) {
                d.frames.value?.takeIf { it.width == previewWidth && it.height == height * previewWidth / width && uprightCorners(it) }
            }
            assertNotNull("preview did not follow orientation $orientation: logical=${d.width}x${d.height}, " +
                "preview=${d.frames.value?.let { "${it.width}x${it.height}" }}", preview)
            assertEquals(width, d.width)
            assertEquals(height, d.height)
            val snapshot = screen.snapshot()
            assertEquals(width, snapshot.width)
            assertEquals(height, snapshot.height)
            val png = d.latestFramePng()!!
            val image = BitmapFactory.decodeByteArray(png, 0, png.size)
            try {
                assertEquals(width, image.width)
                assertEquals(height, image.height)
                assertTrue("PNG corners for orientation $orientation", uprightCorners(image))
            } finally { image.recycle() }
            assertTrue(shell.injectTap(d.displayId, width * 3 / 4, height * 3 / 4))
            assertNotNull("logical tap missed the bottom-right quadrant", pollUntil(3_000) {
                val image = d.latestFrameBitmap() ?: return@pollUntil null
                try { true.takeIf { nearColor(image.getPixel(width * 3 / 4, height * 3 / 4), Color.CYAN) } }
                finally { image.recycle() }
            })
            assertEquals("main display rotated", mainRotation, main.rotation)
            assertEquals("main screen focus changed", mainState, DeviceSupport.mainScreenState(shell))
        }
    }

    private fun uprightCorners(frame: Bitmap): Boolean =
        nearColor(frame.getPixel(frame.width / 4, frame.height / 4), Color.RED) &&
            nearColor(frame.getPixel(frame.width * 3 / 4, frame.height / 4), Color.GREEN) &&
            nearColor(frame.getPixel(frame.width / 4, frame.height * 3 / 4), Color.BLUE) &&
            nearColor(frame.getPixel(frame.width * 3 / 4, frame.height * 3 / 4), Color.YELLOW)

    private fun normalizedAudioMode(mode: String?): String? = if (mode == "default") "allow" else mode

    // Surface synthesis and GPU rotation may change channel 255 to 254; allowing for quantization errors, the four quadrants are still strictly distinguished.
    private fun nearColor(actual: Int, expected: Int): Boolean =
        kotlin.math.abs(Color.red(actual) - Color.red(expected)) <= 4 &&
            kotlin.math.abs(Color.green(actual) - Color.green(expected)) <= 4 &&
            kotlin.math.abs(Color.blue(actual) - Color.blue(expected)) <= 4

    @Test
    fun movesTaskBetweenVirtualDisplays() {
        val d = newDisplay()
        shell.startApp(d.displayId, SETTINGS)
        val task = pollUntil(5_000) { shell.topTaskId(d.displayId).takeIf { it != -1 } }!!
        // Move between two virtual screens without touching the user's home screen
        val other = AgentDisplay(shell, 720, 1600, 320, InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(android.hardware.display.DisplayManager::class.java))
        try {
            assertTrue(shell.moveTask(task, other.displayId))
            assertEquals(task, pollUntil(3_000) { shell.topTaskId(other.displayId).takeIf { it == task } })
            assertNotEquals(task, shell.topTaskId(d.displayId))
        } finally {
            other.release()
        }
    }

    @Test
    fun coldStartDoesNotKillAppWithTaskOnAnotherScreen() {
        val d = newDisplay()
        // Use another virtual screen to represent "MAX tasks outside the screen" without touching the user's home screen
        val other = AgentDisplay(shell, 720, 1600, 320, InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(android.hardware.display.DisplayManager::class.java))
        try {
            assertEquals(ShellService.START_OK, shell.startApp(other.displayId, SETTINGS))
            assertNotNull(pollUntil(5_000) { shell.topTaskId(other.displayId).takeIf { it != -1 } })
            val pid = pollUntil(3_000) { shellCommand("pidof $SETTINGS").trim().takeIf { it.isNotEmpty() } }
            assertNotNull(pid)
            // The other screen is also a MAX screen (representing another task): directly reject, do not force stop, return "Occupied by other tasks"
            assertEquals(ShellService.START_IN_USE_BY_OTHER, shell.restartApp(d.displayId, SETTINGS))
            assertEquals("settings process was killed", pid, shellCommand("pidof $SETTINGS").trim())
        } finally {
            other.release()
        }
    }

    @Test
    fun injectsInputOnDisplay() {
        val d = newDisplay()
        val mainTop = shell.topTaskId(Display.DEFAULT_DISPLAY)
        shell.startApp(d.displayId, SETTINGS)
        assertNotNull(pollUntil(5_000) { shell.topTaskId(d.displayId).takeIf { it != -1 } })
        val home = stableFrame(d)

        assertTrue(shell.injectTap(d.displayId, 360, 800))
        val afterTap = pollUntil(3_000) { d.latestFramePng()?.takeIf { !it.contentEquals(home) } }
        assertNotNull("tap had no visible effect on the virtual display", afterTap)
        val subPage = stableFrame(d)

        assertTrue(shell.injectKey(d.displayId, KeyEvent.KEYCODE_BACK))
        val afterBack = pollUntil(3_000) { d.latestFramePng()?.takeIf { !it.contentEquals(subPage) } }
        assertNotNull("BACK had no visible effect on the virtual display", afterBack)

        assertEquals("main screen top task changed", mainTop, shell.topTaskId(Display.DEFAULT_DISPLAY))
    }

    @Test
    fun mutesAndRestoresAudio() {
        val before = shell.getAudioMode(SETTINGS)
        assertNotNull(before)
        assertTrue(shell.setAudioMuted(SETTINGS, true))
        assertEquals("ignore", shell.getAudioMode(SETTINGS))
        assertTrue(shell.setAudioMuted(SETTINGS, false))
        assertEquals(normalizedAudioMode(before), normalizedAudioMode(shell.getAudioMode(SETTINGS)))
    }

    @Test
    fun appMuterLeavesAnUnrelatedPackageUntouchedAcrossTasks() {
        val other = DeviceSupport.TEST_PACKAGE
        val targetBefore = shell.getAudioMode(SETTINGS)
        val otherBefore = shell.getAudioMode(other)
        assertNotNull(targetBefore)
        assertNotNull(otherBefore)
        try {
            repeat(2) {
                // Consistent with the real task: each round has new AppMuter, AudioMute and independent records, and the muted set in memory cannot be reused across tasks.
                var values: Map<String, String?>? = null
                val store = object : MarkerStore {
                    override fun load() = values
                    override fun save(v: Map<String, String?>) { values = v }
                    override fun clear() { values = null }
                }
                val audio = AudioMute(ShellAudio(shell), store)
                val muter = AppMuter(audio, enabled = { true }, mutable = { true }, onMainScreen = { _, _ -> false }, failed = {})
                muter.beforeOpen(SETTINGS, null)
                muter.opened(SETTINGS, null)
                assertEquals("target was not muted", "ignore", shell.getAudioMode(SETTINGS))
                assertEquals("unrelated package changed while target was muted", otherBefore, shell.getAudioMode(other))
                assertTrue(audio.restoreAll())
                assertEquals("target was not restored", normalizedAudioMode(targetBefore), normalizedAudioMode(shell.getAudioMode(SETTINGS)))
                assertEquals("unrelated package changed after cleanup", otherBefore, shell.getAudioMode(other))
            }
        } finally {
            if (targetBefore != null) shell.setAudioMode(SETTINGS, targetBefore)
        }
    }

    /** The actual audio path that the floating layer action finally passes through: restored to the original value, and this task will no longer be automatically muted. */
    @Test
    fun manualUnmuteRestoresRealAudioAndSkipsLaterAutomaticMutes() {
        val prefs = context.getSharedPreferences("manual-unmute-device-test", 0)
        prefs.edit().clear().commit()
        val record = AudioMute(ShellAudio(shell), PrefsMarker(prefs, "audio"))
        val muter = AppMuter(
            record,
            enabled = { true },
            mutable = { it == SETTINGS },
            onMainScreen = { _, _ -> false },
            failed = { error("unexpected audio mute failure for $it") },
        )
        val before = shell.getAudioMode(SETTINGS)
        assertNotNull(before)
        try {
            muter.opened(SETTINGS, null)
            assertEquals("ignore", shell.getAudioMode(SETTINGS))
            assertTrue(muter.unmute(SETTINGS, null))
            assertEquals(normalizedAudioMode(before), normalizedAudioMode(shell.getAudioMode(SETTINGS)))
            muter.opened(SETTINGS, null)
            assertEquals(normalizedAudioMode(before), normalizedAudioMode(shell.getAudioMode(SETTINGS)))
        } finally {
            record.restoreAll()
            shell.setAudioMode(SETTINGS, before)
            prefs.edit().clear().commit()
        }
    }

    /** After the assistant process is killed, the watchdog restarts the assistant and connects to obtain available new services. */
    @Test
    fun reconnectsAfterShellProcessDies() {
        val before = shell
        val pid = shellPid()
        assertNotNull("no $SHELL_PROCESS process", pid)
        shellCommand("kill $pid")
        val after = pollUntil(30_000) {
            connection.shell.value?.takeIf { it.asBinder() != before.asBinder() && it.asBinder().pingBinder() }
        }
        assertNotNull("shell did not come back after its process died", after)
        assertNotEquals(pid, shellPid())
        val d = AgentDisplay(after!!, 720, 1600, 320, InstrumentationRegistry.getInstrumentation().targetContext.getSystemService(android.hardware.display.DisplayManager::class.java)).also { display = it }
        assertTrue(d.displayId >= 0)
    }

    private fun shellPid(): Int? = shellCommand("ps -A -o PID,NAME").lines()
        .map { it.trim().split(Regex("\\s+")) }
        .firstOrNull { it.size == 2 && it[1] == SHELL_PROCESS }
        ?.get(0)?.toIntOrNull()

    private fun shellCommand(cmd: String): String {
        return DeviceSupport.sh(cmd)
    }

    /** Wait for the picture to be still (the two frames 500ms apart are the same) and return to that frame. */
    private fun stableFrame(d: AgentDisplay): ByteArray {
        var last = pollUntil(2_000) { d.latestFramePng() }!!
        repeat(10) {
            Thread.sleep(500)
            val now = d.latestFramePng()!!
            if (now.contentEquals(last)) return now
            last = now
        }
        return last
    }

    // Display.FLAG_TRUSTED is a hidden constant (1 shl 7), its value is used when reflection cannot be obtained
    private fun displayFlagTrusted(): Int =
        runCatching { Display::class.java.getField("FLAG_TRUSTED").getInt(null) }.getOrDefault(1 shl 7)

    private fun <T : Any> pollUntil(timeoutMs: Long, block: () -> T?): T? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            block()?.let { return it }
            Thread.sleep(50)
        }
        return block()
    }
}
