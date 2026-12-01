package com.hmx.assistant.core.agent

import com.hmx.assistant.core.safety.gate.ConfirmationRequest
import com.hmx.assistant.core.safety.verify.AnswerSource

/** Numbered in order of first round list (starting from 1); only include targets that the model has confirmed with evidence. */
data class GoalChecklist(val items: List<String>, val confirmed: Set<Int>, val stale: Boolean)

/** The progress of completing several steps at once without going through the model, and task cards and notifications will indicate what is being done accordingly. */
sealed interface RunProgress {
    /** Follow the memorized route, currently doing step [step]/[total]. */
    data class Replay(val step: Int, val total: Int) : RunProgress
    /** Execute [steps] steps (do_steps) given by the model at a time. */
    data class Batch(val steps: Int) : RunProgress
    /** The main model returns the number of tasks/boundary progress with the work; [name] and [boundary] have been written in the user language. */
    data class Task(val name: String, val done: Int?, val total: Int?, val boundary: String?, val goals: GoalChecklist? = null) : RunProgress {
        val display: String get() = listOfNotNull(
            name.ifBlank { null },
            done?.let { d -> total?.let { "$d/$it" } ?: d.toString() },
            boundary?.ifBlank { null },
        ).joinToString(" · ")
    }
    /**
     * Another task is using [app](the name shown in the UI), stop this step and wait for it to release (the model will wait when App is opened).
     * It's just waiting for other tasks and doesn't require the user to do anything: it's still considered work on the interface, not "requiring you to handle it".
     */
    data class WaitingForApp(val app: String) : RunProgress
}

sealed interface TaskState {
    /** There are several types of endings: answered, failed, and canceled. */
    sealed interface Terminal : TaskState
    /** It hasn't started running yet. */
    data object Idle : TaskState
    /**
     * [note] is the most recent sentence in the model. If there is no sentence, it is the name of the most recently called tool.
     * [tool] is the tool to be called in this step; if it is empty, it means that this step is still waiting for the model to reply (at this time [note] is still from the previous step).
     * [progress] If it is not empty, this step will be performed in several consecutive steps (playback route, batch execution) without going through the model.
     * [reason] is the intention written by the model for this call (reason in the call parameters); when not written, it is null.
     * [narration] is what the model writes along with this call (a progress description, not an answer); use it first in the interface "What are you doing", and then use [reason].
     * [preview] is the visible text that the current model request has flowed out. It has not yet been confirmed whether it is the final reply or tool progress.
     * [mcpConnector] is the external MCP connector being called at the moment (the name in the configuration); it is only non-null while the call is in progress.
     */
    data class Running(
        val step: Int, val note: String, val tool: String? = null, val progress: RunProgress? = null, val reason: String? = null,
        val narration: String? = null,
        val preview: String? = null,
        val mcpConnector: String? = null,
    ) : TaskState
    /** The preconditions of a capability are not met at this moment, so stop here and wait (see [GateReason]); resume after the conditions are met or the user clicks Continue Running. */
    data class Held(val reason: GateReason) : TaskState
    /** When paying [item]/[[amount]/[address] are listed separately on the takeover card; use [AgentLoop.resumeAfterTakeover] to hand back the ending. */
    data class WaitingTakeover(
        val reason: String, val message: String,
        val item: String? = null, val amount: String? = null, val address: String? = null,
    ) : TaskState
    data class WaitingInput(val prompt: String, val options: List<String>? = null) : TaskState
    /**
     * Wait for the user to agree to an operation that costs money (can only agree this time); answer with [AgentLoop.answerConfirmation], wait until answer, cancel or timeout (press Disagree when timeout).
     */
    data class WaitingConfirmation(val request: ConfirmationRequest) : TaskState
    /**
     * The response of a model call without a tool is [answer](shown to the user as-is). There are three results for verification:
     * [reviewed] is false and nothing has been checked (there are no checkable values in chats and answers, and there is no request to check the model). At this time, [verified] is also false, and the interface is not marked;
     * When it has been verified and everything matches, [verified] is true; when it has been verified but failed to be verified, [verified] is false, and [note] is the reason.
     * [unconfirmed] are the items that are still not correct after returning them once (the answers are still handed over, and these items are marked as unconfirmed).
     * [sources] are the reads that the code finds from the evidence ledger that support the answer (the model does not write the basis).
     * To learn things (experience routes, personal skills, App knowledge), see the judged ending. If you do not check here, see [LearnGate].
     */
    data class Succeeded(
        val answer: String, val verified: Boolean = true, val note: String? = null,
        val sources: List<AnswerSource> = emptyList(), val unconfirmed: List<String> = emptyList(),
        val reviewed: Boolean = true,
    ) : Terminal {
        /** Checked but failed to verify (marked on the interface, recorded as unverified in the comments). */
        val doubtful: Boolean get() = reviewed && !verified
    }
    /** [kind] is given by the code that generated the failure itself, not guessed from the [reason] text. */
    data class Failed(val reason: String, val kind: FailKind, val code: FailureCode? = null) : Terminal
    data object Cancelled : Terminal
}

