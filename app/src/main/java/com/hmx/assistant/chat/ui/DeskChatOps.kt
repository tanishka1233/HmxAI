package com.hmx.assistant.chat.ui

import com.hmx.assistant.R
import com.hmx.assistant.chat.BranchWorkspace
import com.hmx.assistant.chat.RetryAttachmentStatus
import com.hmx.assistant.core.agent.DeskTurn
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.core.agent.UserWords
import com.hmx.assistant.core.frontdesk.DESK_RESULT_MAX_CHARS
import com.hmx.assistant.core.frontdesk.DeskBrain
import com.hmx.assistant.core.frontdesk.DeskEvent
import com.hmx.assistant.core.frontdesk.DeskReport
import com.hmx.assistant.core.frontdesk.DeskSurface
import com.hmx.assistant.core.frontdesk.DeskToolExecutor
import com.hmx.assistant.core.frontdesk.DeskTools
import com.hmx.assistant.core.frontdesk.DeskWords
import com.hmx.assistant.core.frontdesk.FrontDesk
import com.hmx.assistant.core.frontdesk.ReplyContext
import com.hmx.assistant.frontdesk.DeskNotifier
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.settings.ModelChoice
import com.hmx.assistant.settings.ModelRouteTrace
import com.hmx.assistant.settings.Problem
import com.hmx.assistant.settings.RouteEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** The chat page requires three things from the front desk, which are assembled from app and replaced with fake ones for testing. */
class DeskChatDeps(
    /** The foreground where this session resides; the session record will be read when requested for the first time, raised at io. */
    val desk: (conversationId: String) -> FrontDesk,
    /** The front-end tool executor used by the chat page; [DeskWords] is given by the chat page (check that this paragraph is indeed typed by the user in this conversation, and hand over the entire sentence). */
    val executor: (conversationId: String, words: DeskWords) -> DeskToolExecutor,
    /**
     * Create a new text frontend for this session based on the model in the current settings; when there is no model configured, it is null (send it to stop and guide you to the model settings).
     * A new one is created for each round (reply, report), so if the model is changed in the settings, the new one will be used in the next sentence.
     */
    val brain: (conversationId: String, mainOverride: ModelChoice?) -> DeskBrain?,
    /** Title the first sentence of a conversation that does not have a title and has not yet been saved for a round (see [com.hmx.assistant.chat.ConversationTitler.ensure]). */
    val title: suspend (conversationId: String, first: String) -> Unit = { _, _ -> },
)

/**
 * The layer between the chat page and the front desk, following the conversation on the screen: the task board that collects this conversation (see it for cards and the "Doing" bar);
 * When the page is open, the frontend of this session is connected, and the backend report is handled here; when the page is not available, it is not connected, and the report is left to Doudi (write back to the session, send notification), and no additional throttling is done here.
 */
internal class ChatDesk(private val vm: ChatViewModel, private val session: ChatSession, private val deps: DeskChatDeps) {
    private val _ui = session._ui
    private val lines = HashMap<String, DeskChatOps>()
    private val shown = MutableStateFlow(false)
    private val children = ConcurrentHashMap<String, Boolean>()

    /** Whether the chat page is on the screen or not (the interface is reported according to the life cycle); if it is not present by default, the report will be left to the bottom. */
    fun pageShown(value: Boolean) {
        shown.value = value
    }

    /** The page is open, and the conversation is on the screen. */
    fun showing(conversationId: String) = shown.value && _ui.value.conversationId == conversationId

    /**
     * This session is picked up by the front desk. The dialogue of the subtask sent by the front desk ([com.hmx.assistant.chat.ConversationStore.deskParent]) does not start a new front desk:
     * The words typed there still speak directly to its task (interject while running, answer while waiting for an answer, open a new one when empty). New conversations that have not yet been numbered will be picked up by the front desk.
     * Whether the sub-dialogue is determined when dispatched is recorded once.
     */
    fun handles(conversationId: String?): Boolean =
        conversationId == null || !children.getOrPut(conversationId) { vm.store.deskParent(conversationId) != null }

    /** The front-end entry of this conversation; it is always the same for the same conversation (it remembers what the front-end of this conversation said). */
    fun line(conversationId: String): DeskChatOps = synchronized(lines) {
        lines.getOrPut(conversationId) { DeskChatOps(conversationId, vm, session, deps, this) }
    }

