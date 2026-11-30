package com.hmx.assistant.frontdesk

import com.hmx.assistant.MaxApp
import com.hmx.assistant.R
import com.hmx.assistant.chat.ConversationStore
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.frontdesk.DESK_LINE_MAX_CHARS
import com.hmx.assistant.core.frontdesk.DeskBackground
import com.hmx.assistant.core.frontdesk.DeskLedger
import com.hmx.assistant.core.frontdesk.DeskSink
import com.hmx.assistant.core.frontdesk.DeskTaskEntry
import com.hmx.assistant.core.frontdesk.DeskTaskPort
import com.hmx.assistant.core.frontdesk.DeskToolExecutor
import com.hmx.assistant.core.frontdesk.DeskWords
import com.hmx.assistant.core.frontdesk.FrontDesk
import com.hmx.assistant.core.frontdesk.ReportPolicy
import com.hmx.assistant.core.frontdesk.deskBackground
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.task.SteerNote
import com.hmx.assistant.task.SteerState
import com.hmx.assistant.task.TaskRun
import com.hmx.assistant.task.TaskService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.coroutines.CoroutineContext

/**
 * Each session has a permanent front desk, which is built lazily according to the session number: when creating, the `deskTasks` written down in the session is used to retrieve the previously assigned tasks.
 * Each entrance (chat page, voice call...) takes the same front desk, its tool executor, and the background before each model adjustment from here; after the session is deleted, its front desk is also removed.
 * Each front desk runs in its own [SupervisorJob] scope. An error in one front desk coroutine will not affect others.
 */
