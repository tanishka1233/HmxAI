package com.hmx.assistant.core.frontdesk

import com.hmx.assistant.core.agent.TaskState
import kotlinx.coroutines.flow.StateFlow

/** There are several things that the front desk can do for background tasks; the task number is the sub-session number of this task. */
interface DeskTaskPort {
    /** Send a new task: [words] is the user's original words, [note] is the instructions provided by the front desk (the two are handed over to the backend separately), hung under [parentConversation]. */
    fun dispatch(words: String, note: String, parentConversation: String): DispatchOutcome

    /**
     * To send a new task with a file (a sentence sent by the user with an attachment in the input box): first open a sub-session (hang under [parentConversation],
     * [prepare] puts the file into the child session's workspace and gives the original words handed to the background (the user's words are followed by the file line); it returns null (the file was not put in)
     * Or delete the sub-session and not send it when an error occurs. No explanation: This sentence does not go through the front-end model. Ports with files returning Failed are not supported.
     */
    suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome =
        DispatchOutcome.Failed("files_unsupported")

    /** The status of this task; null when this number is not recognized. */
    fun state(taskId: String): StateFlow<TaskState>?

    /**
     * Run [runKey] Is the task that this port is following running? If so, give the task number. Run a task later in a subsession
     * Does not count; the port is null regardless of runtime.
     */
    fun followedTaskOf(runKey: String): String? = null

    /** The number (from 1) when it is still in the start queue; it is null when it has already started or is unknown. */
    fun queuePosition(taskId: String): Int?

    /** Add a user's message to the task being done; if it is not accepted, return false. */
    fun steer(taskId: String, words: String): Boolean

    /** Answer the question the task is asking; return false if the task is not waiting for an answer. */
    fun answer(taskId: String, words: String): Boolean

    /** Cancel the task; return false when it has been completed or is not recognized. */
    fun cancel(taskId: String): Boolean
}

/** The result of order dispatch: started, placed at the back ([position] starting from 1), or not dispatched. */
sealed interface DispatchOutcome {
    data class Started(val taskId: String) : DispatchOutcome
    data class Queued(val taskId: String, val position: Int) : DispatchOutcome
    data class Failed(val reason: String) : DispatchOutcome
}
