package com.hmx.assistant.cap.phone.display

import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hmx.assistant.cap.phone.a11y.DeviceSupport
import com.hmx.assistant.selfcheck.SelfCheckTargetActivity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/** Some systems open App on the virtual screen into a small window by default: if the screen of MAX is in full-screen mode, it also checks the actual window range for accessible reading, not just the screen resolution. */
@RunWith(AndroidJUnit4::class)
class VirtualDisplayWindowingDeviceTest {
    @Test
    fun testPageFillsVirtualDisplay() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val shell = DeviceSupport.shell()
        val a11y = DeviceSupport.service()
        val metrics = DisplayMetrics().also {
            @Suppress("DEPRECATION")
            context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
        }
        val display = AgentDisplay(shell, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi, context.getSystemService(DisplayManager::class.java))
        val mainTask = shell.topTaskId(Display.DEFAULT_DISPLAY)
        try {
            assertEquals(0, shell.startSystemAction(display.displayId, SelfCheckTargetActivity.intent(context), null))
            var lastBounds: Rect? = null
            // When the startup animation ends, the first frame during the small window expansion process cannot be regarded as the final window size.
            val bounds = DeviceSupport.pollUntil(5_000) {
                a11y.windowsOn(display.displayId).firstOrNull { it.root?.packageName == context.packageName }
                    ?.let { Rect().apply { it.getBoundsInScreen(this) } }
                    ?.also { lastBounds = it }
                    ?.takeIf {
                        it.left in 0..(display.width / 40) && it.right in (display.width * 39 / 40)..display.width &&
                            it.height() >= display.height * 0.9
                    }
            }
            assertNotNull("window $lastBounds does not fill ${display.width}x${display.height}", bounds)
            assertEquals("main screen task changed", mainTask, shell.topTaskId(Display.DEFAULT_DISPLAY))
        } finally {
            display.release()
        }
    }
}
