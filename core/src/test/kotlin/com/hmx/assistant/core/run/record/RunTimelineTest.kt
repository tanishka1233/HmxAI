package com.hmx.assistant.core.run.record

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunTimelineTest {
    private fun started(at: Long = 1_000) = RunEvent.TaskStarted(at, "Order lunch", "gemini-2.5-flash")

    private fun reply(step: Int, tool: String?, role: String? = null, at: Long = 2_000) =
        RunEvent.ModelReply(at, step, "calling $tool", tool, "{}", 10, 5, 0, latencyMs = 80, role = role)

    private fun activity(step: Int, label: String, callId: String, target: String? = "Food app", effect: String? = "ok", failed: Boolean = false, at: Long = 2_100) =
        RunEvent.Activity(at, step, "act", label, target = target, effect = effect, callId = callId, failed = failed)

    private fun result(step: Int, callId: String, duration: Long, at: Long = 2_200) =
        RunEvent.ToolResult(at, step, "phone_tap", "{}", true, null, durationMs = duration, callId = callId)

    @Test fun actionEntriesCarryTargetResultAndDuration() {
        val timeline = RunTimeline.of("r1", listOf(
            started(),
            reply(1, "phone_tap"),
            activity(1, "Tap the menu", "c1"),
            result(1, "c1", duration = 120),
            RunEvent.TaskEnded(3_000, "succeeded", "Ordered lunch"),
        ))

        assertEquals("r1", timeline.runId)
        assertEquals("Order lunch", timeline.goal)
        assertEquals("succeeded", timeline.outcome)
        assertEquals(3_000L, timeline.endedAtMs)
        assertNull(timeline.failure)

        val action = timeline.entries.single { it.kind == RunTimeline.Kind.Action }
        assertEquals(1, action.step)
        assertEquals("Tap the menu", action.label)
        assertEquals("Food app", action.target)
        assertEquals("ok", action.outcome)
        assertEquals(120L, action.durationMs)
        assertFalse(action.failed)
        assertEquals(1, timeline.entries.single { it.kind == RunTimeline.Kind.Plan }.step)
    }

    @Test fun rejectedLightReplyDoesNotAppearAsPlan() {
        val timeline = RunTimeline.of("r1", listOf(
            started(),
            reply(1, "phone_tap", role = "light_rejected"),
            RunEvent.TaskEnded(3_000, "cancelled", "Cancelled"),
        ))

        assertTrue(timeline.entries.none { it.kind == RunTimeline.Kind.Plan })
        assertNull(timeline.failure)
    }

    @Test fun guardFailureExplainsItselfAndSuggestsNextStep() {
        val timeline = RunTimeline.of("r1", listOf(
            started(),
            RunEvent.TaskEnded(9_000, "failed", "Sending money needs confirmation", kind = "guard"),
        ))

        val failure = timeline.failure!!
        assertEquals("guard", failure.kind)
        assertEquals("Sending money needs confirmation", failure.reason)
        assertTrue(failure.next.contains("Review the blocked action"))
        assertTrue(timeline.summary().contains("Failed"))
        assertTrue(timeline.summary().contains("guard"))
    }

    @Test fun unknownFailureKindStillGetsANextStep() {        val timeline = RunTimeline.of("r1", listOf(
            started(),
            RunEvent.TaskEnded(9_000, "failed", "Something broke", kind = "weird"),
        ))

        assertEquals("weird", timeline.failure!!.kind)
        assertTrue(timeline.failure!!.next.contains("Retry the task"))
    }

    @Test fun cancellationIsNotReportedAsFailure() {
        val timeline = RunTimeline.of("r1", listOf(
            started(),
            RunEvent.TaskEnded(9_000, "cancelled", "Cancelled"),
        ))

        assertNull(timeline.failure)
        assertTrue(timeline.summary().startsWith("Ended (cancelled)"))
    }

    @Test fun longFailureReasonIsClipped() {
        val timeline = RunTimeline.of("r1", listOf(
            started(),
            RunEvent.TaskEnded(9_000, "error", "x".repeat(1_000)),
        ))

        assertEquals(300, timeline.failure!!.reason.length)
    }

    @Test fun budgetSpendCarriesStepsTokensAndLimits() {
        val timeline = RunTimeline.of("r1", listOf(
            RunEvent.TaskStarted(1_000, "Order lunch", "m", stepLimit = 8, tokenBudget = 5_000),
            reply(1, "phone_tap"),
            activity(1, "Tap the menu", "c1"),
            result(1, "c1", duration = 50),
            RunEvent.TaskEnded(4_000, "failed", "This task's token budget is used up", kind = "token_limit"),
            RunEvent.ModelCalls(4_010, calls = 3, unreported = 0, inputTokens = 4_800, outputTokens = 400, cachedTokens = 0),
        ))

        val spend = timeline.spend!!
        assertEquals(1, spend.steps)
        assertEquals(8, spend.stepLimit)
        assertEquals(5_000L, spend.tokenBudget)
        assertEquals(5_200L, spend.tokens)
        assertEquals(3_000L, spend.durationMs)
        assertTrue(timeline.failure!!.next.contains("used 5200 of its 5000"))
    }

    @Test fun stepAndTimeLimitsUseTheRecordedFigures() {
        val step = RunTimeline.of("r1", listOf(
            RunEvent.TaskStarted(1_000, "Search", "m", stepLimit = 6),
            reply(6, "phone_tap"),
            RunEvent.TaskEnded(2_000, "failed", "Step limit reached", kind = "step_limit"),
        ))
        assertTrue(step.failure!!.next.contains("6-step limit"))
        assertNull(step.spend!!.tokens)

        val time = RunTimeline.of("r1", listOf(
            RunEvent.TaskStarted(1_000, "Long task", "m"),
            RunEvent.TaskEnded(301_000, "failed", "Time limit reached", kind = "time_limit"),
        ))
        assertTrue(time.failure!!.next.contains("after 300 s"))
    }

    @Test fun budgetNextStepStaysGenericWithoutMeteredUsage() {
        val timeline = RunTimeline.of("r1", listOf(
            started(),
            RunEvent.TaskEnded(9_000, "failed", "Budget used up", kind = "token_limit"),
        ))

        assertEquals("Raise the token budget or shorten the request.", timeline.failure!!.next)
        assertNull(timeline.spend!!.tokens)
    }

    @Test fun controlGatesAreRecorded() {        val timeline = RunTimeline.of("r1", listOf(
            started(),
            RunEvent.Confirmation(2_000, "send", target = "Chat", content = "hello", amount = null, decision = "allowed"),
            RunEvent.Approval(2_100, 1, "model", "phone_send", "send", "matched", "high", decision = "allowed"),
            RunEvent.Takeover(2_200, "captcha", outcome = "handed_back", durationMs = 500, inputCount = 1),
            RunEvent.Barrier(2_300, "night"),
            RunEvent.TaskEnded(3_000, "succeeded", "Done"),
        ))

        val labels = timeline.entries.filter { it.kind == RunTimeline.Kind.Control }.map { it.label }
        assertEquals(listOf("confirmation:send", "approval:phone_send", "takeover:captcha", "barrier:night"), labels)
        assertEquals(listOf("allowed", "allowed", "handed_back", null), timeline.entries.filter { it.kind == RunTimeline.Kind.Control }.map { it.outcome })
    }

    @Test fun recordsInterfaceFallsBackToSummaryMetadata() = runBlocking {
        val records = object : RunRecords {
            override suspend fun summary(runId: String) = if (runId == "legacy") RunSummary(
                runId, "Legacy goal", startedAtMs = 1_000, endedAtMs = 2_000, outcome = "succeeded",
            ) else null
            override suspend fun events(runId: String) = emptyList<RunEvent>()
        }

        val timeline = records.timeline("legacy")!!
        assertEquals("Legacy goal", timeline.goal)
        assertEquals(1_000L, timeline.startedAtMs)
        assertEquals(2_000L, timeline.endedAtMs)
        assertEquals("succeeded", timeline.outcome)
        assertNull(records.timeline("missing"))
    }
}
