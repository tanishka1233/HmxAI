package com.hmx.assistant.core.agent

import com.hmx.assistant.core.tool.fail
import com.hmx.assistant.core.run.trace.RunTrace
import com.hmx.assistant.core.safety.guard.OperationGuards
import com.hmx.assistant.core.safety.guard.GuardVerdict
import com.hmx.assistant.core.screen.observation.Place
import com.hmx.assistant.core.screen.observation.tag
import com.hmx.assistant.core.prompt.Feedback
import com.hmx.assistant.core.prompt.PromptVersion
import com.hmx.assistant.core.tool.parseArgs
import com.hmx.assistant.core.action.ActionExecutor
import com.hmx.assistant.core.action.ActionOutcome
import com.hmx.assistant.core.action.ActionRecorder
import com.hmx.assistant.core.action.OutwardPacing
import com.hmx.assistant.core.action.ApprovalSettings
import com.hmx.assistant.core.action.ConfirmChoice
import com.hmx.assistant.core.action.FollowUp
import com.hmx.assistant.core.action.Origin
import com.hmx.assistant.core.action.Presented
import com.hmx.assistant.core.action.Refusals
import com.hmx.assistant.core.device.access.AppAccessDenied
import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.safety.gate.ConfirmationGate
import com.hmx.assistant.core.safety.gate.ConfirmationRequest
import com.hmx.assistant.core.learn.knowledge.ChannelFacts
import com.hmx.assistant.core.learn.knowledge.KnowledgeStore
import com.hmx.assistant.core.learn.knowledge.GuideCatalog
import com.hmx.assistant.core.learn.memory.ProfileEntry
import com.hmx.assistant.core.learn.memory.MemoryContext
import com.hmx.assistant.core.learn.memory.MemoryStore
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.model.StopReason
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.proactive.ObservedContext
import com.hmx.assistant.core.run.record.Redactor
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.run.record.RunSink
import com.hmx.assistant.core.run.RunEventBus
import com.hmx.assistant.core.run.RunInbox
import com.hmx.assistant.core.run.RunSpec
import com.hmx.assistant.core.run.RunProvenance
import com.hmx.assistant.core.run.RunOrigin
import com.hmx.assistant.core.run.Interaction
import com.hmx.assistant.core.run.LocalInteraction
import com.hmx.assistant.core.run.Delivery
import com.hmx.assistant.core.model.usage.RunUsageTally
import com.hmx.assistant.core.tool.HandBack
import com.hmx.assistant.core.tool.HandBackOutcome
import com.hmx.assistant.core.tool.Outcome
import com.hmx.assistant.core.tool.AskPort
import com.hmx.assistant.core.tool.ToolDispatcher
import com.hmx.assistant.core.tool.ToolExecution
import com.hmx.assistant.core.tool.Verb
import com.hmx.assistant.core.learn.replay.RouteMatcher
import com.hmx.assistant.core.screen.map.ScreenMapStore
import com.hmx.assistant.core.safety.verify.Verifier
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.time.ZoneId
import com.hmx.assistant.core.screen.user.UserScreenSource

/** Another thing to look at after finishing the batch: the content and the picture are at the same time. */
internal fun batchViewNote(content: String) = Feedback.format("batch_view_note", "screen" to content)

/** After the progress block is taken out, the remaining text remains a helper message; the call and its private data remain intact. */
internal fun cleanReplyParts(parts: List<Part>, text: String): List<Part> {
    var textWritten = false
    return parts.mapNotNull { part ->
        if (part !is Part.Text) part else if (textWritten) null else {
            textWritten = true
            Part.Text(text).takeIf { text.isNotEmpty() }
        }
    }
}

/**
 * Write and revise MAX your own memory without asking first whether it is a discussion or an operation. The judgment is about whether to read or move App and the website; these two tools only move MAX's own memory,
 * Each has its own verification (if the citation must come from the user's round, changes and deletions must be clearly stated in the text, see MemoryTools), and changes can be undone on the result card.
 * If you leave it to it to judge, words like "summarize and write it into memory" and "change those items to be more concise" will all be judged as discussions on the real machine: the call is discarded and the question is repeated without tools.
 * The model had to write the call as text, and the task ended with "Tool call not recognized".
 * "What would you do if I asked you to delete that article?" This is just a question, and it is up to memory_edit to refuse (see onlyAsking in MemoryEdit).
 */
private val MEMORY_WRITE_VERBS = setOf(Verb.MemorySave, Verb.MemoryEdit)
private val MEMORY_VERBS = setOf(Verb.MemorySearch, Verb.MemorySave, Verb.MemoryEdit)
/** Local memory and skill data, and records from previous rounds can still be consulted when discussing history; these calls will not open App or the website. */
private val DISCUSSION_LOOKUP_VERBS = setOf(Verb.MemorySearch, Verb.KnowledgeSearch, Verb.KnowledgeRead, Verb.SkillSearch, Verb.SkillRead, Verb.HistoryRead, Verb.NoticesRead)

/**
 * Drive the "model ↔ tool" cycle and only do scheduling: ask the model ([ModelCaller])→ hand over the execution entry ([ActionExecutor])→
 * Decide reminders, suggestions and endings according to strategies ([TurnPolicy], [StopRules], [StuckAdvice], [NoticePolicy] → write them into history.
 * Ending: The reply without tool call is the final answer to the user (for verification, see [AnswerReview], the source is found in the evidence ledger by the code);
 * The text written with the call is the progress description ([TaskState.Running.narration]). If you can't do it, you have to ask the user, and you have to do it by hand, and then go their separate ways end_not_done,
 * ask_user, hand_to_user. Only empty replies (or replies truncated by the output limit) will be reminded, and only once.
 * Only the first tool call is executed in each round, the write operation is preceded by [gate](suspend when the capability's preconditions are not met, e.g. the phone is locked), and the guard conclusion is placed in the guard field of the tool result.
 * gate Use setWaiting to report the reason before suspending (given by the ability [TaskState.Held]), and pass null when releasing;
 * This status will be displayed externally during the waiting period, and will be restored to Running after completion.
 * The running process is handed over to [sink](redacted, large fields truncated) with [RunEvent], and the saved screen is handed over with [RunSink.media].
 */
