package com.hmx.assistant.chat

import android.content.Context
import com.hmx.assistant.MaxApp
import com.hmx.assistant.cap.sandbox.WorkspaceKey
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolve the conversation number into the sandbox workspace it should be using at the moment ([WorkspaceKey]):
 * - Bound or draft selected valid items -> [WorkspaceKey.Project]
 * - The project is not owned or the project no longer exists -> [WorkspaceKey.Conversation]
 */
class WorkspaceResolver(
    private val conversations: ConversationStore,
    private val projects: ProjectStore,
    private val draftProject: (String) -> String? = { null },
) {
    private val draftProjects = ConcurrentHashMap<String, String>()

    fun setDraftProject(conversationId: String, projectId: String?) {
        if (projectId == null) draftProjects.remove(conversationId)
        else draftProjects[conversationId] = projectId
    }

    fun projectIdOf(conversationId: String): String? =
        (conversations.projectId(conversationId) ?: draftProjects[conversationId] ?: draftProject(conversationId))
            ?.takeIf { projects.get(it) != null }

    fun resolve(conversationId: String): WorkspaceKey =
        projectIdOf(conversationId)?.let(WorkspaceKey::Project) ?: WorkspaceKey.Conversation(conversationId)

    fun isShared(conversationId: String): Boolean = projectIdOf(conversationId) != null

    companion object {
        fun resolveFor(context: Context, conversationId: String): WorkspaceKey =
            (context.applicationContext as? MaxApp)?.workspaceResolver?.resolve(conversationId)
                ?: WorkspaceKey.Conversation(conversationId)

        fun resolver(context: Context): (String) -> WorkspaceKey = { id -> resolveFor(context, id) }
    }
}
