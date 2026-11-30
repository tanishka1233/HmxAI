package com.hmx.assistant.selfcheck

/**
 * During the self-check, press Return and wait for the page to exit: when you press the input method before, Android will first take it away and close the input method (or clear the words that are not on the screen first), and it will not be counted once;
 * If you press [tries] when the input method is not playing, it will be considered a failure if the next page is still there. The maximum number of presses in total is [maxPresses], and the input method cannot be closed or pressed continuously.
 */
internal object BackPresses {
    suspend fun until(
        tries: Int,
        maxPresses: Int,
        keyboardUp: suspend () -> Boolean,
        press: suspend () -> Unit,
        left: suspend () -> Boolean,
    ): Boolean {
        var counted = 0
        var presses = 0
        while (counted < tries && presses < maxPresses) {
            val keyboard = keyboardUp()
            press()
            presses++
            if (left()) return true
            if (!keyboard) counted++
        }
        return false
    }
}