class AgentLoop(
    internal val model: ChatModel,
    internal val tools: ToolDispatcher,
    internal val basePrompt: String,
    internal val maxSteps: Int = DEFAULT_MAX_STEPS,
    internal val gate: suspend (setWaiting: (TaskState?) -> Unit) -> Unit = {},
    internal val knowledge: KnowledgeStore? = null,
    /** The screen image (page structure) of each App; when it is null, it is not injected. Give it along with APP.md when entering App with a picture. */
    internal val screenMaps: ScreenMapStore? = null,
    sink: RunSink = RunSink.NONE,
    /** Installed App (package name, display name), only used to select reference materials based on task text; if not available, it will be processed as an empty list. */
    internal val installedApps: suspend () -> List<Pair<String, String>> = { emptyList() },
    /** Before the final answer is handed over, independent verification is only requested based on risk (see [AnswerReview]); when it is null, only literal verification is done (the product path must be given). */
    internal val verifier: Verifier? = null,
    /** Payment confirmation level; executes the path independently null and does not provide request_confirmation to the model. */
    internal val confirmations: ConfirmationGate? = ConfirmationGate(),
    /** Ask / Autonomous (if you switch to Autonomous halfway, follow it from the next step); Default is Ask. */
    internal val approvals: ApprovalSettings = ApprovalSettings.ASK,
    /** The time limit for waiting for the user to confirm the response, then press Disagree; when it is null, keep waiting (test). */
    confirmTimeoutMs: Long? = null,
    /** MAX Own package name: write operations on it are not performed. */
    internal val selfPackage: String? = null,
    /** Follow-up questions (ask_user and ambiguous questions before starting work) wait for the time limit for the user to answer; the timing is based on the clock of the coroutine scheduler, and virtual time is used in the test. */
    inputTimeoutMs: Long = DEFAULT_INPUT_TIMEOUT_MS,
    /** Facts for selecting channels; if given, inject a line of "available channels" at the beginning of the task. */
    internal val channelFacts: (suspend () -> ChannelFacts)? = null,
    /** Speed-up switch; fully off by default. */
    val flags: SpeedFlags = SpeedFlags.OFF,
    /** The clock used for event time and elapsed time; replace it with a fake clock in the test. */
    internal val clock: () -> Long = System::currentTimeMillis,
    /** Division of labor between large and small models; only used when flags.lightSteps is turned on. */
    router: ModelRouter? = null,
    /** UI Independent intention judgment when the tool is used for the first time in the dialogue; null Retain the original behavior of comments and other entries. */
    internal val intentJudge: ChatModel? = null,
    /** Optional typed intent judgment; still ask intentJudge when uncertain or failed, does not replace the main model and execution level. */
    intentDecision: com.hmx.assistant.core.model.decision.DecisionModel? = null,
    /** Route matching for experience replay; only used when flags.replay is turned on. */
    routes: RouteMatcher? = null,
    /** Skill directory (including personal skills); all skills are listed at the beginning of the task, and several App/ site knowledge indexes are given according to the target. No index is given when null or [recommendSkills] is off. */
    internal val skills: GuideCatalog? = null,
    internal val recommendSkills: Boolean = true,
    /** Memory; no retrieval, no injection, no memory_* tools provided when null (or main switch off). */
    internal val memory: MemoryStore? = null,
    /**
     * How much stored memory to inject. The product default is [MemoryContext.Mode.Relevant] (pinned + relevant, capped);
     * callers may explicitly opt into [MemoryContext.Mode.Full] or [MemoryContext.Mode.Auto].
     */
    internal val memoryMode: MemoryContext.Mode = MemoryContext.Mode.Relevant,
    /** The local time in the runtime state is written according to this time zone. */
    internal val zone: ZoneId = ZoneId.systemDefault(),
    /** Retry when the model call encounters a temporary failure (current limiting, 5xx, network). */
    retry: RetryPolicy = RetryPolicy(),
    /** Replies without calls are accepted by asking once before the final answer (see [BeforeAccept]); accepted by default. The last round after the number of steps is used up is not asked. */
    internal val beforeAccept: suspend (answer: String) -> BeforeAccept = { BeforeAccept.Accept },
    internal val interaction: Interaction = LocalInteraction,
    internal val profileSnapshot: List<ProfileEntry> = emptyList(),
    internal val autonomous: Boolean = false,
    /** The active ability is saved from the notification and is qualified to be brought into this mission (see [com.hmx.assistant.core.proactive.ObservedContext]); there is no null. */
    internal val observed: String? = null,
    /** Supplementary instructions (background and organization) attached when the front desk dispatches tasks; use the explanation of MAX to enter the context, not the user's original words ([utterances]). None for null. */
    internal val deskNote: String? = null,
    /** The interactive interface enables visible text flow; evaluation and background calls maintain the original request format. */
    internal val streamReplies: Boolean = false,
    /** The screen sent by the user in this conversation (see [UserScreenTurns]); if not, the line with the screen is given to the model as is. */
    internal val userScreens: UserScreenSource? = null,
    /** The evaluation can retain the old closing verification; the interactive product observes the results from the execution process, and the closing only sorts out the sources. */
    internal val reviewFinalAnswer: Boolean = true,
    /** The interval between two consecutive external actions (send, submit) on the same website, App; the default is not equal. */
    internal val outwardPacing: OutwardPacing = OutwardPacing.Off,
    /** The backup chain of the primary model; [modelChainProviderIds] is parallel to the primary and backup models. */
    internal val modelFallbacks: List<ChatModel> = emptyList(),
    internal val modelChainProviderIds: List<String?> = emptyList(),
    internal val trace: RunTrace? = null,
    /** Plug-in prompt word hook: The assembled system prompt word is sent before the model; when it is null, it is sent as it is. */
    internal val promptTransform: (suspend (String) -> String)? = null,
    /** The personality (name·revision number) used in this round is only written into the running record and does not participate in prompt word assembly. There is no personality for null. */
    internal val personaLabel: String? = null,
    internal val stages: TaskStages? = null,
) {
    init {
        require(maxSteps > 0) { "maxSteps must be positive" }
        // Only when playback is turned on will the target element and anchor point be fetched before writing.
        tools.captureTargets = flags.replay
        tools.observeMcpCalls(::showMcpCall)
    }

    /** Running records: written in order of cause and effect (see [RecordOrder]). */
    val events = RunEventBus().also { bus ->
        bus.subscribe(sink)
        trace?.let { bus.subscribe(it) }
    }
    internal val sink = RecordOrder(events).also { order ->
        // Each observation entered into the evidence ledger is entered into the run log exactly as it is (followed by the result of the call in which it was read).
        tools.observer = { record { order.observed(RunEvent.Observed.of(it)) } }
    }

    internal val caller = ModelCaller(model, tools, router, flags, retry, ::emit, ::now, autonomous, trace, modelFallbacks, modelChainProviderIds)
    internal val intentGate = intentJudge?.let {
        IntentGate(it, model.takeUnless { main -> main === it }, intentDecision) { detail ->
            emit(RunEvent.State(now(), "jev_intent", detail))
        }
    }
    internal val routeMatcher = routes
    /** Context generator for this task (shell, budget, given references). */
    internal var ctx = ContextBuilder()
    /** The screen sent by the user in this mission (built at the start). */
    internal var screens: UserScreenTurns? = null
    /** This time the original words are given to the model (replaced with instructions when using the screen, see [UserScreenTurns]); it has not started yet as null. Determine the outcome and retrieve memory by clicking it to read. */
    @Volatile var taskText: String? = null
        internal set
    /**
     * The words he typed in the user's most recent sentence (the original sentence at the beginning or the interruption) are shown in [ownWords]; when there is no typing in the interruption (only the screen is sent and only the words are selected), the previous sentence is used.
     * The language check for language prompts and answers is clicked here; the citations for memory and skills are [UserWords.said](still recognized as words he said himself earlier).
     */
    internal var latestWords = ""

    internal val _state = MutableStateFlow<TaskState>(TaskState.Idle)
    val state: StateFlow<TaskState> = _state.asStateFlow()

    @Volatile internal var usedMemory: List<String> = emptyList()
    /** The entry number listed in the memory block of this task; read after the task is completed. */
    val usedMemoryIds: List<String> get() = usedMemory

    /** When starting this task, did you bring the "obtained from the notification" section? Read it after the task is completed (if you bring it, the memory will not be automatically retrieved, and you can know it without reading the running records). */
    val carriedObserved: Boolean get() = observed != null

    /** The ability groups that were really used in this mission (recorded in this round and pre-expanded at the beginning of the next round); read after the mission is over. */
    val usedGroups: Set<String> get() = tools.used

    /** What the user said this time (used for citation verification of memory_save, skill_save; collected as soon as it is given, only in memory, and cleared at the beginning of each task. */
    internal val utterances get() = tools.utterances

    internal val user = UserExchange(tools, confirmations, confirmTimeoutMs, inputTimeoutMs, { utterances }, { _state.value = it }, ::emit, ::now)
    /** Immediate consent of the own tool: reuse the path waiting for the user's answer, waiting in the same tool call, not divided into two steps. */
    internal val askPort = object : AskPort {
        override suspend fun awaitAnswer(prompt: String, options: List<String>?) = user.awaitAnswer(prompt, options)
    }
    init { tools.ctx.ask = askPort }
    internal val replay = routes?.let { RouteReplay(it, tools, ::awaitGate, { r -> gateState = r; _state.value = r }, ::emit, clock) }

    @Volatile internal var job: Job? = null
    /** The interface state to be restored after locking the screen/taking away the level and waiting (current step, batch or playback). */
    @Volatile internal var gateState: TaskState = TaskState.Idle
    @Volatile internal var cancelRequested = false
    /** The step at which the request is interrupted is removed; later late streaming text is no longer displayed. */
    @Volatile internal var interruptedStep = 0
    /** What users said in the previous rounds of this dialogue is only for the verifier to understand and follow up; it does not contain anything about the working model. */
    internal var earlierGoals: List<String> = emptyList()
    /** The ending of this run; after the ending is determined, the route count will use ([noteOutcome]). */
    @Volatile internal var lastEnd: TaskState? = null
    internal val review = AnswerReview(tools, verifier, ::emit, ::now)
    /** The picture number saved in each step of this task (step → number), click the source of the answer to attach the picture. */
    internal val media = mutableMapOf<Int, MutableList<Int>>()
    /** The answers to this task have been returned once because they were not correct during verification; if they are not correct again, they will be marked as unconfirmed and handed over, and will not be returned again. */
    internal var gapsNudged = false
    internal var provenance = RunProvenance()
    val activeAsk: Delivery.Ask? get() = user.activeAsk

    /** New entrance: Interruption and control in the same conversation are entered via [inbox]; the old entrance continues to use the same execution path. */
    suspend fun run(spec: RunSpec, inbox: RunInbox): TaskState {
        suspend fun start() = runInternal(spec.goal, spec.priorTurns, inbox, spec.provenance, spec.threadId, spec.tokenBudget)
        // App Install the shared tally in the outer layer of the entire operation, and the subtasks will also use it; when going directly to the core entrance, this will ensure that the budget of RunSpec takes effect.
        if (spec.tokenBudget == null || currentCoroutineContext()[RunUsageTally] != null) return start()
        return withContext(RunUsageTally(spec.tokenBudget)) { start() }
    }

    suspend fun run(task: String, priorTurns: List<Turn> = emptyList()): TaskState =
        runInternal(task, priorTurns, null, RunProvenance(), "local")

    internal suspend fun runInternal(
        task: String, priorTurns: List<Turn>, inbox: RunInbox?, runProvenance: RunProvenance, threadId: String,
        tokenBudget: Long? = null,
    ): TaskState {
        cancelRequested = false
        provenance = runProvenance
        user.begin(threadId, runProvenance, interaction)
        inbox?.bind(object : RunInbox.Handler {
            override suspend fun answer(text: String, askId: String?) = user.answerInput(text, askId)
            override suspend fun confirm(choice: ConfirmChoice, askId: String?) = user.answerConfirmation(choice, askId)
            override suspend fun handBack(result: HandBack, askId: String?) = user.resumeAfterTakeover(result, askId)
            override fun cancel() = this@AgentLoop.cancel()
        })
        caller.reset(basePrompt)
        caller.promptTransform = promptTransform
        // Agree is only valid for one mission
        confirmations?.reset()
        utterances?.clear()
        emit(RunEvent.TaskStarted(now(), Redactor.text(task), model.name,
            origin = runProvenance.origin.takeIf { it != RunOrigin.Ui }?.name?.lowercase(),
            stepLimit = maxSteps.takeIf { it != Int.MAX_VALUE }, tokenBudget = tokenBudget))
        // The personality is written after TaskStarted, and the timeline is read by "who was used at the beginning"; no personality is written.
        personaLabel?.let { emit(RunEvent.State(now(), "persona", it)) }
        var end: TaskState? = null
        replay?.reset()
        lastEnd = null
        try {
            end = runLoop(task, priorTurns, inbox)
            lastEnd = end
            return end
        } catch (e: CancellationException) {
            end = TaskState.Cancelled
            throw e
        } finally {
            emit(ended(end))
            inbox?.close()
        }
    }

    internal suspend fun runLoop(task: String, priorTurns: List<Turn>, inbox: RunInbox?): TaskState {
        val end = try {
            coroutineScope {
                // The intervening signal is installed in the entire running context: the wait will be terminated early without losing anything if it is removed (see waitOrSteer)
                val body = async(inbox?.signal ?: EmptyCoroutineContext) { loop(task, priorTurns, inbox) }
                job = body
                if (cancelRequested) body.cancel()
                body.await()
            }
        } catch (e: CancellationException) {
            if (!cancelRequested) throw e
            TaskState.Cancelled
        } finally {
            job = null
            user.clear()
            confirmations?.reset()
        }
        _state.value = end
        return end
    }

    /** The write operation has gone through [gate]: The waiting reason will be displayed externally during the suspension period, and [gateState] will be restored after completion. */
    internal suspend fun awaitGate() {
        try {
            gate { waiting ->
                _state.value = waiting ?: gateState
                if (waiting != null) emit(waitingEvent(waiting))
            }
        } finally {
            _state.value = gateState
        }
    }

    /**
     * The answer handed in is called after passing the ending ([OutcomeJudge]): the completed route will be played back and only one success will be recorded when it is completed ([LearnGate]).
     * Failed or canceled tasks are not judged and do not need to be called; if they are not called, success will not be recorded.
     */
    suspend fun noteOutcome(outcome: RunOutcome) {
        val end = lastEnd ?: return
        replay?.noteResult(end, outcome)
    }

    /** Hands back the ending that was taken over; the ending is handed to the model as a tool result of hand_to_user. */
    suspend fun resumeAfterTakeover(result: HandBack) = user.resumeAfterTakeover(result)

    /** The old return method: always count complete; when [note] is [USER_FINISHED_NOTE], it means that the user said it has been completed by himself. */
    suspend fun resumeAfterTakeover(note: String) =
        resumeAfterTakeover(HandBack(HandBackOutcome.complete, userFinished = note == USER_FINISHED_NOTE))

    /** Answer follow-up questions; when there are no waiting questions (timed out, answered), false is returned, and the interface tells the user that the answer is late. */
    suspend fun answerInput(text: String): Boolean = user.answerInput(text)

    fun cancelInput(askId: String): Boolean = user.cancelInput(askId)

    suspend fun answerConfirmation(approved: Boolean) = answerConfirmation(if (approved) ConfirmChoice.Once else ConfirmChoice.Deny)

    suspend fun answerConfirmation(choice: ConfirmChoice) = user.answerConfirmation(choice)

    fun cancel() {
        cancelRequested = true
        job?.cancel()
    }

    internal data class LoopOpening(
        val task: String,
        val priorTurns: List<Turn>,
        val screen: UserScreenTurns.Rendered?,
        val context: Message?,
        val memoryMessage: String?,
        /** One-turn instruction about memory (save the user's request / answer a recall-all question); null when not needed. */
        val memoryHint: String? = null,
    )

    internal data class LoopHistory(val messages: MutableList<Message>, val labels: Map<String, String>)

    /** The tool list currently given to the model and its system prompt words are changed together when a new group is expanded. If not expanded, they will remain unchanged. */
    internal inner class ToolOffer {
        private var openGroups = tools.expanded
        private val extra = listOfNotNull(BatchRunner.spec(tools.batchable()).takeIf { flags.batchSteps })
        var current = emptyList<ToolSpec>()
            internal set

        private fun keep(spec: ToolSpec): Boolean {
            val verb = tools.verb(spec.name)
            return (confirmations != null || verb != Verb.RequestConfirmation) && (memory != null || verb !in MEMORY_VERBS)
        }

        fun recordPromptVersion(): List<String> {
            // The prompt word version is calculated as each group is expanded: the same version of prompt words does not differ depending on which groups are expanded this time.
            val everything = tools.offeredNow(extra, all = true).filter(::keep)
            emit(RunEvent.PromptVersion(now(), PromptVersion.of(SystemPrompt.assemble(basePrompt, tools.promptSections(everything, all = true)), everything)))
            return everything.map { it.name }
        }

        // Before each question about the model: when a new group is expanded, the tool and system prompt words change; if not expanded, the words remain unchanged.
        fun refresh() {
            val offer = tools.offeredNow(extra).filter(::keep)
            if (offer == current) return
            current = offer
            caller.systemPrompt = SystemPrompt.assemble(basePrompt, tools.promptSections(current))
            (tools.expanded - openGroups).forEach { emit(RunEvent.State(now(), "tools_opened", it)) }
            openGroups = tools.expanded
        }
    }

    internal suspend fun loop(raw: String, rawPrior: List<Turn>, inbox: RunInbox?): TaskState {
        val opening = prepareOpening(raw, rawPrior)
        val task = opening.task
        // Pre-expand the start: the groups used in the last round, and those that will definitely be used this time (see ToolDispatcher.preload)
        tools.preload(task, opening.priorTurns.lastOrNull()?.groups.orEmpty()).forEach { emit(RunEvent.State(now(), "tools_preloaded", it)) }
        val offer = ToolOffer()
        val allToolNames = offer.recordPromptVersion()
        offer.refresh()
        val guards = OperationGuards(maxSteps)
        val recorder = ActionRecorder(sink, clock, saveScreen = { id, png -> sink.media(id, png) })
        val executor = ActionExecutor(tools, guards, confirmations, gate = ::awaitGate, recorder = recorder, offScreen = tools.offScreenGuard(), approvals = approvals,
            provenance = provenance,
            selfPackage = selfPackage, autonomous = autonomous, pacing = outwardPacing, onScreenAction = stages?.let { it::action })
        media.clear()
        gapsNudged = false
        interruptedStep = 0
        // All contexts other than the user’s original words are generated through it: unified shell, unified budget
        ctx = ContextBuilder(ContextBudget.forWindow(model.capabilities.contextTokens), zone = zone)
        val (history, labels) = prepareHistory(opening)
        return LoopSession(opening, offer, allToolNames, guards, recorder, executor, history, labels, inbox).run()
    }

    /** State shared between model rounds and tool execution within a run; each suspend phase manages its own temporary amount. */
    internal inner class LoopSession(
        private val opening: LoopOpening,
        private val offer: ToolOffer,
        private val allToolNames: List<String>,
        private val guards: OperationGuards,
        private val recorder: ActionRecorder,
        private val executor: ActionExecutor,
        private val history: MutableList<Message>,
        private val labels: Map<String, String>,
        private val inbox: RunInbox?,
    ) {
        private val task = opening.task
        private var note = ""
        private var emptyNudged = false
        private var progressOnlyTurns = 0
        // Only after adjusting the tool can you have materials that can be verified; giving the user payment is the same as releasing the external action, and the answer needs to be verified separately.
        private var acted = false
        private var paymentHandedOver = false
        // The user has answered the follow-up question and has not done anything else: At this time, he must submit his answer and be reminded once to do so (see [owedFollowUp])
        private var answered: String? = null
        private var followUpNudged = false
        private var resultReadNudged = false
        private var languageNudged = false
        // The reply that was missed into text when the tool was called was just returned once (see [LeakedToolCall]); it will be calculated again after adjusting the tool normally.
        private var leakNudged = false
        private fun facts() = ReviewFacts(acted, paymentHandedOver || recorder.outwardActs > 0, recorder.lastChangeMark?.let { !tools.readSince(it) } == true)
        // Each site on the web page only searches for knowledge once by domain name when entering for the first time.
        private val visitedSites = mutableSetOf<String>()

        // Where is the task at the moment (App, site...); it is given by the capability side according to the result of each call
        private var place: Place? = null
        private var stuck = StuckState()
        private var lastProgressVersion = guards.progressVersion
        private fun stuckAdvice(verdicts: List<GuardVerdict>, typed: String?): String? {
            val version = guards.progressVersion
            val (next, advice) = StuckAdvice.next(stuck, StuckInput(verdicts, typed, place?.name, version != lastProgressVersion))
            lastProgressVersion = version
            stuck = next
            return advice
        }
        private val track = StepTrack()
        private val eachLoop = EachLoopDetector()
        /** Run-wide repetition guard (R23), across single steps and do_steps sub-steps. */
        private val repeatLoop = RepeatLoopDetector()
        private val progress = TaskProgressTracker(::now, ::emit)
        private var firstToolStep: Int? = null
        private val newData = NewDataTracker()
        private var intent: IntentGate.Intent? = null
        private var intentAssessed = false
        // It is only judged once per run; when it cannot be judged (the call fails, the reply is not one of the three words), it is null, and the main model makes its own decision.
        private suspend fun assessIntent(): IntentGate.Intent? {
            intentAssessed = true
            // Only the screen is sent, no words are spoken: there is no words to judge, and the rules of guessing the intention of the screen are handed over to the main model.
            val result = if (opening.screen != null && opening.screen.words.isEmpty()) null else intentGate?.assess(task, opening.priorTurns)
            emit(RunEvent.State(now(), "intent_gate", result?.name ?: "unavailable"))
            return result
        }
        private fun acceptProgress(parsed: CompletionPlanBlock.Extracted, step: Int) = progress.acceptParsed(parsed, step)

        suspend fun run(): TaskState {
            replayOpening()
            for (step in 1..maxSteps) {
                val end = runStep(step)
                if (end != null) return end
            }
            appendSteers(history, inbox)
            offer.refresh()
            return finalTurn(task, history, offer.current, maxSteps + 1, labels, place, recorder, facts(), inbox, progress)
        }

        private suspend fun replayOpening() {
            // Before calling the model for the first time: if there is a suitable route, follow it without adjusting the model; return the model when it is finished or if it does not match.
            // How to only memorize routes and save them on your mobile phone: no playback of tasks using the web page for roll call
            if (flags.replay && replay != null && !task.trimStart().startsWith(WEB_CHANNEL_PREFIX)) {
                val reviewRoute = provenance.origin == RunOrigin.Ui && intentGate != null && routeMatcher?.candidates(task)?.isNotEmpty() == true
                if (reviewRoute) intent = assessIntent()
                if (!reviewRoute || intent == IntentGate.Intent.Read || intent == IntentGate.Intent.Act) {
                    replay.run(task, history, executor, ctx, track)?.let { place = it; acted = true }
                }
            }
        }

        private suspend fun runStep(step: Int): TaskState? {
            appendSteers(history, inbox)
            if (maxSteps != Int.MAX_VALUE) TurnPolicy.beforeStep(TurnSnapshot(step, maxSteps))?.let { history += ctx.notice(it.source, it.text) }
            appendRuntimeState(history, place, labels, step, progress.pending(step, afterFirstTool = firstToolStep == step - 1))
            _state.value = TaskState.Running(step, note, progress = progress.state(step))
            offer.refresh()
            var asked = now()
            tools.manualControl?.awaitAutomatic()
            val controlVersion = tools.manualControl?.version
            val routed = try {
                routedOrRedirect(inbox, history, offer.current, track, step, { asked = it }, previewFor(step))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return StopRules.modelFailed(e)
            }
            if (routed == null) {
                keepInterrupted(history, inbox, step)
                return null
            }
            tools.manualControl?.awaitAutomatic()
            if (controlVersion != tools.manualControl?.version) {
                history += ctx.notice("manual_control", "The screen changed. Read the current screen and reconsider the next step; the earlier proposed action was not executed.")
                return null
            }
            var (reply, used) = routed
            val proposed = reply.parts.firstActionCall()
            if (provenance.origin == RunOrigin.Ui && intentGate != null && proposed != null &&
                tools.verb(proposed.name).let { it !in DISCUSSION_LOOKUP_VERBS && it !in MEMORY_WRITE_VERBS }) {
                if (!intentAssessed) intent = assessIntent()
                if (intent == IntentGate.Intent.Discuss) {
                    // The proposed call has not yet been written into the history and has not been executed; ask again, only giving a chance for a direct answer.
                    val discussion = history + ctx.notice("conversation_intent",
                        "The user is discussing or reviewing this time. Answer this question directly, without reading or operating apps, websites or other outside content.")
                    val direct = try { caller.askRouted(discussion, emptyList(), step, onText = previewFor(step)) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { return StopRules.modelFailed(e) }
                    reply = direct.first
                    used = direct.second
                }
            }
            val rawText = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }.trim()
            val parsed = CompletionPlanBlock.extract(rawText)
            parsed.stage?.let { stages?.reported(it) }
            acceptProgress(parsed, step)
            val text = parsed.text
            val cleanParts = cleanReplyParts(reply.parts, text)
            history += Message(Role.Assistant, cleanParts, Author.MAX).also { caller.noteReply(it, used, reply.usage) }
            val calls = ReplyCalls(reply.parts) { acceptProgress(it, step) }
            note = text.ifEmpty { calls.action?.name ?: note }
            val tool = calls.action?.name
            val reason = calls.action?.let { tools.callReason(it.name, parseArgs(it.argsJson)) }
            val retryWaitMs = caller.lastRetryWaitMs
            val repliedAtMs = now()
            val latencyMs = repliedAtMs - asked - retryWaitMs
            // The words written with the call are progress instructions. The real-time line on the interface uses it first.
            val narration = text.takeIf { !calls.isEmpty && it.isNotEmpty() }
            _state.value = TaskState.Running(step, note, tool, progress = progress.state(step), reason = reason, narration = narration,
                preview = text.takeIf { streamReplies && calls.isEmpty && it.isNotEmpty() })
            // The reply with the call will be recorded after the execution is completed: it depends on whether the port reports a password box.
            fun recordReply(argsJson: String?) = emit(RunEvent.ModelReply(
                now(), step, RunEvent.clip(Redactor.text(text)), tool, argsJson,
                reply.usage?.inputTokens, reply.usage?.outputTokens,
                reply.usage?.takeIf { it.cacheReported }?.cachedInputTokens, latencyMs,
                if (caller.recordRoles) used.name else null, if (caller.recordRoles) caller.roleOf(used) else null, retryWaitMs = retryWaitMs,
                group = caller.groupOf(used),
                repliedAtMs = repliedAtMs,
            ))

            val first = calls.action
            return if (first == null) {
                handleAnswer(step, calls, text, reply.stopReason, ::recordReply)
            } else {
                handleTool(step, calls, first, reason, narration, ::recordReply)
            }
        }

        /** Replies without calls: progress notes, final answers, and checks before submission. */
        private suspend fun handleAnswer(
            step: Int,
            calls: ReplyCalls,
            text: String,
            stopReason: StopReason,
            recordReply: (String?) -> Unit,
        ): TaskState? {
            if (!calls.isEmpty) {
                recordReply(null)
                history += calls.results()
                if (++progressOnlyTurns >= 3) return StopRules.noAnswer()
                return null
            }
            track.after(null, ok = false, guard = false, changed = null, recovery = false, app = null)
            recordReply(null)
            // When the model gives the final answer, it first accepts comments from users on the way, and then decides whether to hand over the answer.
            if (keepFinished(history, inbox)) return null
            // Empty replies and half-sentences cut off by the output limit are not answers: remind me once, and it will be over if you do this again
            if (text.isEmpty() || stopReason == StopReason.MaxTokens) {
                val n = TurnPolicy.afterEmpty(emptyNudged, truncated = text.isNotEmpty()) ?: return StopRules.noAnswer()
                emptyNudged = true
                history += ctx.notice(n.source, n.text)
                return null
            }
            emptyNudged = false
            // The tool call is leaked as text (the server does not parse it into a call): This is not an answer. Return once and call again through the tool interface;
            // It ends immediately after another leak, and the original mark is not handed over to the user.
            val leaked = LeakedToolCall.find(text, allToolNames)
            if (leaked != null) {
                if (leakNudged) return StopRules.toolCallAsText()
                leakNudged = true
                emit(RunEvent.State(now(), "tool_call_as_text", RunEvent.clip(leaked)))
                TurnPolicy.leakedToolCall(leaked).let { history += ctx.notice(it.source, it.text) }
                return null
            }
            // The user just agreed or answered something but did nothing afterwards: first remind him to do it or explain why he did not do it; then check as usual.
            val owed = owedFollowUp(answered).takeIf { !followUpNudged }
            if (owed != null) {
                followUpNudged = true
                TurnPolicy.followUp(owed).let { history += ctx.notice(it.source, it.text) }
                return null
            }
            val before = beforeAccept(text)
            if (before is BeforeAccept.Continue) {
                history += ctx.notice(Feedback["before_accept_source"], before.note)
                return null
            }
            val currentFacts = facts()
            if (!reviewFinalAnswer && currentFacts.unreadChange && !resultReadNudged) {
                resultReadNudged = true
                history += ctx.notice("operation_result", "The result of the last action has not been read yet. Look at the current screen first to confirm the actual state, then answer; if it cannot be read, say so plainly.")
                return null
            }
            // The text of the answer is not in the language of the user's latest sentence: return it to rewrite the entire paragraph; after rewriting, you still do not hand it over in the same way.
            if (!languageNudged) {
                val mismatch = ReplyLanguage.mismatch(latestWords, text)
                if (mismatch != null) {
                    languageNudged = true
                    TurnPolicy.language(mismatch).let { history += ctx.notice(it.source, it.text) }
                    return null
                }
            }
            // The reply without a call is the final answer; the product path only organizes the source.
            val result = conclude(task, text, step, currentFacts, history)
            if (result != null) {
                // There are also interjections before handing over (coming when checking and sorting out the sources): Don’t finish it, take it with you and continue working on it; if not, close the inbox, and the next words will be the next thing.
                if (inbox?.closeUnlessSteered() == false) { keepFinished(history, inbox); return null }
                return result
            }
            return null
        }

        /** Replies with calls: batch steps, confirmation levels, single-step execution and final judgment after execution. */
        private suspend fun handleTool(
            step: Int,
            calls: ReplyCalls,
            first: Part.ToolCall,
            reason: String?,
            narration: String?,
            recordReply: (String?) -> Unit,
        ): TaskState? {
            emptyNudged = false
            leakNudged = false
            progressOnlyTurns = 0
            acted = true
            if (firstToolStep == null) firstToolStep = step
            // After the answer, he did something else: that answer has a sequel.
            answered = null

            if (stages != null && tools.verb(first.name) !in setOf(Verb.AskUser, Verb.RequestConfirmation, Verb.HandToUser)) {
                stages.planIfNeeded(latestWords, intentJudge ?: model)
            }
            trace?.toolStarted(step, first.name, first.id, now())
            val args = parseArgs(first.argsJson)

            // The step that the user just agreed to must be done separately: steps in the batch do not have consent, and if they are mixed in, they will be blocked by the level. The consent may also be used or invalidated by other steps.
            if (((flags.batchSteps && first.name == DO_STEPS_TOOL) || tools.composite(first.name)) && confirmations?.hasGrant == true) {
                val content = fail("approved_step_first", APPROVED_STEP_FIRST).content
                history += calls.results(Part.ToolResult(first.id, content.toString(), isError = true))
                recordReply(if (first.name == DO_STEPS_TOOL) BatchRunner.redactArgs(first.argsJson) else Redactor.args(tools.verb(first.name), first.argsJson, secretField = true))
                recorder.result(step, first.name, tools.verb(first.name), content, JsonObject(emptyMap()), null, null, 0, "model", first.id)
                track.after(tools.verb(first.name), ok = false, guard = false, changed = null, recovery = false, app = null)
                return null
            }
            if (flags.batchSteps && first.name == DO_STEPS_TOOL) {
                val end = batch(first, calls, history, offer.current, guards, executor, track, eachLoop, repeatLoop, step, note, first.name, reason, narration, recordReply = recordReply,
                    app = { place = it }, steerWaiting = { inbox?.hasSteers() == true },
                    noteVerdicts = { s, sub, v ->
                        // Just like single steps, stuck reminders and repeated input of the same paragraph will be counted.
                        val typed = StuckAdvice.typedText(tools.verb(s.tool), parseArgs(s.argsJson), sub?.content)
                        val stuck = stuckAdvice(v, typed)
                        // R23: a nudge becomes advice in the batch result. A per-step guard that
                        // is already tracking the call owns its reminder and stop, so the
                        // run-wide count is dropped and the guard's specific message is kept.
                        val subArgs = parseArgs(s.argsJson)
                        val subScreen = sub?.let { screenKeyOf(it.screenElements, it.place?.name) }
                        val repeat = when {
                            sub == null -> null
                            v.isNotEmpty() -> {
                                if (sub.changed == true) repeatLoop.moved() else repeatLoop.forget(s.tool, subArgs, subScreen)
                                null
                            }
                            else -> repeatLoop.visit(s.tool, subArgs, subScreen, sub.changed, sub.content["ok"] != JsonPrimitive(true))
                        }
                        val loop = (repeat as? RepeatLoopDetector.Effect.Nudge)?.text
                        listOfNotNull(stuck, loop).joinToString(" ").ifEmpty { null }
                    })
                if (end != null) return end
                repeatLoop.stoppedTool?.let { return StopRules.repeatLoop(it, repeatLoop.stoppedRepeats) }
                if (progress.plan.complete) return finalTurn(task, history, offer.current, step + 1, labels, place, recorder, facts(), inbox, progress, Closeout.Completed)
                return null
            }

            val verb = tools.verb(first.name)
            val offScreen = tools.offScreen(first.name)
            val running = TaskState.Running(step, note, first.name, progress = progress.state(step), reason = reason, narration = narration)
            gateState = running
            var advice: String? = null
            var waitsForUser = false
            val action = executor.run(first, Origin.Model(step), object : FollowUp {
                override suspend fun resolve(exec: ToolExecution): ToolExecution? {
                    var e = exec
                    (e.outcome as? Outcome.Confirm)?.let { e = user.confirm(it, step, running) }
                    // If you need to wait for the user's response (questioning, taking over): write down the reply before waiting, cancel the task while waiting, and keep it in the running record.
                    waitsForUser = e.outcome is Outcome.Input || e.outcome is Outcome.Takeover
                    if (waitsForUser) recordReply(Redactor.args(tools.verb(first.name), first.argsJson, secretField = true))
                    // The answer to the question (or timeout) is the tool result of this call, and the call is paired with the result.
                    (e.outcome as? Outcome.Input)?.let { o ->
                        e = user.input(o, running)
                        if (e.content["ok"] == JsonPrimitive(true)) answered = o.prompt
                    }
                    // When it is handed back, the outcome of the handover is the result of the tool called this time; canceling the task ends here
                    (e.outcome as? Outcome.Takeover)?.let { e = user.takeover(it, running) ?: return null }
                    return e
                }

                override suspend fun present(exec: ToolExecution, verdicts: List<GuardVerdict>): Presented {
                    val e = exec
                    val a = stuckAdvice(verdicts, StuckAdvice.typedText(verb, args, e.content))
                    advice = a
                    val content = if (verdicts.isEmpty() && advice == null) e.content
                    else JsonObject(e.content +
                        (if (verdicts.isEmpty()) emptyMap() else mapOf("guard" to JsonArray(verdicts.map { it.toJson() }))) +
                        (advice?.let { mapOf("advice" to JsonPrimitive(it)) } ?: emptyMap()))
                    val isError = (e.content["ok"] as? JsonPrimitive)?.booleanOrNull == false
                    history += calls.results(Part.ToolResult(first.id, ScreenElementTable.text(content, flags.tablesAtBirth && !isError), isError, e.observations.map { it.tag }))
                    // Only when the port clearly says "not a password box" will the original text be recorded.
                    val secret = (e.content["secret"] as? JsonPrimitive)?.booleanOrNull != false
                    if (!waitsForUser) recordReply(Redactor.args(tools.verb(first.name), first.argsJson, secret))
                    return Presented(e, content)
                }

                override fun refused(content: JsonObject) {
                    history += calls.results(Part.ToolResult(first.id, content.toString(), isError = true))
                    recordReply(Redactor.args(tools.verb(first.name), first.argsJson, secretField = true))
                }

                // The step that is not on the screen and needs to be asked (the root command that will change things): Use the same confirmation card as the payment to ask on the spot. The declaration is the step itself.
                override suspend fun approve(request: ConfirmationRequest): ToolExecution =
                    user.confirm(Outcome.Confirm(request, request.app), step, running)
            })
            val ran = when (action) {
                is ActionOutcome.Cancelled -> return TaskState.Cancelled
                is ActionOutcome.Refused -> {
                    guards.stop?.let {
                        recordReply(Redactor.args(tools.verb(first.name), first.argsJson, secretField = true))
                        return StopRules.guard(it)
                    }
                    // The application permission denial has been handed over to the model as a tool result by the execution portal: the task is not ended, and the model is allowed to change routes or explain to the user.
                    if (AppAccessDenied.isAppAccessCode(action.code) || action.code == com.hmx.assistant.core.run.ManualControl.CHANGED) {
                        track.after(tools.verb(first.name), ok = false, guard = false, changed = null, recovery = false, app = null)
                        return null
                    }
                    // The model's single step will only be stopped by the guard, blocked by the confirmation level, or not done due to the effect on MAX; other rejections indicate that the execution entrance does not match here.
                    check(action.hit != null || action.code == Refusals.OWN_APP) { "unexpected refusal ${action.code} for ${first.name}" }
                    // Stopped by the confirmation level: it will not be counted as a failed circuit breaker, and will be handed over to the model to go through the confirmation process.
                    track.after(tools.verb(first.name), ok = false, guard = action.before.isNotEmpty(), changed = null, recovery = false, app = null)
                    return null
                }
                is ActionOutcome.Ran -> action
            }
            val exec = ran.exec
            val noNewData = newData.after(verb, exec)
            if (noNewData) emit(RunEvent.State(now(), "no_new_data", NewDataTracker.LIMIT.toString()))
            if (verb == Verb.HandToUser && (args["reason"] as? JsonPrimitive)?.contentOrNull == PAYMENT) paymentHandedOver = true
            val isError = (exec.content["ok"] as? JsonPrimitive)?.booleanOrNull == false
            noteResultEvents(verb, exec.content)
            exec.place?.let { place = it }
            track.after(tools.verb(first.name), !isError, ran.verdicts.isNotEmpty() || advice != null, exec.changed, false, exec.place?.name)
            if (eachLoop.feed(verb, !isError)) {
                history += ctx.notice(EACH_LOOP_SOURCE, Feedback.format("loop.repeating_items", "count" to EachLoopDetector.REPEATS))
                track.markRecovery()
            }
            val picture = ran.picture
            val shotId = ran.shotId
            if (picture != null && shotId != null) {
                record { sink.media(shotId, picture) }
                media.getOrPut(step) { mutableListOf() } += shotId
                emit(RunEvent.Media(now(), shotId, step, RunEvent.placeLabel(place)))
            }

            val stopNow = guards.stop ?: executor.offScreenStop
            val end = StopRules.afterAction(exec.outcome, stopNow)
            if (end != null) {
                // When the model said it couldn't be done (end_not_done), the user just added: Don't finish, just keep doing it with this sentence in mind; the guard will stop it and it will still end.
                if (stopNow == null && exec.outcome is Outcome.Failure && inbox?.closeUnlessSteered() == false) {
                    appendSteers(history, inbox)
                    return null
                }
                return end
            }
            // The run-wide detector runs after the per-tool guards. A guard that is already
            // tracking this call owns both the reminder and the stop: its message is more
            // specific (screen fingerprint, failure count, sandbox command). The detector is the
            // backstop for calls no guard watches, and drops its count when a guard takes over.
            val repeatScreen = screenKeyOf(exec.screenElements, exec.place?.name ?: place?.name)
            if (ran.verdicts.isEmpty()) {
                when (val repeat = repeatLoop.visit(first.name, args, repeatScreen, exec.changed, isError)) {
                    is RepeatLoopDetector.Effect.Nudge -> history += ctx.notice(REPEAT_LOOP_SOURCE, repeat.text)
                    is RepeatLoopDetector.Effect.Stop -> return StopRules.repeatLoop(repeat.tool, repeat.repeats)
                    RepeatLoopDetector.Effect.None -> Unit
                }
            } else if (exec.changed == true) {
                repeatLoop.moved()
            } else {
                repeatLoop.forget(first.name, args, repeatScreen)
            }

            if (exec.images.isNotEmpty()) {
                // The image file read is not a screen image and does not contain screenshotId
                history += Message(Role.User, listOf(Part.Text(NoticePolicy.imageNote(verb, offScreen))) +
                    exec.images.mapIndexed { i, img -> tools.modelImage(img, if (offScreen) null else exec.imageIds.getOrNull(i)) }, Author.MAX)
            }
            for (lookup in NoticePolicy.knowledgeAfter(verb, exec.place, !isError)) when (lookup) {
                is KnowledgeLookup.App -> injectKnowledge(history, knowledge?.byPackage(lookup.pkg), lookup.pkg)
                // The same knowledge will not be injected repeatedly
                is KnowledgeLookup.Site -> if (visitedSites.add(lookup.host)) injectKnowledge(history, knowledge?.byDomain(lookup.host), null)
            }
            if (progress.plan.complete) return finalTurn(task, history, offer.current, step + 1, labels, place, recorder, facts(), inbox, progress, Closeout.Completed)
            if (noNewData) return finalTurn(task, history, offer.current, step + 1, labels, place, recorder, facts(), inbox, progress, Closeout.NoNewData)
            return null
        }
    }

    companion object {
        const val STEER_MARKER = "<user_interjection>"
        const val DEFAULT_MAX_STEPS = 60
        /** Normal tasks do not have a fixed step cutoff; explicit step budgets are only used for evaluation and for subtasks with specified upper bounds. */
        const val UNLIMITED_STEPS = Int.MAX_VALUE
        /** Instructions for this step on the interface during verification. */
        const val VERIFYING_NOTE = "Verifying result"
        val APPROVED_STEP_FIRST: String get() = Feedback["approved_step_first"]
        /** In the answer, there are several points that are still not correct after returning once. The ending description starts like this (press [TaskState.Succeeded.unconfirmed] on the interface to mark them one by one). */
        const val UNCONFIRMED_NOTE = "Unconfirmed: "
        /** hand_to_user The reason given to the user for payment; payment is irreversible, please check the answer separately. */
        internal const val PAYMENT = "payment"
        /** Source tag for reminders to work on items one by one. */
        internal const val EACH_LOOP_SOURCE = "each loop"
        /** Source tag for the run-wide repetition reminder (R23). */
        internal const val REPEAT_LOOP_SOURCE = "repeat loop"
        const val DEFAULT_INPUT_TIMEOUT_MS = 15 * 60_000L
        /** Return the reminder in the tool results after takeover (click it to confirm the interface test). */
        val HANDBACK_NOTE: String get() = UserExchange.HANDBACK_NOTE

        /** The user clicked "I finished it myself". */
        val USER_FINISHED_NOTE: String get() = Feedback["user_finished_note"]
    }

    internal fun now() = clock()

    internal fun detail(s: String) = RunEvent.clip(Redactor.text(s))

    internal inline fun record(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // Recording failure does not affect the task
        }
    }

    internal fun emit(e: RunEvent) = record { sink.event(e) }

    internal fun ended(end: TaskState?): RunEvent.TaskEnded = when (end) {
        // Verified but not verified (including those marked as unconfirmed): recorded as unverified, which is the same as reviews and conversation records.
        is TaskState.Succeeded -> RunEvent.TaskEnded(now(), if (end.doubtful) "unverified" else "succeeded", Redactor.text(end.answer))
        is TaskState.Failed -> RunEvent.TaskEnded(now(), "failed", Redactor.text(end.reason), end.kind.name.lowercase())
        TaskState.Cancelled -> RunEvent.TaskEnded(now(), "cancelled", "已取消")
        else -> RunEvent.TaskEnded(now(), "error", "Task interrupted unexpectedly")
    }

    internal fun waitingEvent(s: TaskState): RunEvent.State = when (s) {
        is TaskState.Held -> RunEvent.State(now(), s.reason.code, detail(s.reason.why))
        else -> RunEvent.State(now(), s::class.simpleName.orEmpty(), "")
    }
}

/** The statement that the user named and visited the webpage (also added before the target when evaluating mandatory webpage channels). */
private const val WEB_CHANNEL_PREFIX = "用网页"
