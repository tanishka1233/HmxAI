package com.hmx.assistant.cap.web

import com.hmx.assistant.core.cap.web.KEEP_OPEN_HOURS
import com.hmx.assistant.core.cap.web.KeptPageClose
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The page that remains in the background and continues to run after the task ends, looks like it comes from which round of which dialogue ([conversationId], [runId]), the original words of that round [goal],
 * The site, address, title of the page, the time to leave and the time to automatically close (wall clock, milliseconds).
 */
data class KeptPage(
    val id: Long,
    val conversationId: String,
    val runId: String?,
    val goal: String,
    val host: String,
    val url: String?,
    val title: String?,
    val keptAt: Long,
    val closesAt: Long,
)

/** Who is the task that left the page: dialogue, running record number, original words. */
data class KeptOrigin(val conversationId: String, val runId: String?, val goal: String)

/**
 * The pure logic of leaving pages (without touching WebView): there is at most one page globally, leaving the new ones and closing the old ones first ([KeptPageClose.Replaced]); to [closesAt][KeptPage.closesAt] is closed by [expireIfDue];
 * When closing, put down what you are holding ([release]) and report it to [onClosed](written into the originating conversation's turn). [H] is what really holds up the page (the label and its display).
 * Remember the page you closed recently and the reason. You can also make up for it if the dialogue for that round of the task has not yet been written ([recordFor]). The time is given by the caller, and a fake clock is used in the test. Thread safe.
 */
class KeptPageSlot<H>(
    private val clock: () -> Long,
    private val release: (H) -> Unit,
    private val onClosed: (KeptPage, KeptPageClose) -> Unit = { _, _ -> },
    private val ttlMs: Long = KEEP_OPEN_HOURS * HOUR_MS,
) {
    private val _page = MutableStateFlow<KeptPage?>(null)
    /** The page left at the moment; is not null. */
    val page: StateFlow<KeptPage?> = _page.asStateFlow()

    private var held: H? = null
    private var counter = 0L
    private var lastClosed: Pair<KeptPage, KeptPageClose>? = null

    /** Leave [handle] pages open; close a page if it is already left. Return to the newly left page. */
    fun keep(handle: H, origin: KeptOrigin, host: String, url: String?, title: String?): KeptPage {
        close(KeptPageClose.Replaced)
        val now = clock()
        val p = synchronized(this) {
            held = handle
            KeptPage(++counter, origin.conversationId, origin.runId, origin.goal, host, url, title, now, now + ttlMs).also { _page.value = it }
        }
        return p
    }

    /** Close the remaining page; return false if there is no remaining page. */
    fun close(reason: KeptPageClose): Boolean {
        val (p, h) = synchronized(this) {
            val p = _page.value ?: return false
            val h = held
            held = null
            _page.value = null
            lastClosed = p to reason
            p to h
        }
        h?.let { runCatching { release(it) } }
        onClosed(p, reason)
        return true
    }

    /** Only close it when the [id] page is still there (the callbacks for crashes and recycling will arrive late, so don’t close the wrong page that is left later). */
    fun closeIf(id: Long, reason: KeptPageClose): Boolean = if (_page.value?.id == id) close(reason) else false

    /** When the time is up, turn it off ([KeptPageClose.Expired]); turn it off and return to true. */
    fun expireIfDue(): Boolean {
        val p = _page.value ?: return false
        return if (clock() >= p.closesAt) closeIf(p.id, KeptPageClose.Expired) else false
    }

    /** How long is left to automatically shut down (milliseconds, not less than 0); what is not left is null. */
    fun remainingMs(): Long? = _page.value?.let { (it.closesAt - clock()).coerceAtLeast(0) }

    @Synchronized
    fun handle(): H? = held

    /**
     * The remaining pages to be recorded in the round of running [runId] are: (site, reason for shutdown); when they are still there, the reason is null, and if there are no pages left in this round, it is null.
     * The dialogue was only written in the round at the end of the mission. During this period, the page may have been closed (collapsed or pushed out by a new one), but it can still be seen here.
     */
    @Synchronized
    fun recordFor(runId: String?): Pair<String, String?>? {
        if (runId == null) return null
        _page.value?.takeIf { it.runId == runId }?.let { return it.host to null }
        return lastClosed?.takeIf { it.first.runId == runId }?.let { (p, r) -> p.host to r.wire }
    }

    companion object {
        const val HOUR_MS = 3_600_000L
    }
}
