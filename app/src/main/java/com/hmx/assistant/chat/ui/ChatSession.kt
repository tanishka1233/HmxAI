package com.hmx.assistant.chat.ui
import com.hmx.assistant.cap.sandbox.AttachmentFailure
import com.hmx.assistant.chat.BranchCopyResult
import com.hmx.assistant.chat.CurrentChat
import com.hmx.assistant.chat.DeleteBatch
import com.hmx.assistant.chat.SharedDraft
import com.hmx.assistant.chat.SharedDraftAttachment
import com.hmx.assistant.chat.SharedFile
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.memory.RunNotes
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import com.hmx.assistant.chat.ui.ChatReduce.fromTurn
import com.hmx.assistant.files.ui.LibraryFileHandle

/** Shared status: the interface status of this conversation on the screen, each conversation draft, the task being followed, the conversation being deleted, as well as the drafts and conversation gadgets used in each block. */
internal class ChatSession(private val vm: ChatViewModel) {
    private val store = vm.store
    private val shownTask = vm.shownTask
    private val runNotes = vm.runNotes
    private val summarizing = vm.summarizing
    private val sharedDrafts = vm.sharedDrafts
    private val sharedDraftUri = vm.sharedDraftUri
    private val projectStore = vm.projectStore
    private val workspaceResolver = vm.workspaceResolver

    /** The answer that has been automatically read aloud; the same answer will not be read repeatedly. */
    var autoReadKey: String? = null
    val _ui = MutableStateFlow(ChatUi())

    /** A one-time jump from search or file library; the chat page is cleared after scrolling to the target. */
    val _jump = MutableStateFlow<ChatJump?>(null)
    var jumpSerial = 0L
    val drafts = MutableStateFlow<Map<String, ComposerDraft>>(emptyMap())
    var draftStateChanged = false
    val libraryCopies = mutableMapOf<String, () -> Unit>()
    val librarySources = mutableMapOf<String, LibraryFileHandle>()
    val libraryImports = mutableMapOf<String, Int>()
    val deviceImports = mutableMapOf<String, kotlinx.coroutines.Job>()

    /** Only copies registered by this process are recycled; URI in imports or in any draft references remain. */
    fun releaseUnusedLibraryCopies() {
        val referenced = _ui.value.attachments.map { it.uri }.toSet() +
            drafts.value.values.flatMap { it.attachments.map(PendingAttachment::uri) } + libraryImports.keys
        val unused = libraryCopies.keys.filter { it !in referenced }
        unused.forEach { uri ->
            librarySources.remove(uri)
            libraryCopies.remove(uri)?.let { runCatching { it() } }
        }
    }

    /** Each time a share is added to the current session, it is incremented by one; asynchronous operations rely on this to determine whether the draft has been replaced by a new share, or whether the user only changed the text. */
    var sharedDraftSerial = 0L
    var pendingSharedFailures: List<AttachmentFailure> = emptyList()
    var pendingSharedOverLimit: Int = 0

    fun draftConversation(): String {
        draftStateChanged = true
        return _ui.value.conversationId ?: store.newConversation().also { id ->
            workspaceResolver?.setDraftProject(id, _ui.value.projectId)
            vm.bindPendingMainModel(id)
            vm.bindPendingAgent(id)
            _ui.update { it.copy(conversationId = id) }
            markCurrent(CurrentChat.Open(id))
        }
    }

    fun keepDraft() {
        draftStateChanged = true
        val ui = _ui.value
        val id = ui.conversationId ?: return
        val shared = ui.sharedDraft?.copy(text = ui.input)?.takeIf { it.text.isNotBlank() || it.attachments.isNotEmpty() }
        if (ui.sharedDraft != null) {
            if (shared == null) sharedDrafts?.clear(id)
            else sharedDrafts?.save(shared)
        }
        val draft = ui.draft().copy(sharedDraft = shared)
        drafts.update { if (draft.hasContent) it + (id to draft) else it - id }
    }

    fun restoreDraft(ui: ChatUi): ChatUi {
        val id = ui.conversationId ?: return ui
        val draft = drafts.value[id] ?: return ui
        drafts.update { it - id }
        return draft.applyTo(ui)
    }

    fun updateDraft(id: String, change: (ComposerDraft) -> ComposerDraft) {
        if (id in _deleted.value) return
        if (_ui.value.conversationId == id) _ui.update { change(it.draft()).applyTo(it) }
        else drafts.update { saved ->
            val draft = change(saved[id] ?: ComposerDraft())
            if (draft.hasContent) saved + (id to draft) else saved - id
        }
    }

    /** Conversations that have been deleted (or are being deleted) will no longer be listed in the sidebar on the spot until the deletion is completed. */
    val _deleted = MutableStateFlow<Set<String>>(emptySet())

    /** It hasn’t been deleted yet. */
    val deleting = mutableSetOf<String>()

    /** The result of the latest branch copy workspace (exceeding the upper limit, the target already has inbox, etc.); the interface prompts that the adjustment is completed [clearBranchCopy]. */
    val _branchCopy = MutableStateFlow<BranchCopyResult?>(null)
    val parked = mutableMapOf<String, Parked>()
    val parkedJobs = mutableMapOf<String, Job>()

