package com.hmx.assistant.core.agent

/**
 * The turn the front desk writes into the conversation (when chatting or calling goes to the front desk): If the front desk replies by itself, it is not the result of running out of a background task.
 * - [STATUS]: The user said something, and the front desk responded (maybe the order was dispatched conveniently, and the dispatched task was recorded in [Turn.deskTasks]);
 * - [REPORT_STATUS]: There are changes in background tasks, a report from the front desk (if there is no user).
 * Both are normal responses, not "not done yet"; they are responses from the front desk when handing over the model (see [Conversation.context]).
 */
object DeskTurn {
    const val STATUS = "desk"
    const val REPORT_STATUS = "desk_report"

    /** The [Turn.runId] prefix for the front round of the chat page: is only used to identify this round (the one on the interface matches the one saved), and there is no corresponding running record. */
    const val RUN_PREFIX = "desk:"

    fun isDesk(t: Turn): Boolean = t.status == STATUS || t.status == REPORT_STATUS

    /** The reason why the front desk did not come back this round and did not send the message successfully was noted down ([Turn.note]); those who responded normally were null. */
    fun failure(t: Turn): String? = t.note?.takeIf { t.status == STATUS }
}
