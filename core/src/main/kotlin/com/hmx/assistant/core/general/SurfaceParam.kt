package com.hmx.assistant.core.general

import com.hmx.assistant.core.tool.AgentTool
import com.hmx.assistant.core.tool.ArgError
import com.hmx.assistant.core.tool.Args
import com.hmx.assistant.core.tool.ToolContext
import com.hmx.assistant.core.tool.ToolDef
import com.hmx.assistant.core.tool.argStr
import com.hmx.assistant.core.tool.str
import kotlinx.serialization.json.JsonObject
import com.hmx.assistant.core.screen.uistate.focus

private const val SURFACE = "surface"

/**
 * Which screen is the general tool for (confirmation, takeover, obstacle reporting): When this task has more than two screens, there is an additional surface parameter,
 * When not given, it is the piece of the most recent screen tool. Before calling the dispenser, press it to record which screen it is operating on, and the tool will still use that screen at the moment.
 */
internal interface SurfaceAware : AgentTool {
    override fun def(ctx: ToolContext): ToolDef {
        val ids = ctx.focus.surfaces.map { it.id }
        if (ids.size < 2) return def
        return ToolDef(def.name, def.description, def.props + (SURFACE to str(SURFACE_NOTE, ids)), def.required)
    }

    override fun aimAt(o: JsonObject): String? = o.argStr(SURFACE)

    /** When surface is given, check that it is a screen for this mission. */
    fun checkSurface(a: Args, ctx: ToolContext) {
        val id = a.str(SURFACE) ?: return
        if (ctx.focus[id] == null) throw ArgError(SURFACE, "must be one of ${ctx.focus.surfaces.joinToString("|") { it.id }}")
    }

    companion object {
        const val SURFACE_NOTE = "Which screen this is about. Default: the screen your latest screen tool acted on."
    }
}
