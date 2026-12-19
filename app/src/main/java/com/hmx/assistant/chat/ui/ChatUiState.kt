package com.hmx.assistant.chat.ui

import com.hmx.assistant.R
import com.hmx.assistant.agent.AgentUi
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.i18n.uiLocale
import com.hmx.assistant.chat.SharedDraft
import com.hmx.assistant.chat.SharedFile
import com.hmx.assistant.cap.sandbox.AttachmentFailure
import com.hmx.assistant.core.agent.QuoteMessage
import com.hmx.assistant.core.agent.GoalChecklist
import com.hmx.assistant.core.agent.NoticeTurn
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.core.learn.memory.MemoryNote
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.learn.skills.SkillNote
import com.hmx.assistant.settings.Problem
import com.hmx.assistant.takeover.Takeover
import com.hmx.assistant.task.SteerNote
import com.hmx.assistant.task.SteerState
import com.hmx.assistant.task.QueuedFollowUp
import com.hmx.assistant.core.agent.AttachedPage
import com.hmx.assistant.core.screen.user.UserScreenMessage

enum class StepState { Ok, Run, Wait, Dim }

/**
 * An action in one step: what was done ([label], the interface term of the tool, not the tool name), what was done, and what was the result (effect in the running record).
 * When you click on this step, list them one by one - the title of one line is a summary. If you want to see what it clicked and typed, look here.
 */
data class StepAction(val label: String, val target: String?, val effect: String?, val failed: Boolean)

/**
 * A line in the execution process comes from what was actually done (activities in the running event): [title] What was done (the reading class was merged into "Looking at the WeChat chat list"),
 * [reason] is the intention written by the model for that step (empty when not written), [subtitle] is the explanation when it fails, and is usually empty.
 */
data class StepRow(val step: Int, val title: String, val subtitle: String, val state: StepState, val reason: String = "") {
    /** The explanation of this step on the interface: the model's own words, if not, use the tool's explanation. */
    val text: String get() = if (shouldHideRawReason(reason)) title else reason.ifEmpty { title }

    companion object {
        /**
         * When the interface language is a non-Chinese environment (for example, the current language is English) and the model does not follow the instructions and outputs an intention containing Chinese characters,
         * Avoid displaying abrupt Chinese characters on the interface and fall back to localized action titles (such as Tap · WeChat).
         * "Like Chinese" requires Chinese characters and no kana: Japanese written language is almost always mixed with kana (particles/conjugations). Only kana can separate Japanese from kanji.
         * Otherwise, the Japanese meaning written by the model according to the language instructions in the Japanese interface will be completely hidden.
         */
        internal fun shouldHideRawReason(reason: String, isChineseLocale: Boolean = uiLocale().language == "zh"): Boolean {
            if (reason.isEmpty()) return false
            if (isChineseLocale) return false
            return reason.any { it in '\u4e00'..'\u9fa5' } && reason.none { it in '\u3040'..'\u30ff' }
        }
    }
}

