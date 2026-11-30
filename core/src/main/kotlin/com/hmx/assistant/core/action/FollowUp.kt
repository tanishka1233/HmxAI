package com.hmx.assistant.core.action

import com.hmx.assistant.core.safety.gate.ConfirmationRequest
import com.hmx.assistant.core.safety.guard.GuardVerdict
import com.hmx.assistant.core.tool.ToolExecution
import kotlinx.serialization.json.JsonObject

/** There are several places that the caller inserts into the execution entry (only for model single-stepping): waiting for the user's ending, and final processing before handing it over to the model. */
interface FollowUp {
    /** After execution and before guard verification: wait for the user's ending (confirmation, questioning, takeover) to change to the final result; returning null means the task is cancelled. */
    suspend fun resolve(exec: ToolExecution): ToolExecution? = exec

    /** After guard checking and before recording: return the final result and the content handed to the model (also recorded in the running record). */
    suspend fun present(exec: ToolExecution, verdicts: List<GuardVerdict>): Presented = Presented(exec, exec.content)

    /** Stopped by the confirmation level: after the instructions are handed over to the model, but before being recorded in the running record. */
    fun refused(content: JsonObject) {}

    /**
     * Not on the screen, the tool declares the step to ask ([request] is a declaration for the user to see): ask the user on the spot and return the user's decision (when agreeing, ok is true,
     * Agree has been recorded in the confirmation level); no salary is required null (this step will not be done).
     */
    suspend fun approve(request: ConfirmationRequest): ToolExecution? = null

    companion object {
        val NONE = object : FollowUp {}
    }
}

data class Presented(val exec: ToolExecution, val content: JsonObject)
