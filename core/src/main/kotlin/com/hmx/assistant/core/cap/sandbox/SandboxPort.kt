package com.hmx.assistant.core.cap.sandbox

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import com.hmx.assistant.core.learn.knowledge.ScriptEntry
import com.hmx.assistant.core.workspace.SandboxError
import com.hmx.assistant.core.workspace.WorkspaceFileGate
import com.hmx.assistant.core.workspace.SandboxTree
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject

/** When the sandbox command requests a mobile tool, the action execution entry for this task is returned. */
fun interface PhoneCommandHandler {
    suspend fun call(tool: String, args: JsonObject): JsonObject
}

sealed interface SandboxStatus {
    data class Unsupported(val reason: String) : SandboxStatus
    data object NotInstalled : SandboxStatus
    data class Installing(val percent: Int, val step: String) : SandboxStatus
    data class Ready(val network: Boolean) : SandboxStatus
    data class Broken(val reason: String) : SandboxStatus
}

/** Agent Contact Linux The only entrance to the sandbox; the paths are all paths in the sandbox ([SandboxPaths]). */
interface SandboxPort {
    val folderFiles: FolderFiles? get() = null

    /** Tree lock of sandbox directory: Everything written to the workspace is written in its permission. */
    val tree: SandboxTree

    fun status(): SandboxStatus

    /** Whether the user allows the sandbox to connect to the Internet (it will also be known when the running environment is not ready); by default, it is in the ready state. */
    fun networkAllowed(): Boolean = (status() as? SandboxStatus.Ready)?.network == true

    /** [cwd]: The relative path under `/workspace`, null is `/workspace` itself. */
    suspend fun run(workspace: String, argv: List<String>, cwd: String?, timeoutMs: Long, onProgress: (String) -> Unit): CommandResult

    /**
     * Start a permanent command (stdio MCP server), and stdin/stdout/stderr is directly connected to the process. Not supported by default;
     * The implementation must sandbox the process and not allow it to access the App private directory. [environment] is an explicitly appended environment
     * (The secret is passed here to enter the process, not argv), to achieve merging according to allowlist, and not to inherit the host/App environment.
     */
    suspend fun openProcess(workspace: String, argv: List<String>, cwd: String? = null, environment: Map<String, String> = emptyMap()): SandboxProcess =
        throw SandboxError("sandbox_stdio_unsupported", "This device cannot run stdio MCP servers.", recoverable = true)

    /**
     * The terminal opened by the user: Create a shell with a pseudo terminal in [workspace]. It does not belong to any task and does not go through the model.
     * No running records are written; just like [run], it is executed according to the current network settings. Not supported by default.
     */
    suspend fun openShell(workspace: String, cols: Int = 80, rows: Int = 24): SandboxShell =
        throw SandboxError("sandbox_shell_unsupported", "This device cannot open a terminal.", recoverable = true)

    /** When the current task provides a mobile tool entrance, the command can be called through the bridge; the old implementation can still only implement [run]. */
    suspend fun runWithPhone(workspace: String, argv: List<String>, cwd: String?, timeoutMs: Long,
        onProgress: (String) -> Unit, phone: PhoneCommandHandler?): CommandResult =
        run(workspace, argv, cwd, timeoutMs, onProgress)

    /** The host file corresponding to the sandbox path; when it is out of bounds (including symbolic links pointing outside) or [forWrite] is not in the workspace, null is returned. Only used for judgment, read and write [files]. */
    fun hostPath(workspace: String, sandboxPath: String, forWrite: Boolean): File?

    /** Reading and writing files in the sandbox directory on the host side go through this process: open once, verify on the handle, and then read and write on this handle. */
    val files: WorkspaceFileGate

    /** The normalized sandbox path → (host root directory, relative path under the root) is given to [files]; the skill directory is read-only and out of bounds is null. Create the workspace directory if it does not exist. */
    fun hostRoot(workspace: String, normalized: String, forWrite: Boolean): Pair<File, String>?

    /** Save it to "Download/MAX" on your phone and return "Download/MAX/<Name>". */
    suspend fun share(file: File, name: String): String

    fun freeBytes(): Long
    fun workspaceBytes(workspace: String): Long

    /**
     * Save the complete output to /workspace/.mika/out-<n>.txt and return to the sandbox path. Created by [files] (when .mika is replaced by a link, an exception will be thrown and nothing will be written).
     */
    fun saveOutput(workspace: String, text: String): String

    /** [skillPath]: The skill directory (relative path) under `/opt/mika/skills`; read the list packaged with App, and it is not empty. */
    fun scriptManifest(skillPath: String): List<ScriptEntry>

    /**
     * When the running environment is not ready yet (unpacking is being started for the first time, or it has not yet started): start preparation and wait for it, up to [timeoutMs]; return to the state after waiting.
     * Unsupported devices, return as soon as possible when preparation fails. The default implementation is not equal.
     */
    suspend fun awaitReady(timeoutMs: Long): SandboxStatus = status()

    /** Check `/opt/mika/skills` to the copy packaged with App: excess, missing, and modified ones will be resynchronized. Just record the failures, don't throw them away. */
    suspend fun prepare() {}

    /** The [file] under [skillPath] is the same as the packaged copy byte by byte; if it is different, resynchronize it and check again. The difference is still false. */
    suspend fun verifyScript(skillPath: String, file: String): Boolean = true
}

/** [SandboxPort.openProcess] Returns the resident process; the entire process tree ends when it is closed. */
interface SandboxProcess : Closeable {
    val stdin: OutputStream
    val stdout: InputStream
    val stderr: InputStream
}

/**
 * User terminal session: [input] written into shell stdin, [output] is the combined output of stdout and stderr.
 * The entire process tree ends when it is closed; when the tree lock is reset/cleaned up, [revoked] becomes true.
 */
interface SandboxShell : Closeable {
    val input: OutputStream
    val output: InputStream

    /** shell Exit code on exit; killed by signal is 128 + signal. */
    val exited: Deferred<Int>

    /** After being revoked by the exclusive license of [SandboxTree] (resetting, clearing the workspace), it is true. */
    val revoked: StateFlow<Boolean>

    /** Change the window size; do nothing if the implementation does not support it. */
    fun resize(cols: Int, rows: Int) {}
}
