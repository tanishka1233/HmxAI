package com.hmx.assistant.core.tool

import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.prompt.Prompts

/**
 * The tools for this task: [all] are all the tools that may be provided by each capability and core (in the order sent to the model). The tools that can be called by this task are filtered by configuration.
 * Every time it is called, the tool is found by name and then executed. The distributor does not know the specific tool. [groupOf] gives the group to which the tool belongs (see [ToolGroups]; always null).
 */
internal class ToolRegistry(
    private val ctx: ToolContext,
    private val all: List<AgentTool>,
    private val groupOf: (AgentTool) -> String? = { null },
    private val dynamicCapabilities: Set<String> = emptySet(),
) {
    private val declared: Map<String, AgentTool> = all.associateBy { it.name }
    private fun dynamic(tool: AgentTool) = tool.capability in dynamicCapabilities
    private val tools: Map<String, AgentTool> = all.filter { !dynamic(it) && it.available(ctx) }.associateBy { it.name }

    init {
        check(declared.size == all.size) { "duplicate tool names" }
        // Child tasks build their own registry on the same context: keep the parent's help reachable as a fallback.
        val outer = ctx.toolHelp
        ctx.toolHelp = { name ->
            currentSlots().firstOrNull { it.full.name == name }?.let { slot ->
                val tool = declared.getValue(slot.full.name)
                val d = tool.def(ctx)
                d.description + "\n\nParameters (JSON schema):\n" + d.spec().parametersJsonSchema
            } ?: outer?.invoke(name)
        }
    }

    operator fun get(name: String): AgentTool? = declared[name]?.let { tool ->
        if (dynamic(tool)) tool.takeIf { it.available(ctx) } else tools[name]
    }

    /** Search the tool's statement (risk, determination target...) by name. You can also find the statements not provided in this task; the ones you don't recognize are null. */
    fun declared(name: String): AgentTool? = declared[name]

    private data class RegisteredSlot(val tool: AgentTool, val slot: ToolGroups.Slot)

    /**
     * Ordinary tools freeze definitions when fetching the directory for the first time; dynamic capabilities also freeze immutable definition text, but filter by the current port each time.
     * The folded entry uses prompts/entries/<Tool name>.md. Otherwise the compact schema is sent; full descriptions remain available through tool_help.
     */
    private val frozen: List<RegisteredSlot> by lazy {
        all.filter { dynamic(it) || tools.containsKey(it.name) }
            .filter { dynamic(it) || it.offered(ctx) }
            .map { t ->
                val d = t.def(ctx)
                RegisteredSlot(t, ToolGroups.Slot(
                    d.spec(),
                    d.sent(),
                    t.entry?.let { ToolDef(d.name, Prompts.entry(d.name), d.props, d.required).spec() },
                    groupOf(t),
                ))
            }
    }

    private fun currentSlots(): List<ToolGroups.Slot> = frozen.filter { registered ->
        !dynamic(registered.tool) || registered.tool.available(ctx) && registered.tool.offered(ctx)
    }.map { it.slot }

    /** All full tool definitions provided for this task, used by tool_help and diagnostics. */
    fun definitions(): List<ToolSpec> = currentSlots().map { it.full }

    /** Tools sent to the model at the moment: Expand only groups in [expanded] (see [ToolGroups.layout]). */
    fun layered(expanded: Set<String>, extra: Map<String, List<ToolSpec>>): List<ToolSpec> =
        ToolGroups.layout(currentSlots(), expanded, extra)

    /** Group [group] currently contains the entry tools issued to the model. */
    fun hasEntry(group: String): Boolean = currentSlots().any { it.group == group && it.entry != null }

    /** Group [group] contains the tool names sent to the model at this time (in the order of registration). */
    fun members(group: String): List<String> = currentSlots().filter { it.group == group }.map { it.full.name }

    /** Tool names that can be put into do_steps (those not provided in this task are also listed), in the order of registration. */
    fun batchable(): List<String> = declared.values.filter { it.batchable }.map { it.name }

    /** The names listed in the description of "Unknown Tools": those available at the moment (the group that does not move the screen to see if the operating environment is ready, is not listed). */
    fun listedNames(): List<String> = all.filter { tool ->
        !tool.offScreen && if (dynamic(tool)) tool.available(ctx) else tools.containsKey(tool.name)
    }.map { it.name }
}
