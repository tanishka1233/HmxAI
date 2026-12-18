package com.hmx.assistant.chat.ui

import com.hmx.assistant.cap.sandbox.AttachmentFailure
import com.hmx.assistant.cap.sandbox.AttachmentFailureReason
import com.hmx.assistant.core.agent.QuoteMessage
import com.hmx.assistant.ui.components.keepsKeyboard
import com.hmx.assistant.ui.components.pageBackground
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.agent.AgentUi
import com.hmx.assistant.ui.components.GlassBackdrop
import com.hmx.assistant.ui.components.GlassBar
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxSize
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import com.hmx.assistant.voice.HoldToTalk
import com.hmx.assistant.voice.VoiceSource
import com.hmx.assistant.i18n.trPlural
import com.hmx.assistant.voice.ui.VoiceBarCover
import com.hmx.assistant.voice.ui.VoiceConverting
import com.hmx.assistant.voice.ui.VoiceFloat
import com.hmx.assistant.voice.ui.VoicePlaceholder
import com.hmx.assistant.voice.ui.VoiceSheetHost
import com.hmx.assistant.voice.ui.holdToTalk
import com.hmx.assistant.voice.ui.rememberVoiceHold
import com.hmx.assistant.voice.ui.voiceState

/**
 * Glass capsule input field: "+" on the left, send on the right (grey when there is no content); the task will have an additional stop when running, and supplementary messages will be arranged above the input field first.
 * Chat in the front desk: What is being done at the front desk is listed above the input field ([DeskTray]), and the input field will not become busy due to background tasks.
 * "+" opens the function panel ([onPlus], the dialogue page is a list rising from the bottom). The attachments to be sent are in the row above the input field ([PendingTray]).
 */
