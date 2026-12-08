package com.hmx.assistant.core.general

import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.tool.AgentTool
import com.hmx.assistant.core.tool.ArgError
import com.hmx.assistant.core.tool.Args
import com.hmx.assistant.core.tool.Concurrency
import com.hmx.assistant.core.tool.Risk
import com.hmx.assistant.core.tool.ToolContext
import com.hmx.assistant.core.tool.ToolDef
import com.hmx.assistant.core.tool.ToolExecution
import com.hmx.assistant.core.tool.Verb
import com.hmx.assistant.core.tool.fail
import com.hmx.assistant.core.tool.ok
import com.hmx.assistant.core.tool.str
import kotlinx.serialization.json.put

/**
 * Full guidance for one tool. Requests carry only a one-line description per tool; before using a tool whose short
 * description is not enough, the model reads the complete text here. The parameter schema is unchanged in both places.
 */
internal object ToolHelp : AgentTool {
    override val verb = Verb.Help
    override val label = "查看工具说明"
    override val risk = Risk.Read
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("tool_help",
        Prompts.tool("tool_help"),
        mapOf("name" to str("Tool name from the current tool list, e.g. phone_type_text.")),
        listOf("name"))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val name = a.str("name", max = 100)?.trim().orEmpty()
        if (name.isEmpty()) throw ArgError("name", "must be a tool name from the current tool list")
        val help = ctx.toolHelp?.invoke(name)
            ?: return fail("unknown_tool", "No tool named '$name' is available in this task. Use a name from the tool list.")
        return ok {
            put("name", name)
            put("help", help)
        }
    }
}
