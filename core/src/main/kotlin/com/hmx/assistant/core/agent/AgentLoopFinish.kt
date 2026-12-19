package com.hmx.assistant.core.agent

import com.hmx.assistant.core.screen.observation.Place
import com.hmx.assistant.core.prompt.Feedback
import com.hmx.assistant.core.action.ActionRecorder
import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.model.StopReason
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.run.record.Redactor
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.run.RunInbox
import com.hmx.assistant.core.safety.verify.Verdict
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import com.hmx.assistant.core.agent.AgentLoop.Companion.VERIFYING_NOTE
import com.hmx.assistant.core.agent.AgentLoop.Companion.UNCONFIRMED_NOTE

// Agent Loops: End, Interruption, Diversion and Final Wheel
/**
 * The reply without the call has been recorded in the history and displayed. At this time, there is an interruption: connect the interruption and continue (return true).
 * Keep the reply on the screen: the real-time text on the interface will be cleared as soon as the next step starts, so send `reply_finished_before_steer` to hang it above the comment.
 * Returns false without interrupting and does nothing.
 */
internal suspend fun AgentLoop.keepFinished(history: MutableList<Message>, inbox: RunInbox?): Boolean {
    val steers = inbox?.takeSteers().orEmpty()
    if (steers.isEmpty()) return false
    val current = _state.value as? TaskState.Running
    val shown = current?.preview?.trim()
    if (current?.preview != null) _state.value = current.copy(preview = null)
    // No truncation: This is a complete answer, and the interface should display the full text as if there were no interruptions (the length is inherently constrained by the upper limit of model output)
    if (!shown.isNullOrEmpty()) emit(RunEvent.State(now(), "reply_finished_before_steer", Redactor.text(shown)))
    appendSteers(history, steers)
    return true
}

/** Interrupting only cancels the waiting model request (this step will not be written into the history, and the next step will be repeated with the interruption); the tool call will be completed by itself after entering the execution entrance. */
internal suspend fun AgentLoop.routedOrRedirect(
    inbox: RunInbox?, history: List<Message>, specs: List<ToolSpec>, track: StepTrack, step: Int, restarted: (Long) -> Unit,
    onText: ((String) -> Unit)?,
): Pair<ModelReply, ChatModel>? {
    if (inbox == null) return caller.routed(history, specs, track, step, restarted, onText)
    return coroutineScope {
        val pending = async { caller.routed(history, specs, track, step, restarted, onText) }
        select<Pair<ModelReply, ChatModel>?> {
            pending.onAwait { it }
            inbox.redirects.onReceive {
                pending.cancelAndJoin()
                null
            }
        }
    }
}

/**
 * Interjected and removed the request at step [step]: the text that the user has already seen (preview on the interface) is recorded in history as a text-only reply,
 * Then comes the interjection, and what the model sees the next time is the same as what the user sees. Remember nothing when you don’t see the words or interrupt.
 * The thinking content and partial tool calls are not originally in preview. The words on the interface are cleared here, and the `reply_interrupted` event is hung above the interruption.
 */
internal suspend fun AgentLoop.keepInterrupted(history: MutableList<Message>, inbox: RunInbox?, step: Int) {
    val steers = inbox?.takeSteers().orEmpty()
    interruptedStep = step
    val current = _state.value as? TaskState.Running
    val partial = current?.takeIf { it.step == step }?.preview?.trim()
    if (current?.preview != null) _state.value = current.copy(preview = null)
    if (!partial.isNullOrEmpty() && steers.isNotEmpty()) {
        history += Message(Role.Assistant, listOf(Part.Text(partial)), Author.MAX)
        emit(RunEvent.State(now(), "reply_interrupted", RunEvent.clip(Redactor.text(partial))))
    }
    appendSteers(history, steers)
}

/**
 * The operation that the user agreed to but has not used yet, or the follow-up question that was answered ([answered] is that question, and then he did something else, which is null): answer the following questions that are still owed before handing over;
 * Neither is null.
 */
internal fun AgentLoop.owedFollowUp(answered: String?): String? {
    confirmations?.granted?.let { r ->
        val what = listOfNotNull(r.action.name, r.target.takeIf(String::isNotBlank), r.content.takeIf(String::isNotBlank)?.let { "「$it」" }).joinToString(" ")
        return Feedback.format("followup_approved", "action" to what)
    }
    return answered?.let { Feedback.format("followup_answered", "prompt" to it.take(200)) }
}

/**
 * The reply in step [step] did not adjust the tool, and the text [answer] is the final answer: check by risk ([AnswerReview]), and the source is found in the code.
 * If the check is not correct: If it can be returned ([history] is not null, and this task has not been returned yet, remind the model once, return to null and continue;
 * Otherwise, it will still be handed over, and the mismatched parts will be marked as unconfirmed. [facts] is the task status to be checked (see [ReviewFacts]).
 */
