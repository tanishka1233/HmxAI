package com.hmx.assistant.core.cap.phone

import com.hmx.assistant.core.screen.uistate.Pace
import kotlin.random.Random
import com.hmx.assistant.core.screen.uistate.IdleScroll

/**
 * The rhythm of the step-by-step operation in App (pure logic, without touching the clock and interface): After clicking, people always have to take a look before clicking the next one, and they have to look at the new screen for a while.
 * After each action of changing the screen ([noteAction], press it to see if it changes to a new screen. Determine how long it will take before the next action. Before the next action, ask [waitBefore]:
 * If the interval is not enough, make up the remaining time.
 *
 * - Continue doing things on the same screen (typing, flipping switches, only changing one or two elements): stop a random paragraph in [Limits.sameScreenMs];
 * - Switched to a new screen (big change in the interface, changed to App): Stop a paragraph in [Limits.newScreenMs], and press the number of words on this screen to add a period of reading time
 * ([Limits.readMsPerChar], at most [Limits.maxReadMs]);
 * - Occasionally ([Limits.pauseChance]) stop for a while ([Limits.pauseMs]); do not stay more than [Limits.maxDwellMs] at a time;
 * - The pause is calculated from the completion of the previous action, including the time spent on model thinking and screen reading, and only the insufficient part is made up.
 * - When the actual rhythm of this App is [AppTempo.CAREFUL](human-like in settings, per-app override, or App knowledge says it limits browsing speed), press the range of [careful] to stop (longer);
 * The actions completed in [AppTempo.FAST] in App will not be recorded as stops, and the previously recorded actions will be cleared: there will be no waiting inside, and the old stops will not be made up when going out.
 * - When App ([capped] that limits browsing speed is true, the number of times to switch to a new screen is still recorded; when [screenCap] is given, the maximum number of screen changes in a task is so many times, after that [capReached] is true,
 * The caller will no longer change the screen; the count will be restarted after the user has answered the question ([userAnswered]); this task has performed external actions ([outwardDone], send and submit in this App
 * There will be no upper limit thereafter. There is no upper limit by default ([screenCap] is null): Hardly stopping to ask someone will make tasks such as reading and summarizing and tasks where no one is around can be completed.
 * The risk of being stopped can be reduced by staying longer. This is the same statement as the rhythm of reading page after page of a web page ([com.hmx.assistant.core.cap.web.PagePacing]).
 *
 * [Off] never waits and has no upper limit (use it for "fast", test, and callers that don't need rhythm).
 */
