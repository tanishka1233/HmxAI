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

    private fun RepeatLoopDetector.visitN(
        n: Int, tool: String = "phone_tap", args: JsonObject = args(), screen: String? = "com.app|1",
        changed: Boolean? = false, failed: Boolean = false,
    ): List<RepeatLoopDetector.Effect> = List(n) { visit(tool, args, screen, changed, failed) }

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

    @Test fun anUnchangedReadThatSucceededIsNotCounted() {
        // Repeating a successful read with no effect signal is how the model waits for a page:
        // it must not be treated as a loop.
        val d = RepeatLoopDetector()
        val effects = List(RepeatLoopDetector.STOP_AT + 2) { d.visit("phone_observe", args(), null, changed = null, failed = false) }
        assertTrue(effects.all { it == RepeatLoopDetector.Effect.None })
        assertFalse(d.fatal)
    }

    @Test fun anIdenticalFailureIsCounted() {
        val d = RepeatLoopDetector()
        val effects = List(RepeatLoopDetector.STOP_AT) { d.visit("run_command", args("command" to "false"), null, changed = null, failed = true) }
        assertTrue(effects.last() is RepeatLoopDetector.Effect.Stop)
        assertTrue(d.fatal)
    }

    @Test fun interleavedRepeatsAreStillCounted() {
        val d = RepeatLoopDetector()
        val a = args("ref" to "@e1")
        val b = args("ref" to "@e2")
        repeat(RepeatLoopDetector.STOP_AT) {
            d.visit("phone_tap", a, "com.app|1", false)
            d.visit("phone_tap", b, "com.app|1", false)
        }
        assertTrue(d.fatal)
        assertEquals("phone_tap", d.stoppedTool)
    }

    @Test fun aGuardTakingOverDropsTheRunWideCount() {
        // Two identical taps, then the no-progress guard starts warning: from then on the guard
        // owns the reminder and the stop, so the run-wide detector must restart from zero.
        val d = RepeatLoopDetector()
        d.visitN(2)
        d.forget("phone_tap", args(), "com.app|1")
        val effects = d.visitN(RepeatLoopDetector.STOP_AT - 1)
        assertTrue(effects.none { it is RepeatLoopDetector.Effect.Stop })
        assertFalse(d.fatal)
    }

    @Test fun movingTheScreenClearsEveryCount() {
        val d = RepeatLoopDetector()
        val a = args("ref" to "@e1")
        val b = args("ref" to "@e2")
        d.visitN(2, args = a)
        d.visitN(2, args = b)
        d.moved()
        assertEquals(RepeatLoopDetector.Effect.None, d.visit("phone_tap", a, "com.app|1", false))
        assertEquals(RepeatLoopDetector.Effect.None, d.visit("phone_tap", b, "com.app|1", false))
        assertFalse(d.fatal)
    }
}