internal suspend fun AgentLoop.conclude(task: String, answer: String, step: Int, facts: ReviewFacts, history: MutableList<Message>?): TaskState? {
    if (!reviewFinalAnswer) {
        val r = review.literalOnly(task, answer, step, media)
        if (r.gaps.isNotEmpty()) emit(RunEvent.Unconfirmed(now(), step, r.gaps.map(::detail)))
        if (r.sources.isNotEmpty()) emit(RunEvent.Sources(now(), r.sources))
        return TaskState.Succeeded(
            answer, verified = r.verified,
            note = r.gaps.takeIf { it.isNotEmpty() }?.let { UNCONFIRMED_NOTE + it.joinToString(", ") },
            sources = r.sources, unconfirmed = r.gaps, reviewed = r.reviewed,
        )
    }
    val r = review.review(task, answer, step, facts, earlierGoals, media) {
        _state.value = TaskState.Running(step, VERIFYING_NOTE, reason = VERIFYING_NOTE,
            preview = (_state.value as? TaskState.Running)?.preview)
    }
    val missing = r.unconfirmed
    if (missing.isNotEmpty() && history != null && !gapsNudged) {
        gapsNudged = true
        TurnPolicy.unconfirmed(r.gaps, r.objections).let { history += ctx.notice(it.source, it.text) }
        return null
    }
    if (missing.isNotEmpty()) emit(RunEvent.Unconfirmed(now(), step, missing.map(::detail)))
    if (r.sources.isNotEmpty()) emit(RunEvent.Sources(now(), r.sources))
    return TaskState.Succeeded(
        answer, verified = r.verified && missing.isEmpty(),
        note = unconfirmedNote(missing, r.verdict, r.note),
        sources = r.sources, unconfirmed = missing, reviewed = r.reviewed,
    )
}

/**
 * The user-visible note for an answer that was checked but not confirmed (R21). It always names
 * what is missing; when the verifier could not name concrete items, its reason is shown instead
 * so the user knows what to check themselves. The chat card already frames this note with
 * "Done, but couldn't verify", so the note carries the reason, not a second prefix.
 */
internal fun unconfirmedNote(missing: List<String>, verdict: Verdict?, reason: String?): String? = when {
    missing.isNotEmpty() -> UNCONFIRMED_NOTE + missing.joinToString(", ")
    verdict != null && verdict != Verdict.Pass ->
        reason?.trim()?.takeIf { it.isNotEmpty() } ?: "the evidence MAX read does not prove the answer"
    else -> reason?.trim()?.takeIf { it.isNotEmpty() }
}

/**
 * After the number of steps is used up, there will be one final round. Only end_not_done: tools are left. Once completed, answer with text (check as usual, but will not return it. Those that do not match will be marked as unconfirmed).
 * If you can't do it, tell the truth about what you have checked. Nothing is given in this round (or it is truncated) and the number of steps is still used up.
 */
internal suspend fun AgentLoop.finalTurn(
    task: String, history: MutableList<Message>, specs: List<ToolSpec>, step: Int, labels: Map<String, String>, place: Place?, recorder: ActionRecorder,
    facts: ReviewFacts, inbox: RunInbox?, progress: TaskProgressTracker, closeout: Closeout = Closeout.StepLimit,
): TaskState {
    fun acceptProgress(parsed: CompletionPlanBlock.Extracted) = progress.acceptParsed(parsed, step)
    TurnPolicy.closeout(closeout, progress.state(step)).let { history += ctx.notice(it.source, it.text) }
    repeat(3) { attempt ->
        appendSteers(history, inbox)
        appendRuntimeState(history, place, labels, step, progress.pending(step))
        _state.value = TaskState.Running(step, "", progress = progress.state(step))
        val asked = now()
        val (reply, used) = try {
            caller.askRouted(history, TurnPolicy.finalTools(specs, tools::verb), step, onText = previewFor(step))
        } catch (e: CancellationException) {
            throw e
        } catch (e: ModelError.TaskBudgetExceeded) {
            return StopRules.modelFailed(e)
        } catch (e: ModelError.DailyBudgetExceeded) {
            return StopRules.modelFailed(e)
        } catch (e: Exception) {
            return StopRules.closeoutFailed(closeout, maxSteps)
        }
        val rawText = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.trim()
        val parsed = CompletionPlanBlock.extract(rawText)
        parsed.stage?.let { stages?.reported(it) }
        acceptProgress(parsed)
        val text = parsed.text
        history += Message(Role.Assistant, cleanReplyParts(reply.parts, text), Author.MAX)
            .also { caller.noteReply(it, used, reply.usage) }
        val calls = ReplyCalls(reply.parts, ::acceptProgress)
        val call = calls.actions.firstOrNull { tools.verb(it.name) in TurnPolicy.FINAL_VERBS }
        val retryWaitMs = caller.lastRetryWaitMs
        val repliedAtMs = now()
        val latencyMs = repliedAtMs - asked - retryWaitMs
        emit(RunEvent.ModelReply(
            now(), step, RunEvent.clip(Redactor.text(text)), call?.name, call?.let { Redactor.args(tools.verb(it.name), it.argsJson, secretField = false) },
            reply.usage?.inputTokens, reply.usage?.outputTokens,
            reply.usage?.takeIf { it.cacheReported }?.cachedInputTokens, latencyMs, retryWaitMs = retryWaitMs,
            model = used.name, role = if (caller.recordRoles) caller.roleOf(used) else null,
            group = caller.groupOf(used), repliedAtMs = repliedAtMs,
        ))
        // The closing model may also receive an interpolation while being generated. Repeat the answer twice at most, and pass the rest to the next task.
        if (attempt < 2 && inbox?.hasSteers() == true) {
            if (!calls.isEmpty) history += calls.results()
            if (keepFinished(history, inbox)) return@repeat
        }
        if (call == null) {
            if (calls.action == null && !calls.isEmpty && text.isEmpty()) {
                history += calls.results()
                return@repeat
            }
            if (calls.action != null || text.isEmpty() || reply.stopReason == StopReason.MaxTokens) return StopRules.closeoutFailed(closeout, maxSteps)
            return conclude(task, text, step, facts, history = null)!!
        }
        val started = now()
        // All that's left is to give up and not change the phone
        val exec = tools.executeRead(call)
        recorder.result(step, call.name, tools.verb(call.name), exec.content, exec.record, null, null, now() - started, "model", call.id)
        return StopRules.afterFinalTurn(exec.outcome, maxSteps)
    }
    return StopRules.closeoutFailed(closeout, maxSteps)
}
