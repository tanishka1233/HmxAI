package com.hmx.assistant.voice

import kotlin.math.abs
import kotlin.math.floor

/**
 * When a paragraph is long and the recognition service only decodes the most recent segment (decoding window), it connects the intermediate results to the full text up to this point. Pure logic.
 *
 * [carried] is the word that has been retained, and [tail] is the word that is still changing. The two words are directly connected on the interface. When the window moves back and a new result comes in:
 * 1. First find where the beginning of the new result falls in the displayed words: only letters and numbers (punctuation, spaces, and capitalization are not counted),
 * Pair the characters starting with [LOOK] in the new result position by position, and count the position with the most pairs (allowing individual words to be rewritten). If there are the same number of words, the position closest to the time estimate is taken;
 * If less than half of the items matched, or less than 3, are found, they will be returned and estimated in proportion to time.
 * 2. In the overlapping section, the first [HOLD] words are used as shown: the beginning of the new result is at the front of the window, and the previous text is cut off, making it easy to make mistakes and duplicates;
 * The same cut-off appears earlier in the previous version, which is more credible. After finding two identical places with [RUN] characters, they will be replaced with new results.
 * (The two copies can be staggered by [SLACK] words; do not switch between English words or numbers). If the same result cannot be found within [REACH] characters, replace the entire result from the beginning of the window with the new result.
 *
 * Only used for preview while pressed; final text does not pass here.
 */
internal class PartialStitch {
    /** Words that have been retained: usually only added to the end; when the new result does not match the displayed one, or the same place cannot be found in the overlap, it will be returned to the beginning of the window. */
    var carried = ""
        private set

    /** Still changing. */
    var tail = ""
        private set

    /** The beginning of the window of the previous result falls at the position [carried] + [tail]. */
    private var anchor = 0
    private var lastStart = 0L
    private var lastDuration = 0L
    private var seen = false

    /** Changed a paragraph (the previous paragraph has been settled in its entirety): Start from the beginning and do not align with the previous paragraph. */
    fun reset() {
        carried = ""; tail = ""; anchor = 0; lastStart = 0; lastDuration = 0; seen = false
    }

    /** An intermediate result [partial], whose window ranges from [startMs] to [durationMs](if missing, carry over the previous one's); empty ones are not counted. */
    fun feed(partial: String, startMs: Long?, durationMs: Long?) {
        if (partial.isEmpty()) return
        val start = startMs ?: lastStart
        if (seen && (start > lastStart || carried.isNotEmpty())) merge(partial, start)
        else { tail = partial; anchor = carried.length }
        seen = true
        lastStart = start
        lastDuration = durationMs ?: lastDuration
    }

    private fun merge(next: String, start: Long) {
        val shown = carried + tail
        val old = letters(shown)
        val new = letters(next)
        val from = old.indexOfFirst { it.index >= anchor }.let { if (it < 0) old.size else it }
        val span = lastDuration - lastStart
        val estimate = if (span > 0) from + (old.size - from) * ((start - lastStart).toDouble() / span) else from.toDouble()

        var at = -1
        var atScore = 0
        var atDistance = 0.0
        val look = minOf(LOOK, new.size)
        for (k in from until old.size) {
            val n = minOf(look, old.size - k)
            if (n < 2) break
            var score = 0
            for (i in 0 until n) if (old[k + i].char == new[i].char) score++
            if (score < minOf(3, n) || 2 * score < n) continue
            val distance = abs(k - estimate)
            if (at < 0 || score > atScore || (score == atScore && distance < atDistance)) { at = k; atScore = score; atDistance = distance }
        }
        if (at < 0) {
            // Not right: estimate the beginning of the window in proportion to time
            val k = floor(estimate + 0.5).toInt().coerceIn(from, old.size)
            val cut = if (k < old.size) old[k].index else shown.length
            carried = shown.substring(0, cut); tail = next; anchor = cut
            return
        }
        val cut = old[at].index
        for (j in HOLD until HOLD + REACH) {
            for (shift in SHIFTS) {
                val i = at + j + shift
                if (i < at || i + RUN > old.size || j + RUN > new.size) continue
                if ((0 until RUN).any { old[i + it].char != new[j + it].char }) continue
                if (midWord(shown, old[i].index) || midWord(next, new[j].index)) continue
                carried = shown.substring(0, old[i].index); tail = next.substring(new[j].index); anchor = cut
                return
            }
        }
        carried = shown.substring(0, cut); tail = next; anchor = cut
    }

    private class Letter(val index: Int, val char: Char)

    private fun letters(text: String): List<Letter> =
        text.withIndex().filter { it.value.isLetterOrDigit() }.map { Letter(it.index, it.value.lowercaseChar()) }

    /** [index] is not in the middle of an English word or number (the previous character is also an English letter or number). */
    private fun midWord(text: String, index: Int): Boolean = index > 0 && latin(text[index]) && latin(text[index - 1])

    private fun latin(c: Char) = c.code < 128 && c.isLetterOrDigit()

    companion object {
        /** Correct the position with so many words at the beginning of the new result. */
        const val LOOK = 12

        /** If there are so many words at the beginning of the overlapping section, the ones already shown will be used. */
        const val HOLD = 8

        /** Then find two identical places within so many words. */
        const val REACH = 12

        /** Change the words after so many words are the same. */
        const val RUN = 2

        /** The two copies can be staggered by at most this many words. */
        const val SLACK = 2

        private val SHIFTS = (-SLACK..SLACK).sortedBy { abs(it) }
    }
}
