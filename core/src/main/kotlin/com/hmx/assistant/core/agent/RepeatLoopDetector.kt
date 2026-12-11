package com.hmx.assistant.core.agent

import kotlinx.serialization.json.JsonObject

/**
 * Run-wide repetition detector (R23).
 *
 * Per-tool guards already catch one tool looping in place. This detector works one level up:
 * the same call, with the same arguments, on the same screen, repeated without the screen
 * changing. It covers single steps and `do_steps` sub-steps, where retrying "open -> back ->
 * open" otherwise burns the step budget.
 *
 * The detector nudges once (a recovery prompt for the model) and then stops the run. A call
 * that reported a visible change resets the counter, so legitimate repeated actions such as
 * tapping "next page" are never counted as a loop.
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

    private var signature: String? = null
    private var repeats = 0
    private var nudged = false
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
     * moved and the repetition is broken.
     */
    fun visit(tool: String, args: JsonObject, screen: String?, changed: Boolean?): Effect {
        if (stopped) return Effect.None
        val next = signatureOf(tool, args, screen)
        if (next != signature) {
            signature = next
            repeats = 0
            nudged = false
        }
        // The port proved that the screen moved: this was not a loop, start counting again.
        if (changed == true) {
            signature = null
            repeats = 0
            nudged = false
            return Effect.None
        }
        repeats++
        return when {
            repeats >= stopAt -> {
                stopped = true
                stoppedTool = tool
                stoppedRepeats = repeats
                Effect.Stop(tool, repeats)
            }
            repeats >= nudgeAt && !nudged -> {
                nudged = true
                Effect.Nudge(tool, repeats, advice(tool, repeats))
            }
            else -> Effect.None
        }
    }

    fun reset() {
        signature = null
        repeats = 0
        nudged = false
        stopped = false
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
