package com.hmx.assistant.core.cap.sandbox

import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.tool.Entry
import com.hmx.assistant.core.screen.observation.ObsKind
import com.hmx.assistant.core.screen.observation.Observation
import com.hmx.assistant.core.screen.observation.Place
import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.tool.AgentTool
import com.hmx.assistant.core.tool.Args
import com.hmx.assistant.core.tool.Concurrency
import com.hmx.assistant.core.tool.EvidenceLog
import com.hmx.assistant.core.tool.Risk
import com.hmx.assistant.core.tool.ToolContext
import com.hmx.assistant.core.tool.ToolDef
import com.hmx.assistant.core.tool.ToolExecution
import com.hmx.assistant.core.tool.Verb
import com.hmx.assistant.core.tool.argStr
import com.hmx.assistant.core.tool.bool
import com.hmx.assistant.core.tool.fail
import com.hmx.assistant.core.tool.int
import com.hmx.assistant.core.tool.str
import com.hmx.assistant.core.tool.strArray
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

internal const val SANDBOX = "sandbox"

private const val TIMEOUT = "Time limit in seconds, 1-600 (default 60). The command is stopped when it runs out."

/**
 * A set of sandboxes: provided when the device supports it (the tool call will wait for it when the running environment is not ready). The paths are all paths in the sandbox;
 * It is not a screen operation, but it is a lock screen level, and it does not enter the screen guard (sandbox guard is another matter). Executed in [com.hmx.assistant.core.cap.sandbox.SandboxTools].
 */
internal interface SandboxTool : AgentTool {
    override val capability: String get() = SANDBOX
    override val offScreen: Boolean get() = true
    override fun available(ctx: ToolContext) = ctx.sandboxRunner != null
    override fun offered(ctx: ToolContext) = ctx.sandboxAvailable()
}

/** The output of commands and scripts (the failed output is also a fact, so remember it as such), the files read, and the paths for writing and exporting are all facts that the model may reference. */
private fun res(r: ToolExecution, k: String) = (r.content[k] as? JsonPrimitive)?.contentOrNull
private fun ok(r: ToolExecution) = r.content["ok"] == JsonPrimitive(true)

