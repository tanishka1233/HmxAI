package com.hmx.assistant.core.capability

import com.hmx.assistant.core.screen.uistate.ScreenFamily
import com.hmx.assistant.core.screen.uistate.Surface
import com.hmx.assistant.core.safety.guard.OffScreenGuard
import com.hmx.assistant.core.learn.knowledge.BundledScripts
import com.hmx.assistant.core.screen.observation.Look
import com.hmx.assistant.core.tool.AgentTool
import com.hmx.assistant.core.tool.ToolContext
import com.hmx.assistant.core.tool.ToolExecution
import com.hmx.assistant.core.tool.Verb
import kotlinx.serialization.json.JsonObject

/** Can the ability be used at this moment? */
sealed interface CapabilityStatus {
    data object Available : CapabilityStatus
    /** It works, but there are still some shortcomings (the operating environment is being prepared, and some functions are not available). */
    data class Degraded(val reason: String) : CapabilityStatus
    data class Unavailable(val reason: String) : CapabilityStatus
}

/**
 * What can be seen in each group of paragraphs when spelling the system prompt words: the tool name and switch sent to the model for this task;
 * [screens] There are several types of screens in the tools sent to the model in this task (mobile phones, web pages..., even if only the entrance is included).
 */
class PromptEnv(
    val offered: Set<String>, val inlineScreen: Boolean, val screens: Int = 1,
    /** Expanded abilities (including those that are not collected); null It means that everything is unfolded. The ability to collect is not given to your own paragraphs. */
    val open: Set<String>? = null,
    /** The expanded screens in [screens]. */
    val openScreens: Int = screens,
) {
    /** Ability [id] has been expanded (or not closed). */
    fun isOpen(id: String): Boolean = open == null || id in open

    /**
     * A line in a paragraph that is only true when certain tools are provided, starting with `<!-- needs: tool names, … -->`: Those tools are only left in the tool list for this task (remove the mark),
     * Otherwise, the entire row is omitted. Unmarked rows are left as is.
     */
    fun gate(text: String): String = text.lines().mapNotNull { line ->
        val m = NEEDS.find(line) ?: return@mapNotNull line
        val tools = m.groupValues[2].split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (tools.all { it in offered }) m.groupValues[1] + m.groupValues[3] else null
    }.joinToString("\n")

    private companion object {
        val NEEDS = Regex("^(\\s*)<!-- needs: ([a-z0-9_, ]+) -->\\s?(.*)$")
    }
}

/** The system prompts a group of paragraphs in the words; one group is given for each ability, and the core is also included. */
internal fun interface PromptSections {
    fun sections(env: PromptEnv): List<String>
}

/**
 * An ability (mobile phone, web page, sandbox...): own tools, paragraphs in system prompt words, screens and guards.
 * The core only knows capabilities through this interface; one instance per task, and the port is given at construction time.
 */
internal interface Capability : PromptSections {
    val id: String

    fun status(): CapabilityStatus

    /** This set of tools is expanded only when used (see [com.hmx.assistant.core.tool.ToolGroups]): there are only entrance tools at the beginning; all the tools that are not closed are always there. */
    val folds: Boolean get() = false

    /** When port availability changes with external selection, the directory and execution are rechecked each time; normal capabilities still freeze the deployment directory. */
    val dynamicAvailability: Boolean get() = false

    /** If you press this time ([task], this group will be expanded at the beginning (must be used); it will not be expanded by default. */
    fun preload(task: String): Boolean = false

    /** The user's sentence ([text]) is what the user typed after removing the description related to this ability (such as the page description on the browser page); if there is no such description, it is returned as it is. */
    fun userWords(text: String): String = text

    /** All tools that this capability may provide; whether this task can be used depends on the context of each tool. */
    fun tools(): List<AgentTool>

    /** The ability to have a screen gives the appearance of its set of screen tools (also when not connected to a port). */
    val family: ScreenFamily? get() = null

    /** Connected port screen; none for null. The set of screen tools for this ability only works on it. */
    val surface: Surface? get() = null

    /** It is given when the skill script can be run. */
    val scripts: BundledScripts? get() = null

    /** Start this task: Put the port and status that the tool will use into the tool context. */
    fun onTaskStart(ctx: ToolContext) {}

    /** The user answered the question in the task (answered the follow-up question and handed over the acceptance). */
    fun onUserAnswered(ctx: ToolContext) {}

    /**
     * To perform an external action (send, submit, see [com.hmx.assistant.core.action.OutwardPacing]) on the screen of this ability; [site] is the website where it is located or App.
     * After finishing, be sure to follow [onOutwardEnd]([done]: whether it succeeded).
     */
    fun onOutwardStart(ctx: ToolContext, site: String) {}

    fun onOutwardEnd(ctx: ToolContext, site: String, done: Boolean) {}

    /**
     * There is an action to change the screen ([verb]) on the screen of this ability: Stop for a while according to the rhythm of this ability (see [com.hmx.assistant.core.action.ActionExecutor],
     * Each step in a single step or a batch passes here). [outward]: This step is an external action (send, submit). The default is non-stop.
     */
    suspend fun beforeWrite(ctx: ToolContext, verb: Verb?, outward: Boolean): Paced = Paced.NONE

    /** That action is finished ([result] is its result); [beforeWrite] Stop what you haven't done yet. */
    fun afterWrite(ctx: ToolContext, verb: Verb?, result: JsonObject) {}

    /** Guards for tools that don't move the screen, one per task; none for null. */
    fun guard(): OffScreenGuard? = null

    /**
     * Before checking, take another look at what this ability looks like at the moment (without changing anything in the model's hand); [withImage] along with one frame of the screen. Nothing to see for null.
     */
    suspend fun freshLook(ctx: ToolContext, withImage: Boolean): Look? = null
}

/**
 * The result of stopping according to the rhythm of the ability before changing the screen action: stopped [waitMs](the wait counted into this call), and gently rolled [idleScrolls] while staying (only enter the running record);
 * This action is not performed when [stop] is not null. It is the result of this call (the upper limit of the number of screens has been reached, and the user interrupted while staying).
 */
internal class Paced(val waitMs: Long = 0, val idleScrolls: Int = 0, val stop: ToolExecution? = null) {
    companion object {
        val NONE = Paced()
    }
}

/** The ability to put keys into things in the tool context; the core doesn't know what's inside. */
class CapabilityKey<T : Any>(val name: String)
