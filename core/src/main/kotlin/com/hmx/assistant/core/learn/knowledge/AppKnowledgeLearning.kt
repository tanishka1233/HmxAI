package com.hmx.assistant.core.learn.knowledge

import com.hmx.assistant.core.agent.FailKind
import com.hmx.assistant.core.agent.LearnGate
import com.hmx.assistant.core.agent.RunOutcome
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.learn.memory.SensitiveFilter
import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.learn.skills.ActionDigest
import com.hmx.assistant.core.learn.skills.ActionLine
import com.hmx.assistant.core.learn.skills.Eligibility
import com.hmx.assistant.core.learn.skills.SkillDrafter
import com.hmx.assistant.core.tool.ToolIndex
import com.hmx.assistant.core.tool.Verb
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable

@Serializable
enum class AppKnowledgeStage { Draft, Trial, Verified, Archived }

/**
 * A version of App's self-study supplement (a short list of just facts, appended to this App's instructions).
 * [lesson]: Learned from unfinished or stumbling operations; [revises]: The supplement that App was using when drafting, and this is its revision (the first supplement was null).
 */
@Serializable
data class AppKnowledgeDraft(val id: String, val appName: String, val packageName: String,
    val markdown: String, val sourceRun: String, val stage: AppKnowledgeStage, val createdAt: Long,
    val trialOutcomes: List<Boolean> = emptyList(), val lesson: Boolean = false, val revises: String? = null,
    /** The App name shown to the user (such as "Settings"); there is no old record, and the interface returns to [appName]. */
    val display: String = "")

/** When injected, it is attached to App to explain the self-study supplement; [trial] is still on trial when it is true and has not been used for completed tasks. */
data class LearnedNote(val text: String, val trial: Boolean)


/**
 * Self-taught App knowledge. Each App has at most one copy to be confirmed ([AppKnowledgeStage.Draft]) and only one copy ([inUse]) to be injected.
 * The accepted revision temporarily replaces the revised copy (that copy is not injected or deleted) during the trial period; the old revision is archived when the revision is made official, and the old revision is replaced when the revision is archived.
 */
interface AppKnowledgeDraftStore {
    fun all(): List<AppKnowledgeDraft>
    /** If the same App has yet to be confirmed, or [AppKnowledgeDraft.revises] is not the one injected now (outdated revision), it will not be accepted and false will be returned. */
    fun putPending(draft: AppKnowledgeDraft): Boolean
    /**
     * The revised copy that is not the one injected now (outdated) will not be accepted, archived on the spot, and returned to false. After receiving, archiving, and trying to modify the current copy,
     * Archive the same App out-of-date pending revisions so that they don't block future drafts.
     */
    fun approve(id: String): Boolean
    fun reject(id: String): Boolean
    /** The run of the trial copy is over: [good] It is calculated this time ([LearnGate]); press [AppKnowledgeTrial.next] to convert to official, keep or archive. */
    fun recordTrial(appName: String, good: Boolean): AppKnowledgeDraft?
    fun notes(): Map<String, LearnedNote>

    /** This App now injects that supplement. */
    fun inUse(appName: String): AppKnowledgeDraft? = AppKnowledgeTrial.inUse(all(), appName)
}

/** How to change the stage of the trial results; it is the same as personal skills: if it is successfully completed, it will be transferred to the formal level. If it is learned from experience, it should be filed if it fails twice in a row, and if it fails once, it will be filed. */
object AppKnowledgeTrial {
    const val LESSON_BAD_STREAK = 2

    fun next(d: AppKnowledgeDraft, good: Boolean): AppKnowledgeDraft {
        val outcomes = d.trialOutcomes + good
        val stage = when {
            good -> AppKnowledgeStage.Verified
            !d.lesson -> AppKnowledgeStage.Archived
            outcomes.size >= LESSON_BAD_STREAK && outcomes.takeLast(LESSON_BAD_STREAK).none { it } -> AppKnowledgeStage.Archived
            else -> AppKnowledgeStage.Trial
        }
        return d.copy(stage = stage, trialOutcomes = outcomes)
    }