    /** The position of the task being tracked in exchanges; -1 means none. */
    var liveIndex = -1
    var lingerJob: Job? = null

    /** The task being tracked is opened across the screen; once it is opened, picture-in-picture will be displayed until the end of the task (including the few seconds after completion). */
    var screenSeen = false

    /** The user has turned off the small screen of the task being tracked (cleared when changing tasks, see [PipUi.closed]). */
    var pipClosed = false

    fun attachmentUri(attachment: SharedDraftAttachment): String? =
        runCatching { sharedDraftUri(attachment) }.getOrNull()?.takeIf { it.isNotEmpty() }

    fun sharedAttachments(draft: SharedDraft): List<PendingAttachment> = draft.attachments.mapNotNull { attachment ->
        attachmentUri(attachment)?.let { PendingAttachment(it, attachment.name, attachment.size, attachment.photo) }
    }

    /** At the end of the round: when the explanation is still being written, the mark "under preparation" will be marked; if it is written, it will be removed if it cannot be written. */
    fun withSummarizing(ex: Exchange, set: Set<String> = summarizing.value): Exchange {
        val st = ex.status as? ExchangeStatus.Cancelled ?: return ex
        val on = st.summary == null && ex.runId != null && ex.runId in set
        return if (st.summarizing == on) ex else ex.copy(status = st.copy(summarizing = on))
    }

    /** Whether the items that are externally served (receiver progress, whether there is a screen, exported files) are the tasks of the dialogue on the screen at the moment: see who is on the display. */
    fun ownTask() = shownTask.value?.first == _ui.value.conversationId

    fun withNotes(ex: Exchange, notes: Map<String, RunNotes>): Exchange {
        val n = ex.runId?.let(notes::get) ?: return ex
        return ex.copy(memoryNotes = n.memoryNotes, usedMemory = n.usedMemory, skillNotes = n.skillNotes)
    }

    /**
     * Whether attachments can be added: You can add them at any time when you connect to the front desk (a sentence with attachments is sent as a new task, it doesn’t matter whether there is a task running or not);
     * When the front desk is not connected (only in the test), the attachment will be opened directly with the new task. It can only be added when there is no task in this session.
     */
    fun canAttach(ui: ChatUi) = ui.attachEnabled && !ui.importing && (vm.deskFor(ui.conversationId) != null || ui.composer == ComposerMode.Idle)

    /**
     * When to give the small screen: the screen must be opened (the other fields will be calculated as usual and used directly when the screen is opened). When the user closes the small screen of this task, only the small button is left.
     * It no longer automatically expands (it also does not pop up when the takeover starts, the things you need to deal with are in the conversation card, and the small button turns orange).
     */
    fun gated(p: PipUi) = when {
        !screenSeen -> p.copy(visible = false, expanded = false, closed = false)
        pipClosed -> p.copy(expanded = false, closed = true)
        else -> p.copy(closed = false)
    }

    /** The saved rounds of this conversation, together with the exported files of each round and the memory and skill tips at the moment. */
    fun saved(conversationId: String): List<Exchange> = saved(savedRecords(conversationId))

    /** Read the disk and parse the saved rounds of this conversation; it can be adjusted in the background thread (parsing the entire conversation JSON should not occupy the main thread). */
    fun savedRecords(conversationId: String): List<Pair<Turn, List<SharedFile>>> =
        runCatching { store.records(conversationId) }.getOrDefault(emptyList())

    /** Replace the read round with the item on the screen, along with the memory notes and summary status at the moment; call it in the main thread. */
    fun saved(records: List<Pair<Turn, List<SharedFile>>>): List<Exchange> =
        records.map { (t, files) -> withSummarizing(withNotes(fromTurn(t).copy(files = files), runNotes.value)) }

    /** The saved item for this conversation is id; if the item does not exist, it falls back to null. */
    fun projectFor(conversationId: String?): String? =
        conversationId?.let { store.projectId(it) }?.takeIf { projectStore == null || projectStore.get(it) != null }

    /**
     * Tell the floating capsule which conversation the user is in at the moment ([CurrentChat]): the capsule's free card follows it, instead of guessing based on who wrote the last conversation file.
     * Failure to write will not affect the interface.
     */
    fun markCurrent(current: CurrentChat) {
        runCatching { store.setCurrent(current) }
    }

    /** The progress and results of a batch deletion; the sidebar is displayed at the bottom, prompting completion [clearDeleteBatch]. */
    val _deleteBatch = MutableStateFlow<DeleteBatch?>(null)

    fun busy() = _ui.value.composer != ComposerMode.Idle
}

/**
 * Conversations that were cut away during parallelism while the task is still running: the questions and answers (original words, standards, steps, documents) and whether the screen is open or not are retained.
 * The background continues the update step according to the status of its own task, and switches back to the original state. Discarded at the end of the mission (that round is saved into the conversation by the service).
 */
internal class Parked(val exchange: Exchange, val screenSeen: Boolean, val pipClosed: Boolean = false)
