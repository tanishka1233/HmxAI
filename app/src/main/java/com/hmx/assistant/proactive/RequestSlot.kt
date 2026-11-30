package com.hmx.assistant.proactive

/**
 * The "request bit" shared by judgment and induction: only one background request for active capabilities is sent at a time.
 *
 * If both parties are responsible for their own in-flight requests, they will each send one at the same time by chance: it will occupy an extra connection, and each will check its own budget. So whoever wants to send it should look at this seat first.
 * If it is occupied by the other party, just wait; after the other party finishes sending (or is canceled), the waiting person will be asked to read it again ([wakeOthers]) - nothing else will come to call.
 * No preemption: until all the items that are already being sent are sold out. After a request is sent, whose turn it is: Determination takes priority (the reminder is visible to the user) - after the decision is sent, first check if you still have any.
 * If you want to send it out, call it summary; after summarizing it, call it judgment first, and then look at yourself. When the seats are empty, both sides arrive at the same time, whoever sees it first will go first, there is no other order.
 *
 * It is not thread-safe: it is used on the ProactiveRuntime serial coroutine. When each is used alone (testing, or only one side is opened), each side has its own seat and is independent of each other.
 */
internal class RequestSlot {
    private var holder: Any? = null
    private val wakers = LinkedHashMap<Any, () -> Unit>()

    /** The seat is occupied by someone else. */
    fun heldByOther(who: Any): Boolean = holder != null && holder !== who

    fun take(who: Any) {
        check(!heldByOther(who)) { "another background request is in flight" }
        holder = who
    }

    /** Let go (not stay still if you occupy it). */
    fun release(who: Any) {
        if (holder === who) holder = null
    }

    /** [wake]: After others let go of their seats, they called [who] to watch it again. */
    fun listen(who: Any, wake: () -> Unit) {
        wakers[who] = wake
    }

    fun unlisten(who: Any) {
        wakers.remove(who)
    }

    /** Tell everyone except [who] to read it again. */
    fun wakeOthers(who: Any) {
        wakers.filterKeys { it !== who }.values.toList().forEach { it() }
    }
}