    /** There is an option clicked on the question card: the original words are directly returned to the task [taskId] dispatched by this session on the screen, without going through the front-end model. */
    fun answer(taskId: String, words: String) {
        val id = _ui.value.conversationId ?: return
        vm.scope.launch(vm.io) { deps.desk(id).answer(taskId, words) }
    }

    /** Click Stop on the progress bar or question card: Stop the task [taskId] sent by this session on the screen. */
    fun cancel(taskId: String) {
        val id = _ui.value.conversationId ?: return
        vm.scope.launch(vm.io) { deps.desk(id).cancel(taskId) }
    }

    /** The stop key of the input box: Stops everything on the screen that the front desk sent out and is still running if the front desk has not finished replying to this session. */
    fun stopAll() {
        val id = _ui.value.conversationId ?: return
        line(id).stopReplies()
        _ui.value.deskTasks.forEach { cancel(it.taskId) }
    }

    fun start() {
        vm.scope.launch {
            combine(_ui.map { it.conversationId }.distinctUntilChanged(), shown) { id, s -> id to s }
                .distinctUntilChanged()
                .collectLatest { (id, s) -> if (id != null) follow(id, s) }
        }
        // The session is deleted: its front desk entry is also lost (the front desk itself is taken over by the front desk registration office, and background tasks are not touched)
        vm.scope.launch { vm.store.deletions.collect { id -> synchronized(lines) { lines.remove(id) }; children.remove(id) } }
    }

    private suspend fun follow(id: String, attach: Boolean) = coroutineScope {
        // The dialogue of the subtask does not create a foreground and is not connected.
        if (!withContext(vm.io) { handles(id) }) return@coroutineScope
        val desk = withContext(vm.io) { deps.desk(id) }
        val surface = line(id)
        var handle: AutoCloseable? = null
        try {
            // The front desk is connected only when the page is open; when other entrances (such as calls) are connected, do not grab it. It will be disconnected and vacated before being connected again.
            if (attach) launch { desk.attached.collect { if (it == null) handle = desk.attach(surface) } }
            // Look at it together with the interface status: when changing the dialogue and rebuilding the interface, the task board was cleared, and the number has not changed and needs to be restored.
            combine(desk.active, _ui) { views, _ -> views }.collect { views ->
                _ui.update { if (it.conversationId == id && it.deskTasks != views) it.copy(deskTasks = views) else it }
            }
        } finally {
            handle?.close()
        }
    }
}

/**
 * The frontend of a conversation in the chat page: the user's typing is given to the text frontend of this conversation, and its replies flow into the question and answer section by section ([Exchange.deskReply]),
 * The tasks dispatched are hung as cards under the same round ([Exchange.deskTasks]); each round is saved as a round of `status = desk`, with the tasks dispatched in this round.
 * When there are changes that should be mentioned in the background and this session is open on the page, the front desk will say something and save it as a line `desk_report`; when the page is not there, it will return to false and leave it to the owner.
 *
 * Replies and reports come one by one (reply to the next sentence only after replying to the previous sentence): the input box can still be sent while the front desk is still replying, and the sent one will be queued at the back, and the dispatch order will not be lost due to rush for the call.
 * The original words handed over to the backend by the front desk need to be checked: only the words the user said in this conversation (this sentence or the previous one, the whole sentence or a paragraph) are recognized, and it is the whole sentence that is handed over to the backend;
 * Cancel to only recognize the sentence that the user is replying to. The round of reporting was not initiated by the user, and the tools at the front desk did not recognize the original words (they could only tell the user what was said).
 *
 * The front desk follows the session: every round, a new front desk is created according to the current model, and the round saved by this session is used as a pad (the same path as when the call is opened).
 * Therefore, the turn written in during the call, the report written down when the page was not available, and the model changed in the settings are all included in the next sentence; words spoken during the call are also recognized as the user's original words.
 * A sentence with an attachment is directly dispatched as a new task ([sendFiles]) without going through the front-end model.
 */
