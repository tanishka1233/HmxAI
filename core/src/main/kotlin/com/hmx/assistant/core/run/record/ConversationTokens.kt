package com.hmx.assistant.core.run.record

/**
 * How many token are used in each round in a conversation, calculated based on the running summary of each round ([RunMetrics]), the caliber is the same as the line at the top of "View Process"
 * ([RunMetrics.tokens]: The main loop reports the input plus output each time).
 *
 * [missing] is an incomplete round: the summary has not been written yet, and it is so old that it has been cleared (only the most recent [RunMetricsStore.DEFAULT_KEEP] copies are left.
 * Some replies may indicate that the service provider did not report the usage; in this case, the interface says "at least" and no estimate is given.
 */
data class ConversationTokens(val tokens: Long, val turns: Int, val missing: Int) {
    val partial: Boolean get() = missing > 0

    companion object {
        /** A round of token; when there is no summary or no report (all 0), it is null, and "0 Token" is not written on the interface. */
        fun turn(m: RunMetrics?, includeSideCalls: Boolean = false): Long? {
            m ?: return null
            val input = m.allInputTokens
            val output = m.allOutputTokens
            val tokens = if (includeSideCalls && input != null && output != null) input + output else m.tokens
            return tokens.takeIf { it > 0 }
        }

        /** [runIds] are the rounds that have ended in this dialogue (the same one is only counted once); when there is no number, it is null, and the interface is not displayed. */
        fun of(runIds: List<String>, metrics: Map<String, RunMetrics>): ConversationTokens? {
            val ids = runIds.distinct()
            var sum = 0L
            var missing = 0
            for (id in ids) {
                val m = metrics[id]
                if (m == null) { missing++; continue }
                sum += m.tokens
                if (m.callsWithoutUsage > 0) missing++
            }
            if (sum <= 0) return null
            return ConversationTokens(sum, ids.size, missing)
        }
    }
}
