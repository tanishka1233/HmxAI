package com.hmx.assistant.voice.ui

import android.Manifest
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hmx.assistant.ChineseUi
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.voice.SpeechEngineSpec
import com.hmx.assistant.voice.SpeechEvent
import com.hmx.assistant.voice.SpeechSession
import com.hmx.assistant.voice.VoiceSource
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import com.hmx.assistant.voice.SpeechFailure
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.hmx.assistant.chat.ui.Composer
import com.hmx.assistant.chat.ui.ComposerMode

/** Press and hold in the dialogue input field to speak: long press the input box to pop up the "Listening" card, release it and the words will be connected to the input box; slide up to cancel and fill in nothing. Use a fake voice source, no microphone. */
@RunWith(AndroidJUnit4::class)
class VoiceHoldTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    /** Fake session: Events are fed by the test; record the number of releases and cancellations. */
    private class FakeSession : SpeechSession {
        val out = Channel<SpeechEvent>(Channel.UNLIMITED)
        override val events: Flow<SpeechEvent> = out.receiveAsFlow()
        override val live = true
        @Volatile var released = 0
        @Volatile var cancelled = 0
        override fun release() { released++ }
        override fun cancel() { cancelled++; out.close() }
    }

    private class FakeVoice : VoiceSource {
        val sessions = mutableListOf<FakeSession>()
        override fun spec(): SpeechEngineSpec = SpeechEngineSpec.System(onDevice = true)
        override fun start(language: String?): SpeechSession = FakeSession().also { sessions += it }
    }

    /** Fake source of engine unavailability (system identification not responding); no one should have started the session. */
    private class UnavailableVoice : VoiceSource {
        override fun spec(): SpeechEngineSpec = SpeechEngineSpec.Unavailable(SpeechEngineSpec.Why.SystemNoResponse)
        override fun start(language: String?): SpeechSession = error("不可用的引擎不该起会话")
    }

    private val voice = FakeVoice()

    @Before fun grantMic() {
        val inst = InstrumentationRegistry.getInstrumentation()
        inst.uiAutomation.grantRuntimePermission(inst.targetContext.packageName, Manifest.permission.RECORD_AUDIO)
    }

    /** The word "Release Send"; [composer] is only available when sendVoice = true. */
    private val voiceSent = mutableListOf<String>()

    private fun composer(text: String = "", sendVoice: Boolean = false, source: VoiceSource = voice) = compose.setContent {
        MaxTheme {
            var t by remember { mutableStateOf(text) }
            Box(Modifier.fillMaxSize()) {
                Composer(
                    Modifier, t, { t = it }, ComposerMode.Idle, hasHistory = false, onSend = {}, onStop = {},
                    voice = source,
                    onVoiceText = { t = com.hmx.assistant.voice.HoldToTalk.join(t, it) },
                    onVoiceSend = if (sendVoice) ({ voiceSent += com.hmx.assistant.voice.HoldToTalk.join(t, it); t = "" }) else null,
                )
            }
        }
    }

    private fun waitTag(tag: String) = compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }
    private fun waitNoTag(tag: String) = compose.waitUntil(5_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isEmpty() }

    /** How far up does the finger in the middle of the input box have to move to reach the "Listening" card y = top edge of the card + [intoCard](negative means above the top edge of the card). */
    private fun liftTo(intoCard: Float): Float {
        val card = compose.onNodeWithTag("voice-listen").fetchSemanticsNode().boundsInRoot
        val field = compose.onNodeWithTag("composer-field").fetchSemanticsNode().boundsInRoot
        return (card.top + intoCard) - field.center.y
    }

    @Test fun holdShowsTheListenCardAndReleaseFillsTheField() {
        composer("帮我")
        compose.onNodeWithTag("composer-field").performTouchInput { down(center) }
        waitTag("voice-listen")
        val session = voice.sessions.single()
        session.out.trySend(SpeechEvent.Partial("订明天", "的票"))
        // Pressing for more than half a second is not considered an accidental touch.
        Thread.sleep(700)
        compose.onNodeWithTag("composer-field").performTouchInput { up() }
        compose.waitUntil(5_000) { session.released == 1 }
        session.out.trySend(SpeechEvent.Final("订明天的票"))
        session.out.close()
        waitNoTag("voice-listen")
        compose.onNodeWithTag("composer-field").assertTextEquals("帮我订明天的票")
    }

    @Test fun focusedFieldKeepsLongPressForTheSystem() {
        composer("帮我订票")
        // Click: Focus on typing
        compose.onNodeWithTag("composer-field").performClick()
        compose.onNodeWithTag("composer-field").assertIsFocused()
        // After focusing, long pressing is the system's word selection and pasting, and does not start listening.
        compose.onNodeWithTag("composer-field").performTouchInput { down(center) }
        Thread.sleep(800)
        compose.waitForIdle()
        compose.onNodeWithTag("composer-field").performTouchInput { up() }
        compose.waitForIdle()
        assertEquals(0, voice.sessions.size)
        assertEquals(0, compose.onAllNodesWithTag("voice-listen").fetchSemanticsNodes().size)
    }

    @Test fun focusedMicButtonFillsTheField() {
        composer("帮我")
        compose.onNodeWithTag("composer-field").performClick()
        compose.onNodeWithTag("composer-field").assertIsFocused()
        waitTag("composer-mic")
        compose.onNodeWithTag("composer-mic").performTouchInput { down(center) }
        waitTag("voice-listen")
        val session = voice.sessions.single()
        session.out.trySend(SpeechEvent.Partial("订明天", "的票"))
        Thread.sleep(700)
        compose.onNodeWithTag("composer-mic").performTouchInput { up() }
        compose.waitUntil(5_000) { session.released == 1 }
        session.out.trySend(SpeechEvent.Final("订明天的票"))
        session.out.close()
        waitNoTag("voice-listen")
        compose.onNodeWithTag("composer-field").assertTextEquals("帮我订明天的票")
    }

    /** Recording has been allowed, but the recognition service still reports a recording error: pops up a description (microphone master switch, permission management); if other microphones cannot be turned on, it still only prompts one sentence. */
    @Test fun audioErrorExplainsWhereToCheckButClientErrorKeepsTheOldHint() {
        composer()
        fun failWith(why: SpeechFailure) {
            compose.onNodeWithTag("composer-field").performTouchInput { down(center) }
            waitTag("voice-listen")
            voice.sessions.last().out.trySend(SpeechEvent.Failed(why))
            compose.onNodeWithTag("composer-field").performTouchInput { up() }
        }
        failWith(SpeechFailure.MicUnavailable)
        waitTag("voice-toast")
        compose.onNodeWithText("麦克风用不了，可能正被别的 App 占着").assertExists()
        assertEquals(0, compose.onAllNodesWithTag("voice-sheet").fetchSemanticsNodes().size)
        failWith(SpeechFailure.AudioError)
        waitTag("voice-sheet")
        compose.onNodeWithText("麦克风还是用不了").assertExists()
    }

    @Test fun slidingUpCancels() {
        composer()
        compose.onNodeWithTag("composer-field").performTouchInput { down(center) }
        waitTag("voice-listen")
        val session = voice.sessions.single()
        Thread.sleep(700)
        // Swipe over the top edge of the card to cancel (slide into the card to send directly)
        val dy = liftTo(-40f)
        compose.onNodeWithTag("composer-field").performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(0f, dy)) }
        // Both the input field and the capsule above say "Release Cancel"
        compose.waitUntil(5_000) { compose.onAllNodesWithText("松开 取消", useUnmergedTree = true).fetchSemanticsNodes().size == 2 }
        compose.onNodeWithTag("composer-field").performTouchInput { up() }
        compose.waitUntil(5_000) { session.cancelled == 1 }
        assertEquals(0, session.released)
        waitNoTag("voice-listen")
        compose.onNodeWithTag("composer-field").assertTextEquals("")
    }

    @Test fun slidingIntoTheCardSendsWithWhatWasTyped() {
        composer("帮我", sendVoice = true)
        compose.onNodeWithTag("composer-field").performTouchInput { down(center) }
        waitTag("voice-listen")
        val session = voice.sessions.single()
        session.out.trySend(SpeechEvent.Partial("订明天", "的票"))
        Thread.sleep(700)
        val card = compose.onNodeWithTag("voice-listen").fetchSemanticsNode().boundsInRoot
        val dy = liftTo(card.height / 2)
        compose.onNodeWithTag("composer-field").performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(0f, dy)) }
        compose.onNodeWithText("松开 发送", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("composer-field").performTouchInput { up() }
        compose.waitUntil(5_000) { session.released == 1 }
        session.out.trySend(SpeechEvent.Final("订明天的票"))
        session.out.close()
        compose.waitUntil(5_000) { voiceSent.isNotEmpty() }
        assertEquals(listOf("帮我订明天的票"), voiceSent)
        compose.onNodeWithTag("composer-field").assertTextEquals("")
    }

    @Test fun withoutASendPathTheCardOnlyFills() {
        composer()
        compose.onNodeWithTag("composer-field").performTouchInput { down(center) }
        waitTag("voice-listen")
        val session = voice.sessions.single()
        Thread.sleep(700)
        val card = compose.onNodeWithTag("voice-listen").fetchSemanticsNode().boundsInRoot
        val dy = liftTo(card.height / 2)
        compose.onNodeWithTag("composer-field").performTouchInput { moveBy(androidx.compose.ui.geometry.Offset(0f, dy)) }
        compose.onNodeWithText("松开 填入", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("composer-field").performTouchInput { up() }
        compose.waitUntil(5_000) { session.released == 1 }
        session.out.trySend(SpeechEvent.Final("订明天的票"))
        session.out.close()
        waitNoTag("voice-listen")
        compose.onNodeWithTag("composer-field").assertTextEquals("订明天的票")
    }

    /** Even if the engine is unavailable, the function will not disappear: press and hold to open the "Voice input not yet available" instruction page as usual (reason + how to select the engine), and keep the instruction page after pressing and holding. */
    @Test fun unavailableEngineHoldShowsTheExplanationSheet() {
        composer(source = UnavailableVoice())
        compose.onNodeWithTag("composer-field").performTouchInput { down(center) }
        waitTag("voice-sheet")
        compose.onNodeWithText("还不能语音输入").assertExists()
        // Pressing for more than half a second is intentional: the instruction page will be retained and will not be collected.
        Thread.sleep(700)
        compose.onNodeWithTag("composer-field").performTouchInput { up() }
        compose.waitForIdle()
        compose.onNodeWithTag("voice-sheet").assertExists()
    }

    /** When the engine is unavailable, short press or click: close the help page even if it pops up, and focus on typing in the input box (Option A is also valid for the help page). */
    @Test fun unavailableEngineShortHoldFallsBackToTap() {
        composer(source = UnavailableVoice())
        compose.onNodeWithTag("composer-field").performTouchInput { down(center) }
        // 350ms: After 300ms of starting to listen (the description page has been played), less than half a second, you must click back when you let go
        Thread.sleep(350)
        compose.onNodeWithTag("composer-field").performTouchInput { up() }
        waitNoTag("voice-sheet")
        compose.onNodeWithTag("composer-field").assertIsFocused()
    }

    /** Click the microphone when the engine is unavailable: Directly pop up the description page without popping up the misleading prompt "Press and hold to speak". */
    @Test fun unavailableEngineMicTapOpensTheSheet() {
        composer(source = UnavailableVoice())
        waitTag("composer-mic")
        compose.onNodeWithTag("composer-mic").performClick()
        waitTag("voice-sheet")
        compose.onNodeWithText("还不能语音输入").assertExists()
    }
}
