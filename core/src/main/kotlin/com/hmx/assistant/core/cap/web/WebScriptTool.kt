package com.hmx.assistant.core.cap.web

import com.hmx.assistant.core.prompt.Feedback
import kotlinx.serialization.json.JsonObject
import com.hmx.assistant.core.screen.observation.Untrusted
import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.tool.ArgError
import com.hmx.assistant.core.tool.Args
import com.hmx.assistant.core.tool.Risk
import com.hmx.assistant.core.tool.ToolContext
import com.hmx.assistant.core.tool.ToolDef
import com.hmx.assistant.core.tool.ToolExecution
import com.hmx.assistant.core.tool.Verb
import com.hmx.assistant.core.tool.FAILURE_MESSAGES
import com.hmx.assistant.core.tool.fail
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import com.hmx.assistant.core.screen.uistate.lastSnapshot

/**
 * Page script: Leave the page alone, and each action in the script will be returned through the execution entrance (guards, levels, irreversible determination, and records as usual);
 * However, lock screen levels cannot be called as read-only.
 */
internal object WebScriptTool : WebTool {
    override val verb = Verb.Script
    override val risk = Risk.Write
    override val composite = true
    override val def = ToolDef("web_script",
        Prompts.tool("web_script", "max_actions" to SCRIPT_MAX_ACTIONS, "max_reads" to SCRIPT_MAX_READS, "max_seconds" to SCRIPT_MAX_TIMEOUT_MS / 1000),
        mapOf(
            "code" to buildJsonObject {
                put("type", "string"); put("minLength", 1); put("maxLength", SCRIPT_CODE_MAX_CHARS)
                put("description", "Body of an async function, e.g. `const s = await mika.snapshot(); return s.elements.filter(e => e.role === 'link').map(e => e.name);`")
            },
            "timeoutMs" to buildJsonObject {
                put("type", "integer"); put("minimum", 1000); put("maximum", SCRIPT_MAX_TIMEOUT_MS)
                put("description", "Time limit for the whole script, 1000-$SCRIPT_MAX_TIMEOUT_MS ms (default $SCRIPT_DEFAULT_TIMEOUT_MS).")
            },
        ), listOf("code"))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val code = a.str("code", max = SCRIPT_CODE_MAX_CHARS)!!
        PageScriptProtocol.codeProblem(code)?.let { throw ArgError("code", it) }
        val timeoutMs = (a.int("timeoutMs", 1000, SCRIPT_MAX_TIMEOUT_MS) ?: SCRIPT_DEFAULT_TIMEOUT_MS).toLong()
        val calls = ScriptCalls(ctx.callId, ctx.sub, ctx.tools)
        val run = try {
            // The time limit is managed by the port: only the script's own time is counted, and the actions (including waiting for the lock screen level) will not run off the clock during execution, nor will they be caught in the middle.
            ctx.web!!.runScript(code, timeoutMs, calls)
        } catch (e: WebTabCrashed) {
            ScriptRun.Failed("tab_crashed", FAILURE_MESSAGES.getValue("tab_crashed"))
        } catch (e: WebTabHandedOver) {
            ScriptRun.Failed("handed_over", FAILURE_MESSAGES.getValue("handed_over"))
        } catch (e: WebDialogOpen) {
            ScriptRun.Failed(DIALOG_OPEN, FAILURE_MESSAGES.getValue(DIALOG_OPEN))
        } catch (e: ScriptAbort) {
            ScriptRun.Failed(e.error, e.message.orEmpty())
        }
        val content = calls.content(run)
        val result = (content["result"] as? JsonPrimitive)?.contentOrNull?.takeIf { it != "null" }
        val seen = result?.let { webRead("页面脚本的结果(${ctx.lastSnapshot?.web?.url ?: "当前网页"})\n$it", ctx.lastSnapshot?.web?.url) }
        // The results of the script come from the web page: when handed to the model, a layer of untrusted mark is applied
        val shown = if (result == null) content else JsonObject(content +
            ("result" to JsonPrimitive(Untrusted.wrapWithin(result, EVAL_RESULT_MAX_CHARS))) +
            ("truncated" to JsonPrimitive(content["truncated"] == JsonPrimitive(true) || result.length > EVAL_RESULT_MAX_CHARS - Untrusted.OVERHEAD)))
        return ToolExecution(shown).observing(seen)
    }
}