sealed interface ExchangeStatus {
    data object Working : ExchangeStatus
    data object WaitingUnlock : ExchangeStatus
    /** When payment is taken over [item]/[[amount]/[address] are listed separately on the card. */
    data class NeedsTakeover(
        val reason: String, val message: String,
        val item: String? = null, val amount: String? = null, val address: String? = null,
    ) : ExchangeStatus
    data class NeedsInput(val prompt: String, val options: List<String>?) : ExchangeStatus
    /**
     * Wait for the user to agree to an operation that costs money (can only agree this time); [title] "I want your consent: <action>", [body] One field per line (App, object, complete content, amount).
     * [key] is the number of this declaration. The button carries it. Clicking on the old card does not count.
     */
    data class NeedsConfirmation(val title: String, val body: String, val key: Int) : ExchangeStatus
    /** Stop and wait; [resumable] Click "Continue" at the right time to continue, otherwise it will automatically continue after the conditions are met (there is no "Continue" on the card). */
    data class Paused(val why: String, val resumable: Boolean = true) : ExchangeStatus
    /** It has not started yet and is in the start queue; it will start automatically when it is your turn and can only be canceled. */
    data class Queued(val why: String) : ExchangeStatus
    /**
     * [verified] is false, which means it has been completed but failed to be verified, and [note] is the reason; there is no green check at this time. [unconfirmed] are a few places in the answer where the source has not been found after checking.
     * Itemize on the card. [reviewed] means nothing is checked for false (there is no checkable value in chat or answer): no mark is marked. [evidence] Only the "Based on:" section written by the model itself is available in the old record; the new answer source is taken from the running record (see [evidenceSource]).
     */
    data class Done(
        val answer: String, val evidence: String?, val verified: Boolean = true, val note: String? = null,
        val unconfirmed: List<String> = emptyList(), val reviewed: Boolean = true,
    ) : ExchangeStatus {
        val unverifiedLine: String? get() = when {
            unconfirmed.isNotEmpty() -> tr(R.string.chat_unconfirmed, unconfirmed.joinToString(tr(R.string.list_sep)))
            verified || !reviewed -> null
            else -> note?.let { tr(R.string.chat_unverified_because, it) } ?: tr(R.string.chat_unverified)
        }
    }
    data class Failed(val reason: String) : ExchangeStatus
    /**
     * The user stopped. [summary] is the explanation added after stopping (what has been done and what has not been done), which is regarded as the answer for this round; when it has not been written yet and there is nothing to explain, it is null.
     * [summarizing] The explanation is still being written ("organizing what has been done...").
     */
    data class Cancelled(val summary: String? = null, val summarizing: Boolean = false) : ExchangeStatus
}

/**
 * One question and one answer: the user’s words, execution process, current status or result. [live] means the task (with steps) will be run after opening App this time.
 * [runId] is the running record that can be viewed after the task is completed; it is null when running or there is no record.
 */
data class Exchange(
    val goal: String,
    val steps: List<StepRow>,
    val status: ExchangeStatus,
    val live: Boolean,
    val runId: String? = null,
    /** Only the status is displayed when the model request is in progress, and waiting is not disguised as an execution step. */
    val waitingForModel: Boolean = false,
    /** Visible text that the model has been given for this request; may become a progress note or reply before completion. */
    val draft: String? = null,
    /** Memory prompts under the result card (remembered / updated / forgotten / do you want me to do this in the future). */
    val memoryNotes: List<MemoryNote> = emptyList(),
    /** The memory entry number used this time (recorded by the code, not the model readme). */
    val usedMemory: List<String> = emptyList(),
    /** Skill tips under the result card (learned/deactivated if it doesn’t work recently). */
    val skillNotes: List<SkillNote> = emptyList(),
    /** The files exported to "Download/MAX" in this round are displayed as file cards. */
    val files: List<SharedFile> = emptyList(),
    /** The audio generated in this round MAX and left in the workspace is displayed as an audio card. */
    val audios: List<com.hmx.assistant.core.agent.GeneratedAudio> = emptyList(),
    /** The images generated in this round MAX and left in the workspace are displayed as photo grids. */
    val photos: List<com.hmx.assistant.core.agent.GeneratedPhoto> = emptyList(),
    /** The videos generated in this round MAX and left in the workspace are displayed as video cards. */
    val videos: List<com.hmx.assistant.core.agent.GeneratedVideo> = emptyList(),
    /** The time (milliseconds) after App is opened this time; it is 0 if it is not known. */
    val startedAt: Long = 0L,
    /** The calculated time at the end; when it has not ended or the start time is unknown, it is null. */
    val elapsedMs: Long? = null,
    /** What has actually been done up to this point (running event); [steps] is derived from it. */
    val activities: List<RunEvent.Activity> = emptyList(),
    /** If the model writes words for each step (progress description or calling intention), press the step number. */
    val notes: Map<Int, String> = emptyMap(),
    /** What are you doing at the moment: If you are doing this step of the model, or the progress of doing several steps without going through the model; if not, it is empty. */
    val line: String = "",
    /** The conversation that occupied the phone while waiting for a seat ([line] means waiting for it); click on that line to open it. null when you are not waiting for a seat or don’t know who it is. */
    val seatHolder: String? = null,
    /** While the task is in progress, here are the user's comments and where they go. */
    val steers: List<SteerNote> = emptyList(),
    /** The site of the page left running in the background after this round (see [Turn.keptPage]); not left as null. */
    val keptPage: String? = null,
    /** The reason why that page was closed later ([Turn.keptPageClosed]); it is still open or unknown is null. */
    val keptPageClosed: String? = null,
    /** Actual actions performed at each step (by step number): The title is a summary, click on a step to see the details here. */
    val stepActions: Map<Int, List<StepAction>> = emptyMap(),
    val goals: GoalChecklist? = null,
    /**
     * The front desk's response in this round (when chatting to the front desk): Not null means that this line is a question and answer from the front desk, and is drawn as a front desk bubble, without drawing a task card;
     * The empty string is still thinking (draw three dots). Don't draw an air bubble when the order is completed but the front desk didn't say a word (only the order was sent).
     */
    val deskReply: String? = null,
    /** The task numbers assigned by the front desk in this round (or referred to in the report) are in order; for each task, draw a task card under the question and answer. */
    val deskTasks: List<String> = emptyList(),
    /** A small label when the front desk adds, replies to, or cancels an existing task in this round (it will only be displayed when it is opened this time, and will not be placed on the disk). */
    val deskTool: String? = null,
    /** Which voice call did this round say ([com.hmx.assistant.core.agent.Turn.callId]); what was typed was null. */
    val callId: String? = null,
    /** Save the time of this round; the ones that have not yet been saved (in progress) are null. Click on the unspoken call to put it into the conversation. */
    val atMs: Long? = null,
)

