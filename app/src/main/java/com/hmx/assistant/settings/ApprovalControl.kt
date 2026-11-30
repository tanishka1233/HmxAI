package com.hmx.assistant.settings

import com.hmx.assistant.core.action.ApprovalSettings
import com.hmx.assistant.core.safety.gate.ConfirmationGate

/**
 * A task's own approval setting: whether it is autonomous or not is determined globally when starting work, and then changes with the "autonomous mode" in the developer options ([set]).
 * When asking, you only ask for payment first; when you are independent, you don’t even ask for payment.
 */
class RunApproval(startAutonomous: Boolean) : ApprovalSettings {
    /** It is autonomous when starting work: there is no confirmation level for this task, and it does not give request_confirmation; it turns off autonomy midway and leaves it to the next task. */
    val startedAutonomous: Boolean = startAutonomous
    @Volatile private var auto = startAutonomous

    override fun autonomous(): Boolean = auto

    fun set(autonomous: Boolean) {
        auto = autonomous
    }

    /** The payment confirmation level used by this task (and its subtasks) is only available upon request when starting work, and it is a new one each time. */
    fun gate(): ConfirmationGate? = if (startedAutonomous) null else ConfirmationGate()
}

/**
 * Query / Autonomy is a global switch, exists [ApprovalStore.autonomous], default query. Get your own copy when each task starts ([start]);
 * Change the switch ([setAutonomous]): Save it to manage future tasks, and change the task you are running (from inquiry to autonomy, and you will no longer ask for payment from the next step).
 */
class ApprovalControl(private val store: ApprovalStore) {
    private val runs = mutableSetOf<RunApproval>()

    /**
     * [alwaysAsk] Tasks for [true will start by asking regardless of the switch, and will not change with the switch. Two types:
     * - Tasks handed over by the computer through MCP: the payment step is never done in this type of task (the review will reject all requests initiated by non-mobile phones), and there is no way for the remote end to let it go.
     * - Tasks with notification reminders in the conversation (see [com.hmx.assistant.core.agent.NoticeTurn]): If the conversation contains words written by others, the user will still be asked for payment first.
     */
    @Synchronized fun start(alwaysAsk: Boolean = false): RunApproval =
        if (alwaysAsk) RunApproval(false) else RunApproval(store.autonomous.value).also { runs += it }

    @Synchronized fun end(run: RunApproval) {
        runs -= run
    }

    @Synchronized fun setAutonomous(on: Boolean) {
        store.setAutonomous(on)
        runs.forEach { it.set(on) }
    }
}
