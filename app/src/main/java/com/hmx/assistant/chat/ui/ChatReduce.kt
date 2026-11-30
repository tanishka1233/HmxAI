package com.hmx.assistant.chat.ui

import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.i18n.uiLocale
import com.hmx.assistant.task.ConfirmationCopy
import com.hmx.assistant.task.ConfirmationNotifier
import com.hmx.assistant.core.agent.AttachmentLines
import com.hmx.assistant.core.agent.Conversation
import com.hmx.assistant.core.agent.RunProgress
import com.hmx.assistant.core.agent.StopSummary
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.task.TaskGate
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.agent.DeskTurn
import com.hmx.assistant.task.SteerNote
import com.hmx.assistant.task.SteerState
import kotlinx.coroutines.flow.map
import com.hmx.assistant.settings.ui.StatusCopy

/** Convert task status and running events into questions and answers (pure functions) on the chat card. */
internal object ChatReduce {
    internal fun TaskState.active() = when (this) {
        TaskState.Idle, is TaskState.Succeeded, is TaskState.Failed, TaskState.Cancelled -> false
        else -> true
    }

    internal fun ExchangeStatus.active() = when (this) {
        is ExchangeStatus.Done, is ExchangeStatus.Failed, is ExchangeStatus.Cancelled -> false
        else -> true
    }

    internal fun ExchangeStatus.needsUser() =
        this is ExchangeStatus.NeedsTakeover || this is ExchangeStatus.NeedsInput || this is ExchangeStatus.Paused ||
            this is ExchangeStatus.NeedsConfirmation

    internal fun reduce(ex: Exchange, s: TaskState, appLabel: (String) -> String = { it }, toolLabel: (String) -> String = { it }): Exchange =
        state(ex, s, appLabel).let {
            it.copy(steps = rows(it, toolLabel, appLabel), stepActions = actionsOf(it.activities, appLabel, toolLabel))
        }

    /** Action details organized by step number: listed when a step is clicked. */
    internal fun actionsOf(activities: List<RunEvent.Activity>, appLabel: (String) -> String, toolLabel: (String) -> String) =
        activities.groupBy { it.step }.mapValues { (_, list) ->
            // Use the interface statement of the tool (the same as the running process page), and do not reveal the tool name to the user; the connector name is stated by the call of MCP
            list.map { a ->
                val label = a.mcpConnector?.let(StatusCopy::calledMcp) ?: toolLabel(a.label)
                StepAction(label, a.target?.let { where(it, appLabel) }, a.effect, a.failed)
            }
        }

    /**
     * The card that asks you to do something you are doing now (accept, agree once, ask you to do something first) is the same as the one in the Q&A on the chat page;
     * Not these types (including queuing, lock screen automatic continuation) are null. The main chat question card uses it, and the button acts directly on that one.
     */
    internal fun needStatus(s: TaskState, appLabel: (String) -> String): ExchangeStatus? = when (s) {
        is TaskState.WaitingTakeover -> ExchangeStatus.NeedsTakeover(s.reason, s.message, s.item, s.amount, s.address)
        is TaskState.WaitingConfirmation -> ExchangeStatus.NeedsConfirmation(
            ConfirmationCopy.title(s.request), ConfirmationCopy.detail(s.request, appLabel(s.request.app)),
            ConfirmationNotifier.requestKey(s),
        )
        is TaskState.Held -> if (s.reason == TaskGate.LOCKED || s.reason.queued || s.reason.waitingSeat) null else ExchangeStatus.Paused(s.reason.why, s.reason.resumable)
        else -> null
    }

    internal fun state(ex: Exchange, s: TaskState, appLabel: (String) -> String): Exchange =
        stateOf(ex, s, appLabel).let { if (s is TaskState.Held && s.reason.waitingSeat) it else it.copy(seatHolder = null) }

