package com.hmx.assistant.voicecall.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.hmx.assistant.R
import com.hmx.assistant.calls.CallRealtimeSession
import com.hmx.assistant.calls.CallVoiceProfile
import com.hmx.assistant.calls.CallVoiceProtocol
import com.hmx.assistant.calls.VolcRealtimeClient
import com.hmx.assistant.calls.VolcRealtimeConfig
import com.hmx.assistant.calls.VolcRealtimeCredentials
import com.hmx.assistant.calls.VolcRealtimeException
import com.hmx.assistant.core.agent.Turn as ChatTurn
import com.hmx.assistant.core.frontdesk.DeskPersona
import com.hmx.assistant.core.frontdesk.DeskPrompt
import com.hmx.assistant.core.frontdesk.DeskTaskPhase
import com.hmx.assistant.core.frontdesk.DeskToolSet
import com.hmx.assistant.core.frontdesk.DeskTools
import com.hmx.assistant.core.frontdesk.LlmBrain
import com.hmx.assistant.core.frontdesk.opening
import com.hmx.assistant.frontdesk.DeskRegistry
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.voice.cascade.CallUse
import com.hmx.assistant.voice.cascade.CascadeEngine
import com.hmx.assistant.voice.model.CallEngine
import com.hmx.assistant.voice.model.VoiceModelEnvironment
import com.hmx.assistant.voice.model.VoiceModelError
import com.hmx.assistant.voice.ui.MicDenial
import com.hmx.assistant.voicecall.AndroidVoiceCallAudio
import com.hmx.assistant.voicecall.EndReason
import com.hmx.assistant.voicecall.VoiceCallAudioRoute
import com.hmx.assistant.voicecall.VoiceCallFeed
import com.hmx.assistant.voicecall.ECHO_WINDOW_CAPACITY_CHARS
import com.hmx.assistant.voicecall.RingBuffer
import com.hmx.assistant.voicecall.VoiceCallRequest
import com.hmx.assistant.voicecall.VoiceCallSession
import com.hmx.assistant.voicecall.VOICECALL_IDLE_CUE
import com.hmx.assistant.voicecall.VoiceCallState
import com.hmx.assistant.voicecall.VoiceCallTranscript
import com.hmx.assistant.voicecall.VoiceDeskBridge
import com.hmx.assistant.voicecall.deskReportSpeech
import com.hmx.assistant.voicecall.typedDeskResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import android.graphics.Bitmap
import com.hmx.assistant.voicecall.VoiceCallTaskLink
import com.hmx.assistant.voicecall.VoiceCallConversation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive

/**
 * The objects held on the page side of a call are: conversation, whether there are tasks in the foreground ([busy]), hands-free, transcription, the conversation flow on the screen, and whether the page is displayed at the moment;
 * [screens] is a task session with a virtual screen (or web page) at the moment, and the task card displays "View Screen"; [frames] Press the task to give the real-time picture of that screen.
 */
@Stable
class VoiceCallHolder(
    val session: VoiceCallSession,
    val busy: StateFlow<Boolean>,
    val audioRoute: VoiceCallAudioRoute,
    val transcript: VoiceCallTranscript,
    val feed: VoiceCallFeed,
    val screens: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    val frames: (String) -> StateFlow<Bitmap?>? = { null },
    /** This ongoing conversation: call logs, jump back to chat, click on it. */
    val conversationId: String = "",
) {
    /** The number of this call (the one in the call record). */
    val callId: String get() = transcript.callId

    /** Which task is being viewed on the call page (task session number); hide it and then bring it back to continue viewing. */
    var watching by mutableStateOf<String?>(null)
}

/** What stage is the call page at this moment: access control (no call yet) or in call. */
sealed interface VoiceCallStage {
    data class Gate(val stage: VoiceCallGateStage) : VoiceCallStage
    data class InCall(val call: VoiceCallHolder) : VoiceCallStage
}

/**
 * Assembly and status control of the call page. All production dependencies are injected ([deps]); a call starts from [start]:
 * Lack of credentials/lack of permissions for advanced access control, the session will be created only after all the credentials are provided. The call follows the foreground of this session: the front-end tool for model adjustment is executed by [VoiceDeskBridge],
 * Always in the call coroutine field launch, not in the session event loop, etc.; the report of the background task is handed back to the call by the front desk.
 */
