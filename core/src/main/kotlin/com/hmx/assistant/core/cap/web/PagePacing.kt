package com.hmx.assistant.core.cap.web

import com.hmx.assistant.core.net.UrlHost
import kotlin.random.Random
import com.hmx.assistant.core.screen.uistate.PlacePace

/**
 * The rhythm of reading from page to page on a web page (pure logic, without touching the clock and the page): When people open a page, they always have to look at it for a while before turning to the next page and clicking on the next item.
 * Every time a new page of content comes ([noteLoad]: a new address is opened, or the page itself pulls in a batch of content when scrolling down. Set how long you want to stay on this page based on the recently viewed pages of this website;
 * Before changing pages (opening the same website URL, clicking, backing, scrolling down, and pressing keys), ask [waitBefore]: If this page has not stopped enough, make up for the remaining time.
 *
 * - The first page in a website does not stop (when you first arrive at this website, the first action is as usual);
 * - Starting from the second page, the length of stay is randomly selected from [Limits.firstDwellMs]. The more you have seen in [Limits.windowMs] recently, the upper and lower limits will be increased by one ([Limits.perPageMs]).
 * None exceed [Limits.maxDwellMs];
 * - Starting from the moment when the stay comes from that page, the time spent by the model thinking and reading the page is included, and only the insufficient part is made up;
 * - Websites are identified by registrable domain names (www.example.com and m.example.com are the same); if you go to another website, it will start from the first page.
 * - Site knowledge says that when this website limits browsing speed ([PlacePace.CAREFUL]), the pages of this website will stay within the range of [careful] (longer).
 * - When the upper limit of the number of pages ([Limits.pageCap] is given, the number of pages from the same website in a task can be at most this many. After that, [capReached] is true and the caller will no longer change pages;
 * Not set by default (stopping to ask someone will make it impossible to complete tasks such as reading and summarizing and tasks where no one is around, and the risk of being stopped can be suppressed by stopping);
 * The count will be restarted after the user answers ([userAnswered]. The upper limit is only browsing: after this task has performed external actions on this website ([outwardDone], send and submit categories),
 * This website will no longer set an upper limit for the rest of this task (batch contact and delivery must be able to meet the website's own upper limit), and the stay will remain as before.
 *
 * [Off] never waits and does not set a page limit (use it for testing and callers that don't need rhythm).
 */
class PagePacing(private val random: Random?, val limits: Limits = Limits(), val careful: Limits = Limits.CAREFUL) {
    /** The duration unit is milliseconds. */
    data class Limits(
        /** The range of stay on the second page of a website. */
        val firstDwellMs: LongRange = 4_000L..7_000L,
        /** For each additional page after that, add the upper and lower limits by the amount (lower limit, upper limit). */
        val perPageMs: Pair<Long, Long> = 600L to 1_000L,
        /** The upper limit of stay: no more than one page will exceed it. */
        val maxDwellMs: Long = 12_000L,
        /** Calculate the time window of "how many pages have been viewed recently". */
        val windowMs: Long = 10 * 60_000L,
        /** The maximum number of pages from the same website in one task (between user responses); null means no upper limit (default). */
        val pageCap: Int? = null,
    ) {
        companion object {
            /** Websites that limit browsing speed: pause longer on each page. */
            val CAREFUL = Limits(firstDwellMs = 10_000L..16_000L, perPageMs = 600L to 1_000L, maxDwellMs = 30_000L)
        }
    }

    private class Load(val site: String, val atMs: Long, var dwellMs: Long, val limits: Limits)

    private val loads = ArrayDeque<Load>()

    /** How many pages have been visited by each website in this task (since the last time the user answered); they will not be cleared with the time window. */
    private val pages = HashMap<String, Int>()

    /** Websites that have taken external actions in this task: the page limit no longer counts for them; user responses are also unclear. */
    private val outward = HashSet<String>()

    /** Rhythmic (not [Off]). */
    val paced: Boolean get() = random != null

