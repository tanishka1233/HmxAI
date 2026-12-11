package com.hmx.assistant.memory.ui

import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.core.learn.memory.MemoryIndex
import com.hmx.assistant.core.learn.memory.MemoryItem
import com.hmx.assistant.core.learn.memory.MemoryKind
import com.hmx.assistant.core.learn.memory.MemoryRejected
import com.hmx.assistant.core.learn.memory.MemorySource
import com.hmx.assistant.core.learn.memory.MemoryStatus
import com.hmx.assistant.core.learn.memory.MemoryStore
import com.hmx.assistant.core.learn.memory.TaskMemory
import com.hmx.assistant.core.learn.memory.TaskMemoryStore
import com.hmx.assistant.core.learn.knowledge.FrontMatter
import com.hmx.assistant.core.learn.skills.SkillDrafter
import com.hmx.assistant.core.learn.skills.SkillImport
import com.hmx.assistant.core.assembly.knownToolNames
import com.hmx.assistant.core.learn.skills.PersonalSkill
import com.hmx.assistant.core.learn.skills.PersonalSkills
import com.hmx.assistant.core.learn.skills.SkillStatus
import com.hmx.assistant.core.learn.knowledge.AppKnowledgeDraftStore
import com.hmx.assistant.core.learn.knowledge.AppKnowledgeDrafter
import com.hmx.assistant.core.learn.knowledge.AppKnowledgeStage
import com.hmx.assistant.core.learn.knowledge.AppKnowledgeTrial
import com.hmx.assistant.settings.MemorySettings
import com.hmx.assistant.settings.MemorySwitches
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import com.hmx.assistant.i18n.uiLocale
import com.hmx.assistant.core.assembly.knownTools
import com.hmx.assistant.core.tool.Verb
import com.hmx.assistant.settings.ui.models.edit
import com.hmx.assistant.voice.ui.nameOf

/** Three paragraphs on the page: what has been noted, personal skills, and what is waiting for your confirmation (practices to be approved + skills and App knowledge draft). */
enum class Segment { Memories, Skills, Pending }

/** A memory in the list;[source] is "You said: "..." on October 23rd" or "You wrote it in your hand". */
data class Row(
    val id: String, val kind: MemoryKind, val content: String, val keywords: List<String>, val source: String,
    val pinned: Boolean, val pending: Boolean, val replaces: String?,
)

/** [clearStage]: 0 not clearing, 1 first confirmation, 2 second confirmation. [message] is a one-time reminder (such as "I won't remember this kind of information"). */
data class MemoryUi(
    val segment: Segment = Segment.Memories,
    val query: String = "",
    val pending: List<Row> = emptyList(),
    val rows: List<Row> = emptyList(),
    val brokenNotice: String? = null,
    val switches: MemorySwitches = MemorySwitches(),
    val message: String? = null,
    val clearStage: Int = 0,
    val skills: SkillsUi = SkillsUi(),
) {
    /** The number of items in the "To be confirmed" section: memories to be approved + skill drafts + App knowledge drafts that have not yet been confiscated. */
    val pendingCount: Int get() = pending.size + skills.drafts.size + skills.appKnowledge.count { it.stage == AppKnowledgeStage.Draft }
}

/**
 * The status of the "Memory and Skills" page: segmentation, search (empty queries are sorted in reverse order of update time), practices to be approved pinned, edited, pinned, deleted, handwritten addition,
 * Clear all (two confirmations) and three switches. See [SkillsUi] for skill segments.
 */
