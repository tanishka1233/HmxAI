package com.hmx.assistant.cap.sandbox

import com.hmx.assistant.chat.ConversationSummary
import com.hmx.assistant.chat.Project
import java.nio.file.Files

/**
 * How much a workspace (conversation or project) occupies: [dirName] is its directory name under `work/`; [conversationId], [projectId], [title]
 * Identifies the conversation or project it belongs to (null when it has been deleted or cannot be recognized); when [busy] is true, there are tasks running or queued and cannot be cleared.
 */
data class WorkspaceUsage(
    val dirName: String,
    val conversationId: String?,
    val title: String?,
    val bytes: Long,
    val busy: Boolean,
    val projectId: String? = null,
)

/** The space occupied by files and computing environments: operating environment, skills, and each workspace (largest first). */
data class SandboxUsage(val runtime: Long, val skills: Long, val workspaces: List<WorkspaceUsage>) {
    val workspacesTotal: Long get() = workspaces.sumOf { it.bytes }
    val total: Long get() = runtime + skills + workspacesTotal
}

/**
 * Read and clear the workspace of each conversation/project. The size is calculated as an ordinary file in the directory tree, and links are not followed (commands in the workspace can create links, but pointing to anywhere will not be counted);
 * When clearing, delete by handle through the file gate, do not follow the link, hold the exclusive permission of the tree lock ([SandboxDirs.exclusiveWrite]), and are mutually exclusive with commands and other writes;
 * The dialog or project to which the task belongs is unclear when it is running or queued ([active]) to avoid deleting the files being used by the task. The operating environment and skills are shipped with App and will not be cleared here.
 */
class SandboxUsageReader(
    private val dirs: SandboxDirs,
    /** Saved conversations (number, title and project). */
    private val conversations: () -> List<ConversationSummary>,
    /** Dialogue with tasks running or queued. */
    private val active: () -> Collection<String>,
    /** List of saved items (number and name). */
    private val projects: () -> List<Project> = { emptyList() },
    private val resolveWorkspace: ((String) -> WorkspaceKey)? = null,
) {
    /** Read the disk; there may be many files in the workspace, which need to be adjusted in a background thread. */
    fun read(): SandboxUsage {
        val projList = projects()
        val projIds = projList.map { it.id }.toSet()
        val projByDir = projList.associateBy { dirs.workspace(WorkspaceKey.Project(it.id)).name }
        val convList = conversations()
        val convByDir = convList
            .filter { it.projectId == null || it.projectId !in projIds }
            .associateBy { dirs.workspace(WorkspaceKey.Conversation(it.id)).name }
        val busy = busyDirs(convList, projIds)
        val workspaces = dirs.work.listFiles().orEmpty().filter { !Files.isSymbolicLink(it.toPath()) && it.isDirectory }.map { dir ->
            val p = projByDir[dir.name]
            if (p != null) {
                WorkspaceUsage(dir.name, conversationId = null, p.name, AndroidSandbox.treeBytes(dir.toPath()), dir.name in busy, projectId = p.id)
            } else {
                val c = convByDir[dir.name]
                WorkspaceUsage(dir.name, c?.id, c?.title, AndroidSandbox.treeBytes(dir.toPath()), dir.name in busy)
            }
        }.sortedByDescending { it.bytes }
        return SandboxUsage(AndroidSandbox.treeBytes(dirs.rootfs.toPath()), AndroidSandbox.treeBytes(dirs.skills.toPath()), workspaces)
    }

    /** Clear the workspace named [dirName] under `work/`; if there is a task that is unclear when running, return to false. */
    suspend fun clear(dirName: String): Boolean = dirs.exclusiveWrite {
        // Waiting for tree permission and switching to IO may hang: check after getting it, and do not use the busy snapshot before waiting.
        if (dirName in busyDirs()) return@exclusiveWrite false
        dirs.deleteWorkDir(dirName)
        true
    }

    /** Clear all unused workspaces; return the number left because there are tasks running. */
    suspend fun clearAll(): Int = dirs.exclusiveWrite {
        val names = dirs.work.listFiles().orEmpty().map { it.name }
        var busy = 0
        for (name in names) {
            // The previous workspace may have been deleted for a long time: check again before deleting each workspace.
            if (name in busyDirs()) busy++
            else runCatching { dirs.deleteWorkDir(name) }
        }
        busy
    }

    private fun busyDirs(
        convList: List<ConversationSummary> = conversations(),
        projIds: Set<String> = projects().map { it.id }.toSet(),
    ): Set<String> {
        val resolver = resolveWorkspace
        if (resolver != null) {
            return active().map { dirs.workspace(resolver(it)).name }.toSet()
        }
        val projectOfConv = convList.associate { it.id to it.projectId }
        return active().map { convId ->
            val key = projectOfConv[convId]?.takeIf { it in projIds }?.let(WorkspaceKey::Project)
                ?: WorkspaceKey.Conversation(convId)
            dirs.workspace(key).name
        }.toSet()
    }
}