    private fun stateOf(ex: Exchange, s: TaskState, appLabel: (String) -> String): Exchange = when (s) {
        TaskState.Idle -> ex
        is TaskState.Running -> {
            val goals = (s.progress as? RunProgress.Task)?.goals
            // Adjusting MCP Which connector should be mentioned first, overwriting the model?
            val progress = s.mcpConnector?.let(StatusCopy::callingMcp) ?: s.progress?.takeIf { goals == null }?.let(StatusCopy::progress)
            // If "what are you doing" is written using the model callback first, the intention in the call will not be used again.
            val said = (s.narration ?: s.reason)?.takeIf(String::isNotBlank)
            val waiting = progress == null && s.tool == null && said == null
            ex.copy(
                status = ExchangeStatus.Working, waitingForModel = waiting, draft = s.preview, goals = goals ?: ex.goals,
                line = if (waiting) "" else progress ?: said.orEmpty(),
                notes = if (s.step > 0 && said != null) ex.notes + (s.step to said) else ex.notes,
            )
        }
        // Waiting for the mobile phone seat: still working, who is waiting for in that line?
        is TaskState.Held -> if (s.reason.waitingSeat) {
            ex.copy(status = ExchangeStatus.Working, waitingForModel = false, draft = null, line = s.reason.why, seatHolder = s.reason.ref)
        } else ex.copy(
            // Preconditions for waiting for abilities: Automatically continue when the screen is locked; queue to start; others who can click continue will be continued.
            status = when {
                s.reason == TaskGate.LOCKED -> ExchangeStatus.WaitingUnlock
                s.reason.queued -> ExchangeStatus.Queued(s.reason.why)
                else -> ExchangeStatus.Paused(s.reason.why, s.reason.resumable)
            },
            waitingForModel = false, draft = null,
        )
        is TaskState.WaitingTakeover ->
            ex.copy(status = ExchangeStatus.NeedsTakeover(s.reason, s.message, s.item, s.amount, s.address), waitingForModel = false, draft = null)
        is TaskState.WaitingInput -> ex.copy(status = ExchangeStatus.NeedsInput(s.prompt, s.options), waitingForModel = false, draft = null)
        is TaskState.WaitingConfirmation -> ex.copy(
            waitingForModel = false,
            draft = null,
            status = ExchangeStatus.NeedsConfirmation(
                ConfirmationCopy.title(s.request), ConfirmationCopy.detail(s.request, appLabel(s.request.app)),
                ConfirmationNotifier.requestKey(s),
            ),
        )
        // The answer is displayed as it is (there is no longer a basis section written by the model); the source is given by the code written down in the running record.
        is TaskState.Succeeded -> ex.copy(status = ExchangeStatus.Done(s.answer.trim(), null, s.verified, s.note, s.unconfirmed, s.reviewed),
            waitingForModel = false, draft = null, line = "")
        is TaskState.Failed -> ex.copy(status = ExchangeStatus.Failed(s.reason), waitingForModel = false, draft = null, line = "")
        TaskState.Cancelled -> ex.copy(status = ExchangeStatus.Cancelled(), waitingForModel = false, draft = null, line = "")
    }

    /**
     * Step list: One line for each thing actually done. The reading class only appears when you know where you are reading, and the same place is read consecutively into one line ("Looking at the WeChat chat list");
     * The action is written as "Click · WeChat". If the model writes the words for that step, use its words. If it fails, it will just say that it was unsuccessful and no error code will be displayed.
     * The status of the last line follows this question and answer: running, waiting for you, finished.
     */
    /** The small print below the failed step says: If it was confiscated according to the rules, state the reason; for the rest, it says "unsuccessful." */
    internal fun failedLabel(a: RunEvent.Activity) = ChatCopy.declinedLabel(a.effect) ?: tr(R.string.step_failed)

