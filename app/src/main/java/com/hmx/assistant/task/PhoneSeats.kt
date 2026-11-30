package com.hmx.assistant.task

import kotlinx.coroutines.CompletableDeferred

/**
 * Cell Phone Seat: A quota for "simultaneous cell phone operation" (see docs/design/specs/2026-11-28-phone-seats-design.md).
 * Chatting, checking web pages, and running in the sandbox do not occupy seats; when the task first touches the phone [take], when the task ends [release].
 *
 * - The number of seats is changed from [count] Each time you read it now, the occupied seats will not be grabbed when the setting is changed, but the released seats will not be replenished to the waiting people until the number of held seats drops below the new upper limit.
 * - First come, first wait queue when full; if the waiting person is cancelled, he or she will be removed from the queue. If the seat has been given to it, it will be transferred to the next person and will not be swallowed up.
 * - All checks and modifications are in `synchronized(this)`; [take] of onWait is called outside the lock (the caller will publish the interface status inside).
 */
class PhoneSeats(private val count: () -> Int) {
    private class Waiter(val owner: String) {
        val granted = CompletableDeferred<Unit>()
    }

    /** Arranged by seat occupancy. */
    private val holding = LinkedHashSet<String>()
    private val queue = ArrayDeque<Waiter>()

    /**
     * Take a seat for [owner]. Return directly if you have held it; if there is an empty seat (and no one is in line), take it immediately;
     * Otherwise, call [onWait] with the current holder (in order of occupancy), then suspend the queue, and return when it is your turn.
     */
    suspend fun take(owner: String, onWait: (holders: List<String>) -> Unit) {
        val woken: List<Waiter>
        // If it is empty, it means that the seat has been obtained; otherwise, it means the waiters in the queue and the current holder.
        val queued: Pair<Waiter, List<String>>?
        synchronized(this) {
            if (owner in holding) return
            woken = fill()
            // fill may have just happened to get the seat to the same owner who was in line.
            queued = if (owner in holding) {
                null
            } else if (queue.isEmpty() && holding.size < count()) {
                holding += owner
                null
            } else {
                val waiter = Waiter(owner)
                queue.addLast(waiter)
                waiter to holding.toList()
            }
        }
        wake(woken)
        val (waiter, snapshot) = queued ?: return
        var got = false
        try {
            onWait(snapshot)
            waiter.granted.await()
            got = true
        } finally {
            if (!got) {
                // Canceled (or onWait thrown incorrectly): Removed while still in the queue; released when the seat has been given to it, and transferred to the next person.
                val next = synchronized(this) {
                    if (!queue.remove(waiter) && holding.remove(waiter.owner)) fill() else emptyList()
                }
                wake(next)
            }
        }
    }

    /** Release [owner] seats (no error will be reported if not held), and the vacant seats will be given to those waiting on a first-come, first-served basis. */
    fun release(owner: String) {
        val woken = synchronized(this) {
            if (holding.remove(owner)) fill() else emptyList()
        }
        wake(woken)
    }

    fun holders(): List<String> = synchronized(this) { holding.toList() }

    fun waiting(): List<String> = synchronized(this) { queue.map { it.owner } }

    fun holds(owner: String): Boolean = synchronized(this) { owner in holding }

    /** In the lock, the empty seats are recorded in queue order to the waiters, and those to be awakened are returned; the awakening is done outside the lock. */
    private fun fill(): List<Waiter> {
        val woken = mutableListOf<Waiter>()
        while (queue.isNotEmpty()) {
            val head = queue.first()
            // If the same owner is already held, it will not occupy another one and will be released directly.
            if (head.owner !in holding) {
                if (holding.size >= count()) break
                holding += head.owner
            }
            queue.removeFirst()
            woken += head
        }
        return woken
    }

    private fun wake(woken: List<Waiter>) {
        woken.forEach { it.granted.complete(Unit) }
    }
}
