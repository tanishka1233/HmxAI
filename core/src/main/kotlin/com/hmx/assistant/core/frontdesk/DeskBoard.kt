package com.hmx.assistant.core.frontdesk

/** The task board at the front desk: List the tasks assigned in this conversation into a few lines, and put them into the context of the front desk for each round. The front desk will look at them and tell them, so there is no need to check them yourself. */
object DeskBoard {
    /** One line for each task: number, title, status (number in queue), progress; when there is no task, it is null. */
    fun render(views: List<DeskTaskView>): String? = views.takeIf { it.isNotEmpty() }?.joinToString("\n") { view ->
        val state = when (view.state) {
            DeskTaskPhase.Queued -> view.position?.let { "queued (position $it)" } ?: "queued"
            else -> word(view.state)
        }
        listOfNotNull("- task_id ${view.taskId}", view.title, state, progress(view)).joinToString(" · ")
    }

    /** List the most recent progress that you are working on and want you to handle (oldest ones first); for other statuses, only the current one is listed. */
    private fun progress(view: DeskTaskView): String? = when (view.state) {
        DeskTaskPhase.Running, DeskTaskPhase.NeedsYou -> view.recent.takeIf { it.isNotEmpty() }?.joinToString(" → ") ?: view.line
        else -> view.line
    }

    private fun word(phase: DeskTaskPhase): String = when (phase) {
        DeskTaskPhase.Running -> "running"
        DeskTaskPhase.Queued -> "queued"
        DeskTaskPhase.NeedsYou -> "needs_you"
        DeskTaskPhase.Done -> "done"
        DeskTaskPhase.Failed -> "failed"
        DeskTaskPhase.Cancelled -> "cancelled"
    }
}
