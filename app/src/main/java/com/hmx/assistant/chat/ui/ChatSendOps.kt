package com.hmx.assistant.chat.ui
import com.hmx.assistant.chat.RetryAttachmentStatus
import com.hmx.assistant.chat.CurrentChat
import com.hmx.assistant.cap.sandbox.ImportResult
import com.hmx.assistant.cap.sandbox.AttachmentFailure
import com.hmx.assistant.core.agent.QuoteMessage
import com.hmx.assistant.settings.Prerequisites
import com.hmx.assistant.settings.Problem
import com.hmx.assistant.task.SteerNote
import com.hmx.assistant.task.SteerState
import com.hmx.assistant.task.unconsumed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.hmx.assistant.chat.ui.ChatReduce.state
import com.hmx.assistant.chat.ui.ChatReduce.withAttachments

/** Send: hand it over to the front desk, answer, open a task with attachments, quote, queue bar, stop, take over and other task buttons and picture-in-picture. */
internal class ChatSendOps(private val vm: ChatViewModel, private val session: ChatSession) {
    private val _ui = session._ui
    private val libraryImports = session.libraryImports
    private var sharedDraftSerial by session::sharedDraftSerial
    private val _deleted = session._deleted
    private var liveIndex by session::liveIndex
    private var lingerJob by session::lingerJob
    private var screenSeen by session::screenSeen
    private var pipClosed by session::pipClosed
    private val scope = vm.scope
    private val actions = vm.actions
    private val store = vm.store
    private val activeConversations = vm.activeConversations
    private val importAttachments = vm.importAttachments
    private val clock = vm.clock
    private val branchWorkspace = vm.branchWorkspace
    private val sharedDrafts = vm.sharedDrafts
    private val teaching = vm.teaching
    private val paused = vm.paused
    private val onTeachingBlocked = vm.onTeachingBlocked
    private val projectStore = vm.projectStore
    private val workspaceResolver = vm.workspaceResolver

    /** Long press the message and select "Quote": the quoted content is placed above the input box and sent with the next sentence (new tasks, interruptions, and answers are all included). Empty ones don’t lead. */
    fun quote(from: QuoteMessage.From, text: String) {
        val t = text.trim()
        if (t.isNotEmpty()) {
            session.draftConversation()
            _ui.update { it.copy(quote = QuoteMessage.Quote(from, t)) }
        }
    }

    fun clearQuote() = _ui.update { it.copy(quote = null) }

    /**
     * Send the words in the input box; if there are quotes, the quotes are written in front of the words (see [QuoteMessage]), and they are cleared after sending. Returning false means it was not sent (the condition is not met).
     * The order of destination: the call is handed over to the caller when waiting for the owner's reply; the task is answered when waiting for a reply; when an attachment is attached, it is dispatched as a new task followed by the front desk (without going through the front desk model);
     * The rest are handed over to the front desk of this conversation (the front desk can still send messages when replying, and it will not become a "task running"). It will not be sent when the user is learning or the user has paused MAX.
     * The dialogue of subtasks dispatched by the front desk does not go to the front desk (see [ChatDesk.handles]): insert this sentence to it when the task is running, open a new one when it is empty, and open it with the new task when it has attachments.
     */
    fun send(text: String, check: Prerequisites.Check): Boolean {
        if (paused()) {
            vm.onPausedBlocked()
            return false
        }
        if (teaching()) {
            onTeachingBlocked()
            return false
        }
        val ui = _ui.value
        if (ui.importing) return false
        val routed = route(text.trim(), ui, check)
        if (routed == Routed.Sent) {
            _ui.value.conversationId?.let { id ->
                vm.flushPendingMainModel(id)
                vm.flushPendingAgent(id)
            }
            clearSent(ui, text)
        }
        return routed != Routed.NotSent
    }

    private enum class Routed { NotSent, Sent, Importing }

    private fun withConversationMainModel(check: Prerequisites.Check): Prerequisites.Check {
        if (Problem.NoModel !in check.problems) return check
        val choice = vm.effectiveMainModelChoice(_ui.value.conversationId)
        if (vm.mainModels?.usable(choice) == null) return check
        return Prerequisites.Check(check.problems.filterNot { it == Problem.NoModel })
    }

