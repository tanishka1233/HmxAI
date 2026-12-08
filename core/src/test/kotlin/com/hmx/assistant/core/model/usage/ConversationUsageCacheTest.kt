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
}
