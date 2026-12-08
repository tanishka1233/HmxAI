package com.hmx.assistant.core.model.usage

import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.Usage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RunUsageTallyTest {
    @Test fun inputPlusOutputReachesTheBudgetWithoutCountingCachedInputTwice() {
        val tally = RunUsageTally(tokenBudget = 5)
        tally.add(Usage(inputTokens = 3, outputTokens = 2, cachedInputTokens = 2), httpAttempts = 1)
        assertEquals(5L, tally.totalTokens())
        try {
            tally.checkBudget()
            fail("达到上限后必须拒绝下一次请求")
        } catch (e: ModelError.TaskBudgetExceeded) {
            assertEquals(5L, e.limit)
            assertEquals(5L, e.used)
        }
    }

    @Test fun unreportedUsageDoesNotAdvanceTheTokenBudget() {
        val tally = RunUsageTally(tokenBudget = 5)
        tally.add(Usage(2, 1), httpAttempts = 1)
        tally.checkBudget()
        tally.add(null, httpAttempts = 1)
        tally.add(null, httpAttempts = 0)
        assertEquals(3L, tally.totalTokens())
        tally.checkBudget()
        val event = tally.event(1)
        assertEquals(3, event.calls)
        assertEquals(2, event.unreported)
        assertEquals(2L, event.inputTokens)
        assertEquals(1L, event.outputTokens)
    }

    @Test fun noBudgetNeverRejects() {
        val tally = RunUsageTally()
        tally.add(Usage(Int.MAX_VALUE, Int.MAX_VALUE), httpAttempts = 1)
        tally.checkBudget()
    }

    @Test fun cacheAvailabilityIsNotConfusedWithReportedZero() {
        val tally = RunUsageTally()
        tally.add(Usage(inputTokens = 10, outputTokens = 1), httpAttempts = 1)
        assertEquals(0L, tally.event(1).cachedTokens)
        assertEquals(0, tally.event(1).cacheReportedCalls)
        tally.add(Usage(inputTokens = 10, outputTokens = 1, cachedInputTokens = 0, cacheReported = true), httpAttempts = 1)
        assertEquals(0L, tally.event(2).cachedTokens)
        assertEquals(1, tally.event(2).cacheReportedCalls)
        val decoded = com.hmx.assistant.core.run.record.RunEvent.decode(
            com.hmx.assistant.core.run.record.RunEvent.encode(tally.event(2)))
        assertTrue(decoded is com.hmx.assistant.core.run.record.RunEvent.ModelCalls)
        assertEquals(1, (decoded as com.hmx.assistant.core.run.record.RunEvent.ModelCalls).cacheReportedCalls)
    }
}