/**
 * The run for which a run record is available. The round of notification reminder ([NoticeTurn]) is written directly into the dialogue by MAX. The task has not been run. Its number is only used to identify it:
 * On the interface, click "View Process", Source, and Restart, and there will be none for that round (otherwise, if you click on it, it will just say "Record has expired").
 * Recognize the round and match it with the saved one (press [Exchange.runId] in [ChatViewModel] and still use the original number.
 */
val Exchange.recordedRun: String? get() = runId?.takeUnless { it.startsWith(NoticeTurn.RUN_PREFIX) || it.startsWith(DeskChatOps.RUN_PREFIX) }

/**
 * This round of new missions. The first item in the line reported by the front desk (if there is no user) is the reported item ([deskRef]), which is not considered new;
 * In the round of reporting, the person assigned by the front desk was at the back of the queue, considered a new person. "Things in this conversation" are listed accordingly.
 */
val Exchange.deskCards: List<String> get() = if (goal.isEmpty()) deskTasks.drop(1) else deskTasks

/** The front desk reports which line reports which item; if not, it reports as null. */
val Exchange.deskRef: String? get() = if (goal.isEmpty()) deskTasks.firstOrNull() else null

/** No words should be drawn in the front desk line: I am still thinking (three points), I have spoken, or I have not returned to Chengdu to draw; I have finished the work but did not say a word (only sent an order) and no air bubbles are drawn. */
internal fun deskReplyShown(ex: Exchange): Boolean =
    ex.deskReply != null && (ex.status == ExchangeStatus.Working || ex.deskReply.isNotBlank() || ex.status is ExchangeStatus.Failed)

/** A line of progress at runtime: What to wait for when waiting for you; the model request only gives a neutral state when it is in transit; otherwise, if it is this step, nothing is the most recent thing. */
fun liveLine(ex: Exchange): String? {
    when (ex.status) {
        is ExchangeStatus.NeedsTakeover -> return tr(R.string.takeover_title)
        is ExchangeStatus.NeedsInput -> return tr(R.string.chat_wait_answer)
        is ExchangeStatus.NeedsConfirmation -> return tr(R.string.chat_wait_approval)
        is ExchangeStatus.Queued -> return tr(R.string.chat_queued)
        else -> Unit
    }
    if (ex.waitingForModel) return tr(R.string.chat_working)
    return ex.line.ifEmpty { null } ?: ex.steps.lastOrNull()?.text
}

