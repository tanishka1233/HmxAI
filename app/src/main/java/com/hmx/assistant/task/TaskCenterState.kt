package com.hmx.assistant.task

import android.graphics.Bitmap
import com.hmx.assistant.chat.SharedFile
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.remote.RemoteSteer
import com.hmx.assistant.takeover.Takeover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

/**
 * What the user said in the same conversation while the task was in progress: [Pending] The task has just been sent and has not been sent yet, [Received] The task has been accepted in the inbox (processed in the next step),
 * [Joined] The model has been handed over to the current task, [Next] The task has ended, as the next thing, [Cancelled] Stopped or unused remote interruption at the end of the current task, [Withdrawn] The user has withdrawn.
 */
enum class SteerState { Pending, Received, Joined, Next, Cancelled, Withdrawn }

/** Interjections that have not yet been handed over to the model (when the task ends here, it will be regarded as the next thing, and when it is stopped, it will be discarded). */
val SteerState.unconsumed: Boolean get() = this == SteerState.Pending || this == SteerState.Received

/**
 * [interrupted] are the words that the user has seen in the reply after the interruption was removed; [finished] are the words that were displayed before the interruption was handed over to the model.
 * Both appear above the inline; without, null.
 */
data class SteerNote(
    val id: String, val text: String, val state: SteerState, val interrupted: String? = null, val finished: String? = null,
    val remote: Boolean = false,
)

/** The computer only sees the destination of the message it added, not the words or text inserted on the mobile phone; the remote interrupt cannot be undone (`RunInbox.withdrawSteer`), [SteerState.Withdrawn] is just for exhaustion, so report it as useless. */
internal fun remoteSteers(notes: List<SteerNote>, finished: Boolean = false): List<RemoteSteer> = notes.filter { it.remote }.map {
    RemoteSteer(it.id, when (it.state) {
        SteerState.Pending, SteerState.Received -> if (finished) "not_applied" else "received"
        SteerState.Joined -> "joined"
        SteerState.Next, SteerState.Cancelled, SteerState.Withdrawn -> "not_applied"
    })
}

/**
 * The order in which interrupts are delivered to the model in the running event: `reply_interrupted`([interrupted]) or `reply_finished_before_steer`([finished]) comes first,
 * Immediately after this batch of interruptions, sentence by sentence `steer_received`, that paragraph only hangs on the first sentence ([joined]).
 */
class SteerJoin {
    @Volatile private var cut: String? = null
    @Volatile private var done: String? = null

    fun interrupted(text: String) { cut = text }

    fun finished(text: String) { done = text }

    /** [id] This sentence has been given to the model: mark it as [SteerState.Joined], and hang up the words you just wrote down (it will be cleared after use). */
    fun joined(notes: List<SteerNote>, id: String): List<SteerNote> {
        val c = cut.also { cut = null }
        val d = done.also { done = null }
        return notes.map {
            if (it.id == id) it.copy(state = SteerState.Joined, interrupted = c ?: it.interrupted, finished = d ?: it.finished) else it
        }
    }
}

/** The display state of TaskCenter within the process is held by the App container, and Service just writes to its host. */
class TaskCenterState {
    val shownLock = Any()
    @Volatile var shownRun: TaskRun? = null

    val _runs = MutableStateFlow<List<TaskRun>>(emptyList())
    val runs: StateFlow<List<TaskRun>> = _runs.asStateFlow()
    val _activeConversations = MutableStateFlow<List<String>>(emptyList())
    val activeConversations: StateFlow<List<String>> = _activeConversations.asStateFlow()
    val _shownTask = MutableStateFlow<Pair<String, TaskState>?>(null)
    val shownTask: StateFlow<Pair<String, TaskState>?> = _shownTask.asStateFlow()
    fun run(conversationId: String): TaskRun? = _runs.value.firstOrNull { it.conversationId == conversationId }
    fun show(conversationId: String) { run(conversationId)?.show() }

    /** The upper limit of the total number of tasks (not the number of mobile phone seats) is written every time the task service decides whether to start or queue up; the front desk will use this to predict whether the dispatched task will start or queue up. */
    val _parallelLimit = MutableStateFlow(ParallelLimit(1, null))
    val parallelLimit: StateFlow<ParallelLimit> = _parallelLimit.asStateFlow()

