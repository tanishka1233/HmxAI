package com.hmx.assistant.core.learn.skills

import com.hmx.assistant.core.net.jsonObjectOrNull
import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.learn.knowledge.FrontMatter
import com.hmx.assistant.core.learn.knowledge.PERSONAL_KIND
import com.hmx.assistant.core.learn.knowledge.GuideCatalog
import com.hmx.assistant.core.learn.memory.SensitiveFilter
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.screen.observation.ObsKind
import com.hmx.assistant.core.screen.observation.PlaceKind
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.safety.verify.AnswerSource
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import com.hmx.assistant.core.tool.ToolIndex
import com.hmx.assistant.core.tool.Verb
import com.hmx.assistant.core.net.UrlHost

/**
 * All inputs for drafting skills: [events] is the event of this run, [toolNames] is MAX the current tool name,
 * [tools] Actions performed by the search tool by name.
 */
/** [answer] is the final answer given to the user, and [sources] is the source of the answer found by the code (see [AnswerSource]). */
data class DraftInput(
    val runId: String, val goal: String, val answer: String, val sources: List<AnswerSource>, val events: List<RunEvent>,
    val toolNames: Set<String>, val tools: ToolIndex,
)

/** The actions of doing things (mobile phone, web page, sandbox); reading the screen, checking skills, finishing, etc. are not counted as steps. */
internal val ACTION_VERBS = setOf(Verb.Tap, Verb.Scroll, Verb.Swipe, Verb.TypeText, Verb.ClearText, Verb.Back, Verb.PressKey, Verb.LaunchApp, Verb.ShareText,
    Verb.Navigate, Verb.Upload, Verb.Tabs, Verb.RunCommand, Verb.RunBundledScript, Verb.WriteFile, Verb.ShareFile)

/** When it's worth drafting; switching versus evaluation mode is left to the caller's discretion. */
object Eligibility {
    const val MIN_ACTIONS = 5

    /** null = can be drafted; otherwise it is a reason not to draft. [done]: This run was completed ([com.hmx.assistant.core.agent.LearnGate]). */
    fun check(events: List<RunEvent>, followedPersonalSkill: String?, tools: ToolIndex, done: Boolean): String? {
        val ended = events.filterIsInstance<RunEvent.TaskEnded>().lastOrNull()
        return when {
            ended?.outcome != "succeeded" -> "not_succeeded"
            !done -> "not_done"
            // This time the user has asked MAX to write down the skills according to his wishes and will not start another draft.
            events.any { it is RunEvent.ToolResult && tools.verb(it.tool) == Verb.SkillSave && it.resultJson.contains("\"ok\":true") } -> "skill_saved"
            // Wrong actions are not counted as steps (the results may be truncated, please refer to the original text)
            events.count { it is RunEvent.ToolResult && tools.verb(it.tool) in ACTION_VERBS && !it.resultJson.contains("\"ok\":false") } < MIN_ACTIONS -> "too_few_actions"
            else -> interrupted(events) ?: "followed_personal_skill".takeIf { followedPersonalSkill != null }
        }
    }

    /** There is a part of this process that was not done by MAX by himself (skipping the takeover, completing it by the user, not agreeing to confirm), and nothing can be learned from it: return the reason, otherwise null. */
    fun interrupted(events: List<RunEvent>): String? = when {
        events.any { it is RunEvent.Takeover && it.outcome == "skipped" } -> "takeover_skipped"
        // Completed by the user himself: The route MAX has not been traveled
        events.any { it is RunEvent.Takeover && it.outcome == "user_finished" } -> "takeover_user_finished"
        events.any { it is RunEvent.Confirmation && it.decision in DECLINED } -> "confirmation_declined"
        else -> null
    }

    private val DECLINED = setOf("declined", "declined_before")
}

/**
 * One line of the action list: only the tool, target element name, location App or website ([where], the website is written as "website host name"), whether it is valid, and error code.
 * [typed]: This step is to enter text.
 */
data class ActionLine(
    val step: Int, val tool: String, val target: String?, val where: String?, val changed: Boolean?, val error: String?,
    val typed: Boolean = false,
)

/** Take a condensed action list from the running event. The full text of the screen is not fetched; the text of `type_text` is not fetched (rendered into `<input content>`). */
object ActionDigest {
    private val ELEMENT = Regex("\"ref\":\"(@e\\d+)\",\"role\":\"[^\"]*\",\"name\":(\"(?:[^\"\\\\]|\\\\.)*\")")
    private val CURRENT_APP = Regex("\"currentApp\":\"([^\"]+)\"")
    private val CURRENT_SITE = Regex("\"currentSite\":\"([^\"]+)\"")
    private val READS = setOf(Verb.Observe, Verb.ListElements)

