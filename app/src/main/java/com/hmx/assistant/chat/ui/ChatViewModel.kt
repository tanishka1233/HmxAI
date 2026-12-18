package com.hmx.assistant.chat.ui

import com.hmx.assistant.R
import com.hmx.assistant.agent.AgentCatalog
import com.hmx.assistant.agent.AgentUi
import com.hmx.assistant.core.agent.AssistantMode
import com.hmx.assistant.core.agent.BuiltInAgents
import com.hmx.assistant.cap.web.KeptPage
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.chat.BranchCopyResult
import com.hmx.assistant.chat.BranchWorkspace
import com.hmx.assistant.chat.ConversationSettings
import com.hmx.assistant.chat.ConversationStore
import com.hmx.assistant.chat.ConversationSummary
import com.hmx.assistant.chat.CurrentChat
import com.hmx.assistant.chat.DeleteBatch
import com.hmx.assistant.chat.DeleteImpact
import com.hmx.assistant.chat.Project
import com.hmx.assistant.chat.ProjectDeleteImpact
import com.hmx.assistant.chat.ProjectStore
import com.hmx.assistant.chat.SharedDraft
import com.hmx.assistant.chat.SharedDraftAttachment
import com.hmx.assistant.chat.SharedDraftStore
import com.hmx.assistant.chat.SharedFile
import com.hmx.assistant.chat.WorkspaceResolver
import com.hmx.assistant.cap.sandbox.AttachmentFailure
import com.hmx.assistant.cap.sandbox.ImportResult
import com.hmx.assistant.core.agent.QuoteMessage
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.learn.memory.MemoryItem
import com.hmx.assistant.core.learn.memory.MemoryNote
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.learn.skills.SkillNote
import com.hmx.assistant.memory.RunNotes
import com.hmx.assistant.settings.ModelChoice
import com.hmx.assistant.settings.Prerequisites
import com.hmx.assistant.takeover.Takeover
import com.hmx.assistant.task.SteerNote
import com.hmx.assistant.task.SteerState
import com.hmx.assistant.task.QueuedFollowUp
import com.hmx.assistant.task.QueuedSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.hmx.assistant.core.assembly.knownTools
import kotlin.coroutines.CoroutineContext
import com.hmx.assistant.chat.ui.ChatReduce.active
import com.hmx.assistant.chat.ui.ChatReduce.reduce
import com.hmx.assistant.chat.ui.ChatReduce.sizeLabel
import com.hmx.assistant.chat.ui.ChatReduce.where
import com.hmx.assistant.chat.ui.ChatReduce.withAttachments
import com.hmx.assistant.files.ui.LibraryAddPlan
import com.hmx.assistant.files.ui.LibraryAttachmentResult
import com.hmx.assistant.files.ui.LibraryFileHandle
import com.hmx.assistant.files.ui.LibraryMergeResult
import com.hmx.assistant.files.ui.LibraryStaged
import com.hmx.assistant.settings.ui.models.refresh
import com.hmx.assistant.ui.ToolLabels

/**
 * The status of the chat interface. The step list comes from what was actually done (activities) in the running event; if the progress row is the model step,
 * Only the status is shown while waiting for the model. When the input box is sent, it is handed over to the front desk of this session (see [DeskChatOps]), and the tasks sent by the front desk run in their respective sub-sessions.
 * Only one instance is used for the entire process, and the steps of the running task are still there when the interface is closed and reopened.
 */
