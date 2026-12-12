package com.hmx.assistant.core.agent

import kotlinx.serialization.json.JsonObject

/**
 * Run-wide repetition detector (R23).
 *
 * Per-tool guards already catch one tool looping in place. This detector works one level up:
 * calls with the same tool, the same arguments and the same screen, counted across the whole
 * run. Repeated identical calls that are interleaved with other calls are therefore caught as
 * well, not only a run of back-to-back retries.
 *
 * The detector nudges once per signature (a recovery prompt for the model) and then stops the
 * run. A call that reported a visible change clears the counts, so legitimate repeated actions
 * such as tapping "next page" are never counted as a loop.
 *
 * Calls whose effect cannot be observed (a successful web script poll, a repeated screen read)
 * are not counted: repeating them is how the model waits for the screen to settle. Failed calls
 * and calls the port judged as having no effect are counted, which is where wasted steps live.
 * Callers only feed calls that no per-tool guard is already tracking, so a sandbox or no-progress
 * stop keeps its own, more specific message; this detector is the run-wide backstop.
 */
internal class RepeatLoopDetector(
    private val nudgeAt: Int = NUDGE_AT,
    private val stopAt: Int = STOP_AT,
) {
    sealed interface Effect {
        data object None : Effect
        data class Nudge(val tool: String, val repeats: Int, val text: String) : Effect
        data class Stop(val tool: String, val repeats: Int) : Effect
    }

    /** Occurrences of each signature in this run, oldest first. */
    private val counts = LinkedHashMap<String, Int>()
    /** Signatures that already produced a nudge, so each one is nudged at most once. */
    private val nudged = HashSet<String>()
    private var stopped = false

    /** True after [Effect.Stop]; the caller must finish the task. */
    val fatal: Boolean get() = stopped
    /** Tool and count of the stop, when [fatal] is true. */
    var stoppedTool: String? = null
        private set
    var stoppedRepeats: Int = 0
        private set

    /**
     * [screen] identifies the current screen (a fingerprint of the element list when the port
     * gives one, otherwise the place). [changed] is the port's own verdict; true means state
     * moved and the repetition is broken. [failed] marks a call that reported an error.
     */
    fun visit(tool: String, args: JsonObject, screen: String?, changed: Boolean?, failed: Boolean = false): Effect {
        if (stopped) return Effect.None
        // The port proved that the screen moved: whatever was repeating is no longer the state.
        if (changed == true) {
            counts.clear()
            return Effect.None
        }
        // No effect signal and no error: the call may have been a poll or a read. Counting it
        // would abort a model that is legitimately waiting.
        if (changed == null && !failed) return Effect.None
        val key = signatureOf(tool, args, screen)
        val repeats = (counts[key] ?: 0) + 1
        counts[key] = repeats
        // Keep the map bounded on very long runs.
        while (counts.size > MAX_SIGNATURES) counts.remove(counts.keys.first())
        return when {
            repeats >= stopAt -> {
                stopped = true
                stoppedTool = tool
                stoppedRepeats = repeats
                Effect.Stop(tool, repeats)
            }
            repeats >= nudgeAt && nudged.add(key) -> Effect.Nudge(tool, repeats, advice(tool, repeats))
            else -> Effect.None
        }
    }

    /**
     * A per-tool guard is now tracking this call. Its stop is more specific (it can name the
     * screen fingerprint, failure count or sandbox command), so the run-wide count for this
     * signature is dropped and the guard owns the reminder and the stop from here on.
     */
    fun forget(tool: String, args: JsonObject, screen: String?) {
        val key = signatureOf(tool, args, screen)
        counts.remove(key)
        nudged.remove(key)
    }

    /** The screen moved: counts from the previous state no longer describe a loop. */
    fun moved() {
        counts.clear()
        nudged.clear()
    }

    fun reset() {
        moved()
        stopped = false
        stoppedTool = null
        stoppedRepeats = 0
    }

    private fun advice(tool: String, count: Int): String =
        "Loop detected: \"$tool\" ran $count times with the same arguments on the same screen and nothing changed. " +
            "Stop repeating it. Re-read the screen, choose a different control or approach, or tell the user what is blocking you."

    private fun signatureOf(tool: String, args: JsonObject, screen: String?): String {
        val stable = args.filterKeys { it !in VOLATILE_ARGS }.toSortedMap().toString()
        return "$tool|$stable|${screen ?: "-"}"
    }

    companion object {
        /** Nudge the model after this many identical occurrences. */
        const val NUDGE_AT = 3
        /** Stop the task after this many identical occurrences. */
        const val STOP_AT = 5
        /** Upper bound on remembered signatures in one run. */
        const val MAX_SIGNATURES = 128
        /** Parameters that describe the call rather than the action. */
        private val VOLATILE_ARGS = setOf("reason")
    }
}

/**
 * Identity of the screen a call ran on. The element list is the strongest signal; when the port
 * does not include it, the place (app or site) is the fallback. Null means unknown.
 */
internal fun screenKeyOf(elements: kotlinx.serialization.json.JsonArray?, place: String?): String? = when {
    elements != null -> "${place ?: "-"}:${elements.toString().hashCode()}"
    place != null -> place
    else -> null
}
