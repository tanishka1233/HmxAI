package com.hmx.assistant.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The page you are looking at on the browser page is lent to the task (the user asks MAX on this page): When the user asks, first "agree" to lend to that dialogue ([offer]);
 * When the dialogue task starts, get it ([claim]). After getting it, this label will be the current web page label of the task, and the task side will be connected to ([bind]).
 * Only one copy can be borrowed at the same time (only one visible page). Life and death still belong to the browser page:
 * - Task end ([end]): Return it, and the page will remain in front of the user;
 * - The visible label is changed ([swapped], the pop-up window pops up when the page is opened or closed): the borrowed one is replaced with the visible one;
 * - The user closes the page ([closing]): The page is handed over to the task for further use (the browser page will not be destroyed after it is accepted), and the browser page will be closed when it cannot be accepted;
 * - The user touched the page ([touched]): Tell the task (the task is paused accordingly).
 * See [Borrower] on the mission side. [T] is the label (it is WebTab in the interface), change the test to something else. Only called on the main thread.
 */
class PageLoans<T : Any> {
    /** Borrow the task side of the label to do. */
    interface Borrower<T : Any> {
        /** Use it as the current label (borrowed). If it cannot be borrowed, false will be returned. */
        fun take(tab: T): Boolean
        /** Return it (no longer use it). */
        fun giveBack(tab: T)
        /** The borrowed one was replaced by [next]. */
        fun swap(prev: T, next: T)
        /** The user closes the page: close [tab] and use it as his own tag; if unable to close, return false. */
        fun adopt(tab: T): Boolean
        /** The user touched this page with their own hands. */
        fun touched()
    }

    /** A loaned out copy: The task of running [runKey] in the dialogue [conversationId] is borrowed by [tab]; [touches] during the loan period. The user touched it several times. */
    class Loan<T : Any> internal constructor(val conversationId: String, val runKey: String, tab: T) {
        var tab: T = tab
            internal set
        var touches: Int = 0
            internal set
        internal var borrower: Borrower<T>? = null
    }

    private var offered: String? = null
    private var loan: Loan<T>? = null

    private val _lentTo = MutableStateFlow<String?>(null)
    /** The dialogue currently borrowing the page; not borrowing it is null. */
    val lentTo: StateFlow<String?> = _lentTo.asStateFlow()

    /** The share that is being lent out at the moment; is not null. */
    val current: Loan<T>? get() = loan

    /** The user asked on the page and agreed to lend the next task to the dialogue [conversationId] (replacing the previously agreed one). */
    fun offer(conversationId: String) {
        offered = conversationId
    }

    /** That conversation that was promised and hasn’t been taken away yet. */
    val offeredTo: String? get() = offered

    /** The page is gone, and what was promised is invalid. */
    fun withdraw() {
        offered = null
    }

    /**
     * The task [runKey] of the dialogue [conversationId] comes to pick it up when the run starts: I promised to give it to this dialogue, there is a visible page [tab] at the moment, and I have not lent it to others.
     * The promised one is used; otherwise it is null.
     */
    fun claim(conversationId: String, runKey: String, tab: T?): Loan<T>? {
        if (offered != conversationId || tab == null || loan != null) return null
        offered = null
        return Loan(conversationId, runKey, tab).also {
            loan = it
            _lentTo.value = conversationId
        }
    }

    /**
     * The task side is ready: connect [borrower] and borrow the current tag into it. Return to false when the borrowed item has been withdrawn (the page was closed before), or cannot be borrowed,
     * The portion that cannot be borrowed will be invalidated.
     */
    fun bind(l: Loan<T>, borrower: Borrower<T>): Boolean {
        if (loan !== l) return false
        if (!borrower.take(l.tab)) {
            clear()
            return false
        }
        l.borrower = borrower
        return true
    }

    /** Task [runKey] Ended: Return what you borrowed. It’s not that it can’t be borrowed. */
    fun end(runKey: String) {
        val l = loan?.takeIf { it.runKey == runKey } ?: return
        clear()
        l.borrower?.giveBack(l.tab)
    }

    /** The visible label is changed from [prev] to [next]: it is changed when borrowing [prev]. */
    fun swapped(prev: T, next: T) {
        val l = loan?.takeIf { it.tab == prev } ?: return
        l.tab = next
        l.borrower?.swap(prev, next)
    }

    /**
     * The browser page needs to close the tag [tab]: after accepting its task, it returns true (the caller will no longer destroy it and no longer care about it), otherwise false.
     * Regardless of whether it is collected or not, this one is over; anything promised but not taken away is also invalid.
     */
    fun closing(tab: T): Boolean {
        offered = null
        val l = loan?.takeIf { it.tab == tab } ?: return false
        clear()
        val b = l.borrower ?: return false
        if (b.adopt(tab)) return true
        b.giveBack(tab)
        return false
    }

    /** The user touched the visible tag [tab] with his own hands: he knew it through its task. */
    fun touched(tab: T) {
        val l = loan?.takeIf { it.tab == tab } ?: return
        l.touches++
        l.borrower?.touched()
    }

    private fun clear() {
        loan = null
        _lentTo.value = null
    }
}