    /**
     * The website has uploaded a new page of content (either host name or URL) at [site]; return the duration set for this page.
     * [pace] is what site knowledge says about the browsing speed of this website.
     */
    @Synchronized
    fun noteLoad(site: String, nowMs: Long, pace: PlacePace = PlacePace.NORMAL): Long {
        if (random == null) return 0
        val key = key(site) ?: return 0
        prune(nowMs)
        val l = limitsFor(pace)
        val seen = loads.count { it.site == key }
        val dwell = if (seen == 0) 0 else dwellFor(seen + 1, l)
        loads.addLast(Load(key, nowMs, dwell, l))
        pages[key] = (pages[key] ?: 0) + 1
        return dwell
    }

    /** How many pages have [site] come up in this task (since the last time the user answered). */
    @Synchronized
    fun pagesOn(site: String): Int = key(site)?.let { pages[it] } ?: 0

    /** Press [pace] to set the maximum number of pages; null to set no limit. */
    fun capFor(pace: PlacePace): Int? = limitsFor(pace).pageCap

    /** [site] The number of pages uploaded has reached the upper limit: you must stop before changing the page (you will read it after the user agrees). Websites that have taken external actions ([outwardDone]) and [Off] are always false. */
    @Synchronized
    fun capReached(site: String, pace: PlacePace = PlacePace.NORMAL): Boolean =
        random != null && key(site)?.let { it in outward } != true && capFor(pace)?.let { pagesOn(site) >= it } == true

    /** This task performed an external action (send, submit) on [site]: there will no longer be a page limit on this website for the rest of the time. */
    @Synchronized
    fun outwardDone(site: String) {
        key(site)?.let(outward::add)
    }

    /** The user answered the question (answered the follow-up question and handed in the acceptance): The number of pages on each website was recalculated. */
    @Synchronized
    fun userAnswered() = pages.clear()

    /**
     * How long to wait before doing a possible page change action on [site]: the remaining time if the latest page is from this website and has not stopped enough, otherwise 0.
     * [Off] is always 0.
     */
    @Synchronized
    fun waitBefore(site: String?, nowMs: Long): Long {
        if (random == null) return 0
        val key = site?.let(::key) ?: return 0
        val last = loads.lastOrNull() ?: return 0
        if (last.site != key) return 0
        return (last.dwellMs - (nowMs - last.atMs)).coerceIn(0, last.limits.maxDwellMs)
    }

    /** We have stopped enough for the most recent page at [site] (the caller has finished waiting): actions after this page no longer wait. */
    @Synchronized
    fun served(site: String) {
        val key = key(site) ?: return
        loads.lastOrNull()?.takeIf { it.site == key }?.dwellMs = 0
    }

    private fun limitsFor(pace: PlacePace) = if (pace == PlacePace.CAREFUL) careful else limits

    /** Page [n] (n ≥ 2) Press and hold for the duration of [l]. */
    private fun dwellFor(n: Int, l: Limits): Long {
        val r = random ?: return 0
        val extra = (n - 2).toLong()
        val lo = (l.firstDwellMs.first + extra * l.perPageMs.first).coerceAtMost(l.maxDwellMs)
        val hi = (l.firstDwellMs.last + extra * l.perPageMs.second).coerceAtMost(l.maxDwellMs)
        return if (lo >= hi) hi else r.nextLong(lo, hi + 1)
    }

    private fun prune(nowMs: Long) {
        while (loads.isNotEmpty() && nowMs - loads.first().atMs > limits.windowMs) loads.removeFirst()
    }

    private fun key(site: String): String? {
        val host = UrlHost.of(if ("://" in site) site else "https://$site") ?: return null
        return UrlHost.registrable(host) ?: host
    }

    companion object {
        /** Never wait. */
        val Off = PagePacing(null)

        /** Like the rhythm of people reading web pages; [random] can be changed to a fixed seed (test). */
        fun human(random: Random = Random.Default, limits: Limits = Limits(), careful: Limits = Limits.CAREFUL) =
            PagePacing(random, limits, careful)
    }
}
