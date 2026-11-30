package com.hmx.assistant.workflow

import com.hmx.assistant.core.run.PauseFlag
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The Android adapter only starts an intent; TaskService owns execution and calls complete.
 * The user has paused MAX([paused]): Start, continue, and confirm are all rejected ([WorkflowProblem.Paused]);
 * The process that is already in progress will not be dispatched when it is time to dispatch the next step: it will stop at "Paused" (the step that has been claimed and is waiting to be dispatched will be recorded as failed [PauseFlag.REASON], and will stop at "paused",
 * After recovery, the user clicks to continue and does not automatically continue.
 */
class WorkflowRuntime(
    val store: WorkflowStore,
    private val paused: PauseFlag = PauseFlag.Never,
    private val launch: (WorkflowDispatch) -> Unit,
) {
    private data class Completion(val id: String, val successful: Boolean, val result: String, val problem: String)
    private val pending = linkedMapOf<String, Completion>()
    private val _saveError = MutableStateFlow(false)
    val saveError = _saveError.asStateFlow()

    @Synchronized fun start(template: WorkflowTemplate, input: String): String {
        refuseWhilePaused()
        val run = store.start(template.id, template.revision, input)
        advanceOrReport(run.id)
        return run.id
    }
    @Synchronized fun resume(id: String) { refuseWhilePaused(); store.resume(id); advanceOrReport(id) }
    @Synchronized fun resolve(id: String, attemptId: String, result: String?) {
        refuseWhilePaused()
        store.resolve(id, attemptId, result)
        advanceOrReport(id)
    }
    @Synchronized fun complete(id: String, successful: Boolean, result: String, problem: String = "") {
        pending[id] = Completion(id, successful, result, problem)
        retrySave()
    }
    @Synchronized fun retrySave() {
        try {
            store.load()
            pending.values.toList().forEach { value ->
                val runId = store.finish(value.id, value.successful, value.result, value.problem)
                pending.remove(value.id)
                if (runId != null) advance(runId)
            }
            store.data.value.runs.filter { it.phase == WorkflowPhase.Active && it.current == null }.forEach { advance(it.id) }
            _saveError.value = false
        } catch (_: Exception) { _saveError.value = true }
    }
    private fun advanceOrReport(id: String) {
        try { advance(id) } catch (_: WorkflowException) { _saveError.value = true }
    }
    private fun refuseWhilePaused() { if (paused.paused()) throw WorkflowException(WorkflowProblem.Paused) }
    /** The user has just paused MAX: and all processes that have not dispatched the next step are stopped (see [advance]); the step that is running ends when the task is cancelled. */
    @Synchronized fun haltForPause() {
        try {
            store.load()
            store.data.value.runs.filter { it.phase == WorkflowPhase.Active }.forEach { advance(it.id) }
        } catch (_: Exception) { _saveError.value = true }
    }
    private fun advance(id: String) {
        if (paused.paused()) {
            // The step that has been claimed and is waiting for dispatch will be recorded as failed, and the process will stop at pending confirmation; the step that has not yet reached the next step will directly stop at "Paused". After recovery, the user clicks to continue.
            val pending = store.pendingDispatch(id)
            if (pending != null) store.finish(pending.attemptId, false, "", PauseFlag.REASON) else store.pause(id)
            return
        }
        val next = store.pendingDispatch(id) ?: store.prepare(id) ?: return
        try { launch(next) }
        catch (_: Exception) {
            pending[next.attemptId] = Completion(next.attemptId, false, "", "start_failed")
            store.finish(next.attemptId, false, "", "start_failed")
            pending.remove(next.attemptId)
        }
    }
}
