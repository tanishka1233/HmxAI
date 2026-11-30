package com.hmx.assistant.capsule

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.MaxApp
import com.hmx.assistant.voice.ui.VoiceCopy
import com.hmx.assistant.voice.HoldToTalk
import com.hmx.assistant.voice.SpeechChoice
import com.hmx.assistant.voice.SpeechFailure
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.hmx.assistant.capsule.CapsuleController.Companion.NOTE_SENT_MS
import com.hmx.assistant.capsule.CapsuleController.Companion.NOTE_SHORT_MS
import com.hmx.assistant.capsule.CapsuleController.Companion.NOTE_LONG_MS

// Capsule: Press and hold to speak and speak results, prompt bar
/** Can I speak on the capsule at this moment: There is a panel window, it is not the "You handle it" one, and the voice input is not set to disable. */
internal fun CapsuleController.canTalk(): Boolean = panelWindow != null && !isBar() && !edgeHidden &&
    (context.applicationContext as MaxApp).speech.choice.value != SpeechChoice.Off

/** "Speaking" in screen reading: start when you are not speaking (no fingers, you can only speak), and speak when you are speaking. */
internal fun CapsuleController.toggleTalk() {
    if (talk.active && !talk.byTouch && !talk.released) talk.finish(CapsuleVoice.Drop.Send)
    else beginTalk(byTouch = false)
}

/**
 * Let’s start by saying: Waiting for clicks and double-clicks first does not count. Tell who to click on the card that will expand (on the idle icon, read the most recent conversation first, then change to the sentence at the top of the panel after reading it).
 * There is no recording permission (the capsule cannot pop up the permission box), and the voice input is not recorded when it is not available. Say something on the capsule and click to open MAX.
 */
internal fun CapsuleController.beginTalk(byTouch: Boolean) {
    val v = view ?: return
    // You can press it again while it is still spinning after releasing it: the previous segment is lost by talk.begin
    if (capturing || (talk.active && !talk.released) || !canTalk()) return
    resetTaps()
    wake()
    clearNote()
    val loading = if (v.kind == CapsuleKind.Idle || v.kind == CapsuleKind.Notice) scope.async { loadIdle() } else null
    when (val b = talk.begin(CapsuleVoice.title(CapsuleCards.of(model.cardRuns(), follow, idle)), byTouch)) {
        CapsuleTalk.Begin.Started -> {
            talkIdle?.cancel()
            talkIdle = loading
            loading?.let {
                scope.launch {
                    val chat = it.await()
                    if (talk.active && talkIdle === it) talk.title = CapsuleVoice.title(CapsuleCards.of(model.cardRuns(), follow, chat))
                }
            }
        }
        CapsuleTalk.Begin.NoPermission -> {
            loading?.cancel()
            showNote(tr(R.string.capsule_voice_need_mic), CapsuleKind.Failed, opensMax = true, NOTE_LONG_MS)
        }
        is CapsuleTalk.Begin.Unavailable -> {
            loading?.cancel()
            showNote(tr(R.string.capsule_voice_not_ready), CapsuleKind.Failed, opensMax = true, NOTE_LONG_MS)
        }
    }
}

/** Finished speaking: press the release point to send or open the card; if you don’t hear clearly or make an error, the capsule will say something (the saying is the same as the input field). */
internal fun CapsuleController.spoken(drop: CapsuleVoice.Drop, state: HoldToTalk.State) {
    val idleJob = talkIdle
    talkIdle = null
    when (state) {
        is HoldToTalk.State.Done -> scope.launch {
            idleJob?.let { idle = it.await() }
            if (drop == CapsuleVoice.Drop.Edit) editSpoken(state.text) else sendSpoken(state.text)
        }
        is HoldToTalk.State.Problem -> {
            idleJob?.cancel()
            when (val why = state.why) {
                null -> showNote(VoiceCopy.NO_MATCH, CapsuleKind.Failed, opensMax = false, NOTE_SHORT_MS)
                SpeechFailure.NoPermission -> showNote(tr(R.string.capsule_voice_need_mic), CapsuleKind.Failed, opensMax = true, NOTE_LONG_MS)
                // What lacks permission is the recognition service: it’s unclear on the capsule, so bring it to MAX (press and speak there and there will be an explanation and a button to go to its settings page)
                is SpeechFailure.ServiceNoPermission ->
                    showNote(tr(R.string.capsule_voice_service_need_mic), CapsuleKind.Failed, opensMax = true, NOTE_LONG_MS)
                is SpeechFailure.Unavailable -> showNote(tr(R.string.capsule_voice_not_ready), CapsuleKind.Failed, opensMax = true, NOTE_LONG_MS)
                else -> showNote(VoiceCopy.failure(why), CapsuleKind.Failed, opensMax = false, NOTE_LONG_MS)
            }
        }
        else -> idleJob?.cancel()
    }
}

/**
 * Release and send directly: Send to the conversation in the card that will be expanded by clicking on it (the same as the double-click to send the screen), and the capsule will flash "Interrupted/Answered/Sent:...".
 * If the card does not have an input box (requiring your acceptance and approval), do not send it. Expand the card and put the words into the input box first.
 */
internal fun CapsuleController.sendSpoken(text: String) {
    val target = CapsuleCards.of(model.cardRuns(), follow, idle)
    val kind = target?.let(CapsuleCards::input)?.kind
    if (target == null || kind == null) {
        open()
        inputUi = inputUi.withSpoken(text)
        refresh()
        return
    }
    submit(target, kind, text, CapsuleCards.conversationOf(target), inputUi.followUpMode)
    showNote(CapsuleVoice.sent(kind, text), CapsuleKind.Done, opensMax = false, NOTE_SENT_MS)
    refresh()
}

/** Drag to "Change" and release: Expand the card, the words will appear in the input box, the keyboard will pop up, and you can send it after you have made the changes. */
internal fun CapsuleController.editSpoken(text: String) {
    open()
    inputUi = inputUi.withSpoken(text)
    refresh()
    if (card?.let(CapsuleCards::input) != null) openInput()
}

internal fun CapsuleController.showNote(text: String, kind: CapsuleKind, opensMax: Boolean, ms: Long) {
    resetTaps()
    note = CapsuleNote(text, kind, opensMax, ++noteCount)
    wake()
    noteJob?.cancel()
    noteJob = scope.launch {
        delay(ms)
        note = null
        fade()
    }
}

internal fun CapsuleController.clearNote() {
    noteJob?.cancel()
    note = null
}