internal class DeskChatOps(
    private val conversationId: String,
    private val vm: ChatViewModel,
    session: ChatSession,
    private val deps: DeskChatDeps,
    private val page: ChatDesk,
) : DeskSurface {
    private val _ui = session._ui
    private val turns = Mutex()
    private var executor: DeskToolExecutor? = null

    /** The executor used to report a round: does not recognize any original words (see [DeskWords.None]). */
    private var reportExecutor: DeskToolExecutor? = null

    /** What the user said in this conversation: saved (reread before each round, including what was said during the call) and posted after opening this time. */
    private val said = CopyOnWriteArrayList<String>()

    /** The sentence that the front desk is replying to (the part spoken by the user); when not replying, it is null. Cancel just acknowledge it. */
    @Volatile private var current: String? = null

    /** If the reply has not been completed (including reporting and queuing replies), the distribution of attachments will be stopped together with the stop button of the input box. */
    private val replies = java.util.concurrent.ConcurrentHashMap.newKeySet<Job>()

    private class Stopped : CancellationException("Chat stopped")

    /** Stop the front-end work of this session and do not cancel the report delivery loop of the permanent front-end. */
    fun stopReplies() { replies.toList().forEach { it.cancel(Stopped()) } }

    private fun <T : Job> tracked(job: T): T = job.also {
        replies += job
        job.invokeOnCompletion { replies -= job }
    }

    /** When the attachment is still imported into the current session and has not yet been assigned to a subtask, it also belongs to this sending. */
    fun trackAttachmentImport(job: Job) { tracked(job) }

    /** Has this entry ever done this before? */
    @Volatile private var named = false

    /** The chat page checks the original words of the executor: which sentence it falls in (look at the sentence that is being replied to first, and then from the nearest to the farthest), and hand over the entire sentence. */
    private val words = object : DeskWords {
        override fun said(fragment: String): String? {
            val w = fragment.trim().ifEmpty { return null }
            current?.takeIf { w in it }?.let { return it }
            return said.lastOrNull { w in it }
        }

        override fun saidNow(fragment: String): String? {
            val w = fragment.trim().ifEmpty { return null }
            return current?.takeIf { w in it }
        }
    }

    /**
     * Hand [text](quotes already included) to the front desk: immediately add a line of user bubbles and "thinking", and the reply will flow in in the background.
     * If there is no model configured, it will not be sent. The interface will stop it and guide you to model settings, and return false.
     */
    fun send(text: String): Boolean {
        val brain = deps.brain(conversationId, vm.effectiveMainModelChoice(conversationId))
        if (brain == null) {
            _ui.update { it.copy(blocked = listOf(Problem.NoModel)) }
            return false
        }
        remember(text)
        vm.flushPendingMainModel(conversationId)
        vm.flushPendingAgent(conversationId)
        name(text)
        val runId = newRunId()
        val startedAt = vm.clock()
        val row = Exchange(text, emptyList(), ExchangeStatus.Working, live = true, runId = runId, startedAt = startedAt, deskReply = "")
        _ui.update {
            if (it.conversationId != null && it.conversationId != conversationId) it
            else it.copy(conversationId = conversationId, exchanges = it.exchanges + row, blocked = null)
        }
        val job = vm.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val replyContext = currentCoroutineContext()
            // First queue up according to the sending order; stop only cancels the reply, but does not cancel the waiting position.
            withContext(NonCancellable) {
                turns.withLock {
                    var answering = false
                    try {
                        // The model still runs in its original cancelable context.
                        withContext(replyContext) {
                            answering = true
                            answer(brain, text, runId, startedAt)
                        }
                    } catch (e: CancellationException) {
                        if (!answering) {
                            persist(Turn(text, "", DeskTurn.STATUS, runId = runId, atMs = startedAt))
                        }
                        throw e
                    }
                }
            }
        }
        replies += job
        job.invokeOnCompletion { cause ->
            replies -= job
            // I stopped in the queue and haven’t started to reply: This round is also over, don’t keep spinning in circles
            if (cause != null) update(runId) { if (it.status == ExchangeStatus.Working) it.copy(status = ExchangeStatus.Done(it.deskReply.orEmpty(), null)) else it }
        }
        return true
    }

    /**
     * The sentence sent with the attachment: [goal] is [text] plus the file line, the file is already in the workspace of this session (the bubble and "Request" are here).
     * Without going through the front-end model (the front-end tool does not accept files), it is directly dispatched to a new background task: the file is copied into its sub-session, and the card is hung under this round.
     * It doesn't matter whether there is a task running or not, the input box will not become busy because of this. [title] is the title on the card.
     */
    fun sendFiles(text: String, goal: String, files: List<Pair<String, Long>>, title: String) {
        val typed = remember(text)
        vm.flushPendingMainModel(conversationId)
        vm.flushPendingAgent(conversationId)
        name(text)
        val runId = newRunId()
        val startedAt = vm.clock()
        val row = Exchange(goal, emptyList(), ExchangeStatus.Working, live = true, runId = runId, startedAt = startedAt, deskReply = "")
        _ui.update {
            if (it.conversationId != null && it.conversationId != conversationId) it
            else it.copy(conversationId = conversationId, exchanges = it.exchanges + row, blocked = null)
        }
        // Before sending and returning, it enters the protection range of finally, and then clicking stop will also save the user's sentence.
        tracked(vm.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var tasks = emptyList<String>()
            var failure: String? = null
            try {
                currentCoroutineContext().ensureActive()
                val result = try {
                    executor(words).dispatchWithFiles(typed, title) { child -> copyFiles(child, files)?.let { ChatReduce.withAttachments(text, it) } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                val status = result?.string("status")
                val taskId = result?.string("task_id")?.takeIf { status == "started" || status == "queued" }
                failure = if (taskId == null) result?.string("reason") ?: status ?: "dispatch_error" else null
                tasks = listOfNotNull(taskId)
            } finally {
                withContext(NonCancellable) {
                    update(runId) { it.copy(deskTasks = tasks, status = failure?.let(ExchangeStatus::Failed) ?: ExchangeStatus.Done("", null)) }
                    // The attachment preparation must also be completed; the task number that has been dispatched cannot be lost due to waiting for the reply lock.
                    turns.withLock { persist(Turn(goal, "", DeskTurn.STATUS, note = failure, runId = runId, atMs = startedAt, deskTasks = tasks)) }
                }
            }
        })
    }

    /**
     * Copy the files in the workspace of this session into the workspace of the sub-session [child]; if one file is not copied, the entire file will not be sent (returns to null).
     * This batch of files has been imported according to the upper limit of a single file, and the total amount is at least the total size when they are imported; when the total is less than the default total, the remaining quota is still used to copy other historical attachments.
     */
    private suspend fun copyFiles(child: String, files: List<Pair<String, Long>>): List<Pair<String, Long>>? {
        val workspace = vm.branchWorkspace ?: return null
        val maxBytes = maxOf(BranchWorkspace.DEFAULT_MAX_BYTES, files.sumOf { it.second })
        val copied = workspace.copyInboxForRetry(conversationId, child, files.map { it.first }, maxBytes)
        if (copied.size != files.size || copied.any { it.status != RetryAttachmentStatus.COPIED || it.sizeBytes == null }) return null
        return copied.map { it.path to it.sizeBytes!! }
    }

    /**
     * Say a report while this conversation is open on the page. Start, queue, and progress can be seen in real time in the progress bar. If you need to deal with problem cards in the conversation, you don't have to say anything else;
     * If it is done, the complete result of the backend will be written as a one-line report without being relayed by the front-end model; if it is not done, the front-end will tell you (the reason and next step) and write a one-line report.
     * If the page is not there, there is no model, and the front desk says nothing, it returns false (leave it to Doudi); when the front desk says it failed, remove this line and throw it, and leave it to Doudi.
     * The stop button only stops the sentence that the front desk said: write down part of what is said, and leave the unsaid word to the bottom; the original text of the finished result will not be modeled and will not be canceled with the stop.
     */
    override suspend fun deliver(report: DeskReport): Boolean {
        if (!page.showing(conversationId)) return false
        when (val event = report.event) {
            is DeskEvent.Started, is DeskEvent.Queued, is DeskEvent.Progress,
            is DeskEvent.NeedsAnswer, is DeskEvent.NeedsAction -> return true
            // Being stopped while waiting for the reply lock will cause the result to neither enter the dialogue nor reveal the truth, so it will not enter [replies]
            is DeskEvent.Succeeded -> return turns.withLock { result(event.taskId, DeskNotifier.rowText(report).orEmpty()) }
            else -> Unit
        }
        return supervisorScope {
            var kept = false
            // A single report can be canceled independently, and the FrontDesk resident delivery coroutine cannot be stopped as well.
            val reply = tracked(async(start = CoroutineStart.LAZY) { notice(report) { kept = true } })
            try {
                reply.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (e is Stopped) kept else throw e
            }
        }
    }

    /** If it's not done or cancelled, let the front desk say something; when you stop, say part of it and write it down and adjust [kept]. */
    private suspend fun notice(report: DeskReport, kept: () -> Unit): Boolean {
        val brain = deps.brain(conversationId, vm.effectiveMainModelChoice(conversationId)) ?: return false
        return turns.withLock {
            if (!page.showing(conversationId)) return@withLock false
            val taskId = report.event.taskId
            val runId = newRunId()
            val startedAt = vm.clock()
            _ui.update {
                if (it.conversationId != conversationId) it
                else it.copy(exchanges = it.exchanges + Exchange("", emptyList(), ExchangeStatus.Working, live = true, runId = runId,
                    startedAt = startedAt, deskReply = "", deskTasks = listOf(taskId)))
            }
            val reply = StringBuilder()
            val tasks = mutableListOf(taskId)
            try {
                prepare(brain)
                withContext(vm.store.meter(conversationId)) {
                    brain.notice(noticeText(report), context(runId, reply, tasks, executor(DeskWords.None)))
                }
            } catch (e: CancellationException) {
                val text = reply.toString()
                if (e is Stopped && text.isNotBlank()) {
                    withContext(NonCancellable) {
                        update(runId) { it.copy(deskReply = text, status = ExchangeStatus.Done(text, null)) }
                        persist(Turn("", text, DeskTurn.REPORT_STATUS, runId = runId, atMs = startedAt, deskTasks = tasks))
                    }
                    kept()
                } else remove(runId)
                throw e
            } catch (e: Throwable) {
                remove(runId)
                throw e
            }
            val text = reply.toString()
            if (text.isBlank() && tasks.size == 1) {
                remove(runId)
                return@withLock false
            }
            kept()
            withContext(NonCancellable) {
                update(runId) { it.copy(deskReply = text, status = ExchangeStatus.Done(text, null)) }
                persist(Turn("", text, DeskTurn.REPORT_STATUS, runId = runId, atMs = startedAt, deskTasks = tasks))
            }
            true
        }
    }

    /** Write a one-line report of the original text of the completed results (if the page changes, you will not write it, return false and leave it to the bottom). */
    private suspend fun result(taskId: String, text: String): Boolean {
        if (!page.showing(conversationId) || text.isBlank()) return false
        val runId = newRunId()
        val at = vm.clock()
        _ui.update {
            if (it.conversationId != conversationId) it
            else it.copy(exchanges = it.exchanges + Exchange("", emptyList(), ExchangeStatus.Done(text, null), live = true, runId = runId,
                startedAt = at, deskReply = text, deskTasks = listOf(taskId)))
        }
        withContext(NonCancellable) {
            persist(Turn("", text, DeskTurn.REPORT_STATUS, runId = runId, atMs = at, deskTasks = listOf(taskId)))
        }
        return true
    }

    private suspend fun answer(brain: DeskBrain, text: String, runId: String, startedAt: Long) {
        val reply = StringBuilder()
        val tasks = mutableListOf<String>()
        var failure: String? = null
        try {
            prepare(brain)
            current = UserWords.saidToDesk(text).ifBlank { null }
            withContext(vm.store.meter(conversationId)) {
                brain.reply(text, context(runId, reply, tasks, executor(words)))
            }
            ModelRouteTrace.success(RouteEntry.InternalChat)
        } catch (e: CancellationException) {
            current = null
            // Stopped: keep what has been said, this round is over
            val spoken = reply.toString()
            update(runId) { it.copy(deskReply = spoken, status = ExchangeStatus.Done(spoken, null)) }
            // The tasks sent out must be remembered in this round, and they will not be picked up until the next time you open the session.
            withContext(NonCancellable) { persist(Turn(text, reply.toString(), DeskTurn.STATUS, runId = runId, atMs = startedAt, deskTasks = tasks)) }
            throw e
        } catch (e: Exception) {
            // Privacy-safe diagnostics: the failure of the model that actually wrote this reply.
            ModelRouteTrace.outcome(RouteEntry.InternalChat, e)
            failure = e.message ?: e::class.simpleName ?: "error"
        }
        current = null
        val spoken = reply.toString()
        update(runId) {
            it.copy(deskReply = spoken, status = failure?.let(ExchangeStatus::Failed) ?: ExchangeStatus.Done(spoken, null))
        }
        persist(Turn(text, spoken, DeskTurn.STATUS, note = failure, runId = runId, atMs = startedAt, deskTasks = tasks))
    }

    private fun context(runId: String, reply: StringBuilder, tasks: MutableList<String>, exec: DeskToolExecutor) = object : ReplyContext {
        override suspend fun say(delta: String) {
            reply.append(delta)
            val now = reply.toString()
            update(runId) { it.copy(deskReply = now) }
        }

        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject {
            val result = exec.execute(name, arguments)
            val status = result.string("status")
            val taskId = result.string("task_id")
            if (name == DeskTools.DISPATCH && taskId != null && (status == "started" || status == "queued")) {
                tasks += taskId
                update(runId) { it.copy(deskTasks = it.deskTasks + taskId) }
            } else if (name != DeskTools.DISPATCH && status == "ok") {
                toolLabel(name, arguments.string("task_id"))?.let { label -> update(runId) { it.copy(deskTool = label) } }
            }
            return result
        }
    }

    /**
     * Before each round of conversation and report: re-read the saved rounds of this conversation (those written in by other entries are also included), add them to the newly created front desk of this round, and write down what the user said.
     */
    private suspend fun prepare(brain: DeskBrain) {
        val prior = withContext(vm.io) { runCatching { vm.store.turns(conversationId) }.getOrDefault(emptyList()) }
        said.addAllAbsent(prior.map { UserWords.saidToDesk(it.userText) }.filter { it.isNotBlank() })
        brain.seed(prior)
    }

    /** The tool executor that shares the ledger with the front desk: [check] is used for the user's opening round [words], or for the reporting round [DeskWords.None]; each is created once. */
    private suspend fun executor(check: DeskWords): DeskToolExecutor {
        val report = check === DeskWords.None
        synchronized(this) { if (report) reportExecutor else executor }?.let { return it }
        val made = withContext(vm.io) { deps.executor(conversationId, check) }
        return synchronized(this) {
            if (report) reportExecutor ?: made.also { reportExecutor = it } else executor ?: made.also { executor = it }
        }
    }

    /**
     * Note down what the user said in this sentence ([UserWords.saidToDesk]): the quoted answer of MAX, the description of the screen and page, and the attachment line are not recorded.
     * The front desk couldn't check them when ordering them. Return the noted copy (which may be empty).
     */
    private fun remember(text: String): String =
        UserWords.saidToDesk(text).also { if (it.isNotBlank()) said += it }

    /** A report to the front desk: bring the task number (used when it needs to reply or make up for the conversation), followed by the changes to the task this time. */
    private fun noticeText(report: DeskReport) =
        "task_id ${report.event.taskId} · " + tr(R.string.desk_report_line, report.title, DeskNotifier.line(report.event).take(DESK_RESULT_MAX_CHARS))

    /** The small label on the line after the front desk adds, replies, or cancels an existing task. */
    private fun toolLabel(name: String, taskId: String?): String? {
        val title = _ui.value.deskTasks.firstOrNull { it.taskId == taskId }?.title.orEmpty()
        return when (name) {
            DeskTools.ADD -> tr(R.string.desk_tool_added, title)
            DeskTools.ANSWER -> tr(R.string.desk_tool_answered, title)
            DeskTools.CANCEL -> tr(R.string.desk_tool_cancelled, title)
            else -> null
        }
    }

    private fun update(runId: String, change: (Exchange) -> Exchange) = _ui.update { ui ->
        if (ui.conversationId != conversationId) ui
        else ui.copy(exchanges = ui.exchanges.map { if (it.runId == runId) change(it) else it })
    }

    private fun remove(runId: String) = _ui.update { ui ->
        if (ui.conversationId != conversationId) ui else ui.copy(exchanges = ui.exchanges.filterNot { it.runId == runId })
    }

    /**
     * The first sentence issued by this entry: Ask the model to give a title to the session (the session already has a title and has been saved for rounds, ensure will skip it by itself).
     * Parallel to the reply, "No rounds have been saved yet" has been checked before this round is dropped; you only try it once, and it will not be repeated later.
     */
    private fun name(first: String) {
        if (named) return
        named = true
        vm.scope.launch(vm.io) {
            try {
                deps.title(conversationId, first)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // If you can’t come up with a title, you won’t remember it. The interface will still use the first sentence.
            }
        }
    }

    private suspend fun persist(turn: Turn) {
        withContext(vm.io) { runCatching { vm.store.append(conversationId, turn) } }
    }

    private fun newRunId() = DeskTurn.RUN_PREFIX + UUID.randomUUID()

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull

    companion object {
        /** The number prefix of the front round (see [DeskTurn.RUN_PREFIX]): only used to identify this round, there is no running record to see. */
        const val RUN_PREFIX = DeskTurn.RUN_PREFIX
    }
}