    internal fun rows(ex: Exchange, toolLabel: (String) -> String, appLabel: (String) -> String): List<StepRow> {
        val out = mutableListOf<StepRow>()
        val said = mutableSetOf<Int>()
        for (a in ex.activities) {
            val where = a.target?.let { where(it, appLabel) }
            val mcp = a.mcpConnector?.let(StatusCopy::calledMcp)
            if (mcp != null) {
                // After calling MCP, the connector is listed in a single line; if it fails, you can also see which connector it is.
                out += StepRow(a.step, mcp, if (a.failed) failedLabel(a) else "", StepState.Ok)
            } else if (a.kind == "observe") {
                // If you read it successfully but don’t know where you read it: it will not be listed; if you haven’t read it yet, it will still be listed.
                if (where == null && !a.failed) continue
                val text = if (where == null) toolLabel(a.label)
                    else a.title?.takeIf(String::isNotBlank)?.let { tr(R.string.step_viewed_part, where, it) } ?: tr(R.string.step_viewed, where)
                val subtitle = if (a.failed) failedLabel(a) else ""
                val last = out.lastOrNull()
                if (last?.title != text || last.subtitle != subtitle) out += StepRow(a.step, text, subtitle, StepState.Ok)
            } else {
                val reason = if (said.add(a.step)) ex.notes[a.step].orEmpty() else ""
                val title = listOfNotNull(toolLabel(a.label), where).joinToString(" · ")
                out += StepRow(a.step, title, if (a.failed) failedLabel(a) else "", StepState.Ok, reason)
            }
        }
        if (out.isEmpty()) return out
        val last = when (ex.status) {
            ExchangeStatus.Working -> StepState.Run
            is ExchangeStatus.Done -> StepState.Ok
            is ExchangeStatus.Failed, is ExchangeStatus.Cancelled -> StepState.Dim
            else -> StepState.Wait
        }
        out[out.lastIndex] = out.last().copy(state = last)
        return out
    }

    /** The description of the activity object for people to see: the package name is changed to App, and only the domain name is left in "website domain name". */
    internal fun where(target: String, appLabel: (String) -> String): String? = when {
        target.isBlank() -> null
        target.startsWith(SITE_PREFIX) -> target.removePrefix(SITE_PREFIX)
        com.hmx.assistant.core.tool.PACKAGE_NAME_RE.matches(target) -> appLabel(target)
        else -> target
    }

    internal fun fromTurn(t: Turn): Exchange {
        // A round written by the front desk (what the front desk replies during chats and calls, and its reports): draw a line for the front desk, and draw a card for each assigned task
        if (DeskTurn.isDesk(t)) {
            val status = DeskTurn.failure(t)?.let { ExchangeStatus.Failed(it) } ?: ExchangeStatus.Done(t.outcome, null)
            return Exchange(t.userText, emptyList(), status, live = false, runId = t.runId, deskReply = t.outcome, deskTasks = t.deskTasks,
                callId = t.callId, atMs = t.atMs)
        }
        val status = when (t.status) {
            "succeeded" -> answerParts(t.outcome).let { (a, e) -> ExchangeStatus.Done(a, e) }
            "unverified" -> answerParts(t.outcome).let { (a, e) -> ExchangeStatus.Done(a, e, verified = false, note = t.note, unconfirmed = t.unconfirmed) }
            "cancelled" -> {
                val rawSummary = Conversation.stopSummary(t)
                val summary = rawSummary?.let {
                    StopSummary.localizeCancelledHeader(it, uiLocale().toLanguageTag())
                }
                ExchangeStatus.Cancelled(summary)
            }
            else -> ExchangeStatus.Failed(t.outcome)
        }
        return Exchange(t.userText, emptyList(), status, live = false, runId = t.runId,
            memoryNotes = t.memoryNotes, usedMemory = t.usedMemory, skillNotes = t.skillNotes,
            audios = t.audios,
            photos = t.photos,
            videos = t.videos,
            keptPage = t.keptPage, keptPageClosed = t.keptPageClosed, atMs = t.atMs,
            steers = t.steers.mapIndexed { i, text ->
                SteerNote("turn-$i", text, SteerState.Joined, t.interruptedReplies.getOrNull(i)?.takeIf(String::isNotEmpty),
                    t.finishedReplies.getOrNull(i)?.takeIf(String::isNotEmpty))
            })
    }

    /** At the end of the message, there is one line for each attachment: "Attachment:/workspace/inbox/<Name>(<size>)"; [files] is the (path, number of bytes) copied into the workspace. */
    internal fun withAttachments(text: String, files: List<Pair<String, Long>>): String =
        AttachmentLines.composeBytes(text, files)

    fun sizeLabel(bytes: Long): String = AttachmentLines.sizeLabel(bytes)
}