class MemoryViewModel(
    private val store: MemoryStore,
    private val settings: MemorySettings,
    private val skills: PersonalSkills?,
    scope: CoroutineScope,
    brokenNotice: StateFlow<String?> = MutableStateFlow(null),
    /** Clear all: delete memory files, save bad files, and personal skills and re-key. */
    private val wipe: () -> Unit = { store.clearAll() },
    private val clock: () -> Long = System::currentTimeMillis,
    /** A memory was deleted: the prompts pointing to it in the dialogue were also removed. */
    private val onForgotten: (String) -> Unit = {},
    /** Verify the tool name mentioned when accepting modified skills. */
    private val toolNames: Set<String> = knownToolNames(),
    /** The name of the tool for running skill scripts. */
    private val scriptTool: String? = knownTools().nameOf(Verb.RunBundledScript),
    /** When accepting modified skills: When it comes to tools for running scripts, the script must be marked as runnable in the list. */
    private val runnableScripts: Set<String> = emptySet(),
    private val appDrafts: AppKnowledgeDraftStore? = null,
    /** Built-in skill name: Imported skills cannot be used. */
    private val builtinSkillNames: Set<String> = emptySet(),
    /** Clear the local track after accepting, rejecting or deleting the demonstration draft. */
    private val onSkillRetired: (PersonalSkill) -> Unit = {},
    /** Cross-session task summary; null when the switch is off or not given. */
    private val taskMemory: TaskMemoryStore? = null,
) {
    private val local = MutableStateFlow(MemoryUi())
    private val skillsVersion = MutableStateFlow(0)

    /** Cross-session task summary (newest first); always empty when switch is off. */
    val tasks: StateFlow<List<TaskMemory>> = taskMemory?.items ?: MutableStateFlow(emptyList())

    val ui: StateFlow<MemoryUi> = combine(local, store.items, settings.switches, brokenNotice, skillsVersion) { l, items, sw, broken, _ ->
        val all = filtered(items, l.query)
        l.copy(
            pending = all.filter { it.status == MemoryStatus.pending }.map(::row),
            rows = all.filter { it.status == MemoryStatus.active }.map(::row),
            brokenNotice = broken, switches = sw,
            skills = skillsUi(),
        )
    }.stateIn(scope, SharingStarted.Eagerly, MemoryUi())

    fun select(s: Segment) = local.update { it.copy(segment = s) }
    fun search(q: String) = local.update { it.copy(query = q) }
    fun dismissMessage() = local.update { it.copy(message = null) }

    fun edit(id: String, content: String, keywords: List<String>) =
        report(store.update(id, content, keywords, MemorySource("manual", atMs = clock())).exceptionOrNull())
    fun setPinned(id: String, pinned: Boolean) = store.setPinned(id, pinned)
    fun delete(id: String) {
        if (store.forget(id).isSuccess) onForgotten(id)
    }
    fun approve(id: String) { store.approve(id) }
    /**
     * "Don't" on a pending procedure: an update returns to its previously approved content and stays active;
     * only a brand-new entry has no previous content and is deleted (same path as the result card).
     */
    fun reject(id: String) {
        if (store.rejectPending(id, token = null) && store.items.value.none { it.id == id }) onForgotten(id)
    }

    fun add(kind: MemoryKind, content: String, keywords: List<String>) =
        report(store.add(kind, content, keywords, MemorySource("manual", atMs = clock())).exceptionOrNull())

    fun requestClear() = local.update { it.copy(clearStage = 1) }
    fun cancelClear() = local.update { it.copy(clearStage = 0) }
    fun confirmClear() {
        val stage = local.value.clearStage
        if (stage == 2) wipe()
        local.update { it.copy(clearStage = if (stage == 1) 2 else 0) }
        skillsVersion.update { it + 1 }
    }

    fun setSwitches(transform: (MemorySwitches) -> MemorySwitches) = settings.update(transform)

    /** Delete a task summary (experience cache for cross-session retrieval). */
    fun deleteTask(id: String) { taskMemory?.forget(id) }

    private fun report(e: Throwable?) {
        val msg = when ((e as? MemoryRejected)?.code) {
            null -> null
            "sensitive" -> tr(R.string.memory_sensitive)
            "too_long" -> tr(R.string.memory_too_long)
            "memory_full" -> tr(R.string.memory_full)
            "unavailable" -> tr(R.string.memory_unavailable)
            else -> tr(R.string.memory_not_changed)
        }
        if (msg != null) local.update { it.copy(message = msg) }
    }

    private fun filtered(items: List<MemoryItem>, query: String): List<MemoryItem> =
        if (query.isBlank()) items.sortedByDescending { it.updatedAt }
        // Settings search is a user-initiated lookup: a word that appears inside a sentence must still find the entry.
        else MemoryIndex(items).lookup(query, items.size.coerceAtLeast(1), includePending = true).map { it.first }

    private fun row(m: MemoryItem) = Row(m.id, m.kind, m.content, m.keywords, sourceLine(m.source), m.pinned, m.status == MemoryStatus.pending, m.replaces)

    // ----Skill segmentation----
    private fun skillsUi(): SkillsUi = skills?.let { SkillsUi.of(it, appDrafts) } ?: SkillsUi()
    private fun skillsChanged() = skillsVersion.update { it + 1 }

    /**
     * Accept the draft; [edited] is the full text modified by the user. It must pass the format and security check just like the draft, but it will not be accepted and explained.
     * If the imported draft was written by someone else, it will be checked again if it has not been modified; if the draft of self-study is drafted, it has been checked according to the running tool at that time, and if it has not been changed, it will not be checked again.
     */
    fun approveSkill(draftId: String, edited: String? = null) {
        val p = skills ?: return
        val checked = edited ?: p.drafts()[draftId]?.takeIf { it.imported }?.markdown
        val problem = checked?.let { SkillDrafter.validate(it, toolNames, scriptTool, runnableScripts) }
        if (problem != null) {
            local.update { it.copy(message = SKILL_PROBLEMS[problem] ?: tr(R.string.skill_bad_format)) }
            return
        }
        val before = p.drafts()[draftId]
        if (p.approve(draftId, edited) == null) {
            local.update { it.copy(message = tr(R.string.skill_changed)) }
        } else before?.let(onSkillRetired)
        skillsChanged()
    }

    fun rejectSkill(draftId: String) {
        val before = skills?.drafts()?.get(draftId)
        skills?.reject(draftId)
        before?.let(onSkillRetired)
        skillsChanged()
    }

    /**
     * Import the full text of skills shared by others: after verification, put it into "To be confirmed" and switch to it, and return null; however, the reason will be returned, and the import box will display it by itself (the box is still open, and the pasted words will not be lost).
     */
    fun importSkill(text: String): String? {
        val p = skills ?: return tr(R.string.skill_bad_format)
        return when (val r = SkillImport.prepare(text, p, builtinSkillNames, toolNames, scriptTool, runnableScripts, UUID.randomUUID().toString(), clock())) {
            is SkillImport.Result.Ready -> {
                p.putPending(r.id, r.skill)
                skillsChanged()
                local.update { it.copy(segment = Segment.Pending, message = tr(R.string.skill_imported)) }
                null
            }
            is SkillImport.Result.Rejected -> SKILL_PROBLEMS[r.problem] ?: tr(R.string.skill_bad_format)
        }
    }

    fun approveAppDraft(id: String) { appDrafts?.approve(id); skillsChanged() }
    fun rejectAppDraft(id: String) { appDrafts?.reject(id); skillsChanged() }

    fun suspendSkill(name: String) = changeSkill(name) { it.copy(status = SkillStatus.suspended) }

    /** Clear old results when restoring to avoid being deactivated immediately next time something goes wrong. */
    fun restoreSkill(name: String) = changeSkill(name) {
        it.copy(status = it.restoredStatus(), outcomes = emptyList())
    }

    fun deleteSkill(name: String) {
        val before = skills?.get(name)
        skills?.remove(name)
        before?.let(onSkillRetired)
        skillsChanged()
    }

    fun restorePreviousSkill(name: String) {
        val p = skills ?: return
        val revision = p.revisions(name).firstOrNull() ?: return
        if (!p.restore(revision.id)) local.update { it.copy(message = tr(R.string.skill_restore_failed)) }
        skillsChanged()
    }

    private fun changeSkill(name: String, change: (PersonalSkill) -> PersonalSkill) {
        val p = skills ?: return
        p.get(name)?.let { p.put(change(it)) }
        skillsChanged()
    }

    companion object {
        private val SKILL_PROBLEMS get() = mapOf(
            "sensitive" to tr(R.string.memory_sensitive),
            "invalid_name" to tr(R.string.skill_invalid_name),
            "missing_description" to tr(R.string.skill_missing_description),
            "missing_section" to tr(R.string.skill_missing_section),
            "too_long" to tr(R.string.skill_too_long),
            "unknown_tool" to tr(R.string.skill_unknown_tool),
            "builtin_name" to tr(R.string.skill_builtin_name),
            "draft_pending" to tr(R.string.skill_draft_pending),
        )

        fun sourceLine(s: MemorySource): String =
            if (s.type == "manual") tr(R.string.memory_manual)
            else SimpleDateFormat(tr(R.string.date_pattern_md), uiLocale()).format(Date(s.atMs)).let { day ->
                // MAX I summarized it myself: the quote is the sentence that the user made the request, it cannot be said as "what you said"
                if (s.type == com.hmx.assistant.core.learn.memory.MemoryContext.INFERRED) tr(R.string.memory_inferred, day, s.quote.orEmpty())
                else if (s.channel != null && s.channel != "Ui") tr(R.string.memory_said_via, day, s.channel, s.quote.orEmpty())
                else tr(R.string.memory_said, day, s.quote.orEmpty())
            }
    }
}

