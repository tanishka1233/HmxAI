package com.hmx.assistant.device

/** The biometric-first lock screen (no password box or numeric keypad) requires an "unlock with password" fallback click. */
internal object KeyguardReveal {
    data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val width get() = right - left
        val height get() = bottom - top
        val area get() = width.toLong() * height.toLong()
    }

    data class Candidate(val bounds: Bounds, val clickable: Boolean, val digit: Boolean)

    /**
     * Select a large-area click target that is most likely to be "switch to credential input" from the candidates in the SystemUI window:
     * Exclude numeric keys and non-clickable nodes, leaving only large targets covering the window [minAreaFraction] or above, and choose the one with the largest area.
     * Large buttons such as "Use Password" can be selected, while small text links such as "Cancel" and "Emergency Call" are excluded.
     * If there is no target that meets the conditions, it will return null - it is better to stay still than to mess around.
     */
    fun fallbackTarget(candidates: List<Candidate>, window: Bounds, minAreaFraction: Float): Bounds? {
        if (!valid(window)) return null
        val minArea = window.area * minAreaFraction
        return candidates
            .filter { it.clickable && !it.digit && valid(it.bounds) && inside(it.bounds, window) }
            .filter { it.bounds.area >= minArea }
            .maxByOrNull { it.bounds.area }
            ?.bounds
    }

    fun center(bounds: Bounds): Pair<Int, Int> = (bounds.left + bounds.right) / 2 to (bounds.top + bounds.bottom) / 2

    private fun valid(b: Bounds): Boolean = b.right > b.left && b.bottom > b.top

    private fun inside(b: Bounds, w: Bounds): Boolean = b.left >= w.left && b.top >= w.top &&
        b.right <= w.right && b.bottom <= w.bottom
}
