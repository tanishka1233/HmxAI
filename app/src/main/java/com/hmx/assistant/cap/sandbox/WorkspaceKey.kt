package com.hmx.assistant.cap.sandbox

import com.hmx.assistant.chat.ProjectStore

/**
 * Sandbox workspace identification: either belongs to a single conversation ([Conversation]) or to the entire project ([Project]).
 *
 * Dialogs and built-in fixed workspaces (`self-check`, `mcp-settings`) continue to use the original ID as the transmission identifier ([wire]),
 * The host directory is `c-<id>` (or `h-<hash>`); the project workspace uses `p:<id>` as the transfer identifier, and the host directory is `p-<id>`.
 * The legal conversation number does not contain `:`, and the two will not conflict in the disk directory and serialization key.
 */
sealed interface WorkspaceKey {
    val wire: String

    data class Conversation(val id: String) : WorkspaceKey {
        override val wire: String get() = id
    }

    data class Project(val id: String) : WorkspaceKey {
        init {
            require(ProjectStore.isValidId(id)) { "invalid project workspace id: $id" }
        }

        override val wire: String get() = "$PROJECT_PREFIX$id"
    }

    companion object {
        private const val PROJECT_PREFIX = "p:"

        fun parse(wire: String): WorkspaceKey =
            if (wire.startsWith(PROJECT_PREFIX)) {
                val id = wire.removePrefix(PROJECT_PREFIX)
                if (ProjectStore.isValidId(id)) Project(id) else Conversation(wire)
            } else {
                Conversation(wire)
            }
    }
}