/**
 * A App knowledge supplement. To be confirmed: [revision] to true is the revision of the one currently in use, otherwise it is the first addition;
 * [changedLines] is the line added or removed relative to the current copy (relatively blank when first added).
 * [replaced]: The accepted revision is in trial and temporarily replaces this one (not injected; the revision will be replaced after it is archived).
 */
data class AppKnowledgeRow(val id: String, val name: String, val markdown: String, val stage: AppKnowledgeStage,
    val revision: Boolean = false, val changedLines: List<String> = emptyList(), val replaced: Boolean = false)

/** The content of the skills section: drafts to be accepted and personal skills that have been accepted (those currently used first). */

data class SkillsUi(val drafts: List<SkillRow> = emptyList(), val installed: List<SkillRow> = emptyList(),
    val appKnowledge: List<AppKnowledgeRow> = emptyList()) {
    companion object {
        fun of(skills: PersonalSkills, appDrafts: AppKnowledgeDraftStore? = null): SkillsUi {
            val installed = skills.list()
            val byName = installed.associateBy { it.name }
            val drafts = skills.drafts().map { (id, d) ->
                row(id, d).copy(changedLines = d.replacesDraftOf?.let { byName[it] }?.let { changedLines(it.markdown, d.markdown) }.orEmpty())
            }
            val all = appDrafts?.all().orEmpty()
            val byId = all.associateBy { it.id }
            val appRows = all.filter { it.stage != AppKnowledgeStage.Archived }.map { d ->
                val row = AppKnowledgeRow(d.id, d.display.ifBlank { d.appName }, d.markdown, d.stage)
                if (d.stage != AppKnowledgeStage.Draft) row.copy(replaced = AppKnowledgeTrial.inUse(all, d.appName)?.id != d.id)
                else row.copy(revision = d.revises != null,
                    changedLines = changedLines(d.revises?.let { byId[it] }?.markdown?.let(AppKnowledgeDrafter::facts).orEmpty(), d.markdown))
            }
            return SkillsUi(drafts, installed.sortedBy { it.status == SkillStatus.suspended }.map { row(it.name, it, skills) }, appRows)
        }

        private fun row(id: String, s: PersonalSkill, skills: PersonalSkills? = null): SkillRow {
            val meta = FrontMatter.parse(s.markdown).first
            return SkillRow(
                id, s.name, (meta["display"] as? String)?.takeIf { it.isNotBlank() } ?: s.name, meta["description"] as? String ?: "",
                s.markdown, suspended = s.status == SkillStatus.suspended, trial = s.status == SkillStatus.trial,
                canRestore = skills?.revisions(s.name)?.isNotEmpty() == true,
                recent = s.outcomes.takeLast(3).map(::outcomeLabel),
                userCreated = s.createdByUser,
                imported = s.imported,
            )
        }

        /** Update the draft compared to the original one (skill or App knowledge supplement): "+" added lines, "-" removed lines (no more blank lines). */
        fun changedLines(old: String, new: String): List<String> {
            val before = old.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            val after = new.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            return after.filter { it !in before }.map { "+ $it" } + before.filter { it !in after }.map { "- $it" }
        }

        private fun outcomeLabel(o: String) = when (o) {
            "verified" -> tr(R.string.verify_passed)
            "unverified" -> tr(R.string.verify_unverified)
            "verifier_rejected" -> tr(R.string.verify_returned)
            else -> tr(R.string.capsule_failed)
        }
    }
}

/** [id] is the draft number (the accepted one is the skill name); [changedLines] is the changed line in the updated draft relative to the original skill. */
data class SkillRow(
    val id: String, val name: String, val display: String, val description: String, val markdown: String,
    val suspended: Boolean = false, val trial: Boolean = false, val canRestore: Boolean = false,
    val recent: List<String> = emptyList(), val changedLines: List<String> = emptyList(),
    /** What the user asked to write down in the task (not learned from the completed task). */
    val userCreated: Boolean = false,
    /** Imported from the full text shared by others. */
    val imported: Boolean = false,
)
