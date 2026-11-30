package com.hmx.assistant.core.action

import com.hmx.assistant.core.net.UrlHost
import kotlin.random.Random

/**
 * The interval between external actions (pure logic, without touching the clock and interface): irreversible determination of recognized sending, submitting (contacting others, submitting applications), deleting, and placing orders,
 * When working on the same website or App continuously, there will be a random period of time between the two times, just like a person processing them one by one, without consecutive seconds.
 * Regardless of whether there is a page break in the middle: the pause of the page break is controlled by the rhythm of the web page. The mobile phone and the web page are the same because the judgment is the same.
 *
 * - The first time in a website (App) does not vary;
 * - Each time after that, there is at least a random section [Limits.firstGapMs] separated from the previous one. The more you do in this window, the upper and lower limits will each add one section ([Limits.perActionMs]),
 * None exceed [Limits.maxGapMs];
 * - The interval is calculated from the last time you finished it. The time spent reading pages and thinking about the next step is also included. Only the insufficient part is made up;
 * - Web pages are identified by registrable domain names (www.example.com and m.example.com are the same), mobile phones are identified by package names; other websites, App are each considered separately.
 *
 * [Off] Never wait (use this for testing, callers that don't need cadence).
 */
class OutwardPacing(private val random: Random?, val limits: Limits = Limits()) {
    /** The duration unit is milliseconds. */
    data class Limits(
        /** The range of intervals between the second and first times. */
        val firstGapMs: LongRange = 8_000L..20_000L,
        /** Each time you do it again, add the upper and lower limits (lower limit, upper limit). */
        val perActionMs: Pair<Long, Long> = 500L to 1_000L,
        /** The upper limit of the interval. */
        val maxGapMs: Long = 30_000L,
        /** Calculate the time window of "how many times have you done it recently". */
        val windowMs: Long = 30 * 60_000L,
    )

    private class Done(val site: String, val atMs: Long, val gapMs: Long)

    private val done = ArrayDeque<Done>()

    /** Rhythmic (not [Off]). */
    val paced: Boolean get() = random != null

    /** How long to wait before doing the next external action on [site]: if there is not enough time since the last time, it is the remaining time, otherwise 0. */
    @Synchronized
    fun waitBefore(site: String, nowMs: Long): Long {
        if (random == null) return 0
        prune(nowMs)
        val last = done.lastOrNull { it.site == site } ?: return 0
        return (last.gapMs - (nowMs - last.atMs)).coerceIn(0, limits.maxGapMs)
    }

    /** An external action was performed on [site]: According to how many times it has been done in this window, determine at least how long it will take until the next time. */
    @Synchronized
    fun noteDone(site: String, nowMs: Long) {
        if (random == null) return
        prune(nowMs)
        val count = done.count { it.site == site } + 1
        done.addLast(Done(site, nowMs, gapAfter(count)))
    }

    /** The interval until the next time after doing [n] times (n ≥ 1). */
    private fun gapAfter(n: Int): Long {
        val r = random ?: return 0
        val extra = (n - 1).toLong()
        val lo = (limits.firstGapMs.first + extra * limits.perActionMs.first).coerceAtMost(limits.maxGapMs)
        val hi = (limits.firstGapMs.last + extra * limits.perActionMs.second).coerceAtMost(limits.maxGapMs)
        return if (lo >= hi) hi else r.nextLong(lo, hi + 1)
    }

    private fun prune(nowMs: Long) {
        while (done.isNotEmpty() && nowMs - done.first().atMs > limits.windowMs) done.removeFirst()
    }

    companion object {
        /** Never wait. */
        val Off = OutwardPacing(null)

        /** Like the rhythm of processing one by one; [random] can be replaced with a fixed seed (test). */
        fun human(random: Random = Random.Default, limits: Limits = Limits()) = OutwardPacing(random, limits)

        /** Which website or App: web page a screen belongs to ([web] is true. Press to register the domain name, and press the package name for the mobile phone. */
        fun siteOf(packageName: String?, web: Boolean): String? {
            val p = packageName?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
            return if (web) UrlHost.registrable(p) ?: p else p
        }
    }
}