    /** The copy injected in [rows] in [appName] is trial or verified and has not been temporarily replaced by a revision in trial. */
    fun inUse(rows: List<AppKnowledgeDraft>, appName: String): AppKnowledgeDraft? {
        val app = rows.filter { it.appName == appName }
        val shadowed = app.filter { it.stage == AppKnowledgeStage.Trial }.mapNotNull { it.revises }.toSet()
        return app.firstOrNull { (it.stage == AppKnowledgeStage.Trial || it.stage == AppKnowledgeStage.Verified) && it.id !in shadowed }
    }
}

/** A run to look at for drafting: [end] and [outcome] are its endings with hand-off answers. */
data class AppRunInput(
    val runId: String, val goal: String, val end: TaskState, val outcome: RunOutcome, val events: List<RunEvent>, val tools: ToolIndex,
)

/**
 * What kind of process does a run in a certain App belong to: [Done] is successfully completed; [Bumpy] is completed but an error occurs on the way, the interface does not change, or returns back and forth;
 * [NotDone] Not completed or only partially completed. The latter two are lessons for "taking less detours next time". [wire] is the ending written to the model in the request.
 */
enum class AppRunKind(val wire: String) { Done("done"), Bumpy("bumpy"), NotDone("not_done") }

/**
 * Write the process of running in a certain App as a revision of the knowledge supplement of this App: please make a model (without tools) and give it the built-in instructions of this App,
 * For supplements, endings and streamlined action lists that are in use (with error codes, the interface has not changed), the full text after the modification is required; if there is nothing worth adding (the most common), nothing will be produced.
 *
 * The returned supplement will be accepted as it is; the complete copy with passwords, verification codes and the like will not be accepted.
 */
