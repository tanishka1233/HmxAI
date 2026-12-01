package com.hmx.assistant.cap.sandbox

import android.content.Context
import com.hmx.assistant.core.workspace.WorkspaceFileGate
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import com.hmx.assistant.core.workspace.SandboxTree
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The directory of the sandbox on the host: root file system, workspace, skills, /proc under `files/sandbox/`; the temporary directory of PRoot is in the cache;
 * Executable files are only in [nativeDir](since Android 10, files in the data directory cannot be execve'd).
 */
class SandboxDirs internal constructor(
    val root: File, val tmp: File, val nativeDir: File,
    /** The host side can read and write these directories (reachable by the sandbox) through it; on the mobile phone, it is [AndroidFdSys.gate], JVM to test the copy of the path. */
    val gate: WorkspaceFileGate,
    /** Before writing to this tree, you must first obtain its permission; on the mobile phone, it is the copy in the process ([SandboxOwner]), give yourself a copy when testing. No default: a private copy cannot be locked to others. */
    val tree: SandboxTree,
) {
    constructor(context: Context) : this(
        File(context.filesDir, "sandbox"), File(context.cacheDir, "proot-tmp"), File(context.applicationInfo.nativeLibraryDir),
        AndroidFdSys.gate, SandboxOwner.of(context).sandboxTree,
    )

    val rootfs: File get() = File(root, "rootfs")
    val work: File get() = File(root, "work")
    val skills: File get() = File(root, "skills")
    val procStandIns: File get() = File(root, "proc")
    /** The MCP package cache shared by each workspace and writable by the sandbox (installed npm/pypi packages, non-user data). */
    val mcpCache: File get() = File(root, "mcp-cache")

    /** A workspace corresponds to a directory: the project is `p-<ID>`, the conversation is `c-<ID>` or `h-<hash>` (never conflict with `p-`). */
    fun workspace(key: WorkspaceKey): File = File(work, dirName(key))

    fun lib(name: String): File = File(nativeDir, name)

    /**
     * The entire directory (workspace, running environment) that can be written by deleting or replacing commands in the sandbox goes through here: do it in the IO thread with the exclusive permission of [tree],
     * Wait for the running commands and other writing to finish before starting. Also wait for new commands and imports before finishing, so as not to avoid deleting while someone writes in.
     * Cost: How long does it take to delete a large directory, and how long does it take to wait for sandbox commands for all conversations. The situation may have changed while waiting for permission (for example, the dialogue has another task),
     * You can check the conditions after getting the permission in [block].
     */
    suspend fun <T> exclusiveWrite(block: suspend () -> T): T = tree.exclusive { withContext(Dispatchers.IO) { block() } }

    /** Delete the entire workspace corresponding to [key] (delete by handle, do not follow the link, see [exclusiveWrite]). */
    suspend fun deleteWorkspace(key: WorkspaceKey) = deleteWorkDir(workspace(key).name)

    /**
     * Delete the workspace named [dirName] under `work/`. If there is none (nothing has been written in it), return directly without obtaining an exclusive license:
     * To obtain an exclusive license, all leases must be revoked ([SandboxTree.lease]). Terminals with other open conversations and running stdio MCP server will be stopped, and nothing needs to be deleted here.
     * This check is outside of the permissions: writing (commands, importing attachments, and saving screens) that have obtained the sharing permission and have not yet created a directory will no longer wait for it to complete.
     * The workspace created by it will remain and be listed as "Deleted Conversations" in the "Used Space" of the settings, which can be cleared.
     */
    suspend fun deleteWorkDir(dirName: String) {
        if (withContext(Dispatchers.IO) { !Files.exists(File(work, dirName).toPath(), LinkOption.NOFOLLOW_LINKS) }) return
        exclusiveWrite { gate.deleteTree(work, dirName) }
    }

    /**
     * Before binding, create all the directories to be bound: when the source directory does not exist, PRoot will write a warning to the standard error,
     * And standard error is merged into the command output, as the model will see. When the skill directory has not been synchronized, it is an empty directory.
     */
    fun ensureBindSources(workspace: File) {
        for (d in listOf(workspace, skills, tmp, mcpCache)) d.mkdirs()
    }

    private fun dirName(key: WorkspaceKey): String = when (key) {
        is WorkspaceKey.Project -> "p-${key.id}"
        is WorkspaceKey.Conversation -> conversationDirName(key.id)
    }

    private fun conversationDirName(id: String): String =
        if (SAFE_ID.matches(id)) "c-$id"
        else "h-" + MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

    private companion object {
        val SAFE_ID = Regex("^[A-Za-z0-9_-]{1,100}$")
    }
}
