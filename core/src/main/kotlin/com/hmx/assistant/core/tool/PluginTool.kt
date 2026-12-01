package com.hmx.assistant.core.tool

import com.hmx.assistant.core.capability.Capability
import com.hmx.assistant.core.capability.CapabilityStatus
import com.hmx.assistant.core.capability.PromptEnv
import com.hmx.assistant.core.tool.AgentTool
import com.hmx.assistant.core.tool.Args
import com.hmx.assistant.core.tool.Risk
import com.hmx.assistant.core.tool.ToolContext
import com.hmx.assistant.core.tool.ToolDef
import com.hmx.assistant.core.tool.ToolExecution
import com.hmx.assistant.core.tool.Verb
import com.hmx.assistant.core.tool.fail
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File

/**
 * Description of a plugin tool: read from the manifest on the app side and passed to core. [name] is the assembled full name (`plugin_<id without dots>_<tool name>`).
 * [scriptDir]/[scriptPath] is the location of the script in the plug-in directory; [inputSchema] is the tool parameter schema given by the plug-in.
 */
data class PluginToolSpec(
    val name: String,
    val description: String,
    val scriptPath: String,
    val scriptDir: File,
    val inputSchema: JsonObject,
    val timeoutSec: Int,
    val risk: Risk,
)

/** Run a plug-in script (run sh in the App process). [env] are additional environment variables that need to be added to the process environment. */
interface ScriptRunner {
    suspend fun run(script: File, argsFile: File, env: Map<String, String>, timeoutMs: Long): ScriptResult

    /** Write [stdin] into stdin of the script and read stdout as the result (for prompt word hook); not supported by default. */
    suspend fun runStdin(script: File, stdin: String, env: Map<String, String>, timeoutMs: Long): ScriptResult =
        ScriptResult(1, "", "stdin execution not supported", timedOut = false)
}

/** What it looks like when the script is finished: exit code, output, and whether it has timed out or not. */
data class ScriptResult(val exitCode: Int, val stdout: String, val stderr: String, val timedOut: Boolean)

/**
 * Plug-in tool: Write the parameters JSON into a temporary file, give it to [runner] to run the script, and then use the script's stdout(JSON) as the result.
 * When the script does not exit, outputs something other than JSON, or returns `ok:false`, it will become a clean failure and will never hang the task.
 */
internal class PluginScriptTool(
    private val spec: PluginToolSpec,
    private val runner: ScriptRunner,
    private val argsDir: File = File(System.getProperty("java.io.tmpdir"), "mika-plugin-args"),
) : AgentTool {
    override val def: ToolDef = spec.let { s ->
        val normalized = ToolSchema.normalizeObject(s.inputSchema)
        ToolDef(s.name, s.description, normalized.props, normalized.required)
    }
    override val verb = Verb.PluginScript
    override val risk: Risk get() = spec.risk
    override val offScreen: Boolean get() = true

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        argsDir.mkdirs()
        val argsFile = File(argsDir, "args-${System.nanoTime()}.json")
        argsFile.writeText(a.o.toString())
        val result = try {
            runner.run(File(spec.scriptDir, spec.scriptPath), argsFile, emptyMap(), spec.timeoutSec * 1000L)
        } finally {
            argsFile.delete()
        }
        if (result.timedOut) return fail("timed_out", "script did not finish within ${spec.timeoutSec}s")
        if (result.exitCode != 0) return fail("script_failed", result.stderr.ifBlank { result.stdout }.take(2000))
        val parsed = runCatching { Json.parseToJsonElement(result.stdout) as? JsonObject }.getOrNull()
            ?: return fail("bad_output", "script returned non-JSON output: ${result.stdout.take(200)}")
        if (parsed["ok"] == JsonPrimitive(false)) {
            val error = (parsed["error"] as? JsonPrimitive)?.contentOrNull ?: "script_error"
            val message = (parsed["message"] as? JsonPrimitive)?.contentOrNull ?: error
            return fail(error, message)
        }
        return ToolExecution(parsed)
    }
}

/** Plug-in as a capability: no screen, no guard, no rhythm, just put your own tools into the task. */
internal class PluginCapability(private val tools: List<AgentTool>) : Capability {
    override val id = "plugin"
    override fun status() = CapabilityStatus.Available
    override fun tools() = tools
    override fun sections(env: PromptEnv) = emptyList<String>()
}