    private fun route(words: String, ui: ChatUi, check: Prerequisites.Check): Routed {
        val goal = QuoteMessage.compose(ui.quote, words)
        val desk = vm.deskFor(ui.conversationId)
        // Waiting for the owner's reply during the call: This sentence is the reply, leave it to the call (it will be recorded in the conversation); if you bring the attachment, give it to the call first, and leave the attachment in the input box
        if (words.isNotEmpty() && ui.conversationId?.let { vm.ownerAnswer(it, goal) } == true) return Routed.Sent
        // The task is waiting for an answer: this sentence is the answer
        if (words.isNotEmpty() && ui.composer == ComposerMode.Answer) {
            act { actions.answerIn(it, goal) }
            return Routed.Sent
        }
        // Only "No master model" can be filled by valid choices in this dialog; the other prerequisites remain unchanged.
        val check = withConversationMainModel(check)
        // With attachments: first copy it into the workspace of this session, and then send it as a new task following the front desk (the file is copied into the sub-session with it), it doesn't matter whether there is a task running;
        // When you do not go to the front desk, the new task will be opened directly, and the task will not be sent while running.
        if (ui.attachments.isNotEmpty()) {
            if (desk == null && ui.composer != ComposerMode.Idle) return Routed.NotSent
            return if (sendWithAttachments(goal, ui.attachments, check)) Routed.Importing else Routed.NotSent
        }
        // Only quotes and no words will be posted.
        if (words.isEmpty()) return Routed.NotSent
        if (!check.canStartTask) {
            _ui.update { it.copy(blocked = check.blockers) }
            return Routed.NotSent
        }
        val id = ui.conversationId ?: store.newConversation()
        if (ui.conversationId == null) {
            vm.bindPendingMainModel(id)
            vm.bindPendingAgent(id)
        }
        // Coding mode and an explicit agent selection go straight to a task so the frozen agent/mode is actually used;
        // default Chat mode keeps the normal front desk conversation flow.
        val directAgentRun = ui.agent.mode == com.hmx.assistant.core.agent.AssistantMode.Coding || ui.agent.selectedId != null
        if (desk != null && !directAgentRun) {
            claim(id)
            val accepted = desk.line(id).send(goal)
            if (!accepted && ui.conversationId == null) {
                vm.unbindPendingMainModel(id)
                vm.unbindPendingAgent(id)
                vm.refreshMainModel()
            }
            return if (accepted) Routed.Sent else Routed.NotSent
        }
        // Don’t go to the front desk: When the task is running, insert this sentence to it (do not open another one), and still open a new task when it is empty.
        if (ui.composer == ComposerMode.Busy) return if (steer(id, goal)) Routed.Sent else Routed.NotSent
        if (ui.composer != ComposerMode.Idle) return Routed.NotSent
        begin(goal, id)
        return Routed.Sent
    }

    /**
     * Interject to the running task of this conversation: hang it under the ongoing question (first display "to be delivered"), and hand it over to the service.
     */
    private fun steer(id: String, text: String): Boolean {
        if (liveIndex !in _ui.value.exchanges.indices) return false
        val note = SteerNote(java.util.UUID.randomUUID().toString(), text, SteerState.Pending)
        _ui.update { ui ->
            if (liveIndex !in ui.exchanges.indices) return@update ui
            val exchanges = ui.exchanges.toMutableList()
            exchanges[liveIndex] = exchanges[liveIndex].let { it.copy(steers = it.steers + note) }
            ui.copy(exchanges = exchanges)
        }
        actions.steer(id, note.id, text)
        return true
    }

    /** Sent: clear the sentence and quotation in the input box; if the draft shared by the system does not have attachments, it will be discarded in its entirety; if there are attachments, only the text will be cleared. */
    private fun clearSent(ui: ChatUi, text: String) {
        val shared = ui.sharedDraft
        if (shared != null) {
            if (shared.attachments.isEmpty()) {
                vm.drafting.discardSharedDraft(shared)
            } else {
                val textCleared = shared.copy(text = "")
                sharedDrafts?.save(textCleared)
                _ui.update { if (it.sharedDraft == shared) it.copy(sharedDraft = textCleared) else it }
            }
        }
        _ui.update {
            it.copy(input = if (it.input == text) "" else it.input, quote = null)
        }
    }

