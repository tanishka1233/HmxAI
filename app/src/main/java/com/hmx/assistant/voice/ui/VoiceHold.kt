package com.hmx.assistant.voice.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.ui.components.ButtonKind
import com.hmx.assistant.ui.components.ButtonSize
import com.hmx.assistant.ui.components.GlassBackdrop
import com.hmx.assistant.ui.components.GlassBar
import com.hmx.assistant.ui.components.GlassBlurSupported
import com.hmx.assistant.ui.components.MaxButton
import com.hmx.assistant.ui.components.floatShadow
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import com.hmx.assistant.ui.theme.MaxRadius
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.voice.model.VoiceModelError
import com.hmx.assistant.voice.HoldToTalk
import com.hmx.assistant.voice.SpeechEngineSpec
import com.hmx.assistant.voice.model.VoiceModelEnvironment
import com.hmx.assistant.voice.ondevice.OnDeviceSttException
import com.hmx.assistant.voice.SpeechFailure
import com.hmx.assistant.voice.VoiceSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import com.hmx.assistant.chat.ui.ChatCopy
import com.hmx.assistant.chat.ui.ComposerMode
import com.hmx.assistant.chat.ui.Spinner
import com.hmx.assistant.settings.ui.models.edit

/**
 * Press and hold to speak in the dialogue input field: gestures on the input box ([holdToTalk]), the entire input field that turns blue when pressed ([VoiceBarCover]),
 * The "Listening" card above the input field and the "Swipe up to send/cancel" prompt, light reminders such as not hearing clearly ([VoiceFloat]),
 * "Voice input is not yet available" and description of recording permissions ([VoiceSheetHost]). The status is all in [HoldToTalk], here we only focus on drawing and wiring.
 */

/** Press and hold for about this long (milliseconds) to start listening; if not, just click and type. */
private const val HOLD_MS = 300L

/** Counting from the time when your finger is pressed down, if it takes less than this time (milliseconds) to release it, it is regarded as an accidental touch and failure to hear clearly. */
private const val MIN_TOTAL_MS = 500L

/** The maximum listening time at one time is this long; the last [COUNTDOWN_MS] countdown in the lower right corner of the card. */
private const val MAX_MS = 60_000L
private const val COUNTDOWN_MS = 10_000L

/** When the "Listening" card has not been arranged yet: slide your finger up this far to "release to cancel". */
private val CancelLift = 80.dp

/** The finger has to slide up so far and it stops in the "Listening" card to "release and send"; if the thumb moves slightly, it will be sent directly. */
private val SendLift = 32.dp

/** Where does your finger land when you release it: cancel, send directly, or neither (fill in the input box). */
internal enum class VoiceAim { Fill, Send, Cancel }

/**
 * Press where your finger rests when you speak. [finger] and [card](the "Listening" card) are both root layout coordinates, and [upPx] is how much it has moved up from where it was pressed.
 * When the card has not been arranged (empty), it still only looks at the upward sliding distance: after [cancelLiftPx], it is cancelled.
 * After arranging the layout: swipe your finger above the top edge of the card to cancel (the small capsule of "Swipe up to send/cancel" is there); swipe up [sendLiftPx] in the card to send directly;
 * The rest (still on the input field, or between the card and the input field) is filled in the input box. Looking only in portrait orientation, the card is almost as wide as the screen.
 */
internal fun voiceAim(finger: Offset, card: Rect, upPx: Float, cancelLiftPx: Float, sendLiftPx: Float): VoiceAim = when {
    card.isEmpty -> if (upPx > cancelLiftPx) VoiceAim.Cancel else VoiceAim.Fill
    finger.y < card.top -> VoiceAim.Cancel
    finger.y <= card.bottom && upPx > sendLiftPx -> VoiceAim.Send
    else -> VoiceAim.Fill
}

/** Bottom elastic layer: Which description. */
internal sealed interface VoiceSheet {
    data object Permission : VoiceSheet
    /** Recording has been allowed, but the recognition service still says that there is no permission or there is a recording error: it means that the system's microphone master switch and permission management are occupied by other applications. */
    data object MicBlocked : VoiceSheet
    data class Unavailable(val why: SpeechEngineSpec.Why) : VoiceSheet
    /** What lacks the recording permission is the recognition service (another application). It is not MAX: to illustrate this point. "Go to settings" opens its settings page. */
    data class ServicePermission(val service: com.hmx.assistant.voice.SpeechServiceTarget) : VoiceSheet
}

/**
 * The words you hear when you press it: The dark color is set, the light color is still changing. If you can't let go [maxLines], press [VoiceCopy.fitHeard] to delete the entire sentence.
 * The latest words are always visible. The input box is shared with the suspended capsule.
 */