/** The small line below the interjection; don’t write it when you haven’t gone yet. [paused] When the task is waiting for the user to process, it means that this sentence will not take effect until it continues. */
fun steerLabel(state: SteerState, paused: Boolean = false): String? = when (state) {
    SteerState.Pending, SteerState.Withdrawn -> null
    SteerState.Received -> tr(if (paused) R.string.steer_received_paused else R.string.steer_received)
    SteerState.Joined -> tr(R.string.steer_joined)
    SteerState.Next -> tr(R.string.steer_next)
    SteerState.Cancelled -> tr(R.string.steer_cancelled)
}

/**
 * Chime in on whether you can get your edits back. The suspended capsule is inserted with the screen, and the word inserted on the browser page is inserted with the page description. When it is retrieved, the input box begins with
 * `[[screen:…]]` That line or lines describe the original text of the page. If you delete it, you will lose the screen and page. If you change it, you will not be able to recognize the page. These two types are not allowed for editing.
 */
internal fun editableSteer(text: String): Boolean = !UserScreenMessage.has(text) && AttachedPage.parse(text).page == null

/**
 * Select the attachment that is waiting to be sent with the next sentence: content address ([uri]), name and size; copy it into the conversation workspace when sending.
 * [photo] Above the input box are thumbnails, and the rest are small file cards.
 */
data class PendingAttachment(
    val uri: String,
    val name: String,
    val size: Long,
    val photo: Boolean = AttachmentMessage.isPhoto(name),
    val workspaceConversationId: String? = null,
    val workspacePath: String? = null,
)

enum class PipMode { Running, NeedsYou, Done }

/**
 * Picture-in-picture only displays the picture: the status only depends on the border light (green is working, orange breathing requires you to deal with it), and what you are asked to do is in the dialogue card.
 * [closed]: The user has turned off the small screen of this task, leaving only a small button in the lower right corner (click it to open it again; it turns orange when you want to handle it).
 * Just turn off this task, and the next task will still have a small screen.
 */
data class PipUi(
    val visible: Boolean = false,
    val mode: PipMode = PipMode.Running,
    val expanded: Boolean = false,
    val closed: Boolean = false,
)

enum class ComposerMode {
    /** If there is no task, it will be a new task if it is sent out. */
    Idle,
    /** The task opened directly in this dialogue is running (opened with attachments, or in the old dialogue): when there is no typing, a stop button is given; the typing is still handed over to the front desk. */
    Busy,
    /** Agent Waiting for the answer, sending it is the answer. */
    Answer,
}

/** When sending a supplementary message while a task is in progress in the floating capsule, who should this sentence be given to: the current task (bring it to the next step), or the next task of this conversation (the chat page will be in the foreground and will not be used again). */
enum class FollowUpMode { Steer, Queue }