    val _state = MutableStateFlow<TaskState>(TaskState.Idle)
    val state: StateFlow<TaskState> = _state.asStateFlow()
    val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    val _takeoverStage = MutableStateFlow(Takeover.Stage.None)
    val takeoverStage: StateFlow<Takeover.Stage> = _takeoverStage.asStateFlow()
    val _conversationId = MutableStateFlow<String?>(null)
    val conversationId: StateFlow<String?> = _conversationId.asStateFlow()
    val _runId = MutableStateFlow<String?>(null)
    val _sharedFiles = MutableStateFlow<List<SharedFile>>(emptyList())
    val sharedFiles: StateFlow<List<SharedFile>> = _sharedFiles.asStateFlow()
    /** The audio generated by the current task up to this point is displayed; the dialogue is saved with the round when it ends. */
    val _audios = MutableStateFlow<List<com.hmx.assistant.core.agent.GeneratedAudio>>(emptyList())
    val audios: StateFlow<List<com.hmx.assistant.core.agent.GeneratedAudio>> = _audios.asStateFlow()
    /** The task being displayed up to this point generates a diagram; when it ends, it is saved into the conversation along with the round. */
    val _photos = MutableStateFlow<List<com.hmx.assistant.core.agent.GeneratedPhoto>>(emptyList())
    val photos: StateFlow<List<com.hmx.assistant.core.agent.GeneratedPhoto>> = _photos.asStateFlow()
    /** The task being displayed ends with the video generated at this point; the dialogue is saved with the round at the end. */
    val _videos = MutableStateFlow<List<com.hmx.assistant.core.agent.GeneratedVideo>>(emptyList())
    val videos: StateFlow<List<com.hmx.assistant.core.agent.GeneratedVideo>> = _videos.asStateFlow()
    val _endedRunId = MutableStateFlow<String?>(null)
    val endedRunId: StateFlow<String?> = _endedRunId.asStateFlow()
    val _endedRunIds = MutableStateFlow<Map<String, String?>>(emptyMap())
    val endedRunIds: StateFlow<Map<String, String?>> = _endedRunIds.asStateFlow()
    /** Displays the activities of the task up to this moment (actually done, from running events). */
    val _activities = MutableStateFlow<List<RunEvent.Activity>>(emptyList())
    val activities: StateFlow<List<RunEvent.Activity>> = _activities.asStateFlow()
    /** Displays the interrupts received by the task in question and where they went. */
    val _steers = MutableStateFlow<List<SteerNote>>(emptyList())
    val steers: StateFlow<List<SteerNote>> = _steers.asStateFlow()
    /** The several runs (run numbers) in which instructions are being written after stopping; record them in the conversation after writing them, or remove them if they cannot be written. */
    val _summarizing = MutableStateFlow<Set<String>>(emptySet())
    val summarizing: StateFlow<Set<String>> = _summarizing.asStateFlow()
    val _frames = MutableStateFlow<Bitmap?>(null)
    val frames: StateFlow<Bitmap?> = _frames.asStateFlow()
    /** The small window input window for displaying the task in progress: only available when a virtual screen is built and the "direct operation" switch is turned on. After the screen is released, it returns to null. */
    val _pipInput = MutableStateFlow<com.hmx.assistant.cap.phone.display.PipInput?>(null)
    val pipInput: StateFlow<com.hmx.assistant.cap.phone.display.PipInput?> = _pipInput.asStateFlow()
    /** The small window of the current task displays whether the target sound has been restored by the user: the button displays "Restore Sound" or "Mute" accordingly. */
    val _pipSoundOn = MutableStateFlow(false)
    val pipSoundOn: StateFlow<Boolean> = _pipSoundOn.asStateFlow()
}

/** There is a session where the task is currently on a virtual screen (or a web page is open); it will not follow when no one is watching. The task card on the call page displays "View Screen" accordingly. */
@OptIn(ExperimentalCoroutinesApi::class)
fun TaskCenterState.screenConversations(scope: CoroutineScope): StateFlow<Set<String>> =
    runs.flatMapLatest { list ->
        if (list.isEmpty()) flowOf(emptySet())
        else combine(list.map { run ->
            combine(run.displayId, run.webOpen) { display, web -> run.conversationId.takeIf { display >= 0 || web } }
        }) { ids -> ids.filterNotNull().toSet() }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptySet())
