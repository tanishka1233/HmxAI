package com.hmx.assistant.voicecall.ui

import androidx.compose.ui.test.assertCountEquals
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hmx.assistant.ChineseUi
import com.hmx.assistant.calls.CallRealtimeSession
import com.hmx.assistant.calls.VolcRealtimeEvent
import com.hmx.assistant.calls.VolcRealtimeException
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.voicecall.EndReason
import com.hmx.assistant.voicecall.VoiceCallAudio
import com.hmx.assistant.voicecall.VoiceCallAudioRoute
import com.hmx.assistant.voicecall.VoiceCallError
import com.hmx.assistant.voicecall.VoiceCallFeed
import com.hmx.assistant.voicecall.VoiceCallSession
import com.hmx.assistant.voicecall.VoiceCallState
import com.hmx.assistant.voicecall.VoiceCallTranscript
import com.hmx.assistant.voicecall.ECHO_WINDOW_CAPACITY_CHARS
import com.hmx.assistant.voicecall.RingBuffer
import com.hmx.assistant.voicecall.VoiceCallRequest
import com.hmx.assistant.voicecall.VoiceDeskBridge
import com.hmx.assistant.voicecall.typedDeskResult
import com.hmx.assistant.core.frontdesk.DeskLedger
import com.hmx.assistant.core.frontdesk.DeskReport
import com.hmx.assistant.core.frontdesk.DeskSink
import com.hmx.assistant.core.frontdesk.DeskTaskPhase
import com.hmx.assistant.core.frontdesk.DeskTaskPort
import com.hmx.assistant.core.frontdesk.DeskToolExecutor
import com.hmx.assistant.core.frontdesk.DispatchOutcome
import com.hmx.assistant.core.frontdesk.FrontDesk
import com.hmx.assistant.core.frontdesk.ReportPolicy
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Smoke on the call page: fake audio + fake real-time conversation injection (refer to the handwritten fake mode of VoiceHoldTest, without using real microphones and real services.
 * Chain: Connect → Listen (electrical waveform) → Play animation → Interrupt → Hang up → Retry → Upper limit; Permission denied → Go to settings; Lack of credentials → Go to configuration.
 */
@RunWith(AndroidJUnit4::class)
class VoiceCallPageTest {

    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var scope: CoroutineScope

    @Before fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After fun tearDown() {
        scope.cancel()
    }

    /** Fake audio equipment: full green channel, acquisition block fed by test, record the number of interruptions/starts and stops. */
    private class FakeAudio : VoiceCallAudio {
        override val micSilenced = MutableStateFlow(false)
        private val capture = Channel<ShortArray>(Channel.UNLIMITED)
        override val captureChunks: ReceiveChannel<ShortArray> get() = capture
        @Volatile override var onFocusLost: (() -> Unit)? = null
        @Volatile var interruptCount = 0
        @Volatile var focusAbandons = 0

        fun offerChunk(amplitude: Short = 500) {
            check(capture.trySend(ShortArray(320) { amplitude }).isSuccess)
        }

        override fun isTelephonyBusy() = false
        override fun requestCallAudio() = true
        override fun abandonCallAudio() { focusAbandons++ }
        override fun startCapture(inputSource: Int) = true
        override fun stopCapture() {}
        override fun startPlayback() = true
        override suspend fun writePlayback(pcm: ByteArray, byteCount: Int) {}
        override fun interruptPlayback() { interruptCount++ }
        override fun stopPlayback() {}
    }

    /** Fake live session: events are fed by the test; tool results are noted. */
    private class FakeRealtime : CallRealtimeSession {
        private val incoming = Channel<VolcRealtimeEvent>(Channel.UNLIMITED)
        override val events: Flow<VolcRealtimeEvent> = flow { for (event in incoming) emit(event) }
        val toolResults = mutableListOf<Pair<String, JsonObject>>()

        fun emit(event: VolcRealtimeEvent) { check(incoming.trySend(event).isSuccess) }
        override fun sendPcm16(bytes: ByteArray, byteCount: Int) = true
        override fun sendGreeting(text: String) = true
        override fun setMuted(muted: Boolean) = true
        override fun sendToolResult(callId: String, result: JsonObject): Boolean {
            toolResults += callId to result
            return true
        }
        override fun close() {}
    }

    /** Fake backend: The N dispatch order is opened tN, and the status is the flow with the same name in [flows]; note the cancellation. */
    private class FakePort(private val flows: Map<String, MutableStateFlow<TaskState>>) : DeskTaskPort {
        private var count = 0
        val cancelled = mutableListOf<String>()
        @Synchronized
        override fun dispatch(words: String, note: String, parentConversation: String): DispatchOutcome =
            DispatchOutcome.Started("t${++count}")
        override fun state(taskId: String): StateFlow<TaskState>? = flows[taskId]
        override fun queuePosition(taskId: String): Int? = null
        override fun steer(taskId: String, words: String) = true
        override fun answer(taskId: String, words: String) = true
        override fun cancel(taskId: String): Boolean { cancelled += taskId; return true }
    }

    /**
     * A fake call: True session connects to the fake device; [connect] determines the success or failure of the connection (can be multiple times, cooperate with retry).
     * The frontend, bridge, and dialogue flow are connected in the same way as production assembly (the backend is replaced by [FakePort]).
     * The connection starts as soon as the session is created. At this time, the variables in the test have not been assigned: [connect]. With this call as the receiver, connect your own [rt] without passing external variables.
     */
    private inner class Call(
        flows: Map<String, MutableStateFlow<TaskState>> = emptyMap(),
        connect: suspend Call.(Int) -> CallRealtimeSession,
        idleMs: Long? = 600_000L,
    ) {
        val audio = FakeAudio()
        val rt = FakeRealtime()
        val feed = VoiceCallFeed()
        val port = FakePort(flows)
        val transcript = VoiceCallTranscript(
            conversationId = { null },
            appendTurn = { _, _ -> },
        )
        private val ledger = DeskLedger()
        val desk = FrontDesk("conv-1", scope, port, ledger, ReportPolicy(System::currentTimeMillis), object : DeskSink {
            override suspend fun record(conversationId: String, report: DeskReport) {}
        })
        private val echoWindow = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        private val gate = VoiceCallRequest(echoWindow)
        private val executor = DeskToolExecutor(port, ledger, gate, System::currentTimeMillis, "conv-1") {
            desk.track(it.taskId, it.title)
        }
        private val bridge = VoiceDeskBridge(desk, executor, { rt }, { it.title }, echoWindow::append)
        val busy = desk.active.map { views -> views.any { it.state == DeskTaskPhase.Running || it.state == DeskTaskPhase.Queued } }
            .stateIn(scope, SharingStarted.Eagerly, false)
        lateinit var session: VoiceCallSession

        init {
            session = VoiceCallSession(
                scope = scope,
                audio = audio,
                foregroundResumed = MutableStateFlow(true),
                connect = { attempt -> connect(attempt) },
                greeting = "你好",
                echoWindow = echoWindow,
                requestGate = gate,
                onDeskCall = { callId, name, args -> scope.launch { bridge.onFunctionCall(callId, name, args) } },
                onTypedText = { text ->
                    scope.launch {
                        typedDeskResult(bridge.dispatchTyped(text)).let {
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
                idleMs = idleMs,
            )
            bridge.attach()
            scope.launch { desk.active.collect(feed::onTasks) }
        }
    }

    /**
     * Turn off the animation and then draw: when the dot matrix ball is on and the animation is on, every frame will be the next frame, and the interface test will never wait until it is idle (ComposeNotIdle);
     * After turning it off, the ball is drawn still according to the shape and level, and the shape testTag remains unchanged.
     */
    @androidx.compose.runtime.Composable
    private fun StillTheme(content: @androidx.compose.runtime.Composable () -> Unit) = MaxTheme(reduceMotion = true, content = content)

    private fun show(
        call: Call,
        onCollapse: () -> Unit = {},
        screens: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
        frames: (String) -> StateFlow<android.graphics.Bitmap?>? = { null },
        onOpenTask: (String) -> Unit = {},
        calls: List<com.hmx.assistant.chat.ConversationCall> = emptyList(),
        onOpenRecord: (String) -> Unit = {},
    ) {
        val audioRoute = VoiceCallAudioRoute(InstrumentationRegistry.getInstrumentation().targetContext)
        val holder = VoiceCallHolder(call.session, call.busy, audioRoute, call.transcript, call.feed, screens, frames)
        compose.setContent {
            StillTheme {
                VoiceCallPage(holder, onCollapse, { onOpenTask(it.taskId) }, calls, onOpenRecord)
            }
        }
    }

    private fun awaitState(session: VoiceCallSession, timeoutMs: Long = 5_000, pred: (VoiceCallState) -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (!pred(session.state.value) && SystemClock.uptimeMillis() < deadline) Thread.sleep(20)
        assertTrue("state is ${session.state.value}", pred(session.state.value))
    }

    private fun awaitValue(timeoutMs: Long = 5_000, pred: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (!pred() && SystemClock.uptimeMillis() < deadline) Thread.sleep(20)
        assertTrue(pred())
    }

    /** Wait for a text node to appear (the dialogue flows through the foreground → feed asynchronous update, direct assertion may be empty). */
    private fun awaitText(text: String, timeoutMs: Long = 5_000) {
        compose.waitUntil(timeoutMs) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    /** The shape of the ball is read from testTag (point ball no longer reads the English enumeration name to TalkBack). */
    private fun ballMode(): String? {
        for (mode in listOf("Web", "Globe", "Wave", "Orbits")) {
            if (compose.onAllNodesWithTag("voicecall-ball-" + mode).fetchSemanticsNodes().isNotEmpty()) return mode
        }
        return null
    }

    private fun awaitBall(mode: String) {
        compose.waitUntil(5_000) { ballMode() == mode }
        assertEquals(mode, ballMode())
    }

    /** On: Feed a quiet first block, wait until Active. */
    private fun reachActive(call: Call) {
        call.audio.offerChunk(amplitude = 100)
        awaitState(call.session) { it is VoiceCallState.Active }
    }

    private fun pcm(sample: Short, bytes: Int): ByteArray {
        val out = ByteArray(bytes)
        for (i in 0 until bytes / 2) {
            out[2 * i] = (sample.toInt() and 0xFF).toByte()
            out[2 * i + 1] = (sample.toInt() shr 8 and 0xFF).toByte()
        }
        return out
    }

    // ---------- Connect → Listen → Play animation → Interrupt → Hang up → Retry → Upper limit ----------

    @Test fun connectingShowsStatusAndWebBallThenActiveShowsClockAndGlobe() {
        val gate = kotlinx.coroutines.CompletableDeferred<CallRealtimeSession>()
        val call = Call(connect = { gate.await() })
        show(call)
        // Connecting: status word + Web shape ball; timing has not started yet
        compose.onNodeWithText("正在连接…").assertIsDisplayed()
        awaitBall("Web")

        // Service connected: Check microphone → Connected
        gate.complete(call.rt)
        reachActive(call)
        compose.onNodeWithText("在听你说").assertIsDisplayed()
        // The timing is in the hang-up button, and the semantics of the button are merged. Click the unmerged tree to find
        compose.onNodeWithTag("voicecall-clock", useUnmergedTree = true).assertTextEquals("0:00")
        awaitBall("Globe")
        call.session.end(EndReason.Hangup)
    }

    @Test fun micLevelSwitchesBallToWave() {
        val call = Call(connect = { rt })
        show(call)
        reachActive(call)
        awaitBall("Globe")
        // The user opens the mouth: the loud collection block comes in, the ball is replaced with Wave
        repeat(3) { call.audio.offerChunk(amplitude = 4_000) }
        awaitBall("Wave")
        call.session.end(EndReason.Hangup)
    }

    @Test fun cloudAudioDrivesSpeakerLevelAndWave() {
        val call = Call(connect = { rt })
        show(call)
        reachActive(call)
        awaitBall("Globe")
        // Assistant broadcast: The cloud audio enters the playback queue, the level rises, and the ball is replaced by Wave
        call.rt.emit(VolcRealtimeEvent.Audio(pcm(4_000, 4_800)))
        awaitBall("Wave")
        call.session.end(EndReason.Hangup)
    }

    @Test fun workingTaskShowsTaskCardAndStatusLines() {
        // The progress on the task card is based on the sentence that the task shows to others (narration), and the step remarks are not taken.
        val flow = MutableStateFlow<TaskState>(TaskState.Running(1, "open_app", narration = "正在打开设置"))
        val call = Call(mapOf("t1" to flow), connect = { rt })
        show(call)
        reachActive(call)
        // Typing service: First click on the keyboard to expand the input line, then directly dispatch the order after sending it, and the task card will come up
        compose.onNodeWithTag("voicecall-keyboard").performClick()
        compose.onNodeWithTag("voicecall-input").performTextInput("帮我开深色模式")
        compose.onNodeWithTag("voicecall-send").performClick()
        awaitText("正在打开设置")
        // Completed: The card ends with "Done"
        flow.value = TaskState.Succeeded("开好了")
        awaitText("Done")
        compose.onNodeWithTag("voicecall-input").assertTextEquals("")
        call.session.end(EndReason.Hangup)
    }

    @Test fun tappingATaskCardOpensItAndViewScreenShowsTheScreenOnTheCallPage() {
        val flow = MutableStateFlow<TaskState>(TaskState.Running(1, "open_app", narration = "正在打开设置"))
        val call = Call(mapOf("t1" to flow), connect = { rt })
        val screens = MutableStateFlow<Set<String>>(emptySet())
        val frame = MutableStateFlow<android.graphics.Bitmap?>(android.graphics.Bitmap.createBitmap(90, 160, android.graphics.Bitmap.Config.ARGB_8888))
        val opened = mutableListOf<String>()
        show(call, screens = screens, frames = { frame }, onOpenTask = { opened += it })
        reachActive(call)
        compose.onNodeWithTag("voicecall-keyboard").performClick()
        compose.onNodeWithTag("voicecall-input").performTextInput("帮我开深色模式")
        compose.onNodeWithTag("voicecall-send").performClick()
        awaitText("正在打开设置")
        // The screen has not been built yet: there is no "viewing the screen"; it will come out after the screen is built.
        compose.onAllNodesWithTag("voicecall-task-screen").assertCountEquals(0)
        val taskId = call.feed.items.value.filterIsInstance<com.hmx.assistant.voicecall.VoiceCallFeedItem.Task>().single().taskId
        screens.value = setOf(taskId)
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("voicecall-task-screen").fetchSemanticsNodes().isNotEmpty() }
        // Click "View Screen": the screen appears on the call page without leaving the call; × Close
        compose.onNodeWithTag("voicecall-task-screen").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("voicecall-screen-panel").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(opened.isEmpty())
        compose.onNodeWithTag("voicecall-screen-close").performClick()
        compose.onAllNodesWithTag("voicecall-screen-panel").assertCountEquals(0)
        // Click the card: Give it to the host to open that task
        compose.onNodeWithTag("voicecall-task").performClick()
        assertEquals(listOf(taskId), opened)
        // Once completed, the "View Screen" message will no longer be displayed.
        flow.value = TaskState.Succeeded("开好了")
        awaitText("Done")
        compose.onAllNodesWithTag("voicecall-task-screen").assertCountEquals(0)
        call.session.end(EndReason.Hangup)
    }

    @Test fun bargeInInterruptsPlaybackButNeverCancelsTheRunningTask() {
        // The progress on the task card is based on the sentence that the task shows to others (narration), and the step remarks are not taken.
        val flow = MutableStateFlow<TaskState>(TaskState.Running(1, "open_app", narration = "正在打开设置"))
        val call = Call(mapOf("t1" to flow), connect = { rt })
        show(call)
        reachActive(call)
        compose.onNodeWithTag("voicecall-keyboard").performClick()
        compose.onNodeWithTag("voicecall-input").performTextInput("帮我开深色模式")
        compose.onNodeWithTag("voicecall-send").performClick()
        awaitText("正在打开设置")
        // The user opens his mouth to interrupt: only the playback is stopped, and the background tasks continue to run as usual.
        call.rt.emit(VolcRealtimeEvent.UserSpeaking)
        awaitValue { call.audio.interruptCount == 1 }
        assertTrue(call.port.cancelled.isEmpty())
        assertTrue(flow.value is TaskState.Running)
        compose.onAllNodesWithText("正在打开设置").fetchSemanticsNodes().isNotEmpty().let(::assertTrue)
        call.session.end(EndReason.Hangup)
    }

    @Test fun hangupShowsEndedCopy() {
        val call = Call(connect = { rt })
        show(call)
        reachActive(call)
        compose.onNodeWithTag("voicecall-hangup").performClick()
        compose.onNodeWithText("The call has ended").assertIsDisplayed()
        assertTrue(call.session.state.value is VoiceCallState.Ended)
        assertEquals(1, call.audio.focusAbandons)
    }

    @Test fun failureShowsErrorCopyAndRetryRerunsTheFlow() {
        val attempts = AtomicInteger(0)
        val call = Call(connect = {
            if (attempts.incrementAndGet() == 1) throw VolcRealtimeException(VolcRealtimeException.Kind.TIMEOUT) else rt
        })
        show(call)
        // First failure: error copy (top bar status + one error card each) + retry on the spot
        awaitText("连接超时，再试一次")
        compose.onNodeWithTag("voicecall-retry").performClick()
        reachActive(call)
        compose.onNodeWithText("在听你说").assertIsDisplayed()
        assertEquals(2, attempts.get())
        call.session.end(EndReason.Hangup)
    }

    @Test fun aQuietCallEndsWithItsOwnCopy() {
        val call = Call(connect = { rt }, idleMs = 300L)
        show(call)
        reachActive(call)
        awaitState(call.session) { it == VoiceCallState.Ended(EndReason.Idle, idleMinutes = 1) }
        compose.onNodeWithText("1 分钟没有动静，通话已结束", substring = true).assertIsDisplayed()
    }

    @Test fun collapseInvokesCallback() {
        val collapses = AtomicInteger(0)
        val call = Call(connect = { rt })
        show(call, onCollapse = { collapses.incrementAndGet() })
        reachActive(call)
        compose.onNodeWithTag("voicecall-collapse").performClick()
        assertEquals(1, collapses.get())
        call.session.end(EndReason.Hangup)
    }

    @Test fun theLastCallLinkJumpsToItAndThePageHasNoMenu() {
        val picked = mutableListOf<String>()
        val earlier = com.hmx.assistant.chat.ConversationCall("old", 1_000L, 61_000L, spoke = true)
        val call = Call(connect = { rt })
        show(call, calls = listOf(earlier), onOpenRecord = { picked += it })
        reachActive(call)
        compose.onNodeWithTag("voicecall-last-call").performClick()
        assertEquals(listOf("old"), picked)
        // Call history and call settings can be accessed from the ⋯ in the upper right corner of the chat page. The call page will no longer display ⋯
        compose.onNodeWithTag("voicecall-more").assertDoesNotExist()
        call.session.end(EndReason.Hangup)
    }

    // ---------- Permissions/Credentials Gate ----------

    @Test fun permissionGateRequestsThenPointsToSettings() {
        val requests = AtomicInteger(0)
        val settings = AtomicInteger(0)
        var stage by mutableStateOf(VoiceCallGateStage.NeedPermission)
        compose.setContent {
            StillTheme {
                VoiceCallGate(
                    stage,
                    onRequestPermission = { requests.incrementAndGet() },
                    onOpenSettings = { settings.incrementAndGet() },
                    onGoConfigure = {},
                    onCollapse = {},
                )
            }
        }
        compose.onNodeWithText("语音通话要用麦克风").assertIsDisplayed()
        compose.onNodeWithText("允许麦克风").performClick()
        assertEquals(1, requests.get())
        // User rejected: redirect to system settings
        stage = VoiceCallGateStage.PermissionDenied
        compose.onNodeWithText("去设置").performClick()
        assertEquals(1, settings.get())
    }

    @Test fun credentialsGatePointsToSetup() {
        val setups = AtomicInteger(0)
        compose.setContent {
            StillTheme {
                VoiceCallGate(
                    VoiceCallGateStage.NeedCredentials,
                    onRequestPermission = {},
                    onOpenSettings = {},
                    onGoConfigure = { setups.incrementAndGet() },
                    onCollapse = {},
                )
            }
        }
        compose.onNodeWithText("先配置实时语音").assertIsDisplayed()
        compose.onNodeWithText("去配置").performClick()
        assertEquals(1, setups.get())
    }

    @Test fun unsupportedProtocolGateExplainsAndPointsToSetup() {
        val setups = AtomicInteger(0)
        compose.setContent {
            StillTheme {
                VoiceCallGate(
                    VoiceCallGateStage.UnsupportedProtocol,
                    onRequestPermission = {},
                    onOpenSettings = {},
                    onGoConfigure = { setups.incrementAndGet() },
                    onCollapse = {},
                )
            }
        }
        compose.onNodeWithText("语音通话需要兼容的配置").assertIsDisplayed()
        compose.onNodeWithText("去配置").performClick()
        assertEquals(1, setups.get())
    }
}
