package com.hmx.assistant.task

import com.hmx.assistant.core.general.NOTICES_READ
import com.hmx.assistant.core.proactive.ObservedContext
import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.core.agent.LearnGate
import com.hmx.assistant.core.agent.RunOutcome
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.learn.knowledge.FrontMatter
import com.hmx.assistant.core.learn.knowledge.GuideCatalog
import com.hmx.assistant.core.learn.knowledge.KnowledgeStore
import com.hmx.assistant.core.learn.knowledge.AppKnowledgeDrafter
import com.hmx.assistant.core.learn.knowledge.AppKnowledgeDraftStore
import com.hmx.assistant.core.learn.knowledge.AppKnowledgeStage
import com.hmx.assistant.core.learn.knowledge.AppRunInput
import com.hmx.assistant.core.learn.memory.Change
import com.hmx.assistant.core.learn.memory.MemoryExtractor
import com.hmx.assistant.core.learn.memory.MemorySource
import com.hmx.assistant.core.learn.memory.MemoryStore
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.screen.observation.PlaceKind
import com.hmx.assistant.core.run.RunOrigin
import com.hmx.assistant.core.learn.skills.DraftInput
import com.hmx.assistant.core.learn.skills.DraftResult
import com.hmx.assistant.core.learn.skills.Eligibility
import com.hmx.assistant.core.learn.skills.PersonalSkills
import com.hmx.assistant.core.learn.skills.SkillDrafter
import com.hmx.assistant.core.learn.skills.SkillFollow
import com.hmx.assistant.core.learn.skills.SkillNote
import com.hmx.assistant.core.learn.skills.SkillOutcomes
import com.hmx.assistant.core.learn.skills.SkillResult
import com.hmx.assistant.core.learn.skills.SkillStatus
import com.hmx.assistant.core.screen.map.ScreenMapBuilder
import com.hmx.assistant.core.screen.map.ScreenMapGrower
import com.hmx.assistant.core.screen.map.ScreenMapStore
import com.hmx.assistant.memory.RunNotes
import com.hmx.assistant.settings.MemorySwitches
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.hmx.assistant.core.tool.ToolIndex

/** After a run, all the materials needed to learn something; handed over by [TaskRun] at the end of the task. */
data class RunAftermath(
    val conversationId: String,
    val runId: String?,
    val goal: String,
    val end: TaskState,
    /** What the user said this time; it is empty when the memory is turned off. */
    val utterances: List<String>,
    /** Changes written by memory_save / memory_edit in the task. */
    val saved: List<Change>,
    val usedMemory: List<String>,
    val toolNames: Set<String>,
    /** Find the actions performed by the tool by name. */
    val tools: ToolIndex,
    /** The events of this run (read from the run record); if not read, it will be empty. */
    val events: suspend () -> List<RunEvent>,
    val origin: RunOrigin = RunOrigin.Ui,
    val knowledge: KnowledgeStore? = null,
    /** The ending will be judged after handing in the answer; only learn from completed ones ([LearnGate]). Failure to succeed or failure is [RunOutcome.Unknown]. */
    val outcome: RunOutcome = RunOutcome.Unknown,
    /**
     * There is a notification reminder ([com.hmx.assistant.core.agent.NoticeTurn]) in this conversation, or the paragraph obtained from the notification was brought with this task when it was started.
     * ([com.hmx.assistant.core.proactive.ObservedContext]): Most of what users say here is in response to notifications written by others.
     * ("Okay, just do what he said"), just like the task of reading the web page, the memory is not automatically retrieved from it. What the user explicitly stated to remember (memory_save) will not be affected.
     */
    val noticeTainted: Boolean = false,
)

/**
 * After the task is completed: record the personal skills used and the results of App knowledge in the trial (may be automatically deactivated, converted to official or archived), extract memories from the user's words,
 * Completed task drafting skills; hands-on App Drafting knowledge-supplementing revisions from completed, failed, and stumbling runs (see [AppKnowledgeDrafter]).
 * Success will be calculated based on the outcome that will be judged after handing in the answer ([RunAftermath.outcome]). There is no need to press "Submit answer", and there is no requirement to pass the final verification ([LearnGate]).
 * Everything is done in the background coroutine after the result notification is sent ([launchAfter]); any error in any step will not affect the outcome of the task.
 *
 * Another scenario for not drafting: This time I took the replayed route ([RunEvent.Replay] with matching steps) - the route has been memorized,
 * Drafting again will only copy the same route again. It only took a few steps to draft the batch (do_steps) as usual, which was planned by the model itself.
 */