@Composable
internal fun HeardText(stable: String, tail: String, style: androidx.compose.ui.text.TextStyle, maxLines: Int, modifier: Modifier = Modifier) {
    val c = MaxTheme.colors
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        val (shownStable, shownTail) = remember(stable, tail, width, style, maxLines) {
            VoiceCopy.fitHeard(stable, tail) { st, tl ->
                measurer.measure(
                    androidx.compose.ui.text.AnnotatedString(st + tl), style,
                    constraints = androidx.compose.ui.unit.Constraints(maxWidth = width.coerceAtLeast(1)),
                ).lineCount <= maxLines
            }
        }
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = c.ink)) { append(shownStable) }
                withStyle(SpanStyle(color = c.ink2)) { append(shownTail) }
            },
            Modifier.fillMaxWidth(), style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The sentence given to the user when the machine fails to recognize: the reason chain is "file damage" ([OnDeviceSttException.Kind.Corrupt]) and then it says "the voice package is damaged, please download it again";
 * Timeout, insufficient memory, decoding error ([OnDeviceSttException.Kind.Failed]), cancellation, model being released, list cannot be read, etc. Re-downloading is useless, it just says "Offline recognition failed, please try again".
 */
internal fun onDeviceFailureText(error: VoiceModelError.OnDeviceFailed): Int {
    val corrupt = generateSequence<Throwable>(error) { it.cause }.take(8)
        .any { it is OnDeviceSttException && it.kind == OnDeviceSttException.Kind.Corrupt }
    return if (corrupt) R.string.voice_pack_corrupt_error else R.string.voice_on_device_failed
}

/** Press and hold the text you want on the interface when speaking; do not touch the interface, just test directly. */
internal object VoiceCopy {
    /** At the end of a sentence: these punctuation points are followed by disconnection. */
    private val sentenceEnd = setOf('。', '！', '？', '；', '!', '?', ';', '.', '…', '\n')

    /**
     * When you hear too many words when pressing and cannot fit in the card: remove the entire sentence that has been said from the front (break it after periods, question marks, etc. in [stable], and add "..." in front,
     * Leave the last few sentences and the ones you are still saying [tail]; if you can’t put down the sentence you are still saying, leave the end of it. [fits] Measure whether a word (fixed, still changing) can be released.
     * Only the display is changed, the handed-in text remains unchanged.
     */
    fun fitHeard(stable: String, tail: String, fits: (String, String) -> Boolean): Pair<String, String> {
        if (fits(stable, tail)) return stable to tail
        val cuts = stable.indices.filter { stable[it] in sentenceEnd && it + 1 < stable.length }.map { it + 1 }
        for (cut in cuts) {
            val rest = ELLIPSIS + stable.substring(cut).trimStart()
            if (fits(rest, tail)) return rest to tail
        }
        if (fits(ELLIPSIS, tail)) return ELLIPSIS to tail
        // I can’t let go of the sentence I’m still saying: Find the longest ending that I can let go of
        var lo = 0
        var hi = tail.length
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (fits(ELLIPSIS, tail.takeLast(mid))) lo = mid else hi = mid - 1
        }
        return ELLIPSIS to tail.takeLast(lo)
    }

    private const val ELLIPSIS = "…"

    /** The small label on the top of the card: Which text conversion was used. */
    fun engine(spec: SpeechEngineSpec): String = when (spec) {
        is SpeechEngineSpec.Doubao -> tr(R.string.speech_doubao_model)
        is SpeechEngineSpec.FunAsr -> tr(R.string.speech_funasr_model)
        is SpeechEngineSpec.Bailian -> spec.model
        is SpeechEngineSpec.System -> tr(if (spec.onDevice) R.string.voice_engine_phone_offline else R.string.voice_engine_phone)
        is SpeechEngineSpec.Provider -> spec.model
        is SpeechEngineSpec.Vendor -> spec.model
        is SpeechEngineSpec.OnDevice -> tr(R.string.voice_engine_on_device)
        is SpeechEngineSpec.Unavailable -> ""
    }

    /** The sentence above the input field when it fails: Permissions and engine cannot be used. Normally go to the explanation popup. Here is just one sentence to give you the bottom line. */
    fun failure(why: SpeechFailure): String = when (why) {
        SpeechFailure.Busy -> tr(R.string.voice_busy)
        SpeechFailure.Network -> tr(R.string.voice_network)
        SpeechFailure.MicUnavailable, SpeechFailure.AudioError -> tr(R.string.voice_mic_unavailable)
        is SpeechFailure.Provider -> when (why.error) {
            // The local voice pack is not installed: the same sentence as "need to download" when the conversation cannot be opened.
            is VoiceModelError.PackMissing -> unavailable(SpeechEngineSpec.Why.VoicePackMissing)
            // Local recognition failed: What to do, the reason is not revealed in English (only if the file is damaged, you will be asked to re-download it)
            is VoiceModelError.OnDeviceFailed -> tr(onDeviceFailureText(why.error))
            // The service provider's error is the same as when the model fails (amount, Key, model cannot be found...)
            else -> tr(R.string.voice_provider_failed, why.error.message.orEmpty())
        }
        SpeechFailure.NoPermission -> tr(R.string.voice_permission_title)
        is SpeechFailure.ServiceNoPermission -> tr(R.string.voice_service_permission_title)
        is SpeechFailure.Unavailable -> tr(R.string.voice_unavailable_title)
    }

    val NO_MATCH get() = tr(R.string.voice_no_match)

    fun unavailable(why: SpeechEngineSpec.Why): String = when (why) {
        SpeechEngineSpec.Why.DoubaoNotConfigured -> tr(R.string.speech_doubao_missing)
        SpeechEngineSpec.Why.BailianNotConfigured -> tr(R.string.speech_bailian_missing)
        SpeechEngineSpec.Why.NoSystemNoModel -> tr(R.string.voice_unavailable_no_engine)
        SpeechEngineSpec.Why.SystemGone -> tr(R.string.voice_unavailable_system_gone)
        SpeechEngineSpec.Why.SystemNoResponse -> tr(R.string.voice_unavailable_system_silent)
        SpeechEngineSpec.Why.SystemFailed -> tr(R.string.voice_unavailable_system_failed)
        SpeechEngineSpec.Why.ProviderGone -> tr(R.string.voice_unavailable_provider_gone)
        SpeechEngineSpec.Why.Off -> tr(R.string.voice_unavailable_off)
        SpeechEngineSpec.Why.VoicePackMissing -> tr(R.string.voice_unavailable_pack_missing)
        SpeechEngineSpec.Why.OnDeviceUnsupported -> tr(R.string.voice_unavailable_on_device_unsupported)
    }

    /** Do you want to "Download offline voice package" in "Not yet able to input voice": There is no recognition available, the built-in recognition does not respond, and the selected voice package is not installed. */
    fun offersVoicePacks(why: SpeechEngineSpec.Why): Boolean = when (why) {
        SpeechEngineSpec.Why.NoSystemNoModel, SpeechEngineSpec.Why.SystemNoResponse, SpeechEngineSpec.Why.VoicePackMissing -> true
        else -> false
    }

    /** Countdown to the last ten seconds; null when still early. */
    fun countdown(elapsedMs: Long): String? {
        val left = MAX_MS - elapsedMs
        if (left > COUNTDOWN_MS) return null
        return tr(R.string.voice_left, ((left + 999) / 1000).toInt().coerceAtLeast(0))
    }
}