    fun of(events: List<RunEvent>, tools: ToolIndex, maxLines: Int = 60): List<ActionLine> {
        val args = HashMap<Int, JsonObject>()
        var names = emptyMap<String, String>()
        // Which App is on the mobile phone, which site is on the web page; onWeb is which side are you at this moment?
        var app: String? = null
        var site: String? = null
        var onWeb = false
        val out = mutableListOf<ActionLine>()
        for (e in events) {
            when (e) {
                is RunEvent.ModelReply -> e.argsJson?.let(::parse)?.let { args[e.step] = it }
                is RunEvent.Observed -> if (e.kind == ObsKind.Read.wire) when (e.place?.kind) {
                    PlaceKind.Site -> { site = e.place.name; onWeb = true }
                    PlaceKind.Page -> UrlHost.of(e.place.name)?.let { site = it; onWeb = true }
                    PlaceKind.App -> { app = e.place.name; onWeb = false }
                    else -> Unit
                }
                is RunEvent.ToolResult -> {
                    // The screen reading result may be truncated into incomplete JSON, and each element is taken from the text ref→name, which is only used to name the target.
                    val verb = tools.verb(e.tool)
                    if (verb in READS) {
                        names = ELEMENT.findAll(e.resultJson).associate { m -> m.groupValues[1] to unquote(m.groupValues[2]) }
                        CURRENT_APP.find(e.resultJson)?.let { app = it.groupValues[1]; onWeb = false }
                        CURRENT_SITE.find(e.resultJson)?.let { site = it.groupValues[1]; onWeb = true }
                    } else {
                        // Where is the screen included in the action result also reported?
                        CURRENT_SITE.find(e.resultJson)?.let { site = it.groupValues[1]; onWeb = true }
                            ?: CURRENT_APP.find(e.resultJson)?.let { app = it.groupValues[1]; onWeb = false }
                    }
                    if (verb !in ACTION_VERBS || out.size >= maxLines) continue
                    val a = args[e.step]
                    fun arg(k: String) = (a?.get(k) as? JsonPrimitive)?.contentOrNull
                    if (verb == Verb.LaunchApp || verb == Verb.ShareText) arg("package")?.let { app = it; onWeb = false }
                    if (verb == Verb.Navigate) arg("url")?.let(UrlHost::of)?.let { site = it; onWeb = true }
                    val target = when (verb) {
                        // Only remember who it was shared with App, do not remember the text: it may contain personal information
                        Verb.LaunchApp, Verb.ShareText -> arg("package")
                        Verb.PressKey -> arg("key") ?: arg("keys")
                        // Only remember the site, not the URL: there may be personal information in the query string
                        Verb.Navigate -> arg("url")?.let(UrlHost::of)
                        Verb.Tabs -> arg("action")
                        // Commands, paths, and uploaded files may contain personal information: do not remember
                        Verb.RunCommand, Verb.RunBundledScript, Verb.WriteFile, Verb.ShareFile, Verb.Upload -> null
                        else -> arg("ref")?.let { names[it] }?.takeIf { it.isNotBlank() }
                    }
                    val result = parse(e.resultJson)
                    val error = (result?.get("error") as? JsonPrimitive)?.contentOrNull
                    val where = if (onWeb) site?.let { "Site $it" } else app
                    out += ActionLine(e.step, e.tool, target, where, e.changed, error, typed = verb == Verb.TypeText)
                }
                else -> Unit
            }
        }
        return out
    }

    /** The goal is not taken from the action of reading the screen. */

    fun render(lines: List<ActionLine>): String = lines.joinToString("\n") { l ->
        buildString {
            append(l.step).append(". ").append(l.tool)
            l.target?.let { append(" 「").append(it).append("」") }
            if (l.typed) append(" enter <content>")
            l.where?.let { append(" on ").append(it) }
            when {
                l.error != null -> append(" failed:").append(l.error)
                l.changed == true -> append(" took effect")
                l.changed == false -> append(" no visible change")
            }
        }
    }

    private fun parse(s: String): JsonObject? = try {
        Json.parseToJsonElement(s) as? JsonObject
    } catch (e: Exception) {
        null
    }

    private fun unquote(s: String) = try {
        (Json.parseToJsonElement(s) as? JsonPrimitive)?.contentOrNull ?: ""
    } catch (e: Exception) {
        ""
    }
}

sealed interface DraftResult {
    /**
     * [isUpdateOf]: The model determines that the same type of thing that already has personal skills is drafted as its update;
     * [replacesPending]: The same thing that counts as a draft to be confirmed is the number of that draft - put it back and replace it, don't start a new one.
     */
    data class Draft(val skill: PersonalSkill, val isUpdateOf: String?, val replacesPending: String? = null) : DraftResult
    data class Dropped(val reason: String) : DraftResult
}

