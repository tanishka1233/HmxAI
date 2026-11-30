package com.hmx.assistant.task

import android.util.Log
import com.hmx.assistant.BuildConfig
import com.hmx.assistant.chat.ConversationStore
import com.hmx.assistant.task.ConfirmationNotifier
import com.hmx.assistant.core.agent.AgentLoop
import com.hmx.assistant.core.agent.JudgedOutcome
import com.hmx.assistant.core.agent.LearnGate
import com.hmx.assistant.core.agent.OutcomeJudge
import com.hmx.assistant.core.agent.RunOutcome
import com.hmx.assistant.core.agent.StopSummary
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.core.assembly.knownTools
import com.hmx.assistant.core.learn.knowledge.AppKnowledgeDrafter
import com.hmx.assistant.core.learn.knowledge.GuideCatalog
import com.hmx.assistant.core.learn.knowledge.KnowledgeStore
import com.hmx.assistant.core.learn.memory.MemoryExtractor
import com.hmx.assistant.core.learn.memory.MemoryStore
import com.hmx.assistant.core.learn.memory.TaskMemoryRecorder
import com.hmx.assistant.core.learn.memory.UserUtterances
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.proactive.NoticeRuns
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.learn.replay.RouteRecorder
import com.hmx.assistant.core.run.RunProvenance
import com.hmx.assistant.core.learn.skills.SkillDrafter
import com.hmx.assistant.core.tool.ToolDispatcher
import com.hmx.assistant.core.tool.ToolIndex
import com.hmx.assistant.memory.MemoryRuntime
import com.hmx.assistant.knowledge.FileRouteStore
import com.hmx.assistant.record.RunStore
import com.hmx.assistant.settings.MemorySwitches
import com.hmx.assistant.ui.ToolLabels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.UUID

/** A set of runtime dependencies related to learning; composed of execute at the beginning and read in the closing/learning phase. */
internal class LearnKit(
    val switches: MemorySwitches, val memory: MemoryStore?, val utterances: UserUtterances?, val dispatcher: ToolDispatcher,
    val agent: AgentLoop, val catalog: GuideCatalog, val knowledge: KnowledgeStore,
    val model: ChatModel, val light: ChatModel?, val runStore: RunStore?,
    val routesOn: Boolean, val priorTurns: List<Turn>,
)

/**
 * Post-ending explanation and learning (breakpoint explanation, stop explanation, ending judgment, memory retrieval, route recording). The corresponding functions in the original TaskRun are moved here as a whole.
 * The TaskRun transient fields that need to be read are injected via lambda.
 */