@Stable
class VoiceCallController(
    internal val deps: VoiceCallDeps,
    private val micGranted: () -> Boolean,
    private val micPermanentlyDenied: () -> Boolean,
    private val markMicDenied: () -> Unit,
) {
    var stage by mutableStateOf<VoiceCallStage?>(null)
        private set

    /** Put the call page to the top (return to it if it is in the page stack, push it in if it is not there); the host takes the navigation. */
    var showPage: () -> Unit = {}
    /** The call page leaves the page stack (back one page when it is at the top); the host picks up the navigation. */
    var hidePage: () -> Unit = {}

    /** If there is an unfinished call (retries including ongoing, connected, error, etc.): "Call in progress·Return to call" will be displayed at the top of other pages accordingly. */
    val live: VoiceCallHolder?
        get() = (stage as? VoiceCallStage.InCall)?.call?.takeIf { it.session.state.value !is VoiceCallState.Ended }

    @Volatile private var currentRealtime: CallRealtimeSession? = null
    private var callScope: CoroutineScope? = null

    /** After migration both entry points resolve the active model through this one controller. */
    private val realtime = VoiceModelEnvironment.get(deps.context).realtime
    private val cascade = CascadeEngine(deps.context)

    /** Standard calls (listen → think → speak) need no realtime model; their gate is the cascade's readiness. */
    private fun standard(): Boolean = realtime.migrated && cascade.engine(CallUse.InApp) == CallEngine.Standard

    /** The active realtime profile; legacy reads the profile store, migrated reads the catalog. */
    private fun activeProfile(): CallVoiceProfile? {
        if (!realtime.migrated) return deps.profile()
        val ref = realtime.current() ?: return null
        return runCatching { realtime.profile(ref) }.getOrNull()
    }

    private fun activeCredentials(profile: CallVoiceProfile): VolcRealtimeCredentials? =
        if (realtime.migrated) runCatching { realtime.credentials() }.getOrNull()
        else deps.credentials(profile.id)

    /** Dismantle the coroutine domain of the current call (change to a new one, put away the final call, when the host leaves); the session itself is already in the final state or the callee will end in the final state first. */
    private fun cancelCallScope() {
        callScope?.cancel()
        callScope = null
        currentRealtime = null
    }

    /** Entrance (handset button/capsule menu/direct opening extra): Active calls are only re-displayed, and final calls are replaced with a new one. */
    fun start() {
        val current = stage
        if (current is VoiceCallStage.InCall && current.call.session.state.value !is VoiceCallState.Ended) {
            showPage()
            return
        }
        if (standard()) {
            if (cascade.blocker(CallUse.InApp) != null) {
                stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedListenSpeak)
                return
            }
            when {
                micGranted() -> openCall()
                micPermanentlyDenied() -> stage = VoiceCallStage.Gate(VoiceCallGateStage.PermissionDenied)
                else -> stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedPermission)
            }
            return
        }
        val profile = activeProfile()
        if (profile == null) {
            stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedCredentials)
            return
        }
        // In-app calls only use the two-way real-time voice protocol: other protocols cannot enter and will not fail silently. The access control page explains and leads to configuration.
        if (profile.protocol != CallVoiceProtocol.VOLC_DUPLEX) {
            stage = VoiceCallStage.Gate(VoiceCallGateStage.UnsupportedProtocol)
            return
        }
        if (!profile.credentialsConfigured || activeCredentials(profile) == null) {
            stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedCredentials)
            return
        }
        when {
            micGranted() -> openCall()
            micPermanentlyDenied() -> stage = VoiceCallStage.Gate(VoiceCallGateStage.PermissionDenied)
            else -> stage = VoiceCallStage.Gate(VoiceCallGateStage.NeedPermission)
        }
    }

    /** The result of the system permission box: if it is given, open it directly; if it is not given and do not ask again, change to "Go to settings". */
    fun onPermissionResult(granted: Boolean) {
        if (granted) {
            openCall()
        } else {
            markMicDenied()
            stage = VoiceCallStage.Gate(
                if (micPermanentlyDenied()) VoiceCallGateStage.PermissionDenied else VoiceCallGateStage.NeedPermission,
            )
        }
    }

    /** Check again when you return to the front desk: open the permissions directly in the settings. */
    fun onResume() {
        val current = stage
        if (current is VoiceCallStage.Gate && (current.stage == VoiceCallGateStage.NeedPermission || current.stage == VoiceCallGateStage.PermissionDenied) && micGranted()) openCall()
    }

    /** Collapse: The call page exits the page stack. If the call is still alive, continue the call (front-end service keep-alive); if it fails and does not retry, it will end with Ended; if it has ended, it will be torn down directly. */
    fun collapse() {
        when (val current = stage) {
            is VoiceCallStage.Gate -> stage = null
            is VoiceCallStage.InCall -> {
                hidePage()
                when (current.call.session.state.value) {
                    is VoiceCallState.Ended -> {
                        stage = null
                        cancelCallScope()
                    }
                    is VoiceCallState.Failed -> {
                        // If it fails, it will be closed without retrying: the page will be torn down after the final state ends (only end will not close the page, the user has to click again)
                        current.call.session.end(EndReason.Hangup)
                        stage = null
                        cancelCallScope()
                    }
                    else -> Unit
                }
            }
            null -> Unit
        }
    }

    /**
     * Click the task card on the call page: the call continues, open the "Running Process" of that task on the call page, and return to the call page from there;
     * It has not started running yet (it is in the queue), and if it cannot find the running task, it will return to the session in which that task was opened.
     */
    fun openTask(taskId: String, phase: DeskTaskPhase) {
        val run = VoiceCallTaskLink.runFor(phase, deps.liveRun(taskId)) { deps.turns(taskId) }
        if (run == null) deps.openConversation(taskId) else deps.openRun(run)
    }

    /** The host is about to leave: the unfinished call is hung up, and the transcription is completed in close NonCancellable. */
    fun teardown() {
        val current = stage as? VoiceCallStage.InCall ?: return
        if (current.call.session.state.value !is VoiceCallState.Ended) current.call.session.end(EndReason.Hangup)
        stage = null
        cancelCallScope()
        // After the page is destroyed, the status collection is also gone: write it back here to tell the story. Wait for the conversation to end first (the last transcribed paragraph will be included in the aggregation first),
        // close is idempotent and NonCancellable, has been written without duplication, and has been written even if the domain is cancelled.
        val session = current.call.session
        val transcript = current.call.transcript
        // Must be hung on a scope that outlives the page: teardown is only triggered when the combination is destroyed, when deps.scope is being canceled,
        // There, the function body of launch will not be executed at all, and join will also be thrown away due to the cancellation of the parent scope close
        deps.appScope.launch {
            session.awaitFinished()
            transcript.close()
        }
    }

    private fun openCall() {
        cancelCallScope()
        val standard = standard()
        val profile = if (standard) null else activeProfile()
        if (!standard && (profile == null || profile.protocol != CallVoiceProtocol.VOLC_DUPLEX)) {
            stage = VoiceCallStage.Gate(VoiceCallGateStage.UnsupportedProtocol)
            return
        }
        // The call then initiates its session (receives its foreground session when parked in a task session); when there is no session, it takes one line, and the task and transcription are hung under it.
        val conversation = VoiceCallConversation.pick(deps.conversationId(), deps.deskParent, deps.newConversation)
        // Save while talking: write into the session after one round of talking (hang on the application-level scope, and finish writing even if the conversation page is gone)
        val transcript = VoiceCallTranscript(
            conversationId = { conversation },
            appendTurn = deps.appendTurn,
            writeScope = deps.appScope,
            recordCall = deps.recordCall,
        )
        val desk = deps.desks.desk(conversation)
        // The call page starts with a blank page each time and only contains this call; the entire conversation is on the chat page.
        val feed = VoiceCallFeed()
        val echoWindow = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(echoWindow)
        val executor = deps.desks.executor(conversation, gate)
        val bridge = VoiceDeskBridge(desk, executor, { currentRealtime }, ::deskReportSpeech, onSpoken = echoWindow::append)
        // The callback of the session needs to tell the session back (the typing result is shown): declare it first and build it below
        lateinit var session: VoiceCallSession
        val idleMinutes = VoiceModelEnvironment.get(deps.context).catalog.state.value.selections.idleMinutes
        val callScope = CoroutineScope(SupervisorJob(deps.scope.coroutineContext[kotlinx.coroutines.Job]) + Dispatchers.Default)
        this.callScope = callScope
        session = VoiceCallSession(
            scope = callScope,
            audio = AndroidVoiceCallAudio(deps.context),
            foregroundResumed = deps.foregroundResumed,
            connect = connect@{
                if (standard) {
                    return@connect try {
                        cascade.open(
                            CallUse.InApp,
                            DeskPrompt.user(spoken = true, persona = deps.persona()),
                            DeskTools.specs(DeskToolSet.User).map(LlmBrain::toolSpec),
                            language = null,
                            prior = deps.turns(conversation),
                            background = deps.desks.background(conversation),
                            meter = deps.meter(conversation),
                        ).also { currentRealtime = it }
                    } catch (e: VoiceModelError) {
                        throw VolcRealtimeException(VolcRealtimeException.Kind.AUTH)
                    }
                }
                val profile = profile!!
                val credentials = activeCredentials(profile)
                    ?: throw VolcRealtimeException(VolcRealtimeException.Kind.AUTH)
                // The real-time model does not have background notes for each round: put the task board and related memories into the description at the beginning (the memory is retrieved based on the most recent user's original words in this conversation),
                // Subsequent changes will be reported and read to it by the front desk.
                val board = deps.desks.background(conversation).opening(deps.turns(conversation)).orEmpty().take(MAX_OPENING_BOARD_CHARS)
                VolcRealtimeClient(endpoint = profile.endpoint).connect(
                    credentials,
                    VolcRealtimeConfig(
                        systemPrompt = board,
                        speaker = profile.speaker,
                        model = profile.model,
                        agentTools = true,
                        protocol = profile.protocol,
                        deskPersona = deps.persona(),
                    ),
                ).also { currentRealtime = it }
            },
            greeting = tr(R.string.voicecall_greeting),
            echoWindow = echoWindow,
            // How long does it take for the call to hang up without new content: The number of minutes set in "Call Mode", 0 means it will not hang up automatically.
            idleMs = idleMinutes.takeIf { it > 0 }?.let { it * 60_000L },
            idleCue = VOICECALL_IDLE_CUE,
            idleLine = tr(R.string.voicecall_idle_line),
            requestGate = gate,
            onDeskCall = { callId, name, args ->
                callScope.launch {
                    val result = bridge.onFunctionCall(callId, name, args)
                    startedTask(result)?.let(transcript::onTask)
                }
            },
            onTypedText = { text ->
                callScope.launch {
                    // Real-time conversations do not accept text: the typed words are sent as a task, and the result is said locally.
                    val result = bridge.dispatchTyped(text)
                    startedTask(result)?.let(transcript::onTask)
                    typedDeskResult(result).let {
                        transcript.onAssistant(it)
                        feed.onAssistant(it, isFinal = true)
                    }
                    session.onLocalReply()
                }
            },
            onUserTranscript = { text, isFinal ->
                feed.onUser(text, isFinal)
                if (isFinal) transcript.onUser(text)
            },
            onAssistantTranscript = { text, isFinal ->
                feed.onAssistant(text, isFinal)
                if (isFinal) transcript.onAssistant(text)
            },
            onAssistantDraft = feed::onAssistantDraft,
        )
        // The service refuses the second pass when there is already an active session: destroy the new session immediately to prevent it from occupying the audio
        val attached = runCatching { deps.attachService(session) }.getOrElse {
            session.end(EndReason.Hangup)
            return
        }
        if (!attached) {
            session.end(EndReason.Hangup)
            return
        }
        // When the call is alive, connect to the front desk; when it is over (the same goes for hiding the page), release it and take the chat page back, so subsequent reports will no longer fall into your pocket.
        callScope.launch(start = CoroutineStart.UNDISPATCHED) {
            bridge.attachWhileLive(session.state)
            // At this time, it has been changed to the next call and its conversation will not be affected.
            if (this@VoiceCallController.callScope === callScope) currentRealtime = null
        }
        // The task board at the front desk enters the conversation flow: each task has a card, and the progress is added to the steps; the progress of the task is also considered as new content in the call, and the timer is restarted after hanging up silently.
        callScope.launch {
            desk.active.collect {
                feed.onTasks(it)
                session.onActivity()
            }
        }
        val busy = desk.active
            .map { views -> views.any { it.state == DeskTaskPhase.Running || it.state == DeskTaskPhase.Queued } }
            .stateIn(callScope, SharingStarted.Eagerly, false)
        stage = VoiceCallStage.InCall(
            VoiceCallHolder(session, busy, VoiceCallAudioRoute(deps.context), transcript, feed, deps.screens, deps.frames, conversation),
        )
        showPage()
    }

    /** The starting or queued task number in the dispatch result; other results are null. */
    private fun startedTask(result: kotlinx.serialization.json.JsonObject): String? {
        val status = (result["status"] as? JsonPrimitive)?.content
        if (status != "started" && status != "queued") return null
        return (result["task_id"] as? JsonPrimitive)?.content
    }

    private companion object {
        /** The maximum number of words that can be placed in the task board and memory in the real-time session opening instructions (there is a limit to the total length of the instructions). */
        const val MAX_OPENING_BOARD_CHARS = 4_000
    }
}