@Composable
internal fun Composer(
    modifier: Modifier,
    text: String,
    onText: (String) -> Unit,
    mode: ComposerMode,
    hasHistory: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    /** The front desk is replying or the thing it dispatched is still running: the same as [ComposerMode.Busy], the right side is stopped when there is no word. */
    working: Boolean = false,
    /** This conversation identifies the next thing that is queued and has not yet started. */
    queued: List<com.hmx.assistant.task.QueuedFollowUp> = emptyList(),
    onQueueActions: (com.hmx.assistant.task.QueuedFollowUp) -> Unit = {},
    onCancelQueued: (String) -> Unit = {},
    onEditQueued: (String) -> Unit = {},
    onStartQueued: () -> Unit = {},
    /** There is a "+" when the sandbox is ready; click to open the function panel. */
    onPlus: (() -> Unit)? = null,
    /** The attachment has been enabled but cannot be added at the moment: the "+" sign is still there, and only a prompt will be given when clicked. */
    attachBlocked: Boolean = false,
    attachments: List<PendingAttachment> = emptyList(),
    importing: Boolean = false,
    rejected: List<AttachmentFailure> = emptyList(),
    overLimit: Int = 0,
    onRemove: (String) -> Unit = {},
    onDismissRejected: () -> Unit = {},
    /** The main model entrance of this dialog above the input box. */
    mainModel: MainModelUi = MainModelUi(),
    onMainModel: () -> Unit = {},
    /** The conversation's mode/agent entrance above the input box, separate from the main model. */
    agent: AgentUi = AgentUi(),
    onAgent: () -> Unit = {},
    /** A quote to be sent with the next sentence; sometimes a small bar, ×, is removed above the input box. */
    quote: QuoteMessage.Quote? = null,
    onRemoveQuote: () -> Unit = {},
    editRequest: Int = 0,
    /** The screen of the content behind the input field; when it is null, the input field will not be blurred and will have an opaque background. */
    backdrop: GlassBackdrop? = null,
    reduceMotion: Boolean = false,
    /** Press and hold to speak to open a conversation from here; when null, the input box can only be typed. */
    voice: VoiceSource? = null,
    /** The finished word; the caller attaches it to the existing word and does not send it automatically. */
    onVoiceText: (String) -> Unit = {},
    /** Release the finished word in the "Listening" card ("Release Send"): The caller connects the existing word and sends it directly. There is no "release to send" when not given. */
    onVoiceSend: ((String) -> Unit)? = null,
    /** "Deselect" in "Voice input is not yet available": Go to settings and select text. */
    onPickSpeech: () -> Unit = {},
    /** "Download offline voice pack" in "Not yet able to input voice": Go to the page of offline voice pack. */
    onOpenVoicePacks: () -> Unit = {},
    /** Handset button: Enter voice call; not displayed when it is null. */
    /** To whom should you give your words while the task is running: Write "Interjection to "..."" on the top of the card. */
    steerTarget: String? = null,
    /** When you press and speak, the dialogue content will be blurred as true:. */
    onVoiceHolding: (Boolean) -> Unit = {},
    sendFromIme: Boolean = false,
    draftKey: String? = null,
    /** The tasks assigned by the front desk of this session: If there are any tasks in progress, there will be a progress bar above the input field. */
    deskTasks: List<com.hmx.assistant.core.frontdesk.DeskTaskView> = emptyList(),
    /** "Stop" of one item in the progress bar. */
    onStopTask: (String) -> Unit = {},
    /** "View detailed process" in the progress bar. */
    onTaskDetail: (String) -> Unit = {},
    /** The line in the progress bar waiting for the phone seat: Jump to the conversation occupying the phone. */
    onTaskJump: (String) -> Unit = {},
) {
    val c = MaxTheme.colors
    var fieldFocused by remember { mutableStateOf(false) }
    // The bottom color fades from the page background to transparent, and the input field is glass floating on it.
    val fade = remember(c) { Brush.verticalGradient(0f to c.bg.copy(alpha = 0f), 0.25f to c.bg, 1f to c.bg) }
    val busy = mode == ComposerMode.Busy
    val context = LocalContext.current
    // Leave "+" as long as the attachment function is on; you cannot add time at this moment, only prompts, and does not expand the panel.
    val showAttach = onPlus != null || attachBlocked
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val field = remember { FocusRequester() }
    val ime = WindowInsets.ime
    val nav = WindowInsets.navigationBars
    // "Release Send" is sent directly like the send button.
    val vh = androidx.compose.runtime.key(draftKey) { rememberVoiceHold(voice, onVoiceText, onVoiceSend?.let { send -> { text -> send(text) } }) }
    val vState = voiceState(vh)
    val voiceHolding = vh?.holding == true
    LaunchedEffect(voiceHolding) { onVoiceHolding(voiceHolding) }
    LaunchedEffect(editRequest) {
        if (editRequest > 0) {
            field.requestFocus()
            keyboard?.show()
        }
    }
    // When the input box is focused, press and hold to leave the system to select words and paste (the same is true for floating, split, and physical keyboards); when the input box is not focused, a layer of press-and-hold gestures is used to cover the input box.
    val voiceGesture = vh != null && (!fieldFocused || voiceHolding)
    // From playing to retracting the keyboard (return key, the keyboard's own retract key): the input box then loses focus, and you can press and hold to speak. Only see changes in the keyboard, the physical keyboard (which never pops up) is not affected
    LaunchedEffect(ime, density, vh != null) {
        if (vh == null) return@LaunchedEffect
        var wasUp = false
        snapshotFlow { ime.getBottom(density) > 0 }.collect { up ->
            if (wasUp && !up && fieldFocused) focus.clearFocus()
            wasUp = up
        }
    }
    // Once the words outside the input box change (fill them in after you finish speaking, click on the example), the cursor is placed at the end, and the next words or typing will be behind.
    var fieldValue by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    val shownValue = if (fieldValue.text == text) fieldValue else TextFieldValue(text, TextRange(text.length))
    Box(
        modifier.fillMaxWidth()
            .pageBackground(c.bg, fade)
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
            .padding(start = ComposerInset, end = ComposerInset, top = 10.dp, bottom = 6.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            DeskTray(deskTasks, reduceMotion, backdrop, onStopTask, onTaskDetail, onTaskJump)
            FollowUpTray(
                queued, active = mode != ComposerMode.Idle,
                onEdit = onEditQueued, onCancel = onCancelQueued, onStartNow = onStartQueued, onActions = onQueueActions,
            )
            quote?.let { QuoteChip(it, onRemoveQuote, Modifier.padding(bottom = 6.dp)) }
            AgentChip(agent, busy = busy || working, onClick = onAgent, modifier = Modifier.padding(bottom = 4.dp))
            MainModelChip(mainModel, busy = busy || working, onClick = onMainModel, modifier = Modifier.padding(bottom = 6.dp))
            if (attachments.isNotEmpty()) PendingTray(attachments, onRemove, Modifier.padding(bottom = 2.dp))
            if (importing || rejected.isNotEmpty() || overLimit > 0) {
                Column(Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (importing) Text(AttachCopy.IMPORTING, style = MaxType.Caption, color = c.ink3)
                    if (rejected.isNotEmpty() || overLimit > 0) {
                        // When the limit is exceeded, the current gear is written, no longer hard-coded 200 MiB
                        val ctx = LocalContext.current
                        val attachmentLimitLabel = remember(ctx) {
                            trPlural(R.plurals.settings_attachment_file_limit_mb_n, com.hmx.assistant.settings.FeatureFlags.get(ctx).attachmentMaxMb())
                        }
                        val why = listOfNotNull(
                            rejected.takeIf { it.isNotEmpty() }?.map { failure ->
                                when (failure.reason) {
                                    AttachmentFailureReason.TOO_LARGE -> stringResource(R.string.chat_attach_too_large, failure.name, attachmentLimitLabel)
                                    AttachmentFailureReason.LOW_DEVICE_SPACE -> stringResource(R.string.chat_attach_low_device_space, failure.name)
                                    AttachmentFailureReason.WORKSPACE_LIMIT -> stringResource(R.string.chat_attach_workspace_limit, failure.name)
                                    AttachmentFailureReason.IO_ERROR -> stringResource(R.string.chat_attach_io_error, failure.name)
                                }
                            }?.joinToString("\n"),
                            overLimit.takeIf { it > 0 }?.let(AttachCopy::overLimit),
                        ).joinToString("\n")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(why, Modifier.weight(1f), style = MaxType.Caption, color = c.warn)
                            TextLink(stringResource(R.string.ok_got_it), onDismissRejected)
                        }
                    }
                }
            }
            if (vh != null) {
                val title = if (busy && !steerTarget.isNullOrBlank()) stringResource(R.string.voice_steer_to, steerTarget)
                else stringResource(R.string.voice_listening)
                VoiceFloat(vh, vState, title, backdrop, reduceMotion)
            }
            Box(Modifier.fillMaxWidth()) {
            // Solid background card: If the background of the translucent glass behind the two rows is inconsistent, it will appear in two colors. The input field will not be Gaussian blurred.
            GlassBar(Modifier.fillMaxWidth().keepsKeyboard()) {
                val canSend = AttachTray.canSend(text, attachments, importing)
                // Two lines: the first line is pure input, and the second line is buttons; no matter how many words there are, the button arrangement will not change.
                Column(Modifier.weight(1f)) {
                    // start 14dp: left edge alignment of text + visible left edge of icon (40dp button, 20dp icon centered, font itself shrinks approximately 4dp)
                    Box(Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 4.dp)) {
                        val converting = vState is HoldToTalk.State.Converting
                        if (text.isEmpty() && !converting) {
                            if (vh != null) VoicePlaceholder(mode)
                            else Text(ChatCopy.placeholder(mode, hasHistory), style = MaxType.Body, color = c.ink3, maxLines = 1)
                        }
                        BasicTextField(
                            shownValue,
                            { v -> fieldValue = v; if (v.text != text) onText(v.text) },
                            Modifier.fillMaxWidth().testTag("composer-field").focusRequester(field)
                                .alpha(if (converting) 0f else 1f)
                                .onFocusChanged { fieldFocused = it.isFocused },
                            textStyle = MaxType.Body.copy(color = c.ink, textDirection = TextDirection.Content),
                            cursorBrush = SolidColor(c.accent),
                            maxLines = 5,
                            keyboardOptions = if (sendFromIme) KeyboardOptions(imeAction = ImeAction.Send) else KeyboardOptions.Default,
                            keyboardActions = if (sendFromIme) KeyboardActions(onSend = {
                                if (AttachTray.canSend(text, attachments, importing)) onSend()
                            }) else KeyboardActions.Default,
                        )
                        // After the service provider releases the button, rotate: circle in the input box and fill in the transferred words.
                        if (converting) VoiceConverting(Modifier.align(Alignment.CenterStart))
                        if (voiceGesture && vh != null) {
                            Box(Modifier.matchParentSize().holdToTalk(vh) { field.requestFocus(); keyboard?.show() })
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (showAttach) {
                            val label = AttachCopy.ADD
                            val blockedHint = stringResource(R.string.attach_blocked_running)
                            Box(
                                Modifier.size(MaxSize.IconButton).clip(CircleShape)
                                    .clickable(enabled = !importing, onClickLabel = label, onClick = {
                                        if (attachBlocked) {
                                            Toast.makeText(context, blockedHint, Toast.LENGTH_SHORT).show()
                                        } else onPlus?.invoke()
                                    }),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(MaxIcons.Plus, label, Modifier.size(20.dp), tint = c.ink)
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        // Microphone permanent: press and hold to listen, click and hold when prompted (if the engine is not available, the instruction page will pop up directly); after the keyboard comes out, press and hold the input box to leave the system to select words.
                        if (vh != null) {
                            val hint = stringResource(R.string.voice_hold_to_talk)
                            Box(
                                Modifier.size(MaxSize.IconButton).testTag("composer-mic").holdToTalk(vh) { if (vh.engineUsable) vh.toast = hint else vh.explainUnavailable() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(MaxIcons.Mic, hint, Modifier.size(MaxSize.Icon), tint = c.ink)
                            }
                        }
                        // When working (tasks are running, MAX is replying or dispatching things are running), stop when there is no word; stop when writing words and give way to sending, and hand over to MAX when sending.
                        if ((busy || working) && !canSend) {
                            Box(
                                Modifier.size(MaxSize.IconButton).clip(CircleShape)
                                    .clickable(onClickLabel = stringResource(R.string.chat_stop), onClick = onStop),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(MaxIcons.Stop, stringResource(R.string.chat_stop), Modifier.size(26.dp), tint = c.ink)
                            }
                        }
                        if (!(busy || working) || canSend) {
                            // When sending, the white arrow on a black background (main operation); when the input is empty, the gray arrow on a gray background - sending is the main action. The empty state also has a round bottom and +/microphone to open the level, but the gray arrow indicates that it is not available yet. Use token for all, dark theme automatically reverses
                            Box(
                                Modifier.size(MaxSize.IconButton)
                                    .clip(CircleShape)
                                    .background(if (canSend) c.ink else c.neutralSoft)
                                    .clickable(enabled = canSend, onClickLabel = stringResource(R.string.chat_send)) { onSend() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(MaxIcons.Up, stringResource(R.string.chat_send), Modifier.size(20.dp), tint = if (canSend) c.bg else c.ink3)
                            }
                        }
                    }
                }
            }
            if (vh != null) VoiceBarCover(vh, vState, reduceMotion, Modifier.matchParentSize())
            }
            if (vh != null) VoiceSheetHost(vh, onPickSpeech, onOpenVoicePacks)
        }
    }
}