internal object RunCommand : SandboxTool {
    override val verb = Verb.RunCommand
    override val label = "处理文件"
    override val risk = Risk.Write
    override val entry = Entry.Opens
    override val composite = true
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("run_command",
        Prompts.tool("run_command"),
        mapOf(
            "command" to buildJsonObject { put("type", "string"); put("description", "The shell command, 1-20000 characters."); put("minLength", 1); put("maxLength", 20000) },
            "timeoutSec" to int(TIMEOUT, 1, 600),
            "cwd" to str("Optional working directory, a relative path under /workspace."),
        ), listOf("command"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { ws, _ -> runCommand(a, ws, ctx.callId, ctx.sub, ctx.tools) }
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.argStr("command")
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog) =
        // The command was written by the assistant himself: putting it where it came from is not considered evidence; lines in the output that contain the words in the command as they are (echo echo) are also not counted.
        listOfNotNull(res(r, "output")?.let { output("Exit code ${res(r, "exitCode")}:\n$it", Place.command("run_command「${o.argStr("command")?.take(200)}」"), o.argStr("command")) })
}

internal object RunBundledScript : SandboxTool {
    override val verb = Verb.RunBundledScript
    override val label = "运行自带脚本"
    override val risk = Risk.Write
    override val composite = true
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("run_bundled_script",
        Prompts.tool("run_bundled_script"),
        mapOf(
            "source" to str("Directory the script ships in, under /opt/mika/skills: the scriptSource from knowledge_read or skill_read, e.g. skills/documents."),
            "script" to str("Path of the script inside that directory, e.g. scripts/extract_pdf.py."),
            "args" to strArray("Arguments, at most 50, each passed unchanged.", 50),
            "timeoutSec" to int(TIMEOUT, 1, 600),
        ), listOf("source", "script"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { ws, ready -> runScript(a, ws, ready.network, ctx.callId, ctx.sub, ctx.tools) }
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = listOfNotNull(o.argStr("source"), o.argStr("script")).joinToString("/")
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog) =
        listOfNotNull(res(r, "output")?.let { output("Exit code ${res(r, "exitCode")}:\n$it", Place.command("run_bundled_script ${o.argStr("source")}/${o.argStr("script")}"), o["args"]?.toString()) })
}

internal object ReadFile : SandboxTool {
    override val verb = Verb.ReadFile
    override val label = "读文件"
    override val risk = Risk.Read
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("read_file",
        Prompts.tool("read_file"),
        mapOf(
            "path" to str("Workspace/skill path, or a /folders file returned by list_folder_files."),
            "offset" to int("Byte offset to start at (default 0).", 0),
            "limit" to int("Bytes to read, 1-262144 (default 65536).", 1, MAX_READ_BYTES),
        ), listOf("path"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { ws, _ -> withContext(Dispatchers.IO) { readFile(a, ws) } }
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog) =
        // Read back the file written by the assistant using write_file. What it reads is the words written by itself, which is not considered as evidence.
        listOfNotNull(if (ok(r) && res(r, "path") !in log.writtenPaths) res(r, "content")?.let { output(it, Place.file("read_file ${res(r, "path")}")) } else null)
}

internal object WriteFile : SandboxTool {
    override val verb = Verb.WriteFile
    override val label = "写文件"
    override val risk = Risk.Write
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("write_file",
        Prompts.tool("write_file"),
        mapOf(
            "path" to str("Workspace path, or a file in a granted /folders directory returned by list_folder_files."),
            "content" to str("The text to write, at most 1 MB."),
            "append" to bool("Append instead of replacing (default false)."),
            "expectedSha256" to str("For an existing /folders file, sha256 from its latest read_file result. Omit only to create a new file."),
        ), listOf("path", "content"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { ws, _ -> tree.shared { withContext(Dispatchers.IO) { writeFile(a, ws) } } }
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.argStr("path")
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (!ok(r)) return emptyList()
        res(r, "path")?.let { log.writtenPaths += it }
        return listOf(output("write_file 写入 ${res(r, "path")}(${res(r, "bytesWritten")} 字节,文件现为 ${res(r, "size")} 字节)"))
    }
}

internal object SearchFiles : SandboxTool {
    override val verb = Verb.SearchFiles
    override val label = "搜索文件"
    override val risk = Risk.Read
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("search_files",
        Prompts.tool("search_files"),
        mapOf(
            "pattern" to str("Regular expression to search for."),
            "path" to str("Directory or file to search (default /workspace)."),
            "glob" to str("Optional file name filter, e.g. *.csv or **/*.py."),
        ), listOf("pattern"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { ws, _ -> withContext(Dispatchers.IO) { searchFiles(a, ws) } }
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog): List<Observation> {
        if (!ok(r)) return emptyList()
        return listOfNotNull((r.content["matches"] as? JsonArray)?.joinToString("\n") { m ->
            val mo = m as? JsonObject
            "${(mo?.get("file") as? JsonPrimitive)?.contentOrNull}:${(mo?.get("line") as? JsonPrimitive)?.contentOrNull}: ${(mo?.get("text") as? JsonPrimitive)?.contentOrNull}"
        }?.let { output(it, Place.command("search_files「${o.argStr("pattern")?.take(100)}」")) })
    }
}

internal object ShareFile : SandboxTool {
    override val verb = Verb.ShareFile
    override val label = "导出文件"
    override val risk = Risk.Write
    override val logged = true
    override val wideTarget = true
    override val def = ToolDef("share_file",
        Prompts.tool("share_file"),
        mapOf(
            "path" to str("Sandbox path of the file under /workspace."),
            "name" to str("Optional file name to save as (default: the file's own name)."),
            "folderPath" to str("Optional destination /folders path for a UTF-8 text file up to 1 MiB; otherwise saves to Downloads."),
            "expectedSha256" to str("Required when folderPath already exists; use sha256 from its latest read_file result."),
        ), listOf("path"))

    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { ws, _ -> shareFile(a, ws) }
    override fun logTarget(o: JsonObject, r: ToolExecution, ctx: ToolContext) = o.argStr("path")
    override fun observations(o: JsonObject, r: ToolExecution, log: EvidenceLog) =
        listOfNotNull(if (ok(r)) output("share_file has been saved to ${res(r, "savedAs")}") else null)
}

/** An observation from the sandbox: command output, file contents, writing and exporting paths. [authored] is a command written by the assistant itself (the echo in the output is not remembered). */
private fun output(text: String, place: Place? = null, authored: String? = null) =
    Observation(ObsKind.Output, text, source = SANDBOX, place = place, authored = authored)

/**
 * Use the picture viewing model to read a picture in the workspace. When the main model cannot see pictures, but the picture viewing model is configured in the settings, the screenshots and photos in the attachments rely on it to read and describe the content;
 * When the main model can see the picture itself, use read_file to directly bring the picture back. Models not suitable for viewing are not provided.
 */
internal object ViewImage : SandboxTool {
    override val verb = Verb.ViewImage
    override val label = "看图"
    override val risk = Risk.Read
    override val concurrency = Concurrency.ParallelSafe
    override val def = ToolDef("view_image",
        Prompts.tool("view_image"),
        mapOf(
            "path" to str("Sandbox path of the image, absolute or relative to /workspace."),
            "question" to str("What to look for in the image, 1-300 characters."),
        ), listOf("path"))

    override fun offered(ctx: ToolContext) = ctx.sandboxAvailable() && ctx.config.vision != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val read = ctx.sandboxRunner!!.run { ws, _ -> withContext(Dispatchers.IO) { readImage(a, ws) } }
        val bytes = read.image ?: return read
        val vision = ctx.config.vision ?: return fail("vision_unavailable", "No vision model is configured; read the image another way.")
        val question = a.str("question", max = 300)?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Describe this image and transcribe any text in it."
        val seen = try {
            vision.ask(ROLE, question, listOf(bytes))
        } catch (e: CancellationException) {
            throw e
        } catch (e: ModelError) {
            return fail("vision_failed", "The vision model could not read the image: ${e.message}")
        }
        return ToolExecution(JsonObject(read.content + ("seen" to JsonPrimitive(seen))))
    }

    private val ROLE: String by lazy { Prompts.role("view_image") }
}

internal object ListFolderFiles : SandboxTool {
    override val verb = Verb.ListFolderFiles
    override val label = "查看授权文件夹"
    override val risk = Risk.Read
    override val entry = Entry.Opens
    override val def = ToolDef("list_folder_files", Prompts.tool("list_folder_files"), mapOf(
        "path" to str("Directory path from a previous listing; omit to list user-granted folders."),
    ), emptyList())
    override fun available(ctx: ToolContext) = ctx.sandboxRunner?.foldersAvailable == true
    override suspend fun execute(a: Args, ctx: ToolContext) = ctx.sandboxRunner!!.run { _, _ ->
        withContext(Dispatchers.IO) { listFolders(a) }
    }
}

internal object SandboxGroup {
    val tools: List<AgentTool> = listOf(RunCommand, RunBundledScript, ReadFile, WriteFile, SearchFiles, ShareFile, ViewImage, ListFolderFiles)
}
