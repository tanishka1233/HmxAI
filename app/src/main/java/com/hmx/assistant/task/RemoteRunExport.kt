package com.hmx.assistant.task

import com.hmx.assistant.core.remote.RunExportLookup
import com.hmx.assistant.core.remote.RunExportRecord
import com.hmx.assistant.core.remote.RunExportSource
import com.hmx.assistant.core.remote.RunRecordExport
import com.hmx.assistant.core.remote.RemoteTask
import com.hmx.assistant.record.RunStore

/** How to match the computer task number with its running records. Only tasks registered in [RemoteTaskHub] will be recognized. */
interface RemoteRunIndex {
    fun scopeIndex(owner: String): RemoteRunIndex = this
    fun task(id: String): RemoteTask?
    /** Running record number; when the record has not been opened, it is null. Ongoing tasks will also be taken from the run that is still alive. */
    fun rememberedRunId(taskId: String): String?
    /** Which computer task does this running record belong to? There is no correspondence in the inbox, or the conversation has been deleted, it is null. */
    fun taskForRun(runId: String): RemoteTask?
}

/**
 * Export the running record of task API: read run.json and events.jsonl that have been placed in [RunStore] according to the task number or running record number.
 * Runs initiated on the phone are not exported. Screenshot files are not read.
 */
class RemoteRunExport(
    private val index: RemoteRunIndex,
    private val store: () -> RunStore,
) : RunExportSource {
    override fun scope(owner: String): RunExportSource = RemoteRunExport(index.scopeIndex(owner), store)

    override fun load(id: String): RunExportLookup {
        val clean = id.trim()
        if (clean.isEmpty()) return RunExportLookup.Missing
        index.task(clean)?.let { return forTask(it) }
        if (!RunRecordExport.RUN_ID.matches(clean)) return RunExportLookup.Missing
        val runs = store()
        val summary = runs.summary(clean) ?: return RunExportLookup.Missing
        val known = index.taskForRun(clean) ?: return RunExportLookup.Missing
        // origin only runs the metadata, not the ownership index; it cannot be exported if the index is missing.
        return RunExportLookup.Found(RunExportRecord(known.id, known.conversation, clean, summary, runs.events(clean)))
    }

    private fun forTask(task: RemoteTask): RunExportLookup {
        val runId = index.rememberedRunId(task.id)
            ?: return RunExportLookup.Found(RunExportRecord(task.id, task.conversation, null, null, emptyList()))
        val runs = store()
        val summary = runs.summary(runId) ?: return RunExportLookup.Gone(task.id, runId)
        return RunExportLookup.Found(RunExportRecord(task.id, task.conversation, runId, summary, runs.events(runId)))
    }
}