/**
 * The interface status of speaking when the input field is pressed once: whether the finger is still pressed ([holding]), the engine label on the card, the pop-up layer and the light prompt.
 * Opening a session, transferring events, and finishing are all left to [hold].
 */
@Stable
internal class VoiceHold(private val voice: VoiceSource, private val scope: CoroutineScope) {
    // "Too short" is less than half a second when you press your finger: HOLD_MS has been pressed when you start listening, and the state machine only counts the remaining
    val hold = HoldToTalk(clock = SystemClock::elapsedRealtime, maxMs = MAX_MS, minMs = MIN_TOTAL_MS - HOLD_MS)

    /** The engine is currently unavailable (the identification service is not responding/no service provider is configured). The gesture enters the voice process as usual (begin pops up the explanation page). This only determines whether clicking the microphone prompts or directly plays the explanation. */
    internal val engineUsable: Boolean get() = voice.spec() !is SpeechEngineSpec.Unavailable

    /** The engine is not available when clicking the microphone: the "Voice input is not yet available" explanation page pops up (reason + go to the engine selection path). If the function is not available, don't pretend to be dead. */
    fun explainUnavailable() {
        toast = null
        (voice.spec() as? SpeechEngineSpec.Unavailable)?.let { sheet = VoiceSheet.Unavailable(it.why) }
    }

    /** After long pressing to start, your finger has not left. */
    var holding by mutableStateOf(false)
        private set
    var engine by mutableStateOf("")
        private set
    var sheet by mutableStateOf<VoiceSheet?>(null)
    var toast by mutableStateOf<String?>(null)

    /** If there is recording permission, it will return true; if there is no recording permission, ask for it (or play the explanation) and return false, and it will not start this time. Installed by the interface (requires Activity). */
    internal var ensureMic: () -> Boolean = { true }
    internal var haptic: () -> Unit = {}
    private var collector: Job? = null

    /**
     * The position of the "Listening" card in the root layout will be reported after the cards are arranged. After releasing, keep the card as it is (waiting for the word):
     * If you press and hold again at this time, the card will not move and will not be reported again.
     */
    internal var cardAt = Rect.Zero
    /** "Release to send" is only available when the caller can send directly; if not, the finger in the card will just fill in the input box. */
    internal var canSend = false

