package com.hmx.assistant.core.agent

import com.hmx.assistant.core.tool.Verb

/**
 * Recognition of work-by-item: When motif in the recent verb sequence "Open Details→Action→Return" is repeated completely [REPEATS] times, you will be reminded do_each.
 * Only look at the shape but not the content; failure and non-screen verbs are interrupted; the model itself is disarmed when it uses do_each. Pure state machine, one instance per task.
 */
internal class EachLoopDetector {
    private val seq = ArrayDeque<Verb>()
    private var fired = false
    private var disarmed = false

    fun reset() = seq.clear()

    /** The verb that feeds a round ([ok] for a successful round; the reminder returns true (at most once per task). */
    fun feed(verb: Verb?, ok: Boolean): Boolean {
        if (verb == Verb.DoEach) disarmed = true
        if (verb == null || !ok || verb !in COUNTED) { reset(); return false }
        seq.addLast(verb)
        while (seq.size > WINDOW) seq.removeFirst()
        if (fired || disarmed) return false
        if (!repeating()) return false
        fired = true
        return true
    }

    /** The most recent [REPEATS]×l verbs are in the l cycle, and motif contains exactly one Back and at least one Tap (open details → action → return signature). */
    private fun repeating(): Boolean {
        for (l in 2..MAX_MOTIF) {
            if (seq.size < REPEATS * l) continue
            val window = seq.toList().takeLast(REPEATS * l)
            val motif = window.take(l)
            if (window.chunked(l).any { it != motif }) continue
            if (motif.count { it == Verb.Back } == 1 && Verb.Tap in motif) return true
        }
        return false
    }

    companion object {
        const val REPEATS = 3
        const val MAX_MOTIF = 5
        const val WINDOW = REPEATS * MAX_MOTIF
        private val COUNTED = setOf(
            Verb.Observe, Verb.ListElements, Verb.Tap, Verb.TypeText, Verb.ClearText,
            Verb.Scroll, Verb.Swipe, Verb.Back, Verb.PressKey, Verb.Wait, Verb.WaitFor,
        )
    }
}