class AppKnowledgeDrafter(private val model: ChatModel) {
    suspend fun draft(run: AppRunInput, app: KnowledgeEntry, builtIn: String?, current: AppKnowledgeDraft?, id: String, atMs: Long): AppKnowledgeDraft? {
        if (app.surface != Surface.Android || app.packages.isEmpty()) return null
        if (Eligibility.interrupted(run.events) != null || run.events.any { it is RunEvent.Replay && it.matched }) return null
        val lines = ActionDigest.of(run.events, run.tools).filter { it.where in app.packages }
        val kind = kind(run.end, run.outcome, lines, run.tools) ?: return null
        // For supplements that have been verified, if they are successfully completed at one time, it probably does not mean that there is something new (the model will only reply NONE): No please
        if (kind == AppRunKind.Done && current?.stage == AppKnowledgeStage.Verified) return null
        val said = when (val end = run.end) {
            is TaskState.Succeeded -> end.answer
            is TaskState.Failed -> end.reason
            else -> return null
        }
        val existing = current?.let { facts(it.markdown) }
        val request = Prompts.fill(INPUT, mapOf(
            "app" to app.display + " (" + app.packages.joinToString(", ") + ")",
            "outcome" to kind.wire,
            "goal" to run.goal,
            "said" to said,
            "built_in" to builtIn.orEmpty(),
            "current" to existing.orEmpty(),
            "actions" to ActionDigest.render(lines),
        ))
        val reply = try {
            model.complete(PROMPT, listOf(Message(Role.User, listOf(Part.Text(request)), Author.MAX)), emptyList())
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { return null }
        val raw = SkillDrafter.stripFence(reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
        if (raw.isEmpty() || raw.equals(NOTHING, ignoreCase = true)) return null
        if (!valid(raw, run.tools)) return null
        val facts = raw.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        if (facts == existing) return null
        return AppKnowledgeDraft(id, app.name, app.packages.first(), facts, run.runId, AppKnowledgeStage.Draft, atMs,
            lesson = kind != AppRunKind.Done, revises = current?.id, display = app.display)
    }

    companion object {
        /** When it is successfully completed, it will be worth writing if there are at least so many effective steps in this App (the same threshold as personal skill drafting). */
        const val MIN_DONE_ACTIONS = Eligibility.MIN_ACTIONS
        /** The lesson is that you have to move at least this many steps in this App: most of the ones that stop after one or two steps are stuck at the beginning (not logged in, unable to open), and the interface cannot be explained. */
        const val MIN_LESSON_ACTIONS = 3
        /** If there are so many actions that make errors or the interface does not change, it will be considered a stumbling block: once there is no click, it often happens, and twice it means that the entrance or interface is different from expected. */
        const val BUMPY_MISSES = 2
        /** Returning so many times means you have taken a detour: it is common to return once after reading the details, but twice you probably went to the wrong entrance and returned. */
        const val BUMPY_BACKS = 2
        /** Supplement no more than this many items and this many words: When injecting, it should be appended to the description and should not be longer than the description itself. */
        const val MAX_FACTS = 12
        const val MAX_CHARS = 1500
        /** The model only responds with this word when it says "nothing worth fixing". */
        const val NOTHING = "NONE"

        val PROMPT: String by lazy { Prompts.role("app_knowledge") }
        private val INPUT: String by lazy { Prompts.role("app_knowledge_input") }

        private val TOOL_MENTION = Regex("`([a-z][a-z0-9_]*)`")
        /**
         * A supplementary fact line: remove the header, title and blank lines, not add the ones starting with "-". The old version drafted the entire APP.md,
         * In this way, you can continue to revise and compare which lines have been changed.
         */
        fun facts(markdown: String): String = FrontMatter.parse(markdown).second.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .joinToString("\n") { if (it.startsWith("- ")) it else "- " + it.removePrefix("-").removePrefix("*").trim() }

        /** What kind of experience does this run in [app] count; what is not worth learning is null (cancelled, failed to be judged, failed to be verified, and had too few actions). */
        fun kind(end: TaskState, outcome: RunOutcome, lines: List<ActionLine>, tools: ToolIndex): AppRunKind? {
            val misses = lines.count { it.error != null || it.changed == false }
            val backs = lines.count { tools.verb(it.tool) == Verb.Back }
            val bumpy = lines.size >= MIN_LESSON_ACTIONS && (misses >= BUMPY_MISSES || backs >= BUMPY_BACKS)
            val notDone = (end is TaskState.Succeeded && (outcome == RunOutcome.Partial || outcome == RunOutcome.NotPossible)) ||
                (end is TaskState.Failed && (end.kind == FailKind.GaveUp || end.kind == FailKind.StepLimit || end.kind == FailKind.TokenLimit))
            return when {
                LearnGate.done(end, outcome) -> when {
                    bumpy -> AppRunKind.Bumpy
                    lines.count { it.error == null } >= MIN_DONE_ACTIONS -> AppRunKind.Done
                    else -> null
                }
                notDone && lines.size >= MIN_LESSON_ACTIONS -> AppRunKind.NotDone
                else -> null
            }
        }

        /** Among the App that I have used on my mobile phone this time, there are a few knowledge entries (in order, one for each). App without entries has no place to add, so I won’t learn. */
        fun touched(events: List<RunEvent>, tools: ToolIndex, knowledge: KnowledgeStore): List<KnowledgeEntry> =
            ActionDigest.of(events, tools).mapNotNull { it.where }.distinct()
                .mapNotNull { knowledge.byPackage(it)?.takeIf { e -> e.surface == Surface.Android } }.distinctBy { it.name }

        /** There are only fact lines starting with "-", the number of entries and words is within the upper limit, the name of the unregistered tool is not mentioned, and the sensitive filtering fails. */
        private fun valid(facts: String, tools: ToolIndex): Boolean {
            val lines = facts.lines().filter { it.isNotBlank() }
            return lines.isNotEmpty() && lines.size <= MAX_FACTS && facts.length <= MAX_CHARS &&
                lines.all { it.startsWith("- ") && it.length > 4 } &&
                TOOL_MENTION.findAll(facts).all { it.groupValues[1] in tools.names } &&
                SensitiveFilter.hit(facts) == null
        }
    }
}
