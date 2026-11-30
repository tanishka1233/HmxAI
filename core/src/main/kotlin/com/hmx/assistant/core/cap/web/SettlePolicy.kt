package com.hmx.assistant.core.cap.web

import kotlinx.coroutines.delay

/**
 * How long to wait after a web page action. Wait for the page to be quiet and the same as before ([domQuiet] with the old upper limit [domCapMs], if the page keeps changing, wait until the upper limit is reached and do not report);
 * The network is another condition: only wait until the request issued by this action is still in progress ([networkBusy]), and the total number of automatic actions will be at most [netCapMs],
 * After the request ends take another look at the page for the remaining time to be quiet. When the network is already idle, the wait is just as long as when there is no network recording.
 * Returns whether the network has calmed down within the upper limit (true when not waiting for the network).
 */
object SettlePolicy {
    suspend fun settle(
        clock: () -> Long,
        domQuiet: suspend (capMs: Long) -> Boolean,
        networkBusy: () -> Boolean,
        domCapMs: Long,
        netCapMs: Long,
        pollMs: Long,
    ): Boolean {
        val deadline = clock() + netCapMs
        domQuiet(domCapMs)
        if (!networkBusy()) return true
        while (networkBusy()) {
            if (clock() >= deadline) return false
            delay(pollMs)
        }
        val left = deadline - clock()
        if (left > 0) domQuiet(minOf(left, domCapMs))
        return true
    }

    /**
     * Wait for the text to be stable before reading the page (not just the page is quiet: during lazy loading and batch rendering DOM it may be quiet for a while and move for a while).
     * Get the (length, abstract) of the text every [intervalMs], and the [stableIntervals] times in a row are considered stable as the last time;
     * When there is still no word, it has to be continued [emptyIntervals] times (the page is probably still loading). If it is not stable until [capMs], it will return false; if it cannot get a sample, it will return false.
     */
    suspend fun contentStable(
        clock: () -> Long,
        sample: suspend () -> Pair<Int, Int>?,
        intervalMs: Long,
        stableIntervals: Int,
        emptyIntervals: Int,
        capMs: Long,
    ): Boolean {
        val deadline = clock() + capMs
        var last = sample() ?: return false
        var same = 0
        while (true) {
            if (clock() + intervalMs > deadline) return false
            delay(intervalMs)
            val now = sample() ?: return false
            same = if (now == last) same + 1 else 0
            last = now
            if (same >= if (now.first == 0) emptyIntervals else stableIntervals) return true
        }
    }
}
