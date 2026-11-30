package com.hmx.assistant.core.agent

import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.prompt.Feedback
import com.hmx.assistant.core.tool.Verb

/** A reminder sent to the model in a loop: source tag and text (context wrapped by [ContextBuilder.notice]. */
internal data class Notice(val source: String, val text: String)

/** A snapshot of the round strategy: the number of steps and the upper limit of the number of steps. */
internal data class TurnSnapshot(val step: Int, val maxSteps: Int)

/** The same rule as the basic prompt words: the desired result cannot be achieved if the function, item or value to be used is missing; only when asking "Is there any", the search of App clearly states that there is no, which is the answer. */
internal val ANSWER_OR_FAILURE: String get() = Feedback["answer_or_failure"]

/** Why is it forbidden to continue the operation and only give the last chance to finish. */
internal enum class Closeout { StepLimit, Completed, NoNewData }

/**
 * Round strategy: Should we remind you at the beginning of each step (self-check midway), remind or end when the reply is empty (or truncated by the output limit), how to remind when the check is not correct,
 * What to say and what tools to give in the last round after the number of steps is used up. Pure functions only look at what is passed in.
 * The reply without the call itself is the answer and is not ignored here; only the empty reply will be reminded, and only once.
 */
internal object TurnPolicy {
    /** Self-examination midway: remind once when these ratios are used for steps, and give up after searching them all. Tasks with too few steps will not be reminded. */
    private val PROGRESS_CHECKS = listOf(0.5, 0.75)
    private const val PROGRESS_CHECK_MIN_STEPS = 10
    /** In the last round after the number of steps is used up, only this tool is given up, and the answer is written in text. */
    val FINAL_VERBS = setOf(Verb.EndNotDone)

    /** This step adds a reminder before sending it to the model; there is no null. */
    fun beforeStep(s: TurnSnapshot): Notice? {
        if (s.maxSteps < PROGRESS_CHECK_MIN_STEPS) return null
        val used = s.step - 1
        if (PROGRESS_CHECKS.none { (s.maxSteps * it).toInt() == used }) return null
        return Notice(Feedback["progress_source"],
            Feedback.format("progress_check", "used" to used, "max" to s.maxSteps, "answer_or_failure" to ANSWER_OR_FAILURE))
    }

    /**
     * There are no calls and no words in the reply ([truncated]: the words are truncated by the output upper limit, not a complete answer). [already] is true to indicate that this reply has just been reminded once:
     * No more reminders this time, return to null, and the task ends.
     */
    fun afterEmpty(already: Boolean, truncated: Boolean): Notice? =
        if (already) null else Notice(Feedback["nudge_source"], Feedback[if (truncated) "truncated_reply" else "empty_reply"])

    /**
     * Reminder when the answer is not correct in the check and returned once: [gaps] are the few places that cannot be found in the materials I read, and [objections] are the reasons why the verification model was not completed. Let’s talk about them separately.
     */
    fun unconfirmed(gaps: List<String>, objections: List<String> = emptyList()): Notice {
        val findings = listOfNotNull(
            gaps.takeIf { it.isNotEmpty() }?.let { Feedback.format("unconfirmed_gaps", "items" to it.joinToString("\n") { g -> "- $g" }) },
            objections.takeIf { it.isNotEmpty() }?.let { Feedback.format("unconfirmed_objection", "reasons" to it.joinToString("\n") { o -> "- $o" }) },
        ).joinToString("\n")
        return Notice(Feedback["unconfirmed_source"], Feedback.format("unconfirmed_nudge", "findings" to findings))
    }

    /** The text of the answer is not in the language of the user's sentence ([m] is the language family on both sides, see [ReplyLanguage]): return it once and rewrite the entire paragraph into the user's language. */
    fun language(m: ReplyLanguage.Mismatch): Notice =
        Notice(Feedback["language_source"], Feedback.format("language_nudge", "answer" to m.answer.display, "user" to m.user.display))

    /** The call to [tool] is missing from the reply text (see [LeakedToolCall]): return it once, call it again through the tool interface, or answer with text. */
    fun leakedToolCall(tool: String): Notice =
        Notice(Feedback["leaked_call_source"], Feedback.format("leaked_call_nudge", "tool" to tool))

    /** The user agrees or answers ([what]), but then does nothing and needs to submit an answer: remind him to do it once, or explain clearly why he didn't do it. */
    fun followUp(what: String): Notice = Notice(Feedback["followup_source"], Feedback.format("followup_nudge", "what" to what))

    /** Reminder after running out of steps and before the last round. */
    fun finalTurn(): Notice = Notice(Feedback["final_source"], Feedback["final_turn"])

    /** Closing after completion or continuous absence of new data: No operational tools are given, but results can still be handed over or partially completed truthfully reported. */
    fun closeout(reason: Closeout, progress: RunProgress.Task? = null): Notice {
        val confirmed = progress?.display?.takeIf { it.isNotBlank() }?.let { "\nLatest confirmed progress: $it" }.orEmpty()
        return when (reason) {
            Closeout.StepLimit -> finalTurn()
            Closeout.Completed -> Notice(Feedback["closeout_source"], Feedback.format("completed_closeout", "progress" to confirmed))
            Closeout.NoNewData -> Notice(Feedback["closeout_source"],
                Feedback.format("no_new_data_closeout", "count" to NewDataTracker.LIMIT, "progress" to confirmed))
        }
    }

    /** The tools given to the model in the last round: give up; answer directly in words after finishing. */
    fun finalTools(specs: List<ToolSpec>, verbOf: (String) -> Verb?): List<ToolSpec> = specs.filter { verbOf(it.name) in FINAL_VERBS }
}
