package com.hmx.assistant.core.tool

import com.hmx.assistant.core.model.ToolSpec

/**
 * Tools are sent to the model in two layers: those that are always there (core general tools, abilities that cannot be collected), and groups divided by abilities (only entrance tools when collected, use short descriptions;
 * When used for the first time, expand it into a whole group and replace it with the full text, and keep it in this task). General tools only provided when groups with screens are expanded (takeover, reporting obstacles, reviewing the screen, multiple steps at a time)
 * Counted as a group of [SCREENS], any screen will expand when it is expanded.
 *
 * The order is fixed: always → [SCREENS] → groups of each ability (in the order of registration). Expand a group and change only the parts starting from that group,
 * The preceding bytes remain unchanged; the request prefix is invalidated at most once due to expansion.
 */
internal object ToolGroups {
    /** The group with the screen shared by several groups. */
    const val SCREENS = "screens"

    /**
     * A frozen tool: [full] keeps the complete guidance (tool_help), [sent] is the compact definition sent in a request,
     * [entry] is the compact entrance shown while its group is folded (null = not an entrance), and [group] is null for always-on tools.
     */
    class Slot(val full: ToolSpec, val sent: ToolSpec, val entry: ToolSpec?, val group: String?)

    /**
     * The tools sent to the model at this moment: [expanded] is the expanded group (including [SCREENS]); [extra] is the definition given by the loop itself and belongs to a certain group.
     * (Multiple steps at a time belong to [SCREENS]), ranked at the end of that group, and only given when that group is expanded.
     */
    fun layout(slots: List<Slot>, expanded: Set<String>, extra: Map<String, List<ToolSpec>> = emptyMap()): List<ToolSpec> =
        order(slots).flatMap { g ->
            val members = slots.filter { it.group == g }
            if (g == null || g in expanded) members.map { it.sent } + extra[g].orEmpty()
            else members.mapNotNull { it.entry }
        }

    /** The order of each group: always there, [SCREENS], and then in the order of the ability first appearing. */
    fun order(slots: List<Slot>): List<String?> = listOf(null, SCREENS) + slots.mapNotNull { it.group }.filter { it != SCREENS }.distinct()
}