    /**
     * Long press the time: first check whether it can be used and whether there is permission, and then start listening.
     * It is still spinning after releasing the previous section (the service provider is stuck, or the built-in recognition is at the end). You can also press it again: the previous section is no longer needed, and can be canceled by [HoldToTalk.press].
     */
    fun begin() {
        if (holding) return
        toast = null
        hold.reset()
        val spec = voice.spec()
        if (spec is SpeechEngineSpec.Unavailable) {
            sheet = VoiceSheet.Unavailable(spec.why)
            return
        }
        if (!ensureMic()) return
        haptic()
        val session = voice.start()
        engine = VoiceCopy.engine(spec)
        hold.press(session)
        holding = true
        collector?.cancel()
        collector = scope.launch { session.events.collect { hold.onEvent(it) } }
    }

    /** The finger moved to [finger] in the root layout, which is up from where it was pressed [upPx]: Calculate the landing point and tell the state machine. */
    fun move(finger: Offset, upPx: Float, cancelLiftPx: Float, sendLiftPx: Float) {
        if (!holding) return
        val aim = voiceAim(finger, cardAt, upPx, cancelLiftPx, sendLiftPx)
        hold.aim(cancel = aim == VoiceAim.Cancel, send = aim == VoiceAim.Send && canSend)
    }

    /** Finger leaves: handed over to the state machine (cancel, send directly, too short, end). */
    fun end() {
        if (!holding) return
        holding = false
        hold.release()
    }

    /** Gestures are interrupted, leaving the page, turning the screen, App to the background: This section is no longer needed. */
    fun abort() {
        holding = false
        hold.dispose()
        collector?.cancel()
        collector = null
    }
}

private val IdleState = MutableStateFlow<HoldToTalk.State>(HoldToTalk.State.Idle)

/**
 * The one required in the input field is [VoiceHold]; there is no [voice] or null when the user selects "Disable" in the settings (the input box can only be typed).
 * The finished words are handed over to [onText]; when released on "Release Send", handed over to [onSend] and sent directly. There is no "release to send" without [onSend].
 */
@Composable
internal fun rememberVoiceHold(voice: VoiceSource?, onText: (String) -> Unit, onSend: ((String) -> Unit)? = null): VoiceHold? {
    val off = remember(voice) {
        val spec = voice?.spec()
        voice == null || (spec is SpeechEngineSpec.Unavailable && spec.why == SpeechEngineSpec.Why.Off)
    }
    val scope = rememberCoroutineScope()
    val vh = remember(voice, off) { if (off || voice == null) null else VoiceHold(voice, scope) } ?: return null
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        MicDenial.InputBar.record(context, denied = !granted)
    }
    vh.haptic = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    vh.canSend = onSend != null
    vh.ensureMic = {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) true
        else {
            // You only need to press and hold for the first time to ask for permission; when it is rejected and the system no longer pops up the box, change it to description + go to system settings
            if (MicDenial.InputBar.blocked(context)) vh.sheet = VoiceSheet.Permission else launcher.launch(Manifest.permission.RECORD_AUDIO)
            false
        }
    }
    val state by vh.hold.state.collectAsState()
    LaunchedEffect(state) {
        when (val s = state) {
            is HoldToTalk.State.Done -> {
                if (s.send && onSend != null) onSend(s.text) else onText(s.text)
                vh.hold.reset()
            }
            is HoldToTalk.State.Problem -> {
                when (val why = s.why) {
                    null -> vh.toast = VoiceCopy.NO_MATCH
                    is SpeechFailure.Unavailable -> vh.sheet = VoiceSheet.Unavailable(why.why)
                    // The recording permission has not been given yet: Still pop up the system box or "go to settings". Already given, it still reports that there is no permission, or the recognition service reports a recording error:
                    // Another explanation (system microphone master switch, permission management). In other situations where the microphone cannot be turned on, it will still prompt that it may be occupied.
                    // It was found that the recognition service itself does not have recording permissions: the explanation is that it takes the user to its settings page (the permission page of MAX refers to the wrong place)
                    is SpeechFailure.ServiceNoPermission -> vh.sheet = VoiceSheet.ServicePermission(why.service)
                    SpeechFailure.NoPermission -> if (vh.ensureMic()) vh.sheet = VoiceSheet.MicBlocked
                    SpeechFailure.AudioError -> vh.sheet = VoiceSheet.MicBlocked
                    else -> vh.toast = VoiceCopy.failure(why)
                }
                vh.hold.reset()
            }
            else -> Unit
        }
    }
    // When pressed, the interface will push you away: time, and end in 60 seconds (the recording will stop when the point is reached, otherwise the words will be lost if you don’t end it)
    val listening = state is HoldToTalk.State.Listening
    LaunchedEffect(listening) {
        while (listening) {
            delay(100)
            vh.hold.tick()
        }
    }
    LaunchedEffect(vh.toast) {
        val t = vh.toast ?: return@LaunchedEffect
        delay(if (t == VoiceCopy.NO_MATCH) 2_000 else 3_500)
        vh.toast = null
    }
    // Leave the page, change the screen, App to the background: discard the paragraph you are talking about
    LifecycleStartEffect(vh) { onStopOrDispose { vh.abort() } }
    return vh
}

