package com.hmx.assistant.core.agent

/**
 * Several lines on a model context window. All are calculated based on **whole request** (system prompt word + tool definition + message, the same caliber as the input token reported by the service provider),
 * Fixed overhead is not deducted here, it is calculated from the other side of the amount ([UsageMeter]), and is only counted once. The trigger point is only counted at [of].
 *
 * - [usable]: The window deducts the reservation for output (up to [MAX_OUTPUT_RESERVE], a quarter of the window for small windows).
 * - [margin]: The margin between the trigger point and [usable] (at most [MARGIN_TOKENS], the small window is a quarter of [usable]; it is also the hysteresis after compression,
 * After pressing, it will be at least this long before pressing again, not at every step.
 * - [trigger]: The current request will be compressed once if it exceeds the limit. Not lower than [MIN_TRIGGER_SHARE] of the window, not higher than [usable].
 * - [target]: One compression will push the entire request below it ([usable] of [AFTER_COMPACTION], and at least one [margin] lower than the trigger point.
 */
class ContextLimits private constructor(
    val window: Int, val usable: Int, val trigger: Int, val margin: Int, val target: Int,
    val minTrigger: Int,
) {
    companion object {
        /** The token upper limit reserved for model output. */
        const val MAX_OUTPUT_RESERVE = 20_000
        /** The upper limit of the margin left between the trigger point and the available window. */
        const val MARGIN_TOKENS = 13_000
        /** A compression should be below this ratio of the available window. */
        const val AFTER_COMPACTION = 0.5
        /** The lower limit of the trigger point (proportion of the window): If you give other trigger points, it will not be so low that it will be suppressed at the beginning. */
        const val MIN_TRIGGER_SHARE = 0.5

        /**
         * [window]: model context length. [triggerOverride]: Trigger point given individually by model (token for the entire request); limited to between the lower limit and [usable].
         */
        fun of(window: Int, triggerOverride: Int? = null): ContextLimits {
            val w = window.coerceAtLeast(0)
            val usable = w - minOf(MAX_OUTPUT_RESERVE, w / 4)
            val margin = minOf(MARGIN_TOKENS, usable / 4)
            val floor = minOf((w * MIN_TRIGGER_SHARE).toInt(), usable)
            val trigger = (triggerOverride ?: (usable - margin)).coerceIn(floor, usable)
            val target = minOf((usable * AFTER_COMPACTION).toInt(), trigger - margin).coerceAtLeast(0)
            return ContextLimits(w, usable, trigger, margin, target, floor)
        }
    }
}

/** Prevents requests whose irreducible system/tool prefix cannot fit the selected model's compression target. */
object ContextRequestGuard {
    fun check(window: Int, fixedTokens: Long, totalTokens: Long, triggerOverride: Int? = null) {
        val limits = ContextLimits.of(window, triggerOverride)
        require(fixedTokens <= limits.trigger) {
            "This model's context window is too small for the required instructions and tools " +
                "($fixedTokens estimated tokens; safe limit ${limits.trigger}). Choose a model with a larger context window."
        }
        require(totalTokens <= limits.usable) {
            "This request is larger than the safe context limit (${totalTokens} estimated tokens; limit ${limits.usable}). " +
                "Shorten the task or choose a model with a larger context window."
        }
    }
}
