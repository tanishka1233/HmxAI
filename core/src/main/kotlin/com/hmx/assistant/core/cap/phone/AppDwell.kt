package com.hmx.assistant.core.cap.phone

import com.hmx.assistant.core.screen.uistate.DwellInterrupted
import com.hmx.assistant.core.screen.uistate.IdleScroll
import com.hmx.assistant.core.screen.uistate.PageLimitReached
import com.hmx.assistant.core.run.waitOrSteer
import com.hmx.assistant.core.screen.uistate.ScreenPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/**
 * In a task, press [AppPacing] to stay in App: write down each action to change the screen ([after]), and make up for the insufficient time before the next one ([before]).
 * [tempo] Give the actual rhythm of this App according to the package name ([AppTempo]; "fast" App do not remember or wait), [capped] say what App limit the browsing speed (counting screens, subject to upper limit).
 * When [idle] is given, the range allows this time, and the caller hands over the screen port (the next action is not based on the position on the screen), gently roll a few times according to its arrangement while staying ([ScreenPort.idleScroll]).
 * Limit browsing speed App In this task, the screen change has reached the upper limit, [before] no longer wait, throw [PageLimitReached](same result as web pages: page_limit);
 * The user interrupts during the pause ([waitOrSteer]), and throws [DwellInterrupted]: The caller does not perform this action, and the part that is not paused will still be made up next time.
 */
internal class AppDwell(
    private val pacing: AppPacing,
    private val tempo: (String) -> AppTempo = { AppTempo.NORMAL },
    private val capped: (String) -> Boolean = { false },
    private val idle: IdleScroll? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    /** It stopped for a long time and rolled a few times during the stay. */
    class Dwelt(val waitMs: Long, val idleScrolls: Int)

    /** After staying there, roll it slightly and then call it (the position of the screen in the model's hand is no longer accurate). */
    var onIdleScroll: () -> Unit = {}

    private val tempos = HashMap<String?, AppTempo>()
    private val caps = HashMap<String, Boolean>()

    val paced: Boolean get() = pacing.paced

    /** An action to change the screen is completed in [app]: [newScreen] changes to a new screen, and the number of screens is counted when [counts] (see [AppPacing.noteAction]). */
    fun after(app: String?, newScreen: Boolean, counts: Boolean = newScreen) {
        if (!paced) return
        val t = tempoOf(app)
        if (t == AppTempo.FAST) return
        pacing.noteAction(app, clock(), newScreen, t, counts, app?.let(::cappedOf) ?: false)
    }

    /**
     * Before doing the next action of changing the screen in [app]: make up for it if it has not stopped enough. [textChars] is the number of words on the screen at this moment (press the new screen to add the reading time).
     * The "fast" App does not wait and does not look at the upper limit. When [gate], first check the upper limit of the number of screens, and then throw [PageLimitReached]. [port] When you give it, you can roll it gently a few times.
     */
    suspend fun before(app: String?, textChars: Int, gate: Boolean, port: ScreenPort? = null): Dwelt {
        if (!paced) return Dwelt(0, 0)
        if (tempoOf(app) == AppTempo.FAST) return Dwelt(0, 0)
        val cap = pacing.screenCap
        if (gate && app != null && cap != null && cappedOf(app) && pacing.capReached(app, true)) {
            throw PageLimitReached(app, pacing.screensIn(app), cap, PageLimitReached.Scope.APP_SCREENS)
        }
        val wait = pacing.waitBefore(clock(), textChars)
        if (wait <= 0) return Dwelt(0, 0)
        val plan = idle?.takeIf { port != null && pacing.idleAllowed() }
        val scrolls = if (plan != null) idleWait(port!!, plan, wait) else 0.also { pause(wait) }
        return Dwelt(wait, scrolls)
    }

    /** The user replied: The number of screens for each App will be recalculated. */
    fun userAnswered() = pacing.userAnswered()

    /** After the external action in [app] is completed; when [done](succeeded), this App no longer sets an upper limit on the number of screens. */
    fun outwardEnd(app: String, done: Boolean) {
        if (done) pacing.outwardDone(app)
    }

    /** Stop for [ms] milliseconds; stop when the user interrupts, throw [DwellInterrupted]. */
    private suspend fun pause(ms: Long) {
        waitOrSteer { sleep(ms) } ?: throw DwellInterrupted()
    }

    /** Stop for [wait] milliseconds, during which time press [plan] to scroll lightly a few times; if the port says it is inconvenient to scroll (pop-up box, input method, focus) at this time, it will stop scrolling. It is still enough. Go back and roll a few times. */
    private suspend fun idleWait(port: ScreenPort, plan: IdleScroll, wait: Long): Int {
        val start = clock()
        var done = 0
        for (step in plan.plan(wait)) {
            val left = step.atMs - (clock() - start)
            if (left > 0) pause(left)
            val ok = try { port.idleScroll(step.fraction) } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
            if (!ok) break
            done++
            onIdleScroll()
        }
        val rest = wait - (clock() - start)
        if (rest > 0) pause(rest)
        return done
    }

    private fun tempoOf(app: String?): AppTempo = if (app == null) AppTempo.NORMAL else synchronized(tempos) { tempos.getOrPut(app) { tempo(app) } }
    private fun cappedOf(app: String): Boolean = synchronized(caps) { caps.getOrPut(app) { capped(app) } }
}
