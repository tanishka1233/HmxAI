package com.hmx.assistant.core.run

import com.hmx.assistant.core.action.ConfirmChoice
import com.hmx.assistant.core.agent.Turn

@JvmInline value class RunId(val value: String) {
    init { require(value.isNotBlank()) }
    override fun toString(): String = value
}

/** Immutable opening information for one run. Subsequent steps will include capabilities, resource budgets, and approval snapshots. */
data class RunSpec(
    val id: RunId,
    val goal: String,
    val threadId: String,
    val priorTurns: List<Turn> = emptyList(),
    val provenance: RunProvenance = RunProvenance(),
    /** null represents default capabilities; sub-Run can give strict subsets. */
    val capabilities: Set<String>? = null,
    /** The condition check Run only allows reading; the exception is web navigation as a preparatory action to obtain the read object. */
    val readOnly: Boolean = false,
    val parent: RunId? = null,
    val stepBudget: Int? = null,
    /** Reported Token budget shared by main loop, bypass calls, and subtasks; null no limit. */
    val tokenBudget: Long? = null,
    /** For subtasks dispatched in parallel from the same batch, the host allocates stateful resources to them separately. */
    val parallelChild: Boolean = false,
    val preauthorizedCallNumber: String? = null,
) {
    init {
        require(goal.isNotBlank() && threadId.isNotBlank())
        require(tokenBudget == null || tokenBudget > 0)
    }
}

/** Input is given to the run from this session. Cancel the control channel and will not wait in the interrupt queue. */
sealed interface RunInput {
    /**
     * The interjection is a supplement: Cancel the model request that is still waiting, and ask again after the existing history (retain all the ones that have been done); the tool being executed is completed as usual, and the results are recorded.
     * The wait ends early without losing anything after removal (see [waitOrSteer]).
     */
    data class Steer(val messageId: String, val text: String) : RunInput
    /** Take the same path as [Steer] (the name of the old entrance). */
    data class Redirect(val messageId: String, val text: String) : RunInput
    data class Answer(val text: String, val askId: String? = null) : RunInput
    data class Confirm(val choice: ConfirmChoice, val askId: String? = null) : RunInput
    data class HandBack(val result: com.hmx.assistant.core.tool.HandBack, val askId: String? = null) : RunInput
    data object Cancel : RunInput
}

enum class InputReceipt { Accepted, NoPendingInteraction, NextTask, Closed }

sealed interface RunPhase {
    data object Queued : RunPhase
    data object Preparing : RunPhase
    data object Running : RunPhase
    data class WaitingUser(val askId: String? = null) : RunPhase
    data class Parked(val askId: String) : RunPhase
    data class Paused(val reason: String) : RunPhase
    data object Finishing : RunPhase
    data object Aftercare : RunPhase
    data object Ended : RunPhase
    data object Interrupted : RunPhase
}