/** [vh] The current state; without [vh] it is always normal. */
@Composable
internal fun voiceState(vh: VoiceHold?): HoldToTalk.State = (vh?.hold?.state ?: IdleState).collectAsState().value

/**
 * Gestures covering the unfocused input box: Click and continue typing ([onTap] to focus on playing the keyboard), press and hold for about 0.3 seconds to start listening,
 * Press and slide up to enter the "Listening" card to send directly, slide over the top edge of the card to cancel (see [voiceAim]), release and hand it over to the state machine.
 */
@Composable
internal fun Modifier.holdToTalk(vh: VoiceHold, onTap: () -> Unit): Modifier {
    val density = LocalDensity.current
    val cancelLift = with(density) { CancelLift.toPx() }
    val sendLift = with(density) { SendLift.toPx() }
    // The position of the gesture in the root layout: the coordinates of the finger are relative to it, and the coordinates of the card are relative to the root layout.
    val origin = remember { arrayOf(Offset.Zero) }
    return onGloballyPositioned { origin[0] = it.positionInRoot() }.pointerInput(vh, cancelLift, sendLift) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            // true: Click; false: If your finger moves or disappears, it is not ours; null: Press full to start listening - the engine is not available and the description page will pop up by begin, and the function entrance will not disappear
            val tapped = withTimeoutOrNull<Boolean>(HOLD_MS) {
                var result: Boolean? = null
                while (result == null) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                    result = when {
                        ch == null -> false
                        !ch.pressed -> { ch.consume(); true }
                        (ch.position - down.position).getDistance() > viewConfiguration.touchSlop -> false
                        else -> null
                    }
                }
                result
            }
            when (tapped) {
                true -> { onTap(); return@awaitEachGesture }
                false -> return@awaitEachGesture
                null -> Unit
            }
            vh.begin()
            if (!vh.holding) {
                // Didn't listen: The description page/permissions box has popped up. Press and hold to stay on the instruction page - this is the way the user discovers the voice portal and is taken to the settings;
                // If you let go in less than half a second, you still click back: close the instruction page, treat it as a click, no gestures
                while (true) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                    if (!ch.pressed) {
                        ch.consume()
                        if (ch.uptimeMillis - down.uptimeMillis < MIN_TOTAL_MS) { vh.sheet = null; onTap() }
                        return@awaitEachGesture
                    }
                    ch.consume()
                }
            }
            var ended = false
            try {
                while (true) {
                    val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                    if (ch == null || !ch.pressed) {
                        ch?.consume()
                        ended = true
                        vh.end()
                        // The press is too short (mostly because you want to click): the state machine has been canceled as if you didn't hear clearly, here is the click - open the keyboard/prompt, no gestures
                        if (ch != null && ch.uptimeMillis - down.uptimeMillis < MIN_TOTAL_MS) onTap()
                        break
                    }
                    ch.consume()
                    vh.move(origin[0] + ch.position, down.position.y - ch.position.y, cancelLift, sendLift)
                }
            } finally {
                if (!ended) vh.abort()
            }
        }
    }
}

/** When pressed, the entire input field turns blue (turns red when sliding up to cancel, turns green when sliding into the card to send directly), with the middle waveform and "release to fill"; cover the glass input field. */
@Composable
internal fun VoiceBarCover(vh: VoiceHold, state: HoldToTalk.State, reduceMotion: Boolean, modifier: Modifier = Modifier) {
    val s = state as? HoldToTalk.State.Listening
    if (!vh.holding || s == null) return
    val c = MaxTheme.colors
    val label = when {
        s.cancelArmed -> stringResource(R.string.voice_release_cancel)
        s.sendArmed -> stringResource(R.string.voice_release_send)
        s.live -> stringResource(R.string.voice_release_fill)
        else -> stringResource(R.string.voice_release_convert)
    }
    Row(
        modifier.clip(CircleShape).background(aimTone(s, c.accent)).testTag("voice-bar"),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VoiceWave(s.level, flat = s.cancelArmed, reduceMotion = reduceMotion, color = c.onAccent)
        Text(label, style = BarLabel, color = c.onAccent, maxLines = 1)
    }
}

