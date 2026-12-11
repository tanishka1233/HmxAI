package com.hmx.assistant.core.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RepeatLoopDetectorTest {
    private fun args(vararg pairs: Pair<String, String>) = buildJsonObject { pairs.forEach { (k, v) -> put(k, v) } }

    private fun RepeatLoopDetector.visitN(n: Int, tool: String = "phone_tap", args: JsonObject = args(), screen: String? = "com.app|1", changed: Boolean? = false): List<RepeatLoopDetector.Effect> =
        List(n) { visit(tool, args, screen, changed) }

    @Test fun threeIdenticalCallsWithoutChangeNudgeOnce() {
        val d = RepeatLoopDetector()
        val effects = d.visitN(RepeatLoopDetector.NUDGE_AT)
        assertTrue(effects.last() is RepeatLoopDetector.Effect.Nudge)
        assertEquals(1, effects.count { it is RepeatLoopDetector.Effect.Nudge })
        assertFalse(d.fatal)
    }

    @Test fun stopAtLimitAndFatalIsSet() {
        val d = RepeatLoopDetector()
        val effects = d.visitN(RepeatLoopDetector.STOP_AT)
        assertTrue(effects.last() is RepeatLoopDetector.Effect.Stop)
        assertTrue(d.fatal)
        assertEquals("phone_tap", d.stoppedTool)
        assertEquals(RepeatLoopDetector.STOP_AT, d.stoppedRepeats)
        // After a stop the detector stays quiet; the caller has already ended the run.
        assertEquals(RepeatLoopDetector.Effect.None, d.visit("phone_tap", args(), "com.app|1", false))
    }

    @Test fun aVisibleChangeResetsTheCount() {
        val d = RepeatLoopDetector()
        repeat(RepeatLoopDetector.STOP_AT) {
            assertEquals(RepeatLoopDetector.Effect.None, d.visit("phone_tap", args(), "com.app|1", changed = true))
        }
        assertFalse(d.fatal)
    }

    @Test fun aDifferentScreenIsNotTheSameLoop() {
        val d = RepeatLoopDetector()
        repeat(RepeatLoopDetector.STOP_AT) { i ->
            assertEquals(RepeatLoopDetector.Effect.None, d.visit("phone_tap", args(), "com.app|$i", false))
        }
        assertFalse(d.fatal)
    }

    @Test fun differentArgumentsAreNotTheSameLoop() {
        val d = RepeatLoopDetector()
        repeat(RepeatLoopDetector.STOP_AT) { i ->
            val e = d.visit("phone_tap", args("target" to "item-$i"), "com.app|1", false)
            assertEquals(RepeatLoopDetector.Effect.None, e)
        }
        assertFalse(d.fatal)
    }

    @Test fun theReasonNarrationIsIgnoredInTheSignature() {
        val d = RepeatLoopDetector()
        val a = buildJsonObject { put("target", "OK"); put("reason", "first try") }
        val b = buildJsonObject { put("reason", "because the model changed its mind"); put("target", "OK") }
        repeat(RepeatLoopDetector.NUDGE_AT - 1) { assertEquals(RepeatLoopDetector.Effect.None, d.visit("phone_tap", a, "com.app|1", false)) }
        assertTrue(d.visit("phone_tap", b, "com.app|1", false) is RepeatLoopDetector.Effect.Nudge)
    }

    @Test fun changedNullStillCountsAsNoVisibleProgress() {
        val d = RepeatLoopDetector()
        val effects = List(RepeatLoopDetector.NUDGE_AT) { d.visit("run_command", args("command" to "ls"), null, null) }
        assertTrue(effects.last() is RepeatLoopDetector.Effect.Nudge)
    }
}
