package com.hmx.assistant.core.frontdesk

import com.hmx.assistant.core.agent.TaskState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The stage of a task in the eyes of the front desk. */
enum class DeskTaskPhase { Running, Queued, NeedsYou, Done, Failed, Cancelled }

/** The tasks you are working on and required to handle can only record so many recent progresses. */
const val DESK_RECENT_LINES = 3

/** The entire process of a task can only be recorded so many steps at most (viewed when the progress bar is expanded), so discard it earlier. */
const val DESK_STEPS_MAX = 60

/** A step in a task: [text] The details have been stripped away and truncated. [atMs] is the moment when I see this step for the first time. */
data class DeskStep(val text: String, val atMs: Long)

/**
 * A task is waiting for the user to do something at the moment: [action] is asking a question when it is null ([prompt], [options] when it is not empty, it is several optional items);
 * Otherwise, the user is required to take action (confirm, take over, and satisfy the preconditions). [prompt] is the instructions given by the task (maybe none). [prompt] is the original text, neither stripped nor cut.
 */
data class DeskNeed(val prompt: String?, val options: List<String>? = null, val action: ActionKind? = null)

/**
 * A task listed at the front desk: [line] is the current sentence (details stripped), [position] is the order in the queue (starting from 1);
 * [recent] are the latest several different progresses that you have made while doing it (the details have been stripped away, the latest is at the end, and the maximum is [DESK_RECENT_LINES].
 * [goal] is the original words given to the backend; [startedAt] is the moment when we started doing it (null when queuing); [steps] is every step we have taken until now
 * (At most [DESK_STEPS_MAX] steps, the latest at the end); [need] is what is waiting for you to do when you want to process it; [updatedAt] is the last time there was a change.
 */
data class DeskTaskView(
    val taskId: String,
    val title: String,
    val state: DeskTaskPhase,
    val line: String?,
    val position: Int?,
    val recent: List<String> = emptyList(),
    val goal: String? = null,
    val startedAt: Long? = null,
    val steps: List<DeskStep> = emptyList(),
    val need: DeskNeed? = null,
    val updatedAt: Long = 0L,
    /** The conversation occupying the mobile phone while waiting for a seat: click this line to skip; when not waiting for a seat, it is null. */
    val jumpTo: String? = null,
)

/**
 * A session's permanent front desk: subscribe to each task it dispatches according to the task number, and make changes worth mentioning (see [DeskEvents], [ReportPolicy])
 * Arrange them in a queue according to the order of occurrence, and hand them over one by one to the following entrance at the moment [DeskSurface]; when there is no entry online, hand it over to [DeskSink].
 * The front desk does not speak or hold the model: it is up to each entrance to decide how to say it.
 *
 * Delivery rules: Only one message is delivered at the same time, and the next message is delivered only after the previous message has been delivered (the entrance is finished); when the entrance is interrupted in the middle of the speech, this message will be transferred to the next entrance.
 * If there is no new entry, it will be handed over to sink, and each entry will only be delivered once.
 */
