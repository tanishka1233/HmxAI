package com.hmx.assistant.core.model.usage

import com.hmx.assistant.core.model.Usage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConversationUsageCacheTest {
    @Test fun unavailableCacheMetricIsNotReportedAsZeroHitRate() {
        val usage = ConversationUsage().add(Usage(inputTokens = 100, outputTokens = 10), attempts = 1)
        assertNull(usage.cacheRate)
        assertEquals(0L, usage.cacheReportedInput)
    }

    @Test fun providerReportedZeroCacheHasARealZeroHitRate() {
        val usage = ConversationUsage().add(
            Usage(inputTokens = 100, outputTokens = 10, cachedInputTokens = 0, cacheReported = true),
            attempts = 1,
        )
        assertEquals(0.0, usage.cacheRate!!, 0.0)
        assertEquals(100L, usage.cacheReportedInput)
    }

    @Test fun reportedCacheAggregatesAcrossRequests() {
        val usage = ConversationUsage()
            .add(Usage(inputTokens = 1_000, outputTokens = 10, cachedInputTokens = 400, cacheReported = true), attempts = 1)
            .add(Usage(inputTokens = 2_000, outputTokens = 20, cachedInputTokens = 1_400, cacheReported = true), attempts = 1)
        assertEquals(1_800L, usage.cached)
        assertEquals(3_000L, usage.cacheReportedInput)
        assertEquals(0.6, usage.cacheRate!!, 0.0001)
    }

    @Test fun unknownCacheDoesNotDiluteAReportedRate() {
        val usage = ConversationUsage()
            .add(Usage(inputTokens = 1_000, outputTokens = 10, cachedInputTokens = 600, cacheReported = true), attempts = 1)
            .add(Usage(inputTokens = 9_000, outputTokens = 10), attempts = 1)
        assertEquals(1_000L, usage.cacheReportedInput)
        assertEquals(0.6, usage.cacheRate!!, 0.0001)
        assertNull(ConversationUsage().add(Usage(inputTokens = 9_000, outputTokens = 10), attempts = 0).cacheRate)
    }
}