class AppPacing(
    private val random: Random?,
    val limits: Limits = Limits(),
    val careful: Limits = Limits.CAREFUL,
    /** App limits the browsing speed. The maximum number of times the user can switch to a new screen in a task (between answering); null has no upper limit (default). */
    val screenCap: Int? = null,
) {
    /** The duration unit is milliseconds. */
    data class Limits(
        /** The staying range when continuing to work on the same screen. */
        val sameScreenMs: LongRange = 500L..1_200L,
        /** The stay range after switching to a new screen (excluding reading time). */
        val newScreenMs: LongRange = 900L..2_000L,
        /** How much reading time is added to each word on the new screen; 0 means no addition. */
        val readMsPerChar: Long = 0L,
        /** The upper limit of the reading time. */
        val maxReadMs: Long = 0L,
        /** A chance to stop a little longer. */
        val pauseChance: Double = 0.05,
        /** Additional range when stopping for a while. */
        val pauseMs: LongRange = 600L..1_500L,
        /** Maximum limit for one stay. */
        val maxDwellMs: Long = 3_500L,
        /** When you stay on the new screen for long enough, you can scroll a few times while staying (see [com.hmx.assistant.core.screen.uistate.IdleScroll]). */
        val idleScroll: Boolean = false,
    ) {
        companion object {
            /** App that limits browsing speed (all App for "Like a Man"): pause longer, read by the number of words, and scroll a few times while staying. */
            val CAREFUL = Limits(
                sameScreenMs = 900L..2_200L, newScreenMs = 2_500L..5_000L, readMsPerChar = 15L, maxReadMs = 8_000L,
                pauseChance = 0.1, pauseMs = 2_000L..5_000L, maxDwellMs = 15_000L, idleScroll = true,
            )
        }
    }

    private class Last(val app: String?, val atMs: Long, val newScreen: Boolean, val baseMs: Long, val limits: Limits)

    private var last: Last? = null

    /** In this task (since the last time the user answered), App, which limits the browsing speed, has been changed to a new screen several times. */
    private val screens = HashMap<String, Int>()

    /** App: who have performed external actions in this task will no longer count towards the maximum number of screens; the user's responses will also be unclear. */
    private val outward = HashSet<String>()

    /** Rhythmic (not [Off]). */
    val paced: Boolean get() = random != null

    /**
     * Completed an action to change the screen in [app](package name; null if unknown): [newScreen] is to switch to a new screen,
     * [counts] When this screen counts, it counts toward the number of App that limits browsing speed (scrolling down to read the rest of the same page does not count).
     * [tempo] is the actual rhythm of this App ([AppTempo.FAST] does not remember to stay), [capped] tells whether it limits the browsing speed (counting screens, subject to upper limit).
     */
    @Synchronized
    fun noteAction(app: String?, nowMs: Long, newScreen: Boolean, tempo: AppTempo = AppTempo.NORMAL, counts: Boolean = newScreen, capped: Boolean = false) {
        val r = random ?: return
        // "Quick" action completed in App clears the previously recorded stops: it does not wait inside, and it does not make up for the old stops when going out.
        if (tempo == AppTempo.FAST) {
            last = null
            return
        }
        val l = limitsFor(tempo)
        var base = Pace.pick(r, if (newScreen) l.newScreenMs else l.sameScreenMs)
        if (r.nextDouble() < l.pauseChance) base += Pace.pick(r, l.pauseMs)
        last = Last(app, nowMs, newScreen, base.coerceAtMost(l.maxDwellMs), l)
        if (newScreen && counts && capped && app != null) screens[app] = (screens[app] ?: 0) + 1
    }

    /**
     * How long to wait before the next action: the remaining time if the last action has not stopped enough, otherwise 0.
     * [textChars] is the number of words on this screen at this moment: when the previous action changes to a new screen, press it to add the reading time. [Off] is always 0.
     */
    @Synchronized
    fun waitBefore(nowMs: Long, textChars: Int = 0): Long {
        val l = last ?: return 0
        val read = if (l.newScreen) (textChars.coerceAtLeast(0) * l.limits.readMsPerChar).coerceAtMost(l.limits.maxReadMs) else 0L
        val dwell = (l.baseMs + read).coerceAtMost(l.limits.maxDwellMs)
        return (dwell - (nowMs - l.atMs)).coerceIn(0, l.limits.maxDwellMs)
    }

    /** You can scroll a few times during this stay: the previous action has changed to a new screen, and the pressing range allows. */
    @Synchronized
    fun idleAllowed(): Boolean = last?.let { it.newScreen && it.limits.idleScroll } == true

    /** In this task (since the last time the user answered) [app] has changed to a new screen several times. */
    @Synchronized
    fun screensIn(app: String): Int = screens[app] ?: 0

    /** [app] The number of times to switch to a new screen has reached the upper limit (check only after [capped]'s App): Stop before changing the screen again (check again after the user agrees). Ordinary App, App that have taken external actions, [Off] are always false. */
    @Synchronized
    fun capReached(app: String?, capped: Boolean): Boolean =
        random != null && app != null && capped && app !in outward && screenCap != null && screensIn(app) >= screenCap

    /** This task performed an external action (send, submit) in [app]: This App will no longer have an upper limit on the number of screens for the remaining time. */
    @Synchronized
    fun outwardDone(app: String) {
        if (random != null) outward += app
    }

    /** The user answered the question (answered the question and handed over the takeover): The number of screens for each App is recalculated. */
    @Synchronized
    fun userAnswered() = screens.clear()

    private fun limitsFor(tempo: AppTempo) = if (tempo == AppTempo.CAREFUL) careful else limits

    companion object {
        /** Never wait. */
        val Off = AppPacing(null)

        /** Like the rhythm of a person operating step by step in App; [random] can be replaced with a fixed seed (test). */
        fun human(random: Random = Random.Default, limits: Limits = Limits(), careful: Limits = Limits.CAREFUL) =
            AppPacing(random, limits, careful)
    }
}
