package com.hmx.assistant.capsule

/**
 * Click and double-click on the capsule (pure logic, clock, drop point and input source are given by the caller): click to expand the card, double-click to capture the screen and put it into the card preview.
 * Pressing once ([tap]) does not count as a click: clicking the same input source within [timeoutMs] again within [slopPx] counts as a double-click;
 * At that time, there is no second click ([settle]). If the impact point is far away, the source is different, or the clock goes backwards, treat this as the new first impact.
 */
class DoubleTap(val timeoutMs: Long, private val slopPx: Float) {
    enum class Tap {
        /** The first time: wait [timeoutMs] and then [settle]. */
        First,
        Double,
    }

    private data class Point(val at: Long, val x: Float, val y: Float, val source: Int)

    private var first: Point? = null

    fun tap(now: Long, x: Float, y: Float, source: Int): Tap {
        val previous = first
        val elapsed = previous?.let { now - it.at }
        val samePlace = previous != null && run {
            val dx = x - previous.x
            val dy = y - previous.y
            dx * dx + dy * dy <= slopPx * slopPx
        }
        return if (previous != null && elapsed != null && elapsed in 0..timeoutMs && samePlace && source == previous.source) {
            first = null
            Tap.Double
        } else {
            first = Point(now, x, y, source)
            Tap.First
        }
    }

    /** After the first click, the time comes: still waiting for the second click, which is a click (return true, only returns once); when it has become a double click or has not yet arrived, return false. */
    fun settle(now: Long): Boolean {
        val previous = first ?: return false
        if (now - previous.at < timeoutMs) return false
        first = null
        return true
    }

    /** No more waiting (clear the prompt, drag, long press, fold the capsule or change it to something else). */
    fun reset() {
        first = null
    }
}
