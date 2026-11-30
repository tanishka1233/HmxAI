package com.hmx.assistant.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext

/** What will happen if you delete a conversation: are there any running or queued tasks (which will be stopped), and how many scheduled tasks are tied to it (which will be retained). */
data class DeleteImpact(val runningTask: Boolean, val schedules: Int)

/** Progress of batch deletion: [total] items in total, [done] items have been processed, of which [failed] items have not been deleted. */
data class DeleteBatch(val total: Int, val done: Int, val failed: Int) {
    /** All processed (regardless of success or failure). */
    val finished: Boolean get() = done >= total
}

/**
 * To delete a conversation: stop its running and queued tasks and wait for it to end (the round saved at the end is also within the scope of deletion),
 * Then delete the conversation record, and then clean up its workspace (attachments, screens sent by users, files written by tasks).
 * The scheduled task has its own management page and will not be deleted along with the historical dialogue; the next time it is triggered, the result will be left again under the original dialogue number.
 * Running records (for running statistics) are global and will not be deleted.
 */
class ConversationDeleter(
    private val store: ConversationStore,
    /** Dialogue with tasks running or queued. */
    private val active: StateFlow<List<String>>,
    /** Stop all running and queued tasks for this conversation. */
    private val cancelTasks: (conversationId: String) -> Unit,
    /** The number of the scheduled task tied to this conversation; only used for prompts before deletion, the plan itself is retained. */
    private val schedulesOf: (conversationId: String) -> List<String>,
    /** Delete this conversation's workspace. */
    private val deleteWorkspace: suspend (conversationId: String) -> Unit,
    /** After stopping a task, you can wait this long for it to finish at most; delete it after that. */
    private val stopWaitMs: Long = 15_000,
    /** Where to read and write timed tasks and conversation records. */
    private val io: CoroutineContext = Dispatchers.IO,
    private val forgetRemoteTasks: (String) -> Unit = {},
    private val isSharedWorkspace: (String) -> Boolean = { store.projectId(it) != null },
    private val onDeleted: suspend (String) -> Unit = {},
) {
    fun impact(conversationId: String): DeleteImpact =
        DeleteImpact(conversationId in active.value, runCatching { schedulesOf(conversationId).size }.getOrDefault(0))

    suspend fun delete(conversationId: String) {
        if (conversationId in active.value) {
            cancelTasks(conversationId)
            withTimeoutOrNull(stopWaitMs) { active.first { conversationId !in it } }
        }
        val sharedWorkspace = withContext(io) {
            val shared = isSharedWorkspace(conversationId)
            forgetRemoteTasks(conversationId)
            store.delete(conversationId)
            shared
        }
        // Only clean up standalone attachments after history is removed; shared project workspaces stay intact.
        if (!sharedWorkspace) {
            try { deleteWorkspace(conversationId) } catch (e: CancellationException) { throw e } catch (e: Exception) { }
        }
        try { onDeleted(conversationId) } catch (e: CancellationException) { throw e } catch (e: Exception) { }
    }
}