/**
 * Why stop and wait: It depends on the ability to give this precondition (the core does not know what it is specifically). [code] is the name of the state event in the running record,
 * [why] is a description for the user (can be empty). When [resumable] is true, the user can click "Continue", otherwise it will automatically continue after the conditions are met.
 * When [needsYou] is true, the user needs to move their hands on the phone before continuing (the interface counts as "asking you to handle it", not just waiting for conditions).
 * [ref] is the conversation you want to jump to after clicking this reason (currently it is only used for waiting for a seat: which conversation you are waiting for is on your mobile phone); if not, it will not jump.
 */
data class GateReason(val code: String, val why: String = "", val resumable: Boolean = false, val needsYou: Boolean = false, val ref: String? = null) {
    /** It has not started yet and is in the start queue (the parallelism is full and the same conversation already has a task): it will start automatically when it is your turn. Click "Continue" to prevent it from jumping in the queue. */
    val queued: Boolean get() = code == QUEUED

    /** If you have already started and are waiting for other tasks and use up your phone (the phone seat is full): it is still counted as working, not queued, and you do not need to handle it; it will automatically continue when it is your turn. */
    val waitingSeat: Boolean get() = code == WAITING_SEAT

    companion object {
        const val QUEUED = "queued"
        const val WAITING_SEAT = "waiting_seat"

        /** Queuing to start; [why] is the sentence shown to the user (for example, there are several tasks ahead). */
        fun queued(why: String) = GateReason(QUEUED, why)

        /** Waiting for the mobile phone seat; [why] Write who you are waiting for, [ref] is the conversation. */
        fun waitingSeat(why: String, ref: String?) = GateReason(WAITING_SEAT, why, ref = ref)
    }
}

/** The failure reason generated by the program is used for the interface to select the corresponding localization copy. */
enum class FailureCode { ModelRateLimited }

/** The source of task failure. */
enum class FailKind {
    /** Agent calls end_not_done, which honestly cannot be done. */
    GaveUp,
    /** An error occurs when the model is called, an exception is returned, or the operation is stopped but no result is given. */
    Model,
    /** Operation protection is triggered and safety stops. */
    Guard,
    StepLimit,
    /** The Token budget per task or per provider has been exhausted; no more closure requests will be sent. */
    TokenLimit,
    /** The scheduled task ran beyond the maximum running time in the settings and stopped; just like running out of budget, it does not mean that the method is not working. */
    TimeLimit,
    /** The operating environment is not satisfactory or there is an error (mobile phone operation assistant, accessibility, no model, virtual screen disconnection, etc.). */
    Environment,
    /**
     * It has been accepted, and the task service or process that performed it disappeared halfway (stopped by the system, the process was killed).
     * Scoring and running environment errors do not count as Agent's fault; learning something or trying out skills does not count as failure (only [GaveUp] and [StepLimit] count.
     */
    Interrupted,
}

