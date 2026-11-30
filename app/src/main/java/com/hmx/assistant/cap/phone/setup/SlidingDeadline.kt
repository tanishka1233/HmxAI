package com.hmx.assistant.cap.phone.setup

import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The time limit that can be pushed back: [lengthMs] starting from the last [extend]. [PairingCoordinator] Use it to determine how long it will take to watch the pairing.
 * Every time the user returns to the pairing process (clicks "Go to wireless debugging" and leaves the guide page that stops at the pairing step), the calculation will be recalculated from that point on.
 */
internal class SlidingDeadline(private val lengthMs: Long, private val now: () -> Long) {
    @Volatile private var until = 0L

    fun extend() {
        until = now() + lengthMs
    }

    /** Wait for [job] to finish; the time limit can be pushed back while waiting. The completion time is true, and the time limit is false. */
    suspend fun await(job: Job): Boolean {
        while (true) {
            val left = until - now()
            if (left <= 0) return false
            if (withTimeoutOrNull(left) { job.join() } != null) return true
        }
    }
}
