package com.hmx.assistant.core.learn.skills

import com.hmx.assistant.core.agent.FailKind
import com.hmx.assistant.core.agent.LearnGate
import com.hmx.assistant.core.agent.RunOutcome
import com.hmx.assistant.core.agent.TaskState

@Suppress("EnumEntryName")
/**
 * [verified]: It’s done ([LearnGate]), and the trial will be converted to official accordingly (the saved name will be used, and the old record will still be read);
 * [unverified]: The judgment was completed, but the verification failed; [unreviewed]: The judgment was not judged as the ending, which does not indicate whether the skill is working or not, and does not count when it is deactivated.
 */
enum class SkillResult { verified, unverified, failed, verifier_rejected, unreviewed }

/**
 * Skill prompt under the result card: "MAX Learned a skill:... · Take a look" ([draftId]),
 * "This skill has not been working recently, so I have to deactivate it, restore it, and delete it" ([suspended] is the skill name.
 */
data class SkillNote(val text: String, val draftId: String? = null, val suspended: String? = null)

/** Recent usage results and automatic deactivation of personal skills (deactivation if not working properly). */
object SkillOutcomes {
    const val KEEP = 5
    private const val WINDOW = 3
    private const val BAD_IN_WINDOW = 2
    /** Result card and verification returned: Following the skill but it was returned by verification, it was judged as verifier_rejected. */
    const val VERIFIER_REJECTED_MARK = "Verification failed"

    /**
     * Append results once and keep only the most recent [KEEP] times; may be disabled according to rules.
     * The trial and official use the same set of deactivation thresholds: it will only be deactivated when "it was checked and returned after following the instructions" or "it has not worked many times in the past few times".
     * Trying out a skill once [SkillResult.failed] no longer directly deactivates it - a failure may be a problem elsewhere in the mission (running out of steps, giving up),
     * This does not mean that the skill itself is ineffective. If you deactivate it by mistake, "Failed" will be assigned to a skill that has never been used (see #569).
     */
    fun record(s: PersonalSkill, r: SkillResult, followed: Boolean): PersonalSkill {
        val outcomes = (s.outcomes + r.name).takeLast(KEEP)
        val suspend = shouldSuspend(outcomes, followed && r == SkillResult.verifier_rejected)
        return s.copy(
            outcomes = outcomes,
            status = when {
                s.status == SkillStatus.trial && r == SkillResult.verified -> SkillStatus.active
                suspend -> SkillStatus.suspended
                else -> s.status
            },
        )
    }

    /** Two of the last three times (those that have not been verified are not counted) were not verified, or this time they were returned after verification. */
    fun shouldSuspend(all: List<String>, lastFollowedRejected: Boolean): Boolean {
        val outcomes = all.filter { it != SkillResult.unreviewed.name }
        return lastFollowedRejected || outcomes.takeLast(WINDOW).count { it != SkillResult.verified.name } >= BAD_IN_WINDOW
    }

    /**
     * The result corresponding to the task ending; cancellation will not be recorded (null). [outcome] is the ending after handing over the answer ([RunOutcome]):
     * If you answer truthfully and say that you didn't succeed, or only partially completed it, it will count as failed; if you didn't answer, it doesn't mean whether the skill worked or not, and it will count as unreviewed;
     * If it is completed, it will be counted as [LearnGate] verified (it will be counted if you did not run the verification), if it was passed but failed, it will be counted as unverified;
     * The only failures include giving up, running out of steps failed, model errors, environment problems, operation protection stop, process interruption, Token running out of budget unreviewed.
     */
    fun resultOf(end: TaskState, outcome: RunOutcome): SkillResult? = when (end) {
        is TaskState.Succeeded -> when {
            outcome == RunOutcome.Partial || outcome == RunOutcome.NotPossible -> SkillResult.failed
            // After being returned once, there are still things that are not correct: even if you follow the skills and fail to do it correctly, it is the same as when it was returned by verification before (it is judged that it is not judged)
            end.unconfirmed.isNotEmpty() -> SkillResult.verifier_rejected
            outcome == RunOutcome.Unknown -> SkillResult.unreviewed
            LearnGate.done(end, outcome) -> SkillResult.verified
            else -> SkillResult.unverified
        }
        is TaskState.Failed -> when {
            VERIFIER_REJECTED_MARK in end.reason -> SkillResult.verifier_rejected
            end.kind == FailKind.GaveUp || end.kind == FailKind.StepLimit -> SkillResult.failed
            // Model error, running environment problem, operation protection stop, process interruption, Token budget or scheduled task running time is used up: it has nothing to do with whether following the instructions works (#569)
            else -> SkillResult.unreviewed
        }
        else -> null
    }
}