data class ChatUi(
    val conversationId: String? = null,
    val exchanges: List<Exchange> = emptyList(),
    /** The project group it belongs to id; the new conversation is only saved in the draft/interface state before the first sentence is sent, and is written to the side file when the first message is sent. */
    val projectId: String? = null,
    /** The main model used for the next task of this dialogue; when the first sentence is not sent, the choice only stays in the interface process. */
    val mainModel: MainModelUi = MainModelUi(),
    /** This conversation's Chat/Coding mode and agent selection. A running task keeps the values it started with. */
    val agent: AgentUi = AgentUi(),
    /** The condition that was missing when the last transmission was blocked; empty means it was not blocked. */
    val blocked: List<Problem>? = null,
    val pip: PipUi = PipUi(),
    val composer: ComposerMode = ComposerMode.Idle,
    /** This dialogue clearly identifies the next items in the queue that have not yet been started (in order); they are removed from here after starting or canceling. */
    val queued: List<QueuedFollowUp> = emptyList(),
    /** The tasks assigned by the front desk of this conversation and their respective stages (in order of dispatch); those in progress are displayed in the "In Progress" bar above the input box, and each item corresponds to a card in the conversation. */
    val deskTasks: List<com.hmx.assistant.core.frontdesk.DeskTaskView> = emptyList(),
    val takeoverStage: Takeover.Stage = Takeover.Stage.None,
    /** There is an attachment button next to the input box only when the sandbox is ready. */
    val attachEnabled: Boolean = false,
    val input: String = "",
    val attachments: List<PendingAttachment> = emptyList(),
    /** The attachment is being copied into the workspace (while sending). */
    val importing: Boolean = false,
    /** Confiscated attachments (too large or cannot be read); no prompt if empty. */
    val rejectedAttachments: List<AttachmentFailure> = emptyList(),
    /** The number that exceeds the number that can be carried at one time ([AttachTray.LIMIT]) and is not added; if it is 0, no prompt will be given. */
    val overLimit: Int = 0,
    /** The system shares the content just prefilled into the new conversation; it is only displayed in the input box and does not trigger tasks. */
    val sharedDraft: SharedDraft? = null,
    /** When there is a draft in the current session, the system share received in the background is first hung here, waiting for the user to confirm the replacement or cancellation. */
    val pendingSharedDraft: SharedDraft? = null,
    /** The quotation to be sent with the next sentence above the input box (long press the message to select "Quote"); there is no null. Retained with conversation draft. */
    val quote: QuoteMessage.Quote? = null,
) {
    /** The task is currently being operated on the virtual screen in the background (the prompt line above the input box): the screen is open, working, not waiting for you or to be unlocked. */
    val operatingPhone: Boolean
        get() = pip.visible && pip.mode == PipMode.Running && exchanges.lastOrNull()?.status == ExchangeStatus.Working
}

internal data class ComposerDraft(
    val input: String = "",
    val attachments: List<PendingAttachment> = emptyList(),
    val quote: QuoteMessage.Quote? = null,
    val sharedDraft: SharedDraft? = null,
    val importing: Boolean = false,
    val rejected: List<AttachmentFailure> = emptyList(),
    val overLimit: Int = 0,
    val projectId: String? = null,
) {
    val hasContent: Boolean get() = input.isNotEmpty() || attachments.isNotEmpty() || quote != null || importing || rejected.isNotEmpty()
    fun applyTo(ui: ChatUi) = ui.copy(input = input, attachments = attachments, quote = quote,
        sharedDraft = sharedDraft, importing = importing,
        rejectedAttachments = rejected, overLimit = overLimit, projectId = projectId ?: ui.projectId)
}

internal fun ChatUi.draft() = ComposerDraft(input, attachments, quote, sharedDraft,
    importing, rejectedAttachments, overLimit, projectId)

/**
 * The interface is rebuilt uniformly when changing conversations: tasks and input content belong to their respective conversations, and attachment button capabilities belong to the device and will not be lost with conversation reconstruction.
 * Each switching path starts here, and then resumes its own draft of the target conversation. System sharing can explicitly fill in its own text and attachments.
 */
internal fun ChatUi.rebuildForConversation(
    conversationId: String?,
    exchanges: List<Exchange> = emptyList(),
    takeoverStage: Takeover.Stage = Takeover.Stage.None,
    input: String = "",
    sharedDraft: SharedDraft? = null,
    attachments: List<PendingAttachment> = emptyList(),
    projectId: String? = null,
) = copy(
    conversationId = conversationId,
    exchanges = exchanges,
    projectId = projectId,
    agent = AgentUi(),
    blocked = null,
    pip = PipUi(),
    composer = ComposerMode.Idle,
    input = input,
    queued = emptyList(),
    deskTasks = emptyList(),
    takeoverStage = takeoverStage,
    attachments = attachments,
    importing = false,
    rejectedAttachments = emptyList(),
    overLimit = 0,
    sharedDraft = sharedDraft,
    pendingSharedDraft = null,
    quote = null,
)