class ChatViewModel(
    internal val scope: CoroutineScope,
    taskState: StateFlow<TaskState>,
    internal val takeoverStage: StateFlow<Takeover.Stage>,
    internal val actions: TaskActions,
    internal val store: ConversationStore,
    /** Change the package name to App display name (for confirmation card). */
    internal val appLabel: (String) -> String = { it },
    /**
     * Does the current task have a virtual screen? The screen is not built until App is opened for the first time. Tasks that have not been built on the screen (pure dialogue, can be answered without a mobile phone) do not produce picture-in-picture.
     * Questions and answers and confirmations are in the chat card.
     */
    internal val screenOpen: StateFlow<Boolean> = MutableStateFlow(false),
    /**
     * The service writes the running record number of the task that just ended before reporting the end; when it receives the end status, it hangs on that question and answer.
     * There is a "view process" on the card. After that, it doesn't change the one that has ended.
     */
    internal val endedRunId: StateFlow<String?> = MutableStateFlow(null),
    /**
     * The running record number of the task that is running in the conversation (it is there at the beginning of the task; it is null before it is assigned). Take it by dialogue, the same as [endedRunIds]
     * Don't look at the "displayed tasks" external to the service: in parallel, they may be from other conversations. Hang it up when running, and the "Running Process" can be opened on the spot.
     */
    internal val liveRunId: (conversationId: String) -> String? = { null },
    /** The running record number of the most recently completed task in each conversation; if given, take it according to the conversation where the card is located, not the one above (it only refers to the displayed task). */
    internal val endedRunIds: StateFlow<Map<String, String?>>? = null,
    /** Tasks in service display: (dialogue, status), write both together; the interface recognizes the status according to the dialogue it brings, and the status of other dialogues does not come in. */
    internal val shownTask: StateFlow<Pair<String, TaskState>?> = MutableStateFlow(null),
    /** The dialog containing the running or queued task. */
    internal val activeConversations: StateFlow<List<String>> = MutableStateFlow(emptyList()),
    /** The original words of the task that the conversation is running; used when switching to and continuing to display. */
    internal val runGoal: (String) -> String? = { null },
    /** The conversation is about the status of the task being run (regardless of who the service is showing at the moment); switch to it and continue to remember the steps of the question and answer. */
    internal val runState: (String) -> StateFlow<TaskState>? = { null },
    /** The task that the conversation is running takes over its own progress; the question card of the main chat is used when drawing the takeover button for a thing that is being done. */
    internal val runStage: (String) -> StateFlow<Takeover.Stage>? = { null },
    /** The memory and skill tips added after the mission are completed are based on the run number. */
    internal val runNotes: StateFlow<Map<String, RunNotes>> = MutableStateFlow(emptyMap()),
    internal val learning: LearningActions? = null,
    /** The memory entry at the moment (read from encrypted storage); the text of the prompt and the "used" content are fetched from here, and the content is not stored in the conversation file. */
    internal val memoryItems: StateFlow<List<MemoryItem>> = MutableStateFlow(emptyList()),
    /** Whether the sandbox is ready. */
    internal val sandboxReady: StateFlow<Boolean> = MutableStateFlow(false),
    /** File exported by the current task; cleared by the service when the task starts. */
    internal val sharedFiles: StateFlow<List<SharedFile>> = MutableStateFlow(emptyList()),
    /** Audio generated by the current task and left in the workspace; cleared by the service when the task starts. */
    internal val generatedAudios: StateFlow<List<com.hmx.assistant.core.agent.GeneratedAudio>> = MutableStateFlow(emptyList()),
    /** The graph generated by the current task and left in the workspace; cleared by the service when the task starts. */
    internal val generatedPhotos: StateFlow<List<com.hmx.assistant.core.agent.GeneratedPhoto>> = MutableStateFlow(emptyList()),
    /** Video generated by the current task and left in the workspace; cleared by the service when the task starts. */
    internal val generatedVideos: StateFlow<List<com.hmx.assistant.core.agent.GeneratedVideo>> = MutableStateFlow(emptyList()),
    /** Copy the selected file (content URI string) into inbox/ in the dialog workspace. */
    internal val importAttachments: suspend (conversationId: String, uris: List<String>) -> ImportResult = { _, _ -> ImportResult(emptyList(), emptyList()) },
    /** Read out the name, size and whether it is a photo of the selected file (content URI string); the work of reading the disk is placed in the background thread by the caller. */
    internal val describeAttachments: suspend (uris: List<String>) -> List<PendingAttachment> = { uris -> uris.map { PendingAttachment(it, it.substringAfterLast('/'), 0L) } },
    /** The description of the tool in the step row. */
    internal val toolLabels: ToolLabels = ToolLabels(knownTools()),
    /** What the task in display actually does (the activities in the running event). */
    internal val activities: StateFlow<List<RunEvent.Activity>> = MutableStateFlow(emptyList()),
    /** Displays the interrupts received and destinations for the task in question. */
    internal val steers: StateFlow<List<SteerNote>> = MutableStateFlow(emptyList()),
    /** When waiting for the host's reply during the call, the next sentence sent in the conversation is handed over to the call (return true, do not open the task and do not interrupt); if not waiting, return false. */
    internal val ownerAnswer: (conversationId: String, text: String) -> Boolean = { _, _ -> false },
    /** The queuing queue of the entire process; here only items from the current conversation that have not been taken away by the service are taken. */
    private val followUps: StateFlow<List<QueuedFollowUp>> = MutableStateFlow(emptyList()),
    /** After stopping, the several runs (run numbers) that the instructions are being written are displayed; under that run, "organizing what has been done..." is displayed. */
    internal val summarizing: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    /** The clock to calculate the elapsed time in milliseconds. */
    internal val clock: () -> Long = System::currentTimeMillis,
    /** What happens if you delete a conversation (see `ConversationDeleter.impact`). */
    internal val deletionImpact: (String) -> DeleteImpact = { DeleteImpact(runningTask = false, schedules = 0) },
    /** Deletes a conversation and everything belonging to it (see `ConversationDeleter.delete`). */
    internal val removeConversation: suspend (String) -> Unit = {},
    /** The page left running in the background after the task is completed (at most one page globally); the conversation page displays a line below the round it came from, and the top column says "1 web page is maintained in the background". */
    val keptPage: StateFlow<KeptPage?> = MutableStateFlow(null),
    /** Close the remaining page (the user clicked "Close" on that row). */
    private val closeKept: () -> Unit = {},
    /** When branching, copy inbox/(attachment) of the source dialogue workspace and the generated audio, pictures, and videos (out/audio, out/images, out/video); without injection, only the round will be copied. */
    internal val branchWorkspace: BranchWorkspace? = null,
    /** Branch title: Add localization suffix after the source title or first sentence (truncate if too long); default as is. */
    internal val branchTitle: (String) -> String = { it },
    /** The system shares the persistence of drafts; the internal image file name becomes the content address of App provider. */
    internal val sharedDrafts: SharedDraftStore? = null,
    internal val sharedDraftUri: (SharedDraftAttachment) -> String = { it.fileName },
    /** Where to read and write conversation records and copy branches. */
    internal val io: CoroutineContext = Dispatchers.IO,
    /** Do not open another task when you are learning from the user, nor do you record this sentence as having started. */
    internal val teaching: () -> Boolean = { false },
    internal val onTeachingBlocked: () -> Unit = {},
    /** The user paused MAX: this sentence is not sent out (no foreground entry, no task started), and a prompt is shown. */
    internal val paused: () -> Boolean = { false },
    internal val onPausedBlocked: () -> Unit = {},
    /** Read an answer aloud; not done when no sound model is configured. */
    private val speakText: suspend (String) -> Unit = {},
    private val stopVoice: () -> Unit = {},
    private val voicePlayback: StateFlow<com.hmx.assistant.voice.VoicePlayback> =
        MutableStateFlow(com.hmx.assistant.voice.VoicePlayback.Idle),
    private val voiceReady: StateFlow<Boolean> = MutableStateFlow(false),
    /** Each completed answer is automatically read aloud; default is off. */
    internal val autoRead: StateFlow<Boolean> = MutableStateFlow(false),
    /** Play a piece of audio in the workspace (conversation number, path); not done by default. */
    private val playAudio: suspend (String, String) -> Unit = { _, _ -> },
    /** Use the system player to open a video in the workspace (conversation number, path); not done by default. */
    private val playVideo: suspend (String, String) -> Unit = { _, _ -> },
    /** Take the first frame of a video in the workspace as the cover (conversation number, path); if it cannot be obtained, it will be null. */
    private val videoPosterLoader: suspend (String, String) -> android.graphics.Bitmap? = { _, _ -> null },
    private val voiceFailed: (String) -> Unit = {},
    /** Project grouping list and project deletion entry; when it is null, it will only be displayed as a normal conversation. */
    internal val projectStore: ProjectStore? = null,
    internal val projectDeletionImpact: (String) -> ProjectDeleteImpact = { ProjectDeleteImpact(0, 0, 0) },
    internal val removeProject: suspend (String) -> Unit = {},
    internal val workspaceResolver: WorkspaceResolver? = null,
    /** Read-only directory of the dialog's main model; model entry is not displayed when not injected (old test/preview). */
    internal val mainModels: MainModelCatalog? = null,
    /** Chat to the front desk: the typed words are handed over to the front desk of this conversation, and the assigned tasks are hung as cards; if they are not given (only in the test), the tasks will be started directly. */
    desk: DeskChatDeps? = null,
    /** Central unified agent catalog shared by Chat and Coding modes; null in minimal tests keeps the default Chat/MAX Assistant selection. */
    internal val agentCatalog: AgentCatalog? = null,
) {
    internal val session = ChatSession(this)
    internal val live = ChatLiveFollow(this, session)
    internal val chats = ChatConversationOps(this, session)
    internal val branching = ChatBranchOps(this, session)
    internal val attaching = ChatAttachmentOps(this, session)
    internal val drafting = ChatDraftOps(this, session)
    internal val sending = ChatSendOps(this, session)
    internal val noting = ChatNoteOps(this, session)
    internal val desking: ChatDesk? = desk?.let { ChatDesk(this, session, it) }

    /** The front desk that accepts this conversation; when the front desk is not connected, or this is a dialogue of a subtask sent by the front desk, it is null (or directly speaking to the task, see [ChatDesk.handles]). */
    internal fun deskFor(conversationId: String?): ChatDesk? = desking?.takeIf { it.handles(conversationId) }
    private var autoReadKey by session::autoReadKey
    private val _ui = session._ui
    private val _jump = session._jump
    private val drafts = session.drafts
    private val _deleted = session._deleted
    private val deleting = session.deleting
    private val _branchCopy = session._branchCopy
    private val _deleteBatch = session._deleteBatch

    /** Item grouping list; if it is empty or not injected, the item grouping will not be displayed. */
    val projects: StateFlow<List<Project>> = projectStore?.projects ?: MutableStateFlow(emptyList())
    private val _collapsedProjects = MutableStateFlow<Set<String>>(emptySet())
    val collapsedProjects: StateFlow<Set<String>> = _collapsedProjects.asStateFlow()

    fun toggleProjectCollapsed(projectId: String) {
        _collapsedProjects.update { if (projectId in it) it - projectId else it + projectId }
    }

    /** The user closes the page left in the background on the conversation page. */
    fun closeKeptPage() = closeKept()

    /** Speaking status; answer "Read/Stop" below and press it to display. */
    val voice: StateFlow<com.hmx.assistant.voice.VoicePlayback> get() = voicePlayback

    /** There is no voice model available; the read-aloud entry will not be displayed if there is none. */
    val canSpeak: StateFlow<Boolean> get() = voiceReady

    fun speak(text: String) {
        scope.launch {
            try {
                speakText(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                voiceFailed(tr(R.string.task_error, e.message ?: e.javaClass.simpleName))
            }
        }
    }

    fun stopSpeaking() = stopVoice()

    /** Play a piece of audio generated this round; do not do this if there is no dialogue number. */
    fun playAudio(path: String) {
        val id = _ui.value.conversationId ?: return
        scope.launch { playAudio(id, path) }
    }

    /** Use the system player to open a video generated in this round; do not do it if there is no dialogue number. */
    fun playVideo(path: String) {
        val id = _ui.value.conversationId ?: return
        scope.launch { playVideo(id, path) }
    }

    /** The cover of the video card (first frame); if not available, return null. */
    suspend fun loadVideoPoster(path: String): android.graphics.Bitmap? {
        val id = _ui.value.conversationId ?: return null
        return videoPosterLoader(id, path)
    }

    val ui: StateFlow<ChatUi> = _ui.asStateFlow()
    val jump: StateFlow<ChatJump?> = _jump.asStateFlow()

    /** The selection of unmaterialized dialogue is saved by the process level [ConversationStore]; it is written to the side file only when the first sentence is accepted. */
    private val materializedMainChoices = mutableSetOf<String>()

    internal fun refreshMainModel() {
        refreshAgent()
        val catalog = mainModels
        if (catalog == null) {
            _ui.update { it.copy(mainModel = MainModelUi()) }
            return
        }
        val id = _ui.value.conversationId
        val saved = when {
            store.hasPendingMainChoice(id) -> store.pendingMainChoice(id)
            id != null && (id in materializedMainChoices || store.exists(id)) -> runCatching { store.settings(id).main }.getOrNull()
            else -> null
        }
        val usable = catalog.usable(saved)
        val global = catalog.globalLabel()
        val options = catalog.options()
        val model = MainModelUi(
            available = global != null || options.isNotEmpty() || usable != null,
            override = saved,
            label = if (saved != null && usable != null) catalog.label(usable) else global,
            group = usable?.let(catalog::isGroup) == true,
            fallback = saved != null && usable == null,
            globalLabel = global,
            options = options,
        )
        _ui.update { it.copy(mainModel = model) }
    }

    /** The selection only affects the next job; the executing job continues to use the model snapshot that was frozen at startup. */
    fun chooseMainModel(choice: ModelChoice?) {
        val catalog = mainModels ?: return
        if (choice != null && catalog.usable(choice) == null) return
        val id = _ui.value.conversationId
        if (id != null && (id in materializedMainChoices || store.exists(id))) {
            val next = settingsWithPendingAgent(id, store.settings(id).copy(main = choice))
            if (!store.setSettings(id, next)) return
            store.clearPendingMainChoice(id)
            store.clearPendingAgent(id)
        } else {
            store.setPendingMainChoice(id, choice)
        }
        refreshMainModel()
    }

    /** Merge an unmaterialized mode/agent choice when another setting is written to the same sidecar. */
    private fun settingsWithPendingAgent(id: String, base: ConversationSettings): ConversationSettings =
        if (!store.hasPendingAgent(id)) base else store.pendingAgent(id)?.let { (mode, agentId) ->
            base.copy(mode = mode, agentId = agentId)
        } ?: base

    /** Refresh only the mode/agent selector from the conversation settings or pending draft state. */
    internal fun refreshAgent() {
        val id = _ui.value.conversationId
        val pending = if (store.hasPendingAgent(id)) store.pendingAgent(id) else null
        val saved: Pair<AssistantMode, String?>? = when {
            pending != null -> pending
            id != null && (id in materializedMainChoices || store.exists(id)) ->
                runCatching { store.settings(id) }.getOrNull()?.let { it.mode to it.agentId }
            else -> null
        }
        val mode = saved?.first ?: AssistantMode.Chat
        val agentId = saved?.second
        val catalog = agentCatalog
        val next = catalog?.catalog(mode, agentId) ?: AgentUi(
            mode = mode,
            selectedId = agentId,
            selectedName = agentId?.let { BuiltInAgents.all.firstOrNull { a -> a.id == it }?.name } ?: "MAX Assistant",
            options = emptyList(),
            available = false,
        )
        _ui.update { it.copy(agent = next) }
    }

    /** Switch the active primary mode for this conversation's next task. Running tasks keep their frozen mode. */
    fun chooseMode(mode: AssistantMode) {
        if (_ui.value.agent.mode == mode) return
        selectAgent(mode, _ui.value.agent.selectedId)
    }

    /** Manual agent selection for this conversation's next task; null lets MAX Assistant select automatically. */
    fun chooseAgent(agentId: String?) {
        if (_ui.value.agent.selectedId == agentId) return
        selectAgent(_ui.value.agent.mode, agentId)
    }

    private fun materialized(id: String?): Boolean =
        id != null && (id in materializedMainChoices || store.exists(id))

    private fun selectAgent(mode: AssistantMode, agentId: String?) {
        val catalog = agentCatalog
        if (agentId != null && catalog != null) {
            val def = catalog.definition(agentId) ?: return
            if (!catalog.isInstalled(def) || !def.supports(mode)) return
        }
        val id = _ui.value.conversationId
        if (materialized(id)) {
            val current = store.settings(id!!)
            if (!store.setSettings(id, current.copy(mode = mode, agentId = agentId))) return
            store.clearPendingAgent(id)
        } else {
            store.setPendingAgent(id, mode, agentId)
        }
        refreshAgent()
    }

    /** When constructing the model at the front end, the valid selections at this moment are read; the first sentence selections that have not yet been placed are also included. */
    internal fun effectiveMainModelChoice(id: String?): ModelChoice? =
        if (store.hasPendingMainChoice(id)) store.pendingMainChoice(id)
        else id?.let { runCatching { store.settings(it).main }.getOrNull() }

    /** Bind the selection when the draft number is determined; move back to the null key after rejection by the front desk. */
    internal fun bindPendingMainModel(id: String) = store.movePendingMainChoice(null, id)

    internal fun unbindPendingMainModel(id: String) = store.movePendingMainChoice(id, null)

    internal fun flushPendingMainModel(id: String) {
        if (!store.hasPendingMainChoice(id)) return
        val choice = store.pendingMainChoice(id)
        val next = settingsWithPendingAgent(id, store.settings(id).copy(main = choice))
        if (store.setSettings(id, next)) {
            store.clearPendingMainChoice(id)
            store.clearPendingAgent(id)
            materializedMainChoices += id
        }
    }

    /** Bind a draft's pending mode/agent selection when the draft gets its conversation id. */
    internal fun bindPendingAgent(id: String) = store.movePendingAgent(null, id)

    internal fun unbindPendingAgent(id: String) = store.movePendingAgent(id, null)

    /** Materialize the draft's pending mode/agent selection on first save, preserving the main model. */
    internal fun flushPendingAgent(id: String) {
        if (!store.hasPendingAgent(id)) return
        val (mode, agentId) = store.pendingAgent(id) ?: return
        val base = store.settings(id)
        val pendingMain = if (store.hasPendingMainChoice(id)) store.pendingMainChoice(id) else base.main
        if (store.setSettings(id, base.copy(main = pendingMain, mode = mode, agentId = agentId))) {
            store.clearPendingAgent(id)
            materializedMainChoices += id
        }
    }

    internal fun clearUnnumberedMainChoice() {
        store.clearPendingMainChoice(null)
        store.clearPendingAgent(null)
    }

    /** Drafts that have not yet sent the first sentence can also be retrieved from the sidebar; conversations that already have history will use the original title from the sidebar. */
    val draftConversations = combine(drafts, _ui) { saved, current ->
        val all = saved + listOfNotNull(current.conversationId?.let { it to current.draft() }).toMap()
        all.filterValues { it.hasContent }.map { (id, draft) ->
            ConversationSummary(id,
                ChatCopy.plainTitle(draft.input).takeIf { it.isNotBlank() }
                    ?: draft.attachments.firstOrNull()?.name ?: tr(R.string.chat_new), 0L,
                projectId = session.projectFor(id) ?: draft.projectId)
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val deleted: StateFlow<Set<String>> = _deleted.asStateFlow()
    val branchCopy: StateFlow<BranchCopyResult?> = _branchCopy.asStateFlow()

    /** Conversations other than this one on the screen that have tasks running or queued ("Another n task in progress" at the top). */
    val otherRunning: StateFlow<List<String>> = combine(activeConversations, _ui.map { it.conversationId }.distinctUntilChanged()) { active, current ->
        active.filter { it != current }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    init {
        scope.launch { shownTask.collect { t -> if (t != null) live.onShown(t.first, t.second) } }
        // Queue bar: only displays items in the current conversation, explicitly queued, and not yet taken away by the service; fallback is represented by the line SteerState.Next of the interrupt line.
        // And the entire ChatUi combination (not just conversationId): When changing dialogue/rebuilding ChatUi, even if the number has not changed, the queue must be replenished.
        scope.launch {
            combine(followUps, _ui) { list, ui ->
                val id = ui.conversationId
                if (id == null) emptyList() else list.filter {
                    it.conversationId == id && !it.claimed && it.source == QueuedSource.Explicit
                }
            }.collect { queued -> _ui.update { if (it.queued == queued) it else it.copy(queued = queued) } }
        }
        // No matter who saves the dialogue on the screen (suspended capsule, timed task, here), please fill in the saved one.
        scope.launch {
            store.changes.collect { id ->
                if (id == _ui.value.conversationId) {
                    // When the task is running, it comes once every time it is saved: the entire conversation JSON is read and parsed in the background, and returned to the main thread for merging only
                    val records = kotlinx.coroutines.withContext(io) { session.savedRecords(id) }
                    if (id == _ui.value.conversationId) {
                        live.syncSaved(id, session.saved(records))
                        refreshMainModel()
                    }
                }
                // Someone has saved the deleted conversation again: List it again
                if (id in _deleted.value && id !in deleting && store.turns(id).isNotEmpty()) _deleted.update { it - id }
            }
        }
        // In parallel, only the takeover progress of the task of this dialogue on the screen is collected.
        scope.launch {
            takeoverStage.collect { s -> if (session.ownTask()) _ui.update { it.copy(takeoverStage = s) } }
        }
        // Only recognize the newly listed criteria when the task is in progress: the old value at the time of subscription may be that of the previous task
        // Whether there is a screen or not is unique to each task, as is the state: only the task of the dialogue on the screen is collected in parallel.
        scope.launch { screenOpen.collect { if (it && session.ownTask()) live.onScreenOpened() } }
        scope.launch { sandboxReady.collect { r -> _ui.update { it.copy(attachEnabled = r) } } }
        scope.launch { sharedFiles.collect { if (session.ownTask()) live.onSharedFiles(it) } }
        scope.launch { autoRead.collect { if (!it) autoReadKey = null } }
        scope.launch { generatedAudios.collect { if (session.ownTask()) live.onAudios(it) } }
        scope.launch { generatedPhotos.collect { if (session.ownTask()) live.onPhotos(it) } }
        scope.launch { generatedVideos.collect { if (session.ownTask()) live.onVideos(it) } }
        scope.launch { runNotes.collect { notes -> _ui.update { ui -> ui.copy(exchanges = ui.exchanges.map { session.withNotes(it, notes) }) } } }
        scope.launch { activities.collect { if (session.ownTask()) live.onActivities(it) } }
        scope.launch { steers.collect { if (session.ownTask()) live.onSteers(it) } }
        // The task is registered into the task list (the original words can be retrieved) may be later than its first state: the question and answer followed at that time will be supplemented with the original words.
        scope.launch { activeConversations.collect { live.fillGoal() } }
        scope.launch { summarizing.collect { set -> _ui.update { ui -> ui.copy(exchanges = ui.exchanges.map { session.withSummarizing(it, set) }) } } }
        mainModels?.let { catalog -> scope.launch { catalog.changes.collect { refreshMainModel() } } }
        // Shared attachments have private copies and can be restored; only the copy of the current conversation is placed in the input box, and the rest remain in their respective drafts.
        sharedDrafts?.readAll()?.forEach { draft ->
            drafts.update { it + (draft.conversationId to ComposerDraft(input = draft.text,
                attachments = session.sharedAttachments(draft), sharedDraft = draft)) }
        }
        desking?.start()
        val current = store.currentChat() as? CurrentChat.Open
        val pending = sharedDrafts?.readPending()?.takeIf { current != null && it.conversationId == current.id }
        if (current != null && (current.id in drafts.value || pending != null)) {
            _ui.value = session.restoreDraft(_ui.value.rebuildForConversation(conversationId = current.id, exchanges = session.saved(current.id)))
                .copy(pendingSharedDraft = pending)
        }
        refreshMainModel()
    }

    val deleteBatch: StateFlow<DeleteBatch?> = _deleteBatch.asStateFlow()

    /** App or website that is being operated (the most recent thing that has an object); use the subtitle "In operation..." in the top column. If not, it is null. */
    fun livePlace(ex: Exchange): String? =
        ex.activities.lastOrNull { !it.target.isNullOrBlank() }?.target?.let { where(it, appLabel) }

    /** The original words of the task that the conversation is running on; use this as the title of the one in the "In Progress" sidebar that has not yet been saved in the conversation list. */
    fun runningGoal(conversationId: String): String? = runGoal(conversationId)

    // ChatSession
    fun busy() = session.busy()

    // ChatLiveFollow
    fun refresh() = live.refresh()

    // ChatConversationOps
    fun switchTo(conversationId: String) = chats.switchTo(conversationId)
    fun openWorkflowConversation(conversationId: String) = chats.openWorkflowConversation(conversationId)
    fun openPersonalTask(conversationId: String) = chats.openPersonalTask(conversationId)
    fun openConversationAt(id: String, target: ChatTarget) = chats.openConversationAt(id, target)

    /** The voice call record of this conversation (used to draw the start and end lines of the call on the chat page); if there is no conversation, it is empty. */
    fun calls(conversationId: String?): kotlinx.coroutines.flow.Flow<List<com.hmx.assistant.chat.ConversationCall>> =
        conversationId?.let(store::observeCalls) ?: kotlinx.coroutines.flow.flowOf(emptyList())
    /** Several things assigned by the front desk were given appropriate titles in each conversation (use "Things in this conversation"); those that were not assigned were not included. */
    suspend fun deskTaskTitles(ids: List<String>): Map<String, String> =
        kotlinx.coroutines.withContext(io) { ids.mapNotNull { id -> store.title(id)?.let { id to it } }.toMap() }
    fun consumeJump(jump: ChatJump) = chats.consumeJump(jump)
    fun createProject(name: String): Result<Project>? = chats.createProject(name)
    fun renameProject(projectId: String, name: String): Result<Project>? = chats.renameProject(projectId, name)
    fun projectDeleteImpact(projectId: String): ProjectDeleteImpact = chats.projectDeleteImpact(projectId)
    fun deleteProject(projectId: String) = chats.deleteProject(projectId)
    fun openConversation(id: String) = chats.openConversation(id)
    fun newConversation(projectId: String? = null) = chats.newConversation(projectId)
    fun currentRunning(): Boolean = chats.currentRunning()
    fun deleteImpact(id: String): DeleteImpact = chats.deleteImpact(id)
    fun deleteConversation(id: String) = chats.deleteConversation(id)
    fun clearDeleteBatch() = chats.clearDeleteBatch()
    fun deleteConversations(ids: Collection<String>) = chats.deleteConversations(ids)
    fun renameConversation(id: String, title: String) = chats.renameConversation(id, title)
    fun setPinned(id: String, pinned: Boolean) = chats.setPinned(id, pinned)
    fun archiveConversation(id: String): Boolean = chats.archiveConversation(id)
    fun unarchiveConversation(id: String) = chats.unarchiveConversation(id)
    fun unarchiveConversations(ids: Collection<String>) = chats.unarchiveConversations(ids)
    fun archiveConversations(ids: Collection<String>): Int = chats.archiveConversations(ids)

    // ChatBranchOps
    fun branchTurn(key: String): Int? = branching.branchTurn(key)
    fun retryTurn(key: String): Int? = branching.retryTurn(key)
    fun clearBranchCopy() = branching.clearBranchCopy()
    suspend fun branchFrom(throughTurn: Int): String? = branching.branchFrom(throughTurn)
    suspend fun branchBefore(turn: Int): BranchRetry? = branching.branchBefore(turn)

    // ChatAttachmentOps
    fun attach(uris: List<String>, conversationId: String? = _ui.value.conversationId) = attaching.attach(uris, conversationId)
    internal fun importDeviceAttachments(conversationId: String, paths: List<String>, copy: suspend (String, String) -> com.hmx.assistant.core.workspace.DeviceFileImport) = attaching.importDeviceAttachments(conversationId, paths, copy)
    fun libraryTargetConversation(): String = attaching.libraryTargetConversation()

    /** The number of the current conversation; when it is still blank, it occupies the next line when a new conversation occurs (the chat page stops at this line), which is used for calls that need to be entered into the current conversation. */
    fun claimConversation(): String = session.draftConversation()
    fun planLibraryAttachments(conversationId: String, sources: List<LibraryFileHandle>): LibraryAddPlan? = attaching.planLibraryAttachments(conversationId, sources)
    fun addLibraryAttachments(conversationId: String, items: List<LibraryStaged>, overLimit: Int = 0): LibraryMergeResult = attaching.addLibraryAttachments(conversationId, items, overLimit)
    fun addLibraryAttachment(conversationId: String, item: PendingAttachment, source: LibraryFileHandle? = null, release: () -> Unit = {}): LibraryAttachmentResult = attaching.addLibraryAttachment(conversationId, item, source, release)
    fun toggleAttachment(item: PendingAttachment): Boolean = attaching.toggleAttachment(item)
    fun removeAttachment(uri: String) = attaching.removeAttachment(uri)
    fun dismissRejected() = attaching.dismissRejected()

    // ChatDraftOps
    fun withDrafts(history: List<ConversationSummary>): List<ConversationSummary> = drafting.withDrafts(history)
    fun input(text: String) = drafting.input(text)
    internal fun saveDraftTexts(): List<String> = drafting.saveDraftTexts()
    internal fun restoreDraftTexts(saved: List<String>) = drafting.restoreDraftTexts(saved)
    fun openSharedDraft(
        prepared: SharedDraft,
        inCurrentConversation: Boolean = false,
        rejected: List<AttachmentFailure> = emptyList(),
        overLimit: Int = 0,
    ): Boolean = drafting.openSharedDraft(prepared, inCurrentConversation, rejected, overLimit)
    fun confirmPendingSharedDraft(): Boolean = drafting.confirmPendingSharedDraft()
    fun cancelPendingSharedDraft() = drafting.cancelPendingSharedDraft()

    // ChatSendOps
    fun quote(from: QuoteMessage.From, text: String) = sending.quote(from, text)
    fun clearQuote() = sending.clearQuote()
    fun send(text: String, check: Prerequisites.Check): Boolean = sending.send(text, check)
    fun startQueued() = sending.startQueued()
    fun cancelQueued(id: String): Boolean = sending.cancelQueued(id)
    fun editQueued(id: String): String? = sending.editQueued(id)
    fun withdrawSteer(messageId: String): Boolean = sending.withdrawSteer(messageId)
    fun editSteer(messageId: String): String? = sending.editSteer(messageId)
    fun dismissBlocked() = sending.dismissBlocked()
    fun cancel() = sending.cancel()
    fun resume() = sending.resume()
    fun takeOver() = sending.takeOver()
    fun handBack() = sending.handBack()
    fun finishedMyself() = sending.finishedMyself()
    fun skip() = sending.skip()
    fun answer(text: String) = sending.answer(text)
    fun approve(key: Int) = sending.approve(key)
    fun decline(key: Int) = sending.decline(key)
    fun expandPip() = sending.expandPip()
    fun attendPip() = sending.attendPip()
    fun collapsePip() = sending.collapsePip()
    fun closePip() = sending.closePip()
    fun reopenPip() = sending.reopenPip()
    fun togglePipSound() = sending.togglePipSound()

    /** Let the service display the task sent by the front desk [taskId](its conversation ID is the task ID): the screen of the small window changes accordingly, and the dialogue on the screen remains unchanged. */
    fun showDeskScreen(taskId: String) = actions.show(taskId)

    /** The sound switch in the small window of the task assigned by the front desk. */
    fun togglePipSoundIn(taskId: String) = actions.togglePipSoundIn(taskId)

    // ChatDesk
    /** Whether the chat page is on the screen or not: When the chat page is on the screen, the front desk will say a sentence on the page for the report in the background, and when it is not there, it will be left to Doudi (write back the conversation and send notifications). */
    fun pageShown(shown: Boolean) { desking?.pageShown(shown) }

    /** The person sent by the front desk was asking a question, and the user clicked [words] on the question card. */
    fun answerDeskTask(taskId: String, words: String) { desking?.answer(taskId, words) }

    /** Stop button of the input box: Stop everything you are doing in this session - tasks that are run directly, if the front desk has not finished replying, and everything sent by the front desk. */
    fun stopAll() {
        if (ui.value.composer == ComposerMode.Busy) cancel()
        desking?.stopAll()
    }

    /** Stopped by one sent out by the front desk. */
    fun cancelDeskTask(taskId: String) { desking?.cancel(taskId) }

    /** When the thing you are doing ([taskId] (that is, the dialogue it is running in) wants you to take action, the button on the question card: only acts on this thing; you can still go through MAX to stop it. */
    internal fun deskNeedOps(taskId: String) = NeedOps(
        cancel = { cancelDeskTask(taskId) }, resume = { actions.resumeIn(taskId) }, takeOver = { actions.takeOverIn(taskId) },
        handBack = { actions.handBackIn(taskId) }, finishedMyself = { actions.finishedMyselfIn(taskId) }, skip = { actions.skipIn(taskId) },
        approve = { actions.approveIn(taskId, it) }, decline = { actions.declineIn(taskId, it) },
    )

    // ChatNoteOps
    fun noteText(note: MemoryNote): String = noting.noteText(note)
    fun undoNote(runId: String, note: MemoryNote) = noting.undoNote(runId, note)
    fun approveNote(runId: String, note: MemoryNote) = noting.approveNote(runId, note)
    fun rejectNote(runId: String, note: MemoryNote) = noting.rejectNote(runId, note)
    fun usedMemoryTexts(ids: List<String>): List<String> = noting.usedMemoryTexts(ids)
    fun viewSkill(note: SkillNote) = noting.viewSkill(note)
    fun restoreSkill(runId: String, note: SkillNote) = noting.restoreSkill(runId, note)
    fun deleteSkill(runId: String, note: SkillNote) = noting.deleteSkill(runId, note)

    companion object {
        const val DONE_LINGER_MS = 3_000L

        internal fun reduce(ex: Exchange, s: TaskState, appLabel: (String) -> String = { it }, toolLabel: (String) -> String = { it }): Exchange =
            ChatReduce.reduce(ex, s, appLabel, toolLabel)

        internal fun withAttachments(text: String, files: List<Pair<String, Long>>): String = ChatReduce.withAttachments(text, files)

        fun sizeLabel(bytes: Long): String = ChatReduce.sizeLabel(bytes)
    }
}