class DeskRegistry(
    private val conversations: ConversationStore,
    private val tasks: DeskTaskPort,
    private val sink: DeskSink,
    private val memory: suspend (String) -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
    context: CoroutineContext = Dispatchers.Default,
) {
    constructor(app: MaxApp) : this(app, CoroutineScope(SupervisorJob() + Dispatchers.Default))

    private constructor(app: MaxApp, scope: CoroutineScope) : this(
        app.conversations,
        AppDeskTaskPort(
            app.conversations,
            app.taskState.runs.map { list -> list.map { TaskRunDesk(app, it) } },
            { app.taskState.runs.value.map { TaskRunDesk(app, it) } },
            { words, child, brief -> TaskService.start(app, words, child, brief = brief) },
            // The upper limit of the total number of tasks calculated and published by the task service each time it decides to start or queue. Both sides see the same number (mobile phone seats are not included).
            { app.taskState.parallelLimit.value.max },
            scope,
            { tr(R.string.desk_task_not_started) },
            { tr(R.string.task_interrupted) },
        ),
        DeskNotifier(app.conversations) { DeskNotifier.post(app, it) },
        AppDeskMemory(
            { app.memory.settings().switches.value.useMemory },
            { app.memory.store().let { it.reloadIfNeeded(); it.items.value } },
        )::recall,
    )

    private val root = SupervisorJob()
    private val scope = CoroutineScope(root + context)

    private class Desk(val desk: FrontDesk, val ledger: DeskLedger, val scope: CoroutineScope)

    private val desks = HashMap<String, Desk>()

    init {
        scope.launch { conversations.deletions.collect(::forget) }
    }

    /** The front desk of this session is created for the first time and retrieves the tasks recorded in the session. */
    fun desk(conversationId: String): FrontDesk = entry(conversationId).desk

    /**
     * A front-end tool executor for the entrance: share the ledger with the front-end, and hand over the assigned tasks to the front-end for follow-up.
     * [words] is given by the entrance (check that this paragraph is indeed said by the user at this entrance, and hand over the entire sentence).
     */
    fun executor(conversationId: String, words: DeskWords): DeskToolExecutor {
        val entry = entry(conversationId)
        return DeskToolExecutor(tasks, entry.ledger, words, clock, conversationId) { entry.desk.track(it.taskId, it.title) }
    }

    /** The background prepared for the front desk before each model adjustment: the task board of this conversation and the related memory of this sentence. */
    fun background(conversationId: String): DeskBackground =
        deskBackground({ desk(conversationId).active.value }, memory)

    /**
     * When running [runKey] ends with [end], is there a front desk that is following this run at the moment and will tell the ending (say it in the chat when the page is open,
     * Send a notification when you are away). If so, the front desk will be the only voice, and the task will no longer issue "Task Completed" by itself.
     * Not counted: another run opened directly in the sub-session (the port is not connected to it), the foreground session has been deleted (the front-end session has been closed), the process has not been retrieved after restarting,
     * Those canceled by the user themselves (the front desk will not tell them) or those that have not yet been completed.
     */
    fun reportsEnding(runKey: String, end: TaskState): Boolean {
        if (end !is TaskState.Terminal || !ReportPolicy.saysEnding(end)) return false
        val taskId = tasks.followedTaskOf(runKey) ?: return false
        return synchronized(desks) { desks.values.any { it.desk.tracks(taskId) } }
    }

    /** The session is deleted: close its foreground (without touching background tasks). */
    fun forget(conversationId: String) {
        val removed = synchronized(desks) { desks.remove(conversationId) } ?: return
        removed.scope.cancel()
    }

    private fun entry(conversationId: String): Desk {
        synchronized(desks) { desks[conversationId]?.let { return it } }
        val restored = restoredEntries(conversationId)
        val entry = synchronized(desks) {
            // When two entrances come at the same time, only the one that was put in first will be left.
            desks[conversationId]?.let { return it }
            val deskScope = CoroutineScope(scope.coroutineContext + SupervisorJob(root))
            val ledger = DeskLedger()
            Desk(FrontDesk(conversationId, deskScope, tasks, ledger, ReportPolicy(clock), sink, clock), ledger, deskScope)
                .also { desks[conversationId] = it }
        }
        // The retrieval requires reading the sub-session, which does not occupy this lock; the retrieval itself can be done repeatedly, and the entrance to the front desk first will not be affected.
        entry.desk.restore(restored)
        return entry
    }

    /**
     * Tasks recorded in the session and assigned by the front desk (in order of first appearance). The title takes the title of the sub-session. If not, use the first sentence of the sub-session.
     * There is no need to use what the user said in the round of placing orders; the original words are taken from the first sentence of the conversation.
     */
    private fun restoredEntries(conversationId: String): List<DeskTaskEntry> {
        val firstSeen = LinkedHashMap<String, com.hmx.assistant.core.agent.Turn>()
        for (turn in conversations.turns(conversationId)) for (id in turn.deskTasks) firstSeen.putIfAbsent(id, turn)
        return firstSeen.map { (child, parentTurn) ->
            val first = conversations.turns(child).firstOrNull()
            val words = first?.userText.orEmpty()
            val title = (conversations.title(child) ?: words.ifBlank { parentTurn.userText }).takeWhole(DESK_LINE_MAX_CHARS)
            DeskTaskEntry(child, title, words, first?.atMs ?: parentTurn.atMs ?: 0L)
        }
    }

}

/**
 * Add a sentence to the running task, and use the local machine to interrupt: accept it in the inbox (bring it with you in the next step) or convert it to the next thing after the completion of the task, it will be accepted.
 * The task is stopped, this sentence is invalid, or it is not recorded at all. No remote appending: The required task has an external number of MCP, but the subtask sent by the front desk does not.
 */
internal fun steerLocally(words: String, steer: (text: String, messageId: String) -> Unit, notes: () -> List<SteerNote>): Boolean {
    val id = UUID.randomUUID().toString()
    steer(words, id)
    return when (notes().firstOrNull { it.id == id }?.state) {
        null, SteerState.Cancelled, SteerState.Withdrawn -> false
        else -> true
    }
}

/** A task in the task service, used by the front desk port. */
private class TaskRunDesk(private val app: MaxApp, private val run: TaskRun) : DeskRun {
    override val conversationId: String get() = run.conversationId
    override val key: String get() = run.key
    override val state: StateFlow<TaskState> get() = run.state
    override fun steer(words: String): Boolean = steerLocally(words, run::steer) { run.steers.value }
    override fun answer(words: String) = TaskService.answer(app, words, run.key)
    override fun cancel() = TaskService.cancel(app, run.key)
}
