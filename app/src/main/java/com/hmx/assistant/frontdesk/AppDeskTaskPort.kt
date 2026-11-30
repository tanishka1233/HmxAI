package com.hmx.assistant.frontdesk

import com.hmx.assistant.chat.ConversationStore
import com.hmx.assistant.core.agent.FailKind
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.core.frontdesk.DeskTaskPort
import com.hmx.assistant.core.frontdesk.DispatchOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The description of the front-end supply back-end is the longest with so many words, which exceeds the truncation (the description is just a supplement and should not be much longer than the user's original words). */
const val DESK_NOTE_MAX_CHARS = 1_000

/** The task sent out has not been registered in the task service for so long (the service has not been started or has been blocked), so it is regarded as not starting. */
const val DESK_START_TIMEOUT_MS = 60_000L

/** Take the first [max] char, do not cut a character (an expression, etc. that takes up two char) in half. */
internal fun String.takeWhole(max: Int): String {
    if (length <= max) return this
    val end = if (max > 0 && this[max - 1].isHighSurrogate() && this[max].isLowSurrogate()) max - 1 else max
    return substring(0, end)
}

/** The port sees a background task that is running or queued; the product is wrapped in [com.hmx.assistant.task.TaskRun]. */
interface DeskRun {
    val conversationId: String
    /** The number of this run in the task service; the number of runs opened successively in the same sub-session are different. */
    val key: String
    val state: StateFlow<TaskState>

    /** Add a sentence from the user; the task is accepted and returns true. */
    fun steer(words: String): Boolean
    fun answer(words: String)
    fun cancel()
}

/**
 * Front-end task port: Each activity opens a new sub-session (hung under the front-end session), and the user's original words and front-end instructions are separately handed over to the task service;
 * The task number is the subsession number. There must be no tasks in the new sub-session. After the service is received, press the new task to start or queue, indicating that it will not be discarded as an interruption.
 *
 * The task service registers tasks asynchronously, so each active state holds another copy here: first Idle, after the task is registered, it follows its state, and stops when it is finished;
 * If there is no registration within [startTimeoutMs], it will be recorded as not starting. If the sub-session is picked up when the session is reopened, follow it if the task is still there; if the task is no longer in the sub-session, follow the last round of the sub-session.
 * The recorded endings are given to the final state, and those that are not even recorded (the process disappeared midway) are directly recorded as interruptions ([interrupted]), without waiting for registration or taking up parallel positions.
 *
 * [runs]/[current] are the tasks running and queued in the task service at the moment (queued in order), [start] is handed over to the task service, [parallelLimit] is the number of tasks that can be run at the same time (the upper limit of the total number of tasks, not the number of mobile phone seats).
 */
class AppDeskTaskPort(
    private val conversations: ConversationStore,
    private val runs: Flow<List<DeskRun>>,
    private val current: () -> List<DeskRun>,
    private val start: (words: String, conversationId: String, brief: String?) -> Unit,
    private val parallelLimit: () -> Int,
    private val scope: CoroutineScope,
    private val notStarted: () -> String,
    private val interrupted: () -> String,
    private val startTimeoutMs: Long = DESK_START_TIMEOUT_MS,
) : DeskTaskPort {
    /** [adopted]: It is not sent here, it is received when the session is reopened; whether it is in the service only depends on the service, and is not regarded as a placeholder just sent. */
    private class Followed(val state: MutableStateFlow<TaskState>, val queuedAt: Int?, val adopted: Boolean = false) {
        /** Already seen it in task service. */
        @Volatile var seen = false
        /** Which run follows it (only after registration in the task service); the run that is started later in the sub-session is not it. */
        @Volatile var runKey: String? = null
    }

    private val followed = HashMap<String, Followed>()

    override fun dispatch(words: String, note: String, parentConversation: String): DispatchOutcome =
        startIn(openChild(parentConversation), words, note)

    /** The file does not occupy this lock while it is placed in the workspace of the sub-session (copying may take a while). Once it is placed, it is started or queued according to the current parallel situation. */
    override suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome {
        val child = openChild(parentConversation)
        val words = try {
            prepare(child)
        } catch (e: CancellationException) {
            runCatching { conversations.delete(child) }
            throw e
        } catch (e: Exception) {
            runCatching { conversations.delete(child) }
            return DispatchOutcome.Failed(e.message ?: e::class.simpleName ?: "prepare_failed")
        }
        if (words.isNullOrBlank()) {
            runCatching { conversations.delete(child) }
            return DispatchOutcome.Failed("files_not_ready")
        }
        return startIn(child, words, "")
    }

    /** Open a new sub-session and hang it under the foreground session [parentConversation]. */
    private fun openChild(parentConversation: String): String =
        conversations.newConversation().also { conversations.setDeskParent(it, parentConversation) }

    /** Start (or queue) this job in the subsession [child]; delete the subsession when not handed over to the task service. */
    @Synchronized
    private fun startIn(child: String, words: String, note: String): DispatchOutcome {
        val outcome = predict(child)
        val entry = Followed(MutableStateFlow(TaskState.Idle), (outcome as? DispatchOutcome.Queued)?.position)
        followed[child] = entry
        try {
            start(words, child, note.trim().takeWhole(DESK_NOTE_MAX_CHARS).ifBlank { null })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            followed.remove(child)
            runCatching { conversations.delete(child) }
            return DispatchOutcome.Failed(e.message ?: e::class.simpleName ?: "start_failed")
        }
        mirror(child, entry)
        return outcome
    }

    /** Prejudgment according to the rules of the task service: if the running ones (including those who have just been dispatched here and have not registered yet) have not reached the upper limit, they will start, otherwise they will be queued behind the queue. */
    private fun predict(child: String): DispatchOutcome {
        val live = current()
        val unseen = followed.values.filter { !it.adopted && !it.seen && it.state.value !is TaskState.Terminal }
        val running = live.count { !it.queued() && it.state.value !is TaskState.Terminal } + unseen.count { it.queuedAt == null }
        val queued = live.count { it.queued() } + unseen.count { it.queuedAt != null }
        return if (running < parallelLimit().coerceAtLeast(1)) DispatchOutcome.Started(child)
        else DispatchOutcome.Queued(child, queued + 1)
    }

    @Synchronized
    override fun state(taskId: String): StateFlow<TaskState>? {
        followed[taskId]?.let { return it.state.asStateFlow() }
        // Not sent here: only recognize subsessions hanging under a certain foreground session (received when the session is reopened).
        if (conversations.deskParent(taskId) == null) return null
        val live = current().firstOrNull { it.conversationId == taskId }
        val initial = live?.state?.value ?: ended(taskId) ?: TaskState.Failed(interrupted(), FailKind.Interrupted)
        val entry = Followed(MutableStateFlow(initial), null, adopted = true)
        entry.runKey = live?.key
        followed[taskId] = entry
        if (initial !is TaskState.Terminal) mirror(taskId, entry, live)
        return entry.state.asStateFlow()
    }

    @Synchronized
    override fun followedTaskOf(runKey: String): String? = followed.entries.firstOrNull { it.value.runKey == runKey }?.key

    override fun queuePosition(taskId: String): Int? {
        val live = current()
        val run = live.firstOrNull { it.conversationId == taskId }
        if (run != null) {
            if (!run.queued()) return null
            return live.filter { it.queued() }.indexOfFirst { it.conversationId == taskId } + 1
        }
        val entry = synchronized(this) { followed[taskId] } ?: return null
        return entry.queuedAt?.takeIf { !entry.seen && entry.state.value !is TaskState.Terminal }
    }

    override fun steer(taskId: String, words: String): Boolean {
        val run = live(taskId) ?: return false
        if (run.state.value !is TaskState.Running) return false
        return run.steer(words)
    }

    override fun answer(taskId: String, words: String): Boolean {
        val run = live(taskId) ?: return false
        if (run.state.value !is TaskState.WaitingInput) return false
        run.answer(words)
        return true
    }

    override fun cancel(taskId: String): Boolean {
        val run = live(taskId) ?: return false
        if (run.state.value is TaskState.Terminal) return false
        run.cancel()
        return true
    }

    @Synchronized
    private fun live(taskId: String): DeskRun? {
        val entry = followed[taskId] ?: return null
        if (entry.state.value is TaskState.Terminal) return null
        val runKey = entry.runKey ?: return null
        return current().firstOrNull { it.conversationId == taskId && it.key == runKey }
    }

    /** Wait for the task to be registered in the service, then follow its status, and stop when it ends; if it has not been registered, the ending will be recorded as a sub-session. If not, it will be recorded as not starting. */
    private fun mirror(child: String, entry: Followed, adoptedRun: DeskRun? = null) {
        scope.launch {
            val run = adoptedRun ?: withTimeoutOrNull(startTimeoutMs) {
                runs.mapNotNull { list -> list.firstOrNull { it.conversationId == child } }.first()
            }
            if (run == null) {
                entry.state.value = ended(child) ?: TaskState.Failed(notStarted(), FailKind.Environment)
                return@launch
            }
            entry.runKey = run.key
            entry.seen = true
            run.state.transformWhile { emit(it); it !is TaskState.Terminal }.collect { entry.state.value = it }
        }
    }

    /** The ending recorded for the last round of the subsession; null when no rounds have been recorded yet. There is no source of failure in the round, and all failures are recorded as the operating environment. */
    private fun ended(child: String): TaskState.Terminal? {
        val last: Turn = conversations.turns(child).lastOrNull { it.userText.isNotBlank() } ?: return null
        return when (last.status) {
            "succeeded" -> TaskState.Succeeded(last.outcome)
            "unverified" -> TaskState.Succeeded(last.outcome, verified = false, note = last.note)
            "cancelled" -> TaskState.Cancelled
            else -> TaskState.Failed(last.outcome, FailKind.Environment)
        }
    }

    private fun DeskRun.queued(): Boolean = (state.value as? TaskState.Held)?.reason?.queued == true
}