/** Waveform: 14 thin bars, the height follows the volume; when the animation is turned off, it only follows the volume and does not move by itself. The input field is shared with the floating capsule's speaking panel. */
@Composable
internal fun VoiceWave(level: Float, flat: Boolean, reduceMotion: Boolean, color: Color) {
    val loud by animateFloatAsState(if (flat) 0f else level.coerceIn(0f, 1f), if (reduceMotion) snap() else tween(120), label = "wave-level")
    val phase = if (reduceMotion || flat) 0f else rememberInfiniteTransition(label = "wave").animateFloat(
        0f, (2 * Math.PI).toFloat(), infiniteRepeatable(tween(1000, easing = LinearEasing), RepeatMode.Restart), label = "wave-phase",
    ).value
    Row(Modifier.height(22.dp), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(WAVE_BARS) { k ->
            val peak = 8f + kotlin.math.abs(kotlin.math.sin(k * 1.7f)) * 14f
            val swing = if (reduceMotion) 1f else 0.55f + 0.45f * kotlin.math.sin(phase + k * 0.9f)
            val h = if (flat) 4f else 5f + (peak - 5f) * (0.25f + 0.75f * loud) * swing
            Box(Modifier.width(3.dp).height(h.dp).background(color, MaxShapes.Micro))
        }
    }
}

private const val WAVE_BARS = 14

/**
 * The layer that floats above the input field does not occupy the layout (place it in front of the input field, calculate the height as 0, and draw upward):
 * "Swipe up to send/cancel" prompt when pressed, "Listening" card, and light prompts such as not hearing clearly.
 * [title] is the sentence at the top of the card (usually "listening", when the task is running, "interjecting to "..."").
 */
@Composable
internal fun VoiceFloat(vh: VoiceHold, state: HoldToTalk.State, title: String, backdrop: GlassBackdrop?, reduceMotion: Boolean) {
    val gap = with(LocalDensity.current) { 12.dp.roundToPx() }
    val listening = state as? HoldToTalk.State.Listening
    // The animation of the card being folded also needs to draw the content of the last moment.
    val last = remember { arrayOfNulls<HoldToTalk.State.Listening>(1) }
    if (listening != null) last[0] = listening
    Box(
        Modifier.fillMaxWidth().layout { m, cons ->
            val p = m.measure(cons.copy(minHeight = 0, maxHeight = Constraints.Infinity))
            layout(cons.maxWidth, 0) { p.place(0, -p.height - gap) }
        },
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            val armed = listening?.cancelArmed == true
            AnimatedVisibility(vh.holding && listening != null, enter = fadeIn(tween(if (reduceMotion) 0 else 200)), exit = fadeOut(tween(if (reduceMotion) 0 else 150))) {
                CancelHint(armed, Modifier.padding(bottom = 14.dp))
            }
            AnimatedVisibility(
                listening != null,
                enter = if (reduceMotion) fadeIn(snap()) else
                    fadeIn(tween(200)) + slideInVertically(tween(200)) { it / 12 } + scaleIn(tween(200), initialScale = 0.98f),
                exit = fadeOut(tween(if (reduceMotion) 0 else 150)),
            ) {
                last[0]?.let { ListenCard(it, title, vh.engine, backdrop) { at -> vh.cardAt = at } }
            }
            val toast = vh.toast
            if (toast != null && listening == null) VoiceToast(toast)
        }
    }
}

