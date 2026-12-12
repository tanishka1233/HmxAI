package com.hmx.assistant.core.run.record

/**
 * A user-readable projection of one run's saved events (M6 observability), built only from
 * [RunEvent]s that were already redacted and truncated when written.
 *
 * This is a read model, not a second runtime: it never calls a model, never re-executes a tool and
 * never reads the network. It exists so a failed run can be explained by its own timeline instead
 * of raw logs.
 *
 * Privacy: only the fields that the run record already stores are copied. Prompts, keys, request
 * parameters and message bodies are not added here.
 */
data class RunTimeline(
    val runId: String,
    val goal: String,
    val startedAtMs: Long,
    val endedAtMs: Long? = null,
    val outcome: String? = null,
    val judged: String? = null,
    val entries: List<Entry> = emptyList(),
    val failure: Failure? = null,
) {
    /** What one point in the run did: a plan, a tool action/read, or a control gate. */
    enum class Kind { Plan, Action, Control }

    data class Entry(
        val step: Int,
        val atMs: Long,
        val kind: Kind,
        val label: String,
        val target: String? = null,
        val outcome: String? = null,
        val failed: Boolean = false,
        val durationMs: Long? = null,
    )

    /** Why a run stopped and what the user can do next. Only present for real failures, not for cancellation. */
    data class Failure(val kind: String?, val reason: String, val next: String)

    /** One line for a card or a log line; never includes credentials or request contents. */
    fun summary(): String = buildString {
        append(if (outcome == "failed" || outcome == "error") "Failed" else "Ended")
        outcome?.let { append(" (").append(it).append(')') }
        append(" after ").append(entries.maxOfOrNull { it.step } ?: 0).append(" steps")
        failure?.let { f ->
            append(": ").append(f.reason)
            f.kind?.let { append(" [").append(it).append(']') }
        }
    }

    companion object {
        private const val MAX_REASON = 300

        /**
         * [events] must be in the order they were written. [runId] is supplied by the caller because
         * old records may not carry it in every event.
         */
        fun of(runId: String, events: List<RunEvent>): RunTimeline {
            val callDurations = events.filterIsInstance<RunEvent.ToolResult>()
                .mapNotNull { e -> e.callId?.let { it to e } }
                .toMap()
            val entries = mutableListOf<Entry>()
            var goal = ""
            var started = 0L
            var ended: RunEvent.TaskEnded? = null
            var judged: String? = null
            for (e in events) when (e) {
                is RunEvent.TaskStarted -> {
                    goal = e.goal
                    started = e.atMs
                }
                is RunEvent.ModelReply -> {
                    // A rejected light-model reply never drove a step; do not show it as a plan.
                    if (e.acted && e.tool != null) {
                        entries += Entry(e.step, e.atMs, Kind.Plan, e.tool)
                    }
                }
                is RunEvent.Activity -> {
                    val result = e.callId?.let(callDurations::get)
                    entries += Entry(
                        step = e.step,
                        atMs = e.atMs,
                        kind = Kind.Action,
                        label = e.label,
                        target = e.target,
                        outcome = e.effect,
                        failed = e.failed,
                        durationMs = result?.durationMs,
                    )
                }
                is RunEvent.Confirmation -> entries += Entry(
                    0, e.atMs, Kind.Control, "confirmation:${e.action}",
                    target = e.target, outcome = e.decision,
                )
                is RunEvent.Approval -> entries += Entry(
                    e.step, e.atMs, Kind.Control, "approval:${e.tool}",
                    target = e.action, outcome = e.decision,
                )
                is RunEvent.Takeover -> entries += Entry(
                    0, e.atMs, Kind.Control, "takeover:${e.reason}", outcome = e.outcome,
                    durationMs = e.durationMs,
                )
                is RunEvent.Barrier -> entries += Entry(
                    0, e.atMs, Kind.Control, "barrier:${e.kind}",
                )
                is RunEvent.TaskEnded -> ended = e
                is RunEvent.OutcomeJudged -> judged = e.outcome
                else -> Unit
            }
            val outcome = ended?.outcome
            val failure = if (outcome == "failed" || outcome == "error") {
                val reason = (ended?.answerOrReason?.takeIf { it.isNotBlank() } ?: "the task stopped without a reason")
                Failure(ended?.kind, reason.take(MAX_REASON), nextStep(ended?.kind))
            } else null
            return RunTimeline(
                runId = runId,
                goal = goal,
                startedAtMs = started,
                endedAtMs = ended?.atMs,
                outcome = outcome,
                judged = judged,
                entries = entries,
                failure = failure,
            )
        }

        /** Actionable next step for a failure category; categories are [com.hmx.assistant.core.agent.FailKind] names. */
        internal fun nextStep(kind: String?): String = when (kind) {
            "model" -> "Check the model and provider settings, then retry."
            "guard" -> "Review the blocked action; approve it explicitly only if it is safe."
            "step_limit" -> "Raise the step limit or split the task into smaller steps."
            "token_limit" -> "Raise the token budget or shorten the request."
            "time_limit" -> "Increase the time limit or split the task."
            "environment" -> "Fix the missing permission, connection or device setting, then retry."
            "gave_up" -> "Provide the missing detail or narrow the goal."
            "interrupted" -> "Retry the task; it was interrupted by the system."
            else -> "Retry the task; if it fails again, check the timeline for the failing step."
        }
    }
}
