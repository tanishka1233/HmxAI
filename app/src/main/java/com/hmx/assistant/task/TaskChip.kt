package com.hmx.assistant.task

import com.hmx.assistant.R
import com.hmx.assistant.core.agent.TaskStage
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.assembly.knownTools
import com.hmx.assistant.core.run.RunOrigin
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.ui.ToolLabels

private val tools by lazy { knownTools() }
private val labels by lazy { ToolLabels(tools) }

/** When it is collapsed, the items that need to be processed by the user are displayed first, and the current major stage is displayed when it is running. */
internal fun taskChip(origin: RunOrigin, state: TaskState, stage: TaskStage? = null): String? {
    if (origin != RunOrigin.Ui) return null
    val label = when (state) {
        is TaskState.WaitingConfirmation -> R.string.chat_wait_approval
        is TaskState.WaitingInput -> R.string.chat_wait_answer
        is TaskState.WaitingTakeover -> R.string.chip_take_over
        is TaskState.Held -> when {
            state.reason.queued -> return null
            // Waiting for the phone seat to still be working: same as running
            state.reason.waitingSeat -> return stage?.compact ?: tr(R.string.task_running)
            state.reason == TaskGate.LOCKED -> R.string.task_wait_unlock
            state.reason.needsYou -> R.string.screens_needs_you
            else -> R.string.chat_paused
        }
        TaskState.Idle, is TaskState.Terminal -> return null
        is TaskState.Running -> return stage?.compact ?: tr(
            if (state.step <= 1) R.string.runtime_preparing else R.string.task_running)
    }
    return tr(label)
}

/** When there is no narration, you can expand the card to understand the current action; when waiting for the model, the tool name from the previous step will not be used. */
internal fun chipDetail(state: TaskState.Running, stage: TaskStage? = null): String {
    if (stage != null) return "${stage.ordinal} · ${stage.detail}"
    val tool = state.tool
    return when {
        state.progress != null || state.step == 0 -> TaskService.describe(state).second
        tool == null -> tr(R.string.chip_thinking)
        else -> tr(R.string.task_step_note, state.step, state.narration?.takeIf { it.isNotBlank() }
            ?: state.reason?.takeIf { it.isNotBlank() } ?: tools[tool]?.let { labels.label(tool) } ?: tr(R.string.task_running))
    }
}