/** The small capsule of "Swipe up to send/cancel": slide up into the card to send, slide over the card again to cancel; slide it here to turn red and write "release to cancel". */
@Composable
private fun CancelHint(armed: Boolean, modifier: Modifier = Modifier) {
    val c = MaxTheme.colors
    val shape = MaxShapes.Card
    Row(
        modifier.floatShadow(c, shape).background(if (armed) c.bad else c.surface, shape)
            .padding(horizontal = 14.dp, vertical = 7.dp).testTag("voice-cancel-hint"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val fg = if (armed) c.onAccent else c.ink2
        Icon(MaxIcons.Up, null, Modifier.size(15.dp), tint = fg)
        Text(stringResource(if (armed) R.string.voice_release_cancel else R.string.voice_slide_send_cancel), style = HintText, color = fg)
    }
}

/**
 * "Listening" card: a red dot on the top (recording), who it is addressed to, which text to use, and when; the real-time words in the middle (a few words at the end may become lighter);
 * It says what will happen after you release it, and the last ten seconds count down. When you slide up to cancel, the word is crossed out and the border turns red; when you slide into the card to send it directly, the border turns green.
 * After layout, give your position in the root layout to [onPlaced](a finger landing inside the card means direct send).
 */
@Composable
private fun ListenCard(
    s: HoldToTalk.State.Listening, title: String, engine: String, backdrop: GlassBackdrop?, onPlaced: (Rect) -> Unit,
) {
    val c = MaxTheme.colors
    val shape = RoundedCornerShape(MaxRadius.Bubble)
    GlassBar(
        Modifier.fillMaxWidth().testTag("voice-listen").onGloballyPositioned { onPlaced(it.boundsInRoot()) }
            .then(if (s.cancelArmed || s.sendArmed) Modifier.border(1.5.dp, aimTone(s, c.accent), shape) else Modifier),
        backdrop, shape,
    ) {
        Column(Modifier.weight(1f).padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RecDot(s)
                Text(title, Modifier.weight(1f, fill = false), style = HeadText, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (engine.isNotEmpty()) {
                    Text(
                        engine, Modifier.background(c.fill, MaxShapes.Tile).padding(horizontal = 8.dp, vertical = 2.dp),
                        style = ChipText, color = c.ink2, maxLines = 1,
                    )
                }
                Spacer(Modifier.weight(1f))
                Text(ChatCopy.clock(s.elapsedMs), style = TimeText, color = c.ink3)
            }
            val heard = s.stable + s.tail
            val style = if (s.cancelArmed) ListenText.copy(textDecoration = TextDecoration.LineThrough) else ListenText
            val modifier = Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 54.dp).alpha(if (s.cancelArmed) 0.4f else 1f)
            if (heard.isEmpty()) {
                Text(
                    stringResource(if (s.live) R.string.voice_say_now else R.string.voice_recording), modifier,
                    style = style, color = c.ink3, maxLines = 6, overflow = TextOverflow.Ellipsis,
                )
            } else {
                HeardText(s.stable, s.tail, style, maxLines = 6, modifier)
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(
                    stringResource(if (s.live) R.string.voice_foot_live else R.string.voice_foot_convert),
                    Modifier.weight(1f), style = FootText, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (!s.unlimited) VoiceCopy.countdown(s.elapsedMs)?.let { Text(it, style = FootText, color = c.warn) }
            }
        }
    }
}

/** The dot on the top of the card: it goes blue in circles when recording; it turns red when you want to cancel, and it turns green when you want to send directly, but it doesn't move. */
@Composable
private fun RecDot(s: HoldToTalk.State.Listening) {
    val c = MaxTheme.colors
    val reduce = MaxTheme.reduceMotion
    val armed = s.cancelArmed || s.sendArmed
    val halo = if (armed || reduce) 0f else rememberInfiniteTransition(label = "rec").animateFloat(
        0f, 1f, infiniteRepeatable(tween(600), RepeatMode.Reverse), label = "rec-halo",
    ).value
    val dot = aimTone(s, c.accent)
    val soft = c.accentSoft
    Box(
        Modifier.size(8.dp).drawBehind {
            if (halo > 0f) drawCircle(soft, radius = size.minDimension / 2 + 5.dp.toPx() * halo)
            drawCircle(dot)
        },
    )
}

/** The color of the drop point: cancel red, send green directly, and the rest [idle]. The input field, card border and points on the card share the same style, and cancel a style. */
@Composable
private fun aimTone(s: HoldToTalk.State.Listening, idle: Color): Color {
    val c = MaxTheme.colors
    return when {
        s.cancelArmed -> c.bad
        s.sendArmed -> c.ok
        else -> idle
    }
}

/** A light prompt above the input field (didn't hear clearly, recognition service is busy...) disappeared after a while. */
@Composable
private fun VoiceToast(text: String) {
    val c = MaxTheme.colors
    Text(
        text,
        Modifier.background(c.ink.copy(alpha = 0.88f), MaxShapes.Card).padding(horizontal = 16.dp, vertical = 9.dp).testTag("voice-toast"),
        style = ToastText, color = c.bg, maxLines = 2,
    )
}

/** After the service provider releases it, circle and add "Transfer text..." in the Zhuan: input box. */
@Composable
internal fun VoiceConverting(modifier: Modifier = Modifier) {
    val c = MaxTheme.colors
    Row(modifier.testTag("voice-converting"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Spinner(Modifier.size(13.dp), spinning = !MaxTheme.reduceMotion, track = c.accentSoft, head = c.accent)
        Text(stringResource(R.string.voice_converting), style = MaxType.Body, color = c.ink2, maxLines = 1)
    }
}

/** You can press and hold the gray text when speaking: left-aligned, consistent with the cursor position (the first identity in this line is the text box). */
@Composable
internal fun VoicePlaceholder(mode: ComposerMode, modifier: Modifier = Modifier) {
    val c = MaxTheme.colors
    Row(modifier.fillMaxWidth()) {
        Text(ChatCopy.voicePlaceholder(mode), style = MaxType.Body, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** When you press and speak, the dialogue content becomes blurred and faded, focusing on the card; Android 12 and below only fades. */
@Composable
internal fun Modifier.voiceDim(on: Boolean, reduceMotion: Boolean): Modifier {
    val p by animateFloatAsState(if (on) 1f else 0f, if (reduceMotion) snap() else tween(250), label = "voice-dim")
    if (p == 0f) return this
    return graphicsLayer {
        alpha = 1f - 0.55f * p
        if (GlassBlurSupported) {
            val r = 1.5.dp.toPx() * p
            renderEffect = if (r >= 0.5f) BlurEffect(r, r, TileMode.Clamp) else null
        }
    }
}

/** "Voice input is not yet available" ("Go to settings" and select "Text") and description of recording permissions ("Go to settings" to the MAX permissions page in the system). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoiceSheetHost(
    vh: VoiceHold,
    onPickSpeech: () -> Unit,
    onOpenVoicePacks: () -> Unit = {},
    /** Does this device have an offline voice package that can run (if not, there will be no "download offline voice package"); null depends on the voice package environment in App. Replace it during testing. */
    voicePacksAvailable: (() -> Boolean)? = null,
) {
    val sheet = vh.sheet ?: return
    val c = MaxTheme.colors
    val context = LocalContext.current
    val packsHere = remember(sheet) {
        (sheet as? VoiceSheet.Unavailable)?.let { VoiceCopy.offersVoicePacks(it.why) } == true &&
            (voicePacksAvailable?.invoke() ?: VoiceModelEnvironment.get(context).hasRunnableVoicePacks())
    }
    // The voice package is missing: the main button is to download; if there is no other engine, add one below
    val packFirst = packsHere && (sheet as VoiceSheet.Unavailable).why == SpeechEngineSpec.Why.VoicePackMissing
    val title: String
    val body: String
    val action: String
    val go: () -> Unit
    when (sheet) {
        is VoiceSheet.Unavailable -> {
            title = stringResource(R.string.voice_unavailable_title)
            body = VoiceCopy.unavailable(sheet.why)
            action = stringResource(if (packFirst) R.string.voice_go_voice_packs else R.string.voice_go_pick)
            go = if (packFirst) onOpenVoicePacks else onPickSpeech
        }
        is VoiceSheet.ServicePermission -> {
            val service = sheet.service
            title = stringResource(R.string.voice_service_permission_title)
            body = stringResource(R.string.voice_service_permission_body, service.label)
            action = stringResource(R.string.voice_permission_open)
            // MAX cannot apply for permissions for other applications and can only take the user to its settings page. Don't re-record yourself when you come back: try again the next time you press and hold.
            // When this page cannot be opened (some systems do not allow you to view the details of certain applications), tell the user where to find it.
            go = {
                try {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", service.packageName, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                } catch (_: RuntimeException) {
                    vh.toast = tr(R.string.voice_service_settings_failed, service.label)
                }
            }
        }
        VoiceSheet.Permission, VoiceSheet.MicBlocked -> {
            val blocked = sheet == VoiceSheet.MicBlocked
            title = stringResource(if (blocked) R.string.voice_mic_blocked_title else R.string.voice_permission_title)
            body = stringResource(if (blocked) R.string.voice_mic_blocked_body else R.string.voice_permission_body)
            action = stringResource(R.string.voice_permission_open)
            go = {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }
    ModalBottomSheet(
        onDismissRequest = { vh.sheet = null },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surface,
        shape = MaxShapes.SheetTop,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, bottom = 18.dp).testTag("voice-sheet")) {
            Text(title, style = MaxType.Title, color = c.ink)
            Text(body, Modifier.padding(top = 8.dp), style = SheetBody, color = c.ink2)
            Row(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MaxButton(stringResource(R.string.ok_got_it), { vh.sheet = null }, Modifier.weight(1f), kind = ButtonKind.Tonal, size = ButtonSize.Medium)
                MaxButton(action, { vh.sheet = null; go() }, Modifier.weight(1f), size = ButtonSize.Medium)
            }
            if (packsHere && !packFirst) {
                MaxButton(
                    stringResource(R.string.voice_go_voice_packs),
                    { vh.sheet = null; onOpenVoicePacks() },
                    Modifier.fillMaxWidth().padding(top = 10.dp).testTag("voice-sheet-voice-packs"),
                    kind = ButtonKind.Tonal,
                    size = ButtonSize.Medium,
                )
            }
        }
    }
}

private val BarLabel = MaxType.Value.copy(fontWeight = FontWeight.Medium)
private val HintText = MaxType.Label
private val HeadText = MaxType.Hint
private val ChipText = MaxType.Micro
private val TimeText = MaxType.Hint.copy(fontFeatureSettings = "tnum")
private val ListenText = MaxType.Title
private val FootText = MaxType.Hint
private val ToastText = MaxType.Caption
private val SheetBody = MaxType.Body