class RunLearning(
    private val switches: MemorySwitches,
    /** When the memory master switch is turned off, it is null. */
    private val store: MemoryStore?,
    private val skills: PersonalSkills,
    private val catalog: GuideCatalog,
    private val extractor: MemoryExtractor?,
    private val drafter: SkillDrafter?,
    private val ids: () -> String,
    /** Evaluation hook: Accept the draft immediately after you start it (training wheels). */
    private val autoApprove: Boolean = false,
    private val yieldToForeground: suspend () -> Unit = {},
    private val appDrafter: AppKnowledgeDrafter? = null,
    private val appDrafts: AppKnowledgeDraftStore? = null,
    /** The screen image warehouse of each App; when it is null, there will be no long image at the end. */
    private val screenMaps: ScreenMapStore? = null,
) {
    suspend fun learn(a: RunAftermath): RunNotes {
        yieldToForeground()
        val events = guarded(emptyList()) { a.events() }
        growGraphs(a, events)
        val used = events.filterIsInstance<RunEvent.SkillUsed>()
        // Skills that are followed (those that have only been read are not counted): remember the results and decide whether to draft or not.
        val followed = SkillFollow.followed(events, used, a.tools, catalog::skillPlaces)
        val skillNotes = recordOutcomes(followed, used, a.end, a.outcome).toMutableList()
        // The knowledge and personal skills of App in the trial will be calculated according to the same result: canceled and failed will not be recorded.
        val trial = SkillOutcomes.resultOf(a.end, a.outcome)?.takeIf { it != SkillResult.unreviewed }
        val trialNames = events.filterIsInstance<RunEvent.State>().filter { it.name == "knowledge_trial_used" }.map { it.detail }.distinct()
        if (trial != null) trialNames.forEach { name -> guarded(null) { appDrafts?.recordTrial(name, trial == SkillResult.verified) } }

        val changes = a.saved.toMutableList()
        val store = store
        val extractor = extractor
        // If there is no running number, there will be no prompt. The user cannot see it and cannot undo it: no extraction.
        val learnable = a.origin == RunOrigin.Ui && a.end is TaskState.Succeeded
        val readWeb = events.filterIsInstance<RunEvent.Observed>().any { it.place?.kind in setOf(PlaceKind.Site, PlaceKind.Page) }
        // The task of reading notifications is the same as reading web pages: most of what the user said this time is in response to what others have written, and is not automatically extracted.
        val readNotices = events.filterIsInstance<RunEvent.Activity>().any { it.label == NOTICES_READ }
            // The same goes for bringing the paragraph obtained from the notification when starting work (there is that paragraph in the operation record; when the record cannot be read, there is also a.noticeTainted)
            || events.filterIsInstance<RunEvent.State>().any { it.name == ObservedContext.RUN_STATE }
        if (learnable && !readWeb && !readNotices && !a.noticeTainted && a.runId != null && store != null && extractor != null && switches.autoRemember && a.utterances.isNotEmpty()) {
            val now = store.clock()
            changes += guarded(emptyList()) {
                yieldToForeground()
                extractor.extract(a.utterances, MemoryExtractor.related(a.utterances, store.items.value), store) { q ->
                    MemorySource("user_said", q, a.conversationId, now, a.origin.name)
                }
            }
        }

        // Practice only from what has been accomplished: If the answer is truthfully it was not accomplished, only a part of it was accomplished, or it was not judged to be accomplished, there will be no drafting
        val done = learnable && LearnGate.done(a.end, a.outcome)
        if (done) draft(a, events, followed.toList())?.let(skillNotes::add)
        // App Knowledge is also learned from unfinished and stumbling operations (whether it is worth it or not will be judged by AppKnowledgeDrafter based on experience)
        if (a.origin == RunOrigin.Ui) skillNotes += draftApps(a, events)
        return RunNotes(a.conversationId, a.runId.orEmpty(), MemoryExtractor.notes(changes), a.usedMemory, skillNotes)
    }

    /**
     * Each skill is read and rewritten separately (note the results at the same time as other tasks without losing the result); mistakes in one will not affect the others.
     * As a result, only the skills that I followed this time were recorded ([followed], see [SkillFollow]): I just didn’t remember what I had read;
     * If you follow more than one copy, you can't tell who owns the result, and don't remember one copy, lest the unused skills will be recorded as failed and deactivated (#569).
     */
    private suspend fun recordOutcomes(followed: Set<String>, used: List<RunEvent.SkillUsed>, end: TaskState, outcome: RunOutcome): List<SkillNote> {
        val result = SkillOutcomes.resultOf(end, outcome) ?: return emptyList()
        if (followed.size != 1) return emptyList()
        return used.filter { it.name in followed }.groupBy { it.name }.mapNotNull { (name, uses) ->
            val next = guarded(null) {
                skills.update(name) { s -> if (s.status == SkillStatus.active || s.status == SkillStatus.trial) SkillOutcomes.record(s, result, followed = true) else null }
            } ?: return@mapNotNull null
            when (next.status) {
                SkillStatus.suspended -> SkillNote(tr(R.string.skill_suspended, name), suspended = name)
                SkillStatus.active -> if (uses.isNotEmpty() && result == SkillResult.verified) SkillNote(tr(R.string.skill_verified, name)) else null
                else -> null
            }
        }
    }

    private suspend fun draft(a: RunAftermath, events: List<RunEvent>, used: List<String>): SkillNote? {
        val d = drafter ?: return null
        val runId = a.runId ?: return null
        if (!switches.learnSkills) return null
        if (events.any { it is RunEvent.Replay && it.matched }) return null
        // If you make it according to your personal skills, the result will only be recorded once and will not be drafted; if you just read it and fail to follow it, you will not be blocked from drafting (this time I did it by myself)
        val followed = used.firstOrNull().takeIf { SkillOutcomes.resultOf(a.end, a.outcome) == SkillResult.verified }
        val done = a.end as? TaskState.Succeeded
        if (Eligibility.check(events, followed, a.tools, done = LearnGate.done(a.end, a.outcome)) != null) return null
        val r = guarded(null) {
            yieldToForeground()
            d.draft(DraftInput(runId, a.goal, done?.answer.orEmpty(), done?.sources.orEmpty(), events, a.toolNames, a.tools), skills, catalog)
        }
        val draft = r as? DraftResult.Draft ?: return null
        // An update to a pending draft: write back that draft, don’t start a new one
        val id = draft.replacesPending ?: ids()
        guarded(Unit) { skills.putPending(id, draft.skill) }
        if (autoApprove) {
            guarded(null) { skills.approve(id) }
            return null
        }
        val description = FrontMatter.parse(draft.skill.markdown).first["description"] as? String ?: draft.skill.name
        return SkillNote(tr(R.string.skill_learned, description), draftId = id)
    }

    /** Each App that has been moved this time and has knowledge entries will be judged once; the same App will not be drafted if there are revisions to be confirmed. */
    private suspend fun draftApps(a: RunAftermath, events: List<RunEvent>): List<SkillNote> {
        val drafter = appDrafter ?: return emptyList()
        val drafts = appDrafts ?: return emptyList()
        val knowledge = a.knowledge ?: return emptyList()
        val runId = a.runId ?: return emptyList()
        if (!switches.learnSkills) return emptyList()
        val run = AppRunInput(runId, a.goal, a.end, a.outcome, events, a.tools)
        return AppKnowledgeDrafter.touched(events, a.tools, knowledge).mapNotNull { app ->
            if (guarded(true) { drafts.all().any { it.appName == app.name && it.stage == AppKnowledgeStage.Draft } }) return@mapNotNull null
            val current = guarded(null) { drafts.inUse(app.name) }
            val draft = guarded(null) {
                yieldToForeground()
                drafter.draft(run, app, knowledge.builtIn(app.name), current, ids(), events.lastOrNull()?.atMs ?: 0L)
            } ?: return@mapNotNull null
            if (!guarded(false) { drafts.putPending(draft) }) return@mapNotNull null
            SkillNote(tr(if (draft.revises != null) R.string.skill_app_revised else R.string.skill_app_draft, app.display))
        }
    }

    /** Any mistakes made in each step of learning will not affect other steps; cancellations will be thrown out as usual. */
    private suspend fun <T> guarded(fallback: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        fallback
    }

    /** Ending long picture: Replay this time events to get the screen/edge fragment, press the screen id to merge into the saved picture. Failure only counts and does not affect the mission outcome. */
    private suspend fun growGraphs(a: RunAftermath, events: List<RunEvent>) {
        val store = screenMaps ?: return
        if (a.origin != RunOrigin.Ui) return
        val fragments = ScreenMapBuilder().apply(a.runId ?: "", events)
        if (fragments.isEmpty()) return
        guarded(Unit) {
            withContext(Dispatchers.IO) { ScreenMapGrower.grow(store, fragments) }
        }
    }

    companion object {
        /** Send the results notification first, and then learn in the background: users see the results first, and it doesn’t matter if they learn things slowly. */
        suspend fun launchAfter(scope: CoroutineScope, notify: suspend () -> Unit, learn: suspend () -> Unit): Job {
            notify()
            return scope.launch { learn() }
        }
    }
}