/**
 * A single model call (without tools) writes the completed task into a skill draft, which is then verified by the code; however, it is discarded without disturbing the user.
 * What is sent to the model is the goal, the final answer, the source of the answer (which step was read where) and the action list; the value in the goal and the input text are replaced with placeholders, excluding the original text read.
 * Also list existing personal skills (together with drafts to be confirmed): This matter is of the same type as which one, and the model writes `updates: <name>` at the head to indicate that the code only checks that the name is indeed the matter.
 */
class SkillDrafter(private val model: ChatModel) {
    suspend fun draft(input: DraftInput, existing: PersonalSkills, catalog: GuideCatalog): DraftResult {
        // This time the value (the text and numbers entered this time within quotation marks in the target) is replaced with a placeholder, and the skill can be used next time when the target is changed;
        // The answers and the words on the screen are given as they are, and received as they are: the pages and button names inside are exactly the method itself.
        val literals = SkillRedactor.literals(input.goal, emptyList()) + SkillRedactor.textLiterals(typedTexts(input.events, input.tools))
        val keepDigits = catalogDigits(catalog)
        // The names of existing skills are given as they are (the numbers won’t match if they are changed); they are the user’s own skills, not this time’s values.
        val request = SkillRedactor.scrubNumbers(SkillRedactor.redact(request(input), literals), keepDigits) + "\n" + existingSkills(existing)
        val reply = try {
            model.complete(PROMPT, listOf(Message(Role.User, listOf(Part.Text(request)), Author.MAX)), emptyList())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return DraftResult.Dropped("model_error")
        }
        val redacted = SkillRedactor.redact(stripFence(reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }), literals)
        // First check it as it is: there are things like passwords and card numbers written in the draft, which means the drafting has gone astray, and the numbers will not be accepted even if they are replaced.
        if (SensitiveFilter.hit(redacted) != null) return DraftResult.Dropped("sensitive")
        // Which copy should be updated? Take it before changing the numbers: the number in the skill name is part of the name.
        val updates = (FrontMatter.parse(redacted).first["updates"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        val md = PersonalSkills.withoutField(SkillRedactor.scrubNumbers(redacted, keepDigits), "updates")

        validate(md, input.toolNames, input.tools.nameOf(Verb.RunBundledScript), catalog.runnableScripts())?.let { return DraftResult.Dropped(it) }
        val meta = FrontMatter.parse(md).first
        val name = meta["name"] as String

        // The model refers to a draft to be confirmed: replace that one (if it is an update of an existing skill, the new draft will update that one);
        // Refers to the one that has been accepted (in use, trial or deactivated): as its update. If the name does not match (there is no copy, it is a built-in skill), it will not be counted and will be treated as a new copy.
        val pending = updates?.let { u -> existing.drafts().entries.firstOrNull { it.value.name == u } }
        val updateOf = if (pending != null) pending.value.replacesDraftOf else updates?.takeIf { existing.get(it) != null }
        // New drafts cannot overwrite built-in skills, existing personal skills or drafts; any updated draft will use the name of the one being updated (overwrite it when accepting it, and the header name must match)
        if (pending == null && updateOf == null &&
            (existing.get(name) != null || existing.pending().any { it.name == name } || catalog.items.any { it.name == name }))
            return DraftResult.Dropped("name_taken")
        val finalName = pending?.value?.name ?: updateOf ?: name
        // Which run comes from is written in code: the numbers in the request are replaced by placeholders, and the model cannot copy the real run number.
        val finalMd = PersonalSkills.withField(PersonalSkills.withName(md, finalName), "learned_from", input.runId)

        val skill = PersonalSkill(
            name = finalName, markdown = finalMd, status = SkillStatus.pending, learnedFrom = input.runId, replacesDraftOf = updateOf,
            createdAt = input.events.lastOrNull()?.atMs ?: 0L, outcomes = emptyList(),
            baseHash = updateOf?.let { name -> existing.get(name)?.markdown?.let { PersonalSkills.fingerprint(it) } },
        )
        return DraftResult.Draft(skill, updateOf, pending?.key)
    }

    /** Existing personal skills (accepted ones at the front, drafts to be confirmed at the back, each listed by name), one line for each copy: name, display name, description. */
    private fun existingSkills(existing: PersonalSkills): String {
        val lines = (existing.list().sortedBy { it.name } + existing.pending().sortedBy { it.name }).map { s ->
            val meta = FrontMatter.parse(s.markdown).first
            "- ${s.name}(${meta["display"] as? String ?: s.name}):${meta["description"] as? String ?: ""}"
        }
        return "Existing personal skills (including pending drafts):" + if (lines.isEmpty()) "none" else "\n" + lines.joinToString("\n")
    }


    /** The text entered this time type_text (the password box has been replaced by *** in the record). */
    private fun typedTexts(events: List<RunEvent>, tools: ToolIndex): List<String> = events.filterIsInstance<RunEvent.ModelReply>()
        .filter { tools.verb(it.tool) == Verb.TypeText }
        .mapNotNull { e ->
            val o = Json.jsonObjectOrNull(e.argsJson ?: return@mapNotNull null)
            (o?.get("text") as? JsonPrimitive)?.contentOrNull?.takeIf { it != "***" }
        }

    /** The built-in skill names, display names, and numbers in the aliases (such as the name of Railway App) are retained in the draft. */
    private fun catalogDigits(catalog: GuideCatalog): Set<String> =
        catalog.items.filter { it.kind != PERSONAL_KIND }.flatMap { listOf(it.name, it.display) + it.aliases }
            .flatMap { Regex("\\d{2,}").findAll(SkillRedactor.norm(it)).map { m -> m.value }.toList() }.toSet()

    private fun request(input: DraftInput): String = buildString {
        appendLine("Run number: ${input.runId}")
        appendLine("Goal: ${input.goal}")
        appendLine("Final answer: ${input.answer}")
        if (input.sources.isNotEmpty()) {
            appendLine("Answer sources:")
            input.sources.forEach { s -> appendLine("- Step ${s.step} ${s.kind} ${s.place.orEmpty()}" + s.title?.let { "\"$it\"" }.orEmpty()) }
        }
        appendLine("Action list:")
        appendLine(ActionDigest.render(ActionDigest.of(input.events, input.tools)))
        append("Available tools:").append(input.toolNames.sorted().joinToString(", "))
    }

    companion object {
        /** The code block fence surrounding the model reply is removed. */
        fun stripFence(text: String): String {
            val t = text.trim()
            if (!t.startsWith("```")) return t
            return t.substringAfter('\n').removeSuffix("```").trim()
        }

        const val MAX_CHARS = 4000

        /**
         * Format and security verification of skill documents (drafts drafted and full texts revised and accepted by users all pass this level); by returning null, otherwise return reason:
         * The name is legal, has a description, has five complete sections, does not exceed [MAX_CHARS] words, the tool name in backticks is all in [toolNames], and the sensitive filter does not hit;
         * When talking about tools for running skill scripts ([scriptTool]), there must be at least one script path in the article, and all of them must be in [runnableScripts](marked as runnable in the list).
         */
        fun validate(md: String, toolNames: Set<String>, scriptTool: String?, runnableScripts: Set<String> = emptySet()): String? {
            val (meta, body) = FrontMatter.parse(md)
            val name = meta["name"] as? String
            if (name == null || !PersonalSkills.NAME.matches(name)) return "invalid_name"
            if ((meta["description"] as? String).isNullOrBlank()) return "missing_description"
            val headings = body.lines().filter { it.startsWith("## ") }
            if (SECTION_TITLES.any { titles -> headings.none { h -> titles.any { h.removePrefix("## ").trim().startsWith(it) } } }) return "missing_section"
            if (md.length > MAX_CHARS) return "too_long"
            if (TOOL_MENTION.findAll(md).any { it.groupValues[1] !in toolNames }) return "unknown_tool"
            if (scriptTool != null && TOOL_MENTION.findAll(md).any { it.groupValues[1] == scriptTool }) {
                val scripts = SCRIPT_PATH.findAll(md).map { it.value }.toList()
                fun runnable(path: String) = runnableScripts.any { it == path || it.endsWith("/$path") }
                if (scripts.isEmpty() || !scripts.all(::runnable)) return "unrunnable_script"
            }
            if (SensitiveFilter.hit(md) != null) return "sensitive"
            return null
        }
        val SECTIONS = listOf(
            "entrance", "steps", "What's easy to make mistakes",
            "How to calculate it (verify evidence)", "When to stop and hand it over to the user",
        )
        /** Titles accepted for each section: the canonical English ones plus the older Chinese ones still found in saved drafts. */
        private val SECTION_TITLES = listOf(
            listOf("entrance", "入口"),
            listOf("steps", "步骤"),
            listOf("What's easy to make mistakes", "容易出错的地方"),
            listOf("How to calculate it (verify evidence)", "怎样算办成"),
            listOf("When to stop and hand it over to the user", "什么时候停下交给用户"),
        )
        /** An identifier in the form of a tool name in backticks. */
        private val TOOL_MENTION = Regex("`([a-z][a-z0-9_]*)`")
        /** The skill script path in the article, such as `scripts/extract_pdf.py` or `skills/documents/scripts/extract_pdf.py`. */
        private val SCRIPT_PATH = Regex("[A-Za-z0-9_./-]*scripts/[A-Za-z0-9_./-]+\\.(?:py|mjs|js|sh)(?![A-Za-z0-9_])")

        val PROMPT: String by lazy { Prompts.role("skill_draft") }
    }
}