/** The production dependencies of the call page are all functions, and the host (the layer where ChatScreen is located) is filled in according to the App container. */
class VoiceCallDeps(
    val context: android.content.Context,
    val scope: CoroutineScope,
    /** Application-level scope (longer-lived than the page): Use it as a finishing touch if the page still needs to be run after it is destroyed. */
    val appScope: CoroutineScope,
    val profile: () -> CallVoiceProfile,
    val credentials: (String) -> VolcRealtimeCredentials?,
    val foregroundResumed: StateFlow<Boolean>,
    /** The foreground of each session: the one that initiated the session after the call. */
    val desks: DeskRegistry,
    val conversationId: () -> String?,
    /** When no conversation is initiated (the chat page is a blank new conversation, opened directly from the capsule), a conversation is occupied, and the chat page also stops at this one; its number is returned. */
    val newConversation: () -> String,
    /** Which foreground session the task session dispatched by the foreground belongs to; if it is not a task session, it is null. */
    val deskParent: (String) -> String? = { null },
    /** A conversation has an existing turn, and the standard mode opens with the thinking model connected to the previous text. */
    val turns: (String) -> List<ChatTurn>,
    val appendTurn: suspend (String, ChatTurn) -> Unit,
    /** Record a call record for the session (one record when connected, and the end when hung up). */
    val recordCall: suspend (String, com.hmx.assistant.chat.ConversationCall) -> Unit = { _, _ -> },
    val attachService: (VoiceCallSession) -> Boolean,
    /** The personality (title and personality level) used by the front desk at the moment is taken once each time the call is connected. */
    val persona: () -> DeskPersona = { DeskPersona() },
    /** Open a session (click the task card to enter its session when the task is not running yet). */
    val openConversation: (String) -> Unit = {},
    /** Open the "running process" of a run on the call page; return from that page to return to the call page. */
    val openRun: (runId: String) -> Unit = {},
    /** The call record of a conversation ([com.hmx.assistant.chat.ConversationCall]) will be updated as soon as it is written. */
    val calls: (String) -> kotlinx.coroutines.flow.Flow<List<com.hmx.assistant.chat.ConversationCall>> = { kotlinx.coroutines.flow.flowOf(emptyList()) },
    /** Go to the beginning of the conversation and call in the chat page (click on one in the call history). */
    val openCallRecord: (conversationId: String, callId: String) -> Unit = { _, _ -> },
    /** This task (session number) is running at the moment; not running is null. */
    val liveRun: (String) -> String? = { null },
    /** There is now a virtual screen or web page task session. */
    val screens: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    /** The real-time screen view of this task (session number); the one that is not running is null. */
    val frames: (String) -> StateFlow<Bitmap?>? = { null },
    /** Conversation usage meter; Standard mode calls are counted against this conversation. */
    val meter: (String) -> com.hmx.assistant.core.model.usage.ConversationMeter? = { null },
)

