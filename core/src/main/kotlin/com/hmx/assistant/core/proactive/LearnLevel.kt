package com.hmx.assistant.core.proactive

/**
 * The confidence level of the source (App) is determined by the user by App:
 * - [Low]: Only judge and remind, do not generalize from it.
 * - [Mid]: Summarize topics, contacts, and messages of the day (default); only bring in tasks at the most aggressive level.
 * - [High]: After the summarized things reach the threshold, they are brought into the task - two levels: balanced and aggressive (see [LearnLevel.intoTasks]).
 */
enum class SourceTier(val wire: String) {
    Low("low"), Mid("mid"), High("high");

    companion object {
        fun ofWire(s: String?): SourceTier? = entries.firstOrNull { it.wire == s }
    }
}

/**
 * Aggressiveness: A master switch that adjusts one set of thresholds at a time. [Conservative] Brings nothing into the task.
 * No matter which level, MAX will not speak before the user clicks, nor will it reply for the user.
 *
 * - [topicDays]: A topic is considered established if it occurs on at least several different days.
 * - [surfaceCap]: Each App can be reminded for up to several different sessions per day.
 * - [intoTasks]: Which files summarized from sources (established topics, contacts, sentences in the day's summary) are brought into the task; if it is empty, it is not included.
 */
enum class LearnLevel(val wire: String, val topicDays: Int, val surfaceCap: Int, val intoTasks: Set<SourceTier>) {
    Conservative("conservative", topicDays = 2, surfaceCap = 10, intoTasks = emptySet()),
    Balanced("balanced", topicDays = 2, surfaceCap = 20, intoTasks = setOf(SourceTier.High)),
    Aggressive("aggressive", topicDays = 1, surfaceCap = Int.MAX_VALUE, intoTasks = setOf(SourceTier.Mid, SourceTier.High));

    /** At this level, this topic is considered established. */
    fun established(t: ObservedTopic): Boolean = t.days >= topicDays

    companion object {
        fun ofWire(s: String?): LearnLevel = entries.firstOrNull { it.wire == s } ?: Conservative
    }
}