class FrontDesk(
    private val conversationId: String,
    private val scope: CoroutineScope,
    private val tasks: DeskTaskPort,
    private val ledger: DeskLedger,
    private val policy: ReportPolicy,
    private val sink: DeskSink,
    /** Remember the clock used for each step; replace the test with a fake one. */
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val reports = Channel<DeskReport>(Channel.UNLIMITED)
    private val tracked = HashSet<String>()
    private val views = MutableStateFlow<List<DeskTaskView>>(emptyList())

    private val current = MutableStateFlow<DeskSurface?>(null)
    private val surface: DeskSurface? get() = current.value

    /** The next entry at this moment; after the entry is disconnected, it is null. Other entrances can be connected accordingly when they become available, without having to grab the ones that are in use (such as calls). */
    val attached: StateFlow<DeskSurface?> = current.asStateFlow()

    /** The tasks assigned by the front desk of this dialogue and their respective stages are arranged in the order of dispatch; the completed tasks are left in the list and marked as the corresponding final state. */
    val active: StateFlow<List<DeskTaskView>> = views.asStateFlow()

    init {
        scope.launch { for (report in reports) deliver(report) }
    }

    /** Connect an entry (replace the one connected before); close the returned handle to disconnect, and subsequent reports will be handed over to sink. */
    fun attach(surface: DeskSurface): AutoCloseable {
        current.value = surface
        return AutoCloseable { current.compareAndSet(surface, null) }
    }

    /** Start following a task that has just been dispatched (the account book has been recorded by the dispatching party when dispatching the order); only follow the same task once, and ignore numbers that you do not recognize. */
    fun track(taskId: String, title: String) {
        follow(taskId, title, report = true)
    }

    /** This task is not in the follow-up of this front desk (it was handed over to it after being sent, or it was picked up when the session was restarted). */
    fun tracks(taskId: String): Boolean = synchronized(tracked) { taskId in tracked }

    /**
     * The user directly answers the question asked by this task on the interface (clicks an option on the question card); the front desk does not recognize the task.
     * Have you accepted the return mission?
     */
    fun answer(taskId: String, words: String): Boolean = tracks(taskId) && tasks.answer(taskId, words)

    /** The user clicks on the interface to stop the task; the task does not return to the front desk and is not recognized. Did the return stop? */
    fun cancel(taskId: String): Boolean = tracks(taskId) && tasks.cancel(taskId)

    /**
     * When the session is reopened, the previously assigned tasks will be taken back: make up the ledger, resubscribe while it is still running, and only report subsequent changes;
     * For those that have been completed, only the final state will be marked and will not be reported again.
     */
    fun restore(entries: List<DeskTaskEntry>) {
        for (entry in entries) {
            if (ledger.get(entry.taskId) == null) ledger.add(entry)
            follow(entry.taskId, entry.title, report = false)
        }
    }

    /** When [report] is false, the current status is only used to mark the stage and does not constitute a change report (this has already been said when receiving it). */
    private fun follow(taskId: String, title: String, report: Boolean) {
        val states = tasks.state(taskId) ?: return
        synchronized(tracked) { if (!tracked.add(taskId)) return }
        val current = states.value
        updateView(taskId, title, current)
        // Those that have been completed when picked up will only be marked with the final state; those that have been completed just after being sent out (failed soon) will report this as usual.
        if (!report && current is TaskState.Terminal) return
        scope.launch {
            var previous: TaskState? = if (report) null else current
            // Waiting in line before saying "start": the order dispatch starts on the spot. The order dispatch result has already told the user that it is being processed. Saying it again is a repetition.
            var queued = phaseOf(taskId, current) == DeskTaskPhase.Queued
            // Stop subscribing when the final state is received, and ignore any subsequent changes in the state flow.
            states.transformWhile { emit(it); it !is TaskState.Terminal }.collect { next ->
                val event = DeskEvents.classify(taskId, previous, next)
                previous = next
                updateView(taskId, title, next)
                val wasQueued = queued
                if (phaseOf(taskId, next) == DeskTaskPhase.Queued) queued = true
                // Even if you don't say "start", you still have to go through the reporting rules. The quiet period of progress is calculated from the beginning, and there will not be a progress report immediately after the beginning.
                val say = event != null && policy.shouldReport(event) && (event !is DeskEvent.Started || wasQueued)
                if (say) reports.trySend(DeskReport(event!!, title))
            }
        }
    }

    /** The task has just been dispatched and the task service has not yet taken over (Idle): If it is not in the starting queue, it is starting, and it is not regarded as queuing (otherwise the card will flash "queuing" first, and the front desk will still be queuing as it says). */
    private fun phaseOf(taskId: String, state: TaskState): DeskTaskPhase =
        if (state == TaskState.Idle && tasks.queuePosition(taskId) == null) DeskTaskPhase.Running else deskPhaseOf(state)

    private fun updateView(taskId: String, title: String, state: TaskState) {
        val now = clock()
        views.update { list ->
            val phase = phaseOf(taskId, state)
            val line = lineOf(state)
            val old = list.firstOrNull { it.taskId == taskId }
            val before = old?.recent.orEmpty()
            val moving = phase == DeskTaskPhase.Running || phase == DeskTaskPhase.NeedsYou
            val recent = if (line != null && moving) {
                // Move the recurring sentence to the end without repeating it.
                (before - line + line).takeLast(DESK_RECENT_LINES)
            } else {
                before
            }
            // The whole process: a new step is different from what was said in the previous step
            val steps = old?.steps.orEmpty().let { s ->
                if (line != null && moving && s.lastOrNull()?.text != line) (s + DeskStep(line, now)).takeLast(DESK_STEPS_MAX) else s
            }
            val startedAt = old?.startedAt ?: now.takeIf { phase != DeskTaskPhase.Queued }
            val changed = old == null || old.state != phase || old.line != line
            val view = DeskTaskView(
                taskId, title, phase, line, null, recent,
                goal = old?.goal ?: ledger.get(taskId)?.words?.ifBlank { null },
                startedAt = startedAt, steps = steps, need = needOf(state),
                updatedAt = if (changed) now else old!!.updatedAt,
                jumpTo = (state as? TaskState.Held)?.reason?.takeIf { it.waitingSeat }?.ref,
            )
            val replaced = if (old != null) list.map { if (it.taskId == taskId) view else it } else list + view
            // When a task starts, those behind in the queue will move forward, and the queue position will be retaken as a whole every time.
            replaced.map { it.copy(position = if (it.state == DeskTaskPhase.Queued) tasks.queuePosition(it.taskId) else null) }
        }
    }

    /** It's something that's waiting for you to do when you want it to be handled; it's null when it's not waiting for you. The instructions are from the original text (read the entire question card, and leave all the options and names in quotation marks). */
    private fun needOf(state: TaskState): DeskNeed? = when (state) {
        is TaskState.WaitingInput -> DeskNeed(state.prompt.trim().ifBlank { null }, state.options?.takeIf { it.isNotEmpty() })
        is TaskState.WaitingConfirmation -> DeskNeed(null, action = ActionKind.Confirm)
        is TaskState.WaitingTakeover -> DeskNeed(state.message.trim().ifBlank { null }, action = ActionKind.Takeover)
        is TaskState.Held -> if (state.reason.needsYou) DeskNeed(state.reason.why.trim().ifBlank { null }, action = ActionKind.Prerequisite) else null
        else -> null
    }

    private suspend fun deliver(report: DeskReport) {
        var interrupted: DeskSurface? = null
        while (true) {
            val target = surface?.takeIf { it !== interrupted }
            if (target == null) {
                record(report)
                return
            }
            try {
                if (!target.deliver(report)) record(report)
                return
            } catch (e: CancellationException) {
                // When the front desk itself is closed, exit as usual; otherwise, the entrance is interrupted by the user, and this message will be sent to another place.
                currentCoroutineContext().ensureActive()
                interrupted = target
            } catch (e: Exception) {
                record(report)
                return
            }
        }
    }

    private suspend fun record(report: DeskReport) {
        try {
            sink.record(conversationId, report)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // If the bottom line fails, only this one will be lost. Do not stop the delivery coroutine and all subsequent reports will be lost.
        }
    }

    private fun lineOf(state: TaskState): String? = when (state) {
        is TaskState.Running -> deskLine(state.narration)
        // The "waiting for a seat" sentence should be kept as a "conversation title": it refers to which dialogue to handle. If you peel it off, you will only be left with "waiting for the phone."
        is TaskState.Held -> when {
            state.reason.queued -> null
            state.reason.waitingSeat -> state.reason.why.take(DESK_LINE_MAX_CHARS).ifBlank { null }
            else -> deskLine(state.reason.why)
        }
        is TaskState.WaitingInput -> deskLine(state.prompt)
        is TaskState.WaitingTakeover -> deskLine(state.message)
        is TaskState.Succeeded -> deskLine(state.answer)
        is TaskState.Failed -> deskLine(state.reason)
        else -> null
    }
}

/** What kind of task does the front desk see at the moment (doing, queued, asking you to handle, completed, not completed, canceled); the task board and the phone front desk share this set. */
fun deskPhaseOf(state: TaskState): DeskTaskPhase = when (state) {
    TaskState.Idle -> DeskTaskPhase.Queued
    is TaskState.Running -> DeskTaskPhase.Running
    is TaskState.Held -> when {
        state.reason.queued -> DeskTaskPhase.Queued
        state.reason.needsYou -> DeskTaskPhase.NeedsYou
        else -> DeskTaskPhase.Running
    }
    is TaskState.WaitingInput, is TaskState.WaitingConfirmation, is TaskState.WaitingTakeover -> DeskTaskPhase.NeedsYou
    is TaskState.Succeeded -> DeskTaskPhase.Done
    is TaskState.Failed -> DeskTaskPhase.Failed
    TaskState.Cancelled -> DeskTaskPhase.Cancelled
}