internal class RunTeardown(
    private val service: TaskService,
    private val conversationId: String,
    private val goal: String,
    private val state: TaskRunState,
    private val kit: () -> LearnKit?,
    private val env: TaskEnvironment,
    private val memoryRuntime: MemoryRuntime,
    private val snapshot: () -> TaskModelSnapshot?,
    private val routeStore: FileRouteStore,
    private val workflowAttemptId: () -> String?,
    private val noticeTainted: () -> Boolean,
    private val provenance: () -> RunProvenance,
) {
    /** Breakpoint explanation after real failure: Just press the record to fight, no longer ask for the model, and do not change the short failure reason into success. */
    suspend fun checkpointSummary(): String? {
        val k = kit()
        val runId = state._runId.value
        val recorded = withContext(Dispatchers.IO) {
            try {
                runId?.let { id -> k?.runStore?.events(id) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        val events = recorded?.takeIf { StopSummary.worthSaying(it, null) } ?: synchronized(state.activityLog) { state.activityLog.toList() }
        if (!StopSummary.worthSaying(events, null)) return null
        val lang = com.hmx.assistant.i18n.AppLanguage.resolved(service).tag
        val labels = ToolLabels(knownTools())
        return StopSummary.plain(k?.agent?.taskText ?: goal, events, null, labels::label, {
            ConfirmationNotifier.appLabel(service, it)
        }, language = lang)
    }

    /**
     * After the user stops: Write a few lines to explain what has been done this time (see [StopSummary]), only read the running record, and no longer operate anything.
     * The lightweight model is given priority, and the main model is not used. If there is no model, error, or timeout, just press the record to fight directly. There is nothing to explain for null.
     */
    suspend fun stopSummary(draft: String?): String? {
        val k = kit()
        val runId = state._runId.value
        val recorded = withContext(Dispatchers.IO) { runId?.let { id -> runCatching { k?.runStore?.events(id) }.getOrNull() } }
        val events = recorded?.takeIf { e -> e.any { it is RunEvent.Activity } } ?: synchronized(state.activityLog) { state.activityLog.toList() }
        if (!StopSummary.worthSaying(events, draft)) return null
        // If you stop before the assembly is completed, use the opening snapshot, and never reread the changed settings at the end.
        val (main, light) = if (k != null) k.model to k.light else snapshot()?.let { it.main to it.light } ?: (null to null)
        val lang = com.hmx.assistant.i18n.AppLanguage.resolved(service).tag
        val labels = ToolLabels(knownTools())
        return StopSummary(light ?: main, main, language = lang).summarize(k?.agent?.taskText ?: goal, events, draft, labels::label) {
            ConfirmationNotifier.appLabel(service, it)
        }
    }

    /**
     * Called after the result is handed over to the user (without delaying or changing the answer handed over): the answer is determined according to the user's requirements ([OutcomeJudge], lightweight models are given priority),
     * Record the running record and this round of dialogue; only the route that is completed ([LearnGate] will be recorded, and the replayed route will be recorded as successful.
     * If there is no judgment for giving up, failure or cancellation (the outcome is already clear), null will be returned; if it is not judged, [RunOutcome.Unknown] will be returned.
     */
    suspend fun settleOutcome(end: TaskState, conversations: ConversationStore): JudgedOutcome? {
        val k = kit() ?: return null
        if (end !is TaskState.Succeeded) return null
        val judged = OutcomeJudge(k.light ?: k.model, k.model).judge(k.agent.taskText ?: goal, end.answer, k.priorTurns)
        val runId = state._runId.value
        if (runId != null) withContext(Dispatchers.IO) {
            k.runStore?.append(runId, judged.event(System.currentTimeMillis()))
            if (BuildConfig.DEBUG) k.runStore?.mirrorToExternal(runId)
            runCatching { conversations.updateTurn(conversationId, runId) { it.copy(result = judged.outcome.wire) } }
                .onFailure { Log.w(TAG, "could not save run outcome", it) }
        }
        k.agent.noteOutcome(judged.outcome)
        // Only those that are completed will be recorded as routes; they will be taken from the running events placed on the disk.
        if (workflowAttemptId() == null && runId != null && LearnGate.shouldSaveRoute(k.routesOn, end, judged.outcome, runId, goal)) k.runStore?.let { s ->
            saveRoute(goal, withContext(Dispatchers.IO) { s.events(runId) }, k.dispatcher.index)
        }
        return judged
    }

    /**
     * Called after the result notification is sent: write down the results of the personal skills used, retrieve memories, draft skills, and the prompts are hung on the result card of this round and saved in the dialogue.
     * It runs in the process-level scope and will not be interrupted when the service exits.
     */
    suspend fun learnAfter(end: TaskState, outcome: RunOutcome?, conversations: ConversationStore) {
        rememberTask()
        val k = kit() ?: return
        val runId = state._runId.value
        val learning = RunLearning(
            k.switches, k.memory, memoryRuntime.skills(), k.catalog,
            extractor = k.memory?.let { MemoryExtractor(k.light ?: k.model) },
            drafter = SkillDrafter(k.model),
            appDrafter = AppKnowledgeDrafter(k.light ?: k.model),
            appDrafts = memoryRuntime.appKnowledge(),
            screenMaps = memoryRuntime.screenMaps(),
            ids = { UUID.randomUUID().toString() },
            autoApprove = env.evalHooks.autoApproveSkillDrafts,
            yieldToForeground = { while (service.hasActiveRuns()) delay(500) },
        )
        val notes = learning.learn(RunAftermath(
            conversationId, runId, k.agent.taskText ?: goal, end, k.utterances.takeIf { k.memory != null }?.all.orEmpty(), k.dispatcher.savedChanges, k.agent.usedMemoryIds,
            k.dispatcher.definitions().map { it.name }.toSet(), k.dispatcher.index,
            events = { withContext(Dispatchers.IO) { runId?.let { k.runStore?.events(it) }.orEmpty() } },
            origin = provenance().origin,
            knowledge = k.knowledge,
            outcome = outcome ?: RunOutcome.Unknown,
            noticeTainted = noticeTainted() || k.agent.carriedObserved,
        ))
        if (runId == null || notes.memoryNotes.isEmpty() && notes.usedMemory.isEmpty() && notes.skillNotes.isEmpty()) return
        memoryRuntime.publish(notes)
        withContext(Dispatchers.IO) {
            runCatching {
                conversations.updateTurn(conversationId, runId) { it.copy(memoryNotes = notes.memoryNotes, usedMemory = notes.usedMemory, skillNotes = notes.skillNotes) }
            }.onFailure { Log.w(TAG, "could not save memory notes", it) }
        }
    }

    /**
     * After the task is completed: record a cross-session summary based on the events of this run (it will not delay delivery, and failure will not affect the outcome of the task).
     */
    private suspend fun rememberTask() {
        val runId = state._runId.value ?: return
        val settings = memoryRuntime.settings()
        if (!settings.switches.value.taskMemoryEnabled) return
        val events = withContext(Dispatchers.IO) { runCatching { kit()?.runStore?.events(runId) }.getOrNull() } ?: return
        val labels = ToolLabels(knownTools())
        val recorded = TaskMemoryRecorder.record(goal, events, System.currentTimeMillis(), UUID.randomUUID().toString(), labels::label) {
            ConfirmationNotifier.appLabel(service, it)
        } ?: return
        val task = NoticeRuns.summary(recorded, events, noticeTurnInContext = noticeTainted())
        withContext(Dispatchers.IO) {
            if (!settings.switches.value.taskMemoryEnabled) return@withContext
            runCatching { memoryRuntime.taskMemory().add(task) }
                .onFailure { Log.w(TAG, "task memory not saved", it) }
        }
    }

    /** Successful runs will be recorded as routes; failed runs (should not be recorded, disk writing failed) will not affect the task outcome. */
    private suspend fun saveRoute(goal: String, events: List<RunEvent>, tools: ToolIndex) = withContext(Dispatchers.IO) {
        runCatching {
            val route = RouteRecorder.record(goal, events, System.currentTimeMillis(), tools) ?: return@runCatching
            val versions = route.packages.mapNotNull { p ->
                runCatching { service.packageManager.getPackageInfo(p, 0).versionName }.getOrNull()?.let { p to it }
            }.toMap()
            routeStore.putReplacing(route.copy(appVersions = versions))
        }.onFailure { Log.w(TAG, "route not saved", it) }
    }

    private companion object {
        const val TAG = "MaxTask"
    }
}