    /** The number of this conversation has been determined: tie it to the item selected when drafting, and tell the floating capsule that this conversation is at this moment (newly opened conversations will not have numbers until this moment). */
    private fun claim(id: String) {
        val boundProject = (_ui.value.projectId ?: store.projectId(id))?.takeIf { projectStore == null || projectStore.get(it) != null }
        if (boundProject != null && store.projectId(id) != boundProject) {
            runCatching { store.setProject(id, boundProject) }
        }
        workspaceResolver?.setDraftProject(id, null)
        session.markCurrent(CurrentChat.Open(id))
    }

    /**
     * Send the attachment with the attachment: first copy the attachment into inbox/ in the conversation workspace (the top of the input box displays adding during the period),
     * After all are copied successfully, write each attachment as one line "Attachment: <path> (<size>)" followed by the words, and give it to the front desk to assign it as a new task
     * (See [DeskChatOps.sendFiles]); When not connected to the front desk, the task will still be started in this session.
     * When attachments are confiscated, the draft is retained and failed items are listed, and the user can retry or remove them before sending.
     * If the conversation is changed or another task is started during copying, it will not be sent (the copied file will remain in the workspace of the original conversation).
     */
    private fun sendWithAttachments(text: String, items: List<PendingAttachment>, check: Prerequisites.Check): Boolean {
        if (!check.canStartTask) {
            _ui.update { it.copy(blocked = check.blockers) }
            return false
        }
        val id = session.draftConversation()
        val submitted = _ui.value.draft()
        val serialBefore = sharedDraftSerial
        val importingFileNames = submitted.sharedDraft?.attachments?.map { it.fileName }.orEmpty()
        sharedDrafts?.setImporting(importingFileNames, true)
        val importedUris = items.map { it.uri }.distinct()
        importedUris.forEach { uri -> libraryImports[uri] = (libraryImports[uri] ?: 0) + 1 }
        _ui.update { it.copy(importing = true, rejectedAttachments = emptyList(), overLimit = 0) }
        val desk = vm.deskFor(id)
        val preparing = scope.launch(start = if (desk != null) CoroutineStart.UNDISPATCHED else CoroutineStart.DEFAULT) {
            val r = try {
                val workspaceItems = items.filter { it.workspacePath != null }
                val checks = if (workspaceItems.all { it.workspaceConversationId == id }) {
                    branchWorkspace?.checkInboxAttachments(id, workspaceItems.map { it.workspacePath!! }).orEmpty()
                } else emptyList()
                if (workspaceItems.isEmpty()) {
                    importAttachments(id, items.map { it.uri })
                } else if (checks.size != workspaceItems.size || checks.any { it.status != RetryAttachmentStatus.COPIED || it.sizeBytes == null }) {
                    ImportResult(emptyList(), workspaceItems.map { it.name })
                } else {
                    var checked = 0
                    val added = mutableListOf<Pair<String, Long>>()
                    val rejected = mutableListOf<String>()
                    val failures = mutableListOf<AttachmentFailure>()
                    for (item in items) {
                        if (item.workspacePath != null) {
                            val result = checks[checked++]
                            added += result.path to result.sizeBytes!!
                        } else {
                            val result = importAttachments(id, listOf(item.uri))
                            added += result.added
                            rejected += result.rejected
                            failures += result.failures
                        }
                    }
                    ImportResult(added, rejected, failures)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ImportResult(emptyList(), items.map { it.name })
            } finally {
                sharedDrafts?.setImporting(importingFileNames, false)
                importedUris.forEach { uri ->
                    val count = (libraryImports[uri] ?: 1) - 1
                    if (count == 0) libraryImports.remove(uri) else libraryImports[uri] = count
                }
                session.updateDraft(id) { it.copy(importing = false) }
                session.releaseUnusedLibraryCopies()
            }
            session.updateDraft(id) { it.copy(importing = false, rejected = r.failures) }
            if (r.rejected.isNotEmpty()) return@launch
            val goal = withAttachments(text, r.added)
            val now = _ui.value
            if (goal.isEmpty() || now.conversationId != id || id in _deleted.value) return@launch
            val currentAttachments = now.attachments
            val draftReplaced = sharedDraftSerial != serialBefore
            val keepNewerAttachments = draftReplaced || currentAttachments != submitted.attachments
            // When handing it over to the front desk, it does not check whether there are any tasks running; when not leaving the front desk, it is the same: if other tasks start during the copying period, it will not be sent, and the draft and attachments will be kept.
            val directAgentRun = now.agent.mode == com.hmx.assistant.core.agent.AssistantMode.Coding || now.agent.selectedId != null
            if (directAgentRun && now.composer != ComposerMode.Idle) return@launch
            val accepted = (desk != null && !directAgentRun) || now.composer == ComposerMode.Idle
            if (accepted && desk != null && !directAgentRun) {
                if (!keepNewerAttachments) vm.drafting.discardSharedDraft()
                claim(id)
                desk.line(id).sendFiles(text, goal, r.added, deskTitle(text, items))
            } else if (accepted) {
                begin(goal, id, clearDraftAttachments = !keepNewerAttachments)
            }
            if (accepted) {
                vm.flushPendingMainModel(id)
                vm.flushPendingAgent(id)
                if (!draftReplaced) vm.drafting.discardSharedDraft()
                _ui.update {
                    it.copy(
                        input = if (!draftReplaced && it.input == submitted.input) "" else it.input,
                        quote = if (!draftReplaced && it.quote == submitted.quote) null else it.quote,
                        attachments = if (keepNewerAttachments) currentAttachments else emptyList(),
                    )
                }
                session.releaseUnusedLibraryCopies()
            }
        }
        desk?.line(id)?.trackAttachmentImport(preparing)
        return true
    }

    /** The title on the task card with attachments: the user's words (without citation); when only the file is sent, it is the file name. */
    private fun deskTitle(text: String, items: List<PendingAttachment>): String =
        QuoteMessage.words(text).trim().ifBlank { items.joinToString("、") { it.name } }

    /** Start a new task in the conversation [id] [goal]: Add a question and answer to the interface and hand it over to the service. */
    private fun begin(goal: String, id: String, clearDraftAttachments: Boolean = true) {
        lingerJob?.cancel()
        // After the task actually starts, the draft attachment is already in the workspace and the private temporary copy can be cleared.
        if (clearDraftAttachments) vm.drafting.discardSharedDraft()
        claim(id)
        // Persist the conversation's pending model and mode/agent before the service can start and freeze its snapshot.
        vm.flushPendingMainModel(id)
        vm.flushPendingAgent(id)
        // At the end of the previous task, remove the screen and then announce the end. What you read here is what it looked like before the new task started;
        // When running in parallel, it is the screen of another dialogue task, and the new task has no screen yet.
        // When a new message starts, the screen of the last run cannot be inherited; after the current screen is actually built, use screenOpen to open the small window.
        screenSeen = false
        pipClosed = false
        _ui.update {
            liveIndex = it.exchanges.size
            val nextAttachments = if (clearDraftAttachments) emptyList() else it.attachments
            it.copy(
                conversationId = id,
                exchanges = it.exchanges + Exchange(goal, emptyList(), ExchangeStatus.Working, live = true, startedAt = clock()),
                blocked = null,
                attachments = nextAttachments,
                pip = session.gated(PipUi(visible = true)),
                composer = ComposerMode.Busy,
                // If this sentence was originally hanging optimistically on the queuing bar and now it has started, it cannot display another line.
                queued = it.queued.filterNot { q -> q.text == goal },
            )
        }
        // If the service is busy (other dialogue tasks are running), hand it over directly to it.
        actions.start(goal, id)
    }

    /** When there is no task currently running, start the first task in the queue ("Start now" on the queue bar). */
    fun startQueued() {
        val id = _ui.value.conversationId ?: return
        actions.drainFollowUps(id)
    }

    /** Cancel a persistent queue that hasn't started yet; it's already its turn and return false. */
    fun cancelQueued(id: String): Boolean {
        val conversationId = _ui.value.conversationId ?: return false
        if (!actions.cancelFollowUp(conversationId, id)) return false
        _ui.update { it.copy(queued = it.queued.filterNot { q -> q.id == id }) }
        return true
    }

    /**
     * Retrieve a queue: cancel first, then put the text back into the input box after success (the reference is still parsed). Screen/page tags can only be canceled and cannot be edited.
     */
    fun editQueued(id: String): String? {
        val ui = _ui.value
        if (ui.input.isNotBlank() || ui.quote != null || ui.attachments.isNotEmpty() || ui.importing) return null
        val item = ui.queued.firstOrNull { it.id == id } ?: return null
        if (!editableSteer(item.text)) return null
        if (!cancelQueued(id)) return null
        val parsed = QuoteMessage.parse(item.text)
        _ui.update { it.copy(input = parsed.words, quote = parsed.quote) }
        return parsed.words
    }

    fun withdrawSteer(messageId: String): Boolean {
        val ui = _ui.value
        val id = ui.conversationId ?: return false
        val note = ui.exchanges.getOrNull(liveIndex)?.steers?.firstOrNull { it.id == messageId } ?: return false
        if (!note.state.unconsumed || note.remote) return false
        if (!actions.withdrawSteer(id, messageId)) return false
        _ui.update { now -> now.copy(exchanges = now.exchanges.map { ex ->
            ex.copy(steers = ex.steers.map { if (it.id == messageId) it.copy(state = SteerState.Withdrawn) else it })
        }) }
        return true
    }

    fun editSteer(messageId: String): String? {
        val ui = _ui.value
        if (ui.input.isNotBlank() || ui.quote != null || ui.attachments.isNotEmpty() || ui.importing) return null
        val note = ui.exchanges.getOrNull(liveIndex)?.steers?.firstOrNull { it.id == messageId } ?: return null
        if (!editableSteer(note.text) || !withdrawSteer(messageId)) return null
        val parsed = QuoteMessage.parse(note.text)
        _ui.update { it.copy(input = parsed.words, quote = parsed.quote) }
        return parsed.words
    }

    fun dismissBlocked() = _ui.update { it.copy(blocked = null) }

    /** Stop: The task is invalidated together with the interrupts that have not been handed over to it (interruptions are no longer regarded as the next thing). */
    fun cancel() {
        _ui.update { ui ->
            val exchanges = ui.exchanges.toMutableList()
            if (liveIndex in exchanges.indices) exchanges[liveIndex] = exchanges[liveIndex].let { ex ->
                ex.copy(steers = ex.steers.map { if (it.state.unconsumed) it.copy(state = SteerState.Cancelled) else it })
            }
            ui.copy(exchanges = exchanges)
        }
        // If this conversation has tasks in the service (running or queued), it will only be stopped; if there is no task, it will not be sent.
        act { actions.cancelIn(it) }
    }

    fun resume() = act { actions.resumeIn(it) }

    fun takeOver() = act { actions.takeOverIn(it) }

    fun handBack() = act { actions.handBackIn(it) }

    fun finishedMyself() = act { actions.finishedMyselfIn(it) }

    fun skip() = act { actions.skipIn(it) }

    fun answer(text: String) = act { actions.answerIn(it, text) }

    fun approve(key: Int) = act { actions.approveIn(it, key) }

    fun decline(key: Int) = act { actions.declineIn(it, key) }

    /** Buttons in the application: The dialogue on the screen at the moment of pressing is only used for its task. This dialogue will not be sent if there is no task. */
    private inline fun act(scoped: (String) -> Unit) {
        val id = _ui.value.conversationId ?: return
        if (id in activeConversations.value) scoped(id)
    }

    fun expandPip() = _ui.update { if (it.pip.visible) it.copy(pip = it.pip.copy(expanded = true)) else it }

    /** When you want to deal with it, click Picture-in-Picture: put it away and scroll from the interface to the card you want to deal with. */
    fun attendPip() = collapsePip()

    fun collapsePip() = _ui.update { it.copy(pip = it.pip.copy(expanded = false)) }

    /** The user closes the small screen of this task: only the small button in the lower right corner is left, and the task will no longer appear before the end of the task. */
    fun closePip() {
        if (liveIndex < 0) return
        pipClosed = true
        _ui.update { it.copy(pip = session.gated(it.pip)) }
    }

    /** Click the small button: Open the small screen of this task again. */
    fun reopenPip() {
        pipClosed = false
        _ui.update { it.copy(pip = session.gated(it.pip)) }
    }

    /** The sound switch in the floating layer: only sends real audio actions, the direction is determined by the real record in the task, and does not fake the switch state on the interface. */
    fun togglePipSound() {
        val id = _ui.value.conversationId ?: return
        actions.togglePipSoundIn(id)
    }
}
