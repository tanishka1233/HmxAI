package com.hmx.assistant.core.screen.uistate

import com.hmx.assistant.core.assembly.toolDispatcher
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * When you read an empty tree once, you need to read it again (the window has just been cut away, is being redrawn, and has not yet spit out the node, which will make the screen temporarily empty);
 * It will be judged as unavailable only if it is empty twice, otherwise the whole screen will be judged to be dead and the model will be pushed to the full page if it cannot be read instantly OCR.
 */
class BlankReadRetryTest {
    /** [blankFirst] is true: the first read is an empty tree, and then normal; [blankAlways] is true: it is always an empty tree; [unreadable] is not empty: the window cannot be read. */
    private class FlickerScreen(private val blankFirst: Boolean, private val blankAlways: Boolean = false, private val unreadable: String? = null) : ScreenPort by FakeScreen() {
        var snapshots = 0
        override suspend fun snapshot(): ScreenSnapshot {
            val n = ++snapshots
            val empty = blankAlways || (blankFirst && n == 1)
            val els = if (empty) emptyList() else (1..8).map { i ->
                UiElement("@e$i", "TextView", "第${i}行", 0, 0, listOf(50, 100 + i * 60, 950, 150 + i * 60), null, true, false, false)
            }
            return ScreenSnapshot("s$n", "com.example", els, 1080, 2400, unreadableApp = unreadable)
        }
        override suspend fun peek() = snapshot()
    }

    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content

    @Test fun blankReadIsRetriedOnceAndThenTrusted() = runTest {
        val s = FlickerScreen(blankFirst = true)
        val r = toolDispatcher(s).executeRead(Part.ToolCall("o", "phone_observe", "{}"))
        assertEquals(2, s.snapshots)
        // The screen I read for the second time can be done by pressing ref: it does not write treeQuality, and it does not allow the model to change to OCR
        assertNull(r.content.s("treeQuality"))
        assertNull(r.content.s("imageReason"))
    }

    @Test fun stillBlankAfterRetryIsUnusable() = runTest {
        val s = FlickerScreen(blankFirst = true, blankAlways = true)
        val r = toolDispatcher(s).executeRead(Part.ToolCall("o", "phone_observe", "{}"))
        assertEquals(2, s.snapshots)
        assertEquals("unusable", r.content.s("treeQuality"))
    }

    @Test fun readableFirstReadIsNotReadTwice() = runTest {
        val s = FlickerScreen(blankFirst = false)
        toolDispatcher(s).executeRead(Part.ToolCall("o", "phone_observe", "{}"))
        assertEquals(1, s.snapshots)
    }

    /** The failure to read the window is continuous (at the service/authority level), not because the node has not been spit out yet: without retrying, it will be judged unavailable according to the original judgment once. */
    @Test fun unreadableWindowIsNotRetried() = runTest {
        val s = FlickerScreen(blankFirst = true, unreadable = "com.example.slow")
        val r = toolDispatcher(s).executeRead(Part.ToolCall("o", "phone_observe", "{}"))
        assertEquals(1, s.snapshots)
        assertEquals("unusable", r.content.s("treeQuality"))
    }
}
