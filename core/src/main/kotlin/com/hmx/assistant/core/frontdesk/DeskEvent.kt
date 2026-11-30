package com.hmx.assistant.core.frontdesk

import com.hmx.assistant.core.agent.TaskState

/** A change in a background task that is worth the frontend knowing; [taskId] is the number of this task. */
sealed interface DeskEvent {
    val taskId: String

    /** Got started (including waiting in line for my turn). */
    data class Started(override val taskId: String) : DeskEvent
    /** Ranked at the back, [position] starts from 1, indicating how many items are ahead. */
    data class Queued(override val taskId: String, val position: Int) : DeskEvent
    /** A sentence of what is being done, stripped of detail and truncated. */
    data class Progress(override val taskId: String, val line: String) : DeskEvent
    /** The task asks the user a question, and when [options] is non-empty, there are several options available. */
    data class NeedsAnswer(override val taskId: String, val prompt: String, val options: List<String>?) : DeskEvent
    /** The user is required to take action on the mobile phone (confirm, accept, and meet prerequisites). */
    data class NeedsAction(override val taskId: String, val kind: ActionKind) : DeskEvent
    /** The backend has finished and given the answer. [answer] is the complete original text (give it to the model and cut it into [DESK_RESULT_MAX_CHARS] when reading it out. */
    data class Succeeded(override val taskId: String, val answer: String) : DeskEvent
    data class Failed(override val taskId: String, val reason: String) : DeskEvent
    data class Cancelled(override val taskId: String) : DeskEvent
}

/** Several types of actions that require users to take action: agree to an irreversible operation, take over the phone, and let the prerequisites be met. */
enum class ActionKind { Confirm, Takeover, Prerequisite }

object DeskEvents {
    /**
     * Classify the task status change from [previous] to [next] as a foreground event; if there is no change, or this change does not need to be known by the front desk, it is null.
     * [previous] to null means seeing this task for the first time. Queuing is not judged from the status: the ranking is only known when initiating, and is given by the initiator [DeskEvent.Queued].
     */
    fun classify(taskId: String, previous: TaskState?, next: TaskState): DeskEvent? {
        if (previous == next) return null
        return when (next) {
            TaskState.Idle -> null
            is TaskState.Running -> when {
                previous == null || previous == TaskState.Idle || (previous is TaskState.Held && previous.reason.queued) ->
                    DeskEvent.Started(taskId)
                previous is TaskState.Running -> progressLine(previous.narration, next.narration)?.let { DeskEvent.Progress(taskId, it) }
                else -> null
            }
            is TaskState.WaitingInput -> DeskEvent.NeedsAnswer(taskId, next.prompt, next.options)
            is TaskState.WaitingConfirmation -> DeskEvent.NeedsAction(taskId, ActionKind.Confirm)
            is TaskState.WaitingTakeover -> DeskEvent.NeedsAction(taskId, ActionKind.Takeover)
            is TaskState.Held -> if (next.reason.needsYou) DeskEvent.NeedsAction(taskId, ActionKind.Prerequisite) else null
            is TaskState.Succeeded -> DeskEvent.Succeeded(taskId, next.answer)
            is TaskState.Failed -> DeskEvent.Failed(taskId, next.reason)
            TaskState.Cancelled -> DeskEvent.Cancelled(taskId)
        }
    }

    /** The progress description is considered new only if it contains words after cleaning and is different from the previous sentence after cleaning (only the coordinates and details in quotation marks are different). */
    private fun progressLine(before: String?, after: String?): String? {
        val line = deskLine(after) ?: return null
        return line.takeIf { it != deskLine(before) }
    }
}