/** Call controller: The host ([VoiceCallHost]) and the call page ([VoiceCallScreen] share this one and place it outside the navigation. */
@Composable
fun rememberVoiceCallController(deps: VoiceCallDeps): VoiceCallController {
    val context = LocalContext.current
    return remember(deps) {
        VoiceCallController(
            deps,
            micGranted = {
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            },
            micPermanentlyDenied = {
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED &&
                    MicDenial.Call.blocked(context)
            },
            markMicDenied = { MicDenial.Call.record(context, denied = true) },
        )
    }
}

/**
 * The host of the call (placed outside the navigation, always there): follow the changes of [openSignal] to start (or return to) the call; the three buttons of the access control, permission receipt,
 * I went back to the front desk to double check and everything was answered. The call page itself is a page in the page stack ([VoiceCallScreen]), [showPage]/[hidePage] to navigate.
 * The host does not sense whether the foreground service is present - keepaliveness is a matter of the service, here we only look at the session status.
 */
@Composable
fun VoiceCallHost(
    controller: VoiceCallController,
    openSignal: Int,
    onGoConfigure: (VoiceCallGateStage) -> Unit,
    showPage: () -> Unit,
    hidePage: () -> Unit,
) {
    val context = LocalContext.current
    SideEffect {
        controller.showPage = showPage
        controller.hidePage = hidePage
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        controller.onPermissionResult(granted)
    }
    LaunchedEffect(openSignal) { if (openSignal > 0) controller.start() }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { controller.onResume() }
    DisposableEffect(controller) { onDispose { controller.teardown() } }

    // The status of the call is advanced: the connection takes over the hands-free routing and records the call, the final state restores the routing and writes back the transcription and call records (NonCancellable within close
    val call = (controller.stage as? VoiceCallStage.InCall)?.call
    LaunchedEffect(call) {
        if (call == null) return@LaunchedEffect
        call.session.state.collect { state ->
            when (state) {
                is VoiceCallState.Active -> {
                    call.audioRoute.begin()
                    call.transcript.onConnected(state.startedAt)
                }
                is VoiceCallState.Failed -> call.audioRoute.end()
                is VoiceCallState.Ended -> {
                    call.audioRoute.end()
                    call.transcript.close(state.reason.wire)
                }
                else -> Unit
            }
        }
    }

    val gate = controller.stage as? VoiceCallStage.Gate ?: return
    VoiceCallGate(
        gate.stage,
        onRequestPermission = { permission.launch(Manifest.permission.RECORD_AUDIO) },
        onOpenSettings = {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        },
        onGoConfigure = {
            controller.collapse()
            onGoConfigure(gate.stage)
        },
        onCollapse = controller::collapse,
    )
}

/**
 * Call page in the page stack: only put this call. The return key and the collapse button on the upper left side all go back one page (the call continues, and there is a "Call in progress" message on the top of other pages);
 * Click on the task card to open "Run Process" and return here. When there is no call to put (the process is rebuilt, the call has been torn down), exit this page directly, [onGone] to continue the navigation.
 */
@Composable
fun VoiceCallScreen(controller: VoiceCallController, onGone: () -> Unit) {
    val call = (controller.stage as? VoiceCallStage.InCall)?.call
    if (call == null) {
        LaunchedEffect(Unit) { onGone() }
        return
    }
    BackHandler { controller.collapse() }
    val deps = controller.deps
    val calls by remember(call) { deps.calls(call.conversationId) }.collectAsState(emptyList())
    VoiceCallPage(
        call,
        onCollapse = controller::collapse,
        onOpenTask = { controller.openTask(it.taskId, it.phase) },
        calls = calls,
        onOpenRecord = { deps.openCallRecord(call.conversationId, it) },
    )
}
