package com.hmx.assistant.voicecall.ui

import com.hmx.assistant.core.frontdesk.DeskTaskPhase
import android.text.format.DateFormat
import android.view.View
import android.view.ViewParent
import android.view.Window
import android.view.WindowManager
import androidx.compose.animation.animateContentSize
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.delay
import com.hmx.assistant.capsule.sameFrame
import com.hmx.assistant.capsule.previewFrames
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.hmx.assistant.R
import com.hmx.assistant.chat.ui.ChatCopy
import com.hmx.assistant.ui.MarkdownModel
import com.hmx.assistant.ui.MarkdownText
import com.hmx.assistant.ui.theme.MaxColors
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxSize
import com.hmx.assistant.ui.theme.MaxSpace
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import com.hmx.assistant.voicecall.RouteDevice
import com.hmx.assistant.voicecall.VoiceCallFeedItem
import com.hmx.assistant.voicecall.VoiceCallState
import com.hmx.assistant.voicecall.VoiceCallTurn
import com.hmx.assistant.voicecall.voiceCallStatusText
import com.hmx.assistant.chat.ConversationCall
import com.hmx.assistant.chat.ui.callTime
import kotlin.math.abs
import kotlin.math.sin

/**
 * Voice call page: Only put this call (the entire conversation is in the chat page, and the sentences spoken in the call are also listed there). A page in the page stack, following the light/dark and accent colors of App.
 *
 * Top bar: Hide ⌄ + small dot ball (the shape depends on the status) + "Conversing with MAX" and a status (listening to you / thinking / MAX talking /
 * Working/muted; the final state is ended or error copy). In the middle is the dialogue flow: what you say and what MAX says become bubbles in real time (translucent in the middle of speaking),
 * The tasks are step cards, the errors are cards with "retry", and when no one has spoken yet, a big ball is placed in the center. Bottom console: Sound bar + mute / typing /
 * Hang up (with timer)/hands-free; after the end, the console changes to "Return to Chat". Call history and call settings can be accessed from the ⋯ in the upper right corner of the chat page.
 *
 * The page only recognizes the various state flows in [VoiceCallHolder] and does not rely on the presence of the foreground service (see [VoiceCallController]).
 */
@Composable
fun VoiceCallPage(
    call: VoiceCallHolder,
    onCollapse: () -> Unit,
    onOpenTask: (VoiceCallFeedItem.Task) -> Unit = {},
    /** The call record of this conversation includes this call. */
    calls: List<ConversationCall> = emptyList(),
    /** Click on an entry in the call history (or "Last call" at the top of the page): Go to the beginning of the call in the chat. */
    onOpenRecord: (callId: String) -> Unit = {},
) {
    val context = LocalContext.current
    val last = calls.lastOrNull { it.id != call.callId }
    Box(Modifier.fillMaxSize()) {
        val session = call.session
        val state by session.state.collectAsState()
        val turn by session.turn.collectAsState()
        val muted by session.muted.collectAsState()
        val micLevel by session.micLevel.collectAsState()
        val speakerLevel by session.speakerLevel.collectAsState()
        val busy by call.busy.collectAsState()
        val items by call.feed.items.collectAsState()
        val screens by call.screens.collectAsState()
        val device by call.audioRoute.route.collectAsState()
        val clock = rememberCallClock(state)
        val startedAt = rememberStartedAt(state)
        val active = state is VoiceCallState.Active
        val level = when {
            !active -> 0f
            turn == VoiceCallTurn.Speaking -> speakerLevel
            muted -> 0f
            else -> micLevel
        }
        val shape = when {
            state is VoiceCallState.Connecting || state is VoiceCallState.MicCheck -> VoiceCallShape.Web
            busy -> VoiceCallShape.Orbits
            level > VOICE_WAVE_LEVEL -> VoiceCallShape.Wave
            else -> VoiceCallShape.Globe
        }
        val c = MaxTheme.colors
        val ballColors = ballColors(c, failed = state is VoiceCallState.Failed)
        CallPage(
            onCollapse = onCollapse,
            header = {
                VoiceCallBall(shape, level, Modifier.size(34.dp), dotCount = 110, dotRadius = 0.055f, near = ballColors.first, far = ballColors.second)
            },
            status = statusLine(state, turn, muted, busy),
            statusColor = when (state) {
                is VoiceCallState.Active -> c.ok
                is VoiceCallState.Failed -> c.bad
                else -> c.ink3
            },
        ) {
            WatchedScreen(call, items, screens)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                CallFeed(
                    items = items,
                    startedAt = startedAt,
                    failedText = (state as? VoiceCallState.Failed)?.let { voiceCallStatusText(it) },
                    endedText = (state as? VoiceCallState.Ended)?.let { stringResource(R.string.voicecall_ended_after, voiceCallStatusText(it), clock) },
                    onRetry = session::retry,
                    screens = screens,
                    onOpenTask = onOpenTask,
                    onWatch = { call.watching = it },
                    lastCall = last?.let { stringResource(R.string.voicecall_last_call, callTime(context, it.startMs)) to { onOpenRecord(it.id) } },
                )
                // No one has spoken yet: Put a big ball in the middle and don’t leave the page empty
                if (items.isEmpty() && state !is VoiceCallState.Failed && state !is VoiceCallState.Ended) {
                    VoiceCallBall(
                        shape, level, Modifier.align(Alignment.Center).size(200.dp).testTag("voicecall-ball-${shape.name}"),
                        near = ballColors.first, far = ballColors.second,
                    )
                }
            }
            if (state is VoiceCallState.Ended) {
                PillButton(stringResource(R.string.voicecall_back_to_chat), Modifier.navigationBarsPadding().padding(16.dp).testTag("voicecall-back"), onCollapse)
            } else {
                CallDock(
                    active = active,
                    muted = muted,
                    speakerOn = device == RouteDevice.Speaker,
                    level = level,
                    mikaSpeaking = turn == VoiceCallTurn.Speaking,
                    clock = clock,
                    onMute = { session.setMuted(!muted) },
                    onSpeaker = { call.audioRoute.setSpeakerRequested(device != RouteDevice.Speaker) },
                    onSend = session::sendUserText,
                    onHangup = session::hangup,
                )
            }
        }
    }
}

/** The sentence in the top column: After the call is connected, tell whose turn it is, and the rest of the time is the connection/end/error copy. */
@Composable
private fun statusLine(state: VoiceCallState, turn: VoiceCallTurn, muted: Boolean, busy: Boolean): String = when {
    state !is VoiceCallState.Active -> voiceCallStatusText(state)
    muted -> stringResource(R.string.voicecall_status_muted)
    turn == VoiceCallTurn.Speaking -> stringResource(R.string.voicecall_status_speaking)
    // When working, it is waiting for the task, not thinking: it gives priority to saying "It is working. You can continue chatting."
    busy -> stringResource(R.string.voicecall_status_working)
    turn == VoiceCallTurn.Thinking -> stringResource(R.string.voicecall_status_thinking)
    else -> stringResource(R.string.voicecall_status_listening)
}

/** The near/far color of the dot matrix ball: emphasizes the color system, brightens up close, and blends into the background color far away; if it is wrong, it will be replaced with the wrong color. */
private fun ballColors(c: MaxColors, failed: Boolean): Pair<Color, Color> {
    val tone = if (failed) c.bad else c.accent
    return if (c.isDark) lerp(tone, Color.White, 0.45f) to lerp(c.bg, tone, 0.35f)
    else tone to lerp(c.bg, tone, 0.22f)
}

/** Call timing: go after connected, stop at the last value (that's the length of the call) when it ends/fails. */
@Composable
private fun rememberCallClock(state: VoiceCallState): String {
    val last = remember { mutableStateOf("0:00") }
    val clock by produceState(last.value, (state as? VoiceCallState.Active)?.startedAt) {
        val startedAt = (state as? VoiceCallState.Active)?.startedAt ?: return@produceState
        while (true) {
            value = ChatCopy.clock(System.currentTimeMillis() - startedAt)
            last.value = value
            kotlinx.coroutines.delay(250)
        }
    }
    return clock
}

/** The connection time is also retained after the final state (the line "Connected·Time" at the top of the dialogue flow does not disappear). */
@Composable
private fun rememberStartedAt(state: VoiceCallState): Long? {
    val kept = remember { mutableStateOf<Long?>(null) }
    (state as? VoiceCallState.Active)?.let { kept.value = it.startedAt }
    return kept.value
}

/** Full screen, cannot be clicked to collapse Dialog; status bar/navigation bar icons follow dark and light colors. */
@Composable
private fun CallDialog(content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val dark = MaxTheme.colors.isDark
        val bg = MaxTheme.colors.bg
        val view = LocalView.current
        SideEffect {
            val window = view.dialogWindow() ?: return@SideEffect
            // The entire page is opaque and does not need to be darkened later: remove the darkening flag (just adjusting the brightness to 0 is not enough, the system will force the status bar icon to white when it sees the darkening window),
            // The system bar is painted to the background color of the page, no longer revealing a darkened old interface.
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            @Suppress("DEPRECATION")
            window.statusBarColor = bg.toArgb()
            @Suppress("DEPRECATION")
            window.navigationBarColor = bg.toArgb()
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
        content()
    }
}

/** Go up to find the Dialog window that hosts this Compose content; there may be several layers of containers in between, and you cannot just look at the direct parent. */
private fun View.dialogWindow(): Window? {
    var p: ViewParent? = parent
    while (p != null) {
        if (p is DialogWindowProvider) return p.window
        p = p.parent
    }
    return null
}

/** Page skeleton: App background color + top bar (collapse, [header] thumbnail, title, status sentence) + a thin line, [content] below. */
@Composable
private fun CallPage(
    onCollapse: () -> Unit,
    header: @Composable () -> Unit,
    status: String?,
    statusColor: Color,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = MaxTheme.colors
    Column(Modifier.fillMaxSize().background(c.bg)) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().height(MaxSize.TopBar).padding(horizontal = MaxSpace.S8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(MaxSize.IconButton).clip(CircleShape)
                    .clickable(onClickLabel = stringResource(R.string.voicecall_collapse), onClick = onCollapse)
                    .testTag("voicecall-collapse"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(MaxIcons.Chevron, stringResource(R.string.voicecall_collapse), Modifier.size(MaxSize.Icon).graphicsLayer { rotationZ = 90f }, tint = c.ink2)
            }
            Box(Modifier.padding(start = MaxSpace.S4).size(40.dp).background(c.fill, CircleShape), contentAlignment = Alignment.Center) { header() }
            Column(Modifier.weight(1f).padding(start = MaxSpace.S12)) {
                Text(stringResource(R.string.voicecall_title), style = MaxType.BodyStrong, color = c.ink, maxLines = 1)
                if (status != null) {
                    Row(Modifier.testTag("voicecall-status"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(7.dp).background(statusColor, CircleShape))
                        Text(
                            status, style = MaxType.Caption,
                            color = if (statusColor == c.bad) c.bad else c.ink2,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.hair))
        Column(Modifier.weight(1f).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) { content() }
    }
}

/** Dialogue flow: go line + bubble + step card; error card and end line hang at the end. Automatically scroll to the bottom when new content comes in. */
@Composable
private fun CallFeed(
    items: List<VoiceCallFeedItem>,
    startedAt: Long?,
    failedText: String?,
    endedText: String?,
    onRetry: () -> Unit,
    screens: Set<String> = emptySet(),
    onOpenTask: (VoiceCallFeedItem.Task) -> Unit = {},
    onWatch: (String) -> Unit = {},
    /** The words "Last call · 9:20 ›" at the top of the page and what you clicked on; there have been no other calls in this conversation are null. */
    lastCall: Pair<String, () -> Unit>? = null,
) {
    val list = rememberLazyListState()
    val lastText = (items.lastOrNull() as? VoiceCallFeedItem.Said)?.text
    LaunchedEffect(items.size, lastText, failedText, endedText) {
        val count = list.layoutInfo.totalItemsCount
        if (count > 0) list.animateScrollToItem(count - 1)
    }
    val context = LocalContext.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val bubbleMax = maxWidth * 0.8f
        LazyColumn(
            Modifier.fillMaxSize().testTag("voicecall-feed"),
            state = list,
            contentPadding = PaddingValues(horizontal = MaxSpace.Page, vertical = MaxSpace.S12),
            verticalArrangement = Arrangement.spacedBy(MaxSpace.S8),
        ) {
            // Only this call: the "Connected" line goes down; the previous one is in the chat page and "Call History"
            if (lastCall != null) item("last-call") { LastCallLink(lastCall.first, lastCall.second) }
            if (startedAt != null) item("connected") {
                SystemPill(stringResource(R.string.voicecall_connected_at, DateFormat.getTimeFormat(context).format(startedAt)))
            }
            items(items, key = { it.id }) { item ->
                when (item) {
                    is VoiceCallFeedItem.Said -> SaidBubble(item, bubbleMax)
                    is VoiceCallFeedItem.Task -> TaskCard(item, hasScreen = item.running && item.taskId in screens, onOpen = { onOpenTask(item) }, onWatch = { onWatch(item.taskId) })
                }
            }
            if (failedText != null) item("failed") { FailedCard(failedText, onRetry) }
            if (endedText != null) item("ended") { SystemPill(endedText) }
        }
    }
}

/** On the top of the page is a line of small, light-colored text "Last call · 9:20 ›", click on the section in the chat. */
@Composable
private fun LastCallLink(text: String, onClick: () -> Unit) {
    val c = MaxTheme.colors
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            "$text ›",
            Modifier.clip(MaxShapes.Chip).clickable(role = Role.Button, onClick = onClick)
                .padding(horizontal = 10.dp, vertical = 4.dp).testTag("voicecall-last-call"),
            style = MaxType.Hint, color = c.accent,
        )
    }
}

@Composable
private fun SystemPill(text: String) {
    val c = MaxTheme.colors
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            text, Modifier.background(c.fill, MaxShapes.Chip).padding(horizontal = 10.dp, vertical = 4.dp),
            style = MaxType.Hint, color = c.ink3,
        )
    }
}

/** Bubbles for a sentence: what you say is on the right with a lightly emphasized color background (the same as your bubble in chat), MAX what you say is on the left and the bottom of the card is; half of what you say is translucent. */
@Composable
private fun SaidBubble(item: VoiceCallFeedItem.Said, max: androidx.compose.ui.unit.Dp) {
    val c = MaxTheme.colors
    val mine = item.speaker == VoiceCallFeedItem.Speaker.User
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        val shape = if (mine) MaxShapes.UserBubble else MaxShapes.AnswerBubble
        val base = Modifier.widthIn(max = max).alpha(if (item.partial) PARTIAL_ALPHA else 1f).animateContentSize()
        if (mine) {
            // Show what you said/typed as it is
            Text(
                if (item.partial) item.text + "…" else item.text,
                base.background(c.accent.copy(alpha = 0.14f), shape).padding(horizontal = 14.dp, vertical = 10.dp).testTag("voicecall-said-user"),
                style = MaxType.Body, color = c.ink,
            )
        } else {
            // The answer of MAX may contain Markdown (the result of typing the request is the written reply to the task), rendered as in the chat, do not show the asterisk
            MarkdownText(
                item.text, MaxType.Body.copy(color = c.ink),
                base.background(c.surface, shape).border(1.dp, c.hair, shape).padding(horizontal = 14.dp, vertical = 10.dp).testTag("voicecall-said-mika"),
                streaming = item.partial,
            )
        }
    }
}

/**
 * A task sent by the front desk: the title and the current stage, the previous steps are all ticked, the last step is circled when it is done, and ticked when it is completed.
 * If there are too many steps, only the latest [VISIBLE_STEPS] will be shown. Swipe up in the card earlier and scroll back to the bottom automatically when there is new progress.
 * Click once to enter the "running process" of this task (the call is harvested and the ball is connected); when you are doing it and there is a screen, there is an additional "view screen", click on the screen to appear on the call page.
 */
@Composable
private fun TaskCard(item: VoiceCallFeedItem.Task, hasScreen: Boolean, onOpen: () -> Unit, onWatch: () -> Unit) {
    val c = MaxTheme.colors
    Column(
        Modifier.fillMaxWidth().clip(MaxShapes.Card)
            .background(c.surface, MaxShapes.Card).border(1.dp, c.hair, MaxShapes.Card)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.voicecall_task_open), onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 12.dp).animateContentSize().testTag("voicecall-task"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.title, style = MaxType.Label, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    stringResource(phaseText(item.phase)), style = MaxType.Label, color = c.ink2,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            if (hasScreen) {
                Row(
                    Modifier.padding(start = 8.dp).clip(MaxShapes.Chip).background(c.accent.copy(alpha = 0.12f), MaxShapes.Chip)
                        .clickable(role = Role.Button, onClick = onWatch)
                        .padding(horizontal = 8.dp, vertical = 3.dp).testTag("voicecall-task-screen"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(MaxIcons.Screens, null, Modifier.size(13.dp), tint = c.accent)
                    Text(stringResource(R.string.voicecall_task_screen), Modifier.padding(start = 4.dp), style = MaxType.Hint, color = c.accent)
                }
            }
            Icon(MaxIcons.Chevron, null, Modifier.padding(start = 6.dp).size(14.dp), tint = c.ink3)
        }
        TaskSteps(item)
    }
}

/** Steps in the card: When there are more than [VISIBLE_STEPS], the window is only as high as the latest few steps and can be slid inside; when new progress comes, scroll to the bottom. */
@Composable
private fun TaskSteps(item: VoiceCallFeedItem.Task) {
    val c = MaxTheme.colors
    val steps = item.steps
    if (steps.isEmpty()) return
    val scroll = rememberScrollState()
    val heights = remember(item.taskId) { mutableStateMapOf<Int, Int>() }
    val density = LocalDensity.current
    val windowed = steps.size > VISIBLE_STEPS
    val window = if (windowed) {
        val tail = (steps.size - VISIBLE_STEPS until steps.size).map { heights[it] }
        if (tail.all { it != null }) with(density) { tail.sumOf { it ?: 0 }.toDp() } else null
    } else null
    LaunchedEffect(steps.size, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    Column(
        (if (windowed) Modifier.then(if (window != null) Modifier.height(window) else Modifier.heightIn(max = STEPS_WINDOW_FALLBACK)).verticalScroll(scroll) else Modifier)
            .fillMaxWidth().testTag("voicecall-task-steps"),
    ) {
        steps.forEachIndexed { index, step ->
            val running = item.running && index == steps.lastIndex
            Row(Modifier.onSizeChanged { heights[index] = it.height }.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                    if (running) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = c.accent, strokeWidth = 2.dp)
                    } else {
                        Box(Modifier.size(16.dp).background(c.okSoft, CircleShape), contentAlignment = Alignment.Center) {
                            Icon(MaxIcons.Check, null, Modifier.size(11.dp), tint = c.ok)
                        }
                    }
                }
                // The step line may be the beginning of the task reply, with Markdown; it is not typed in a line of small characters, remove the symbol, and put it into one line
                val plain = remember(step) { MarkdownModel.toPlainText(step).replace(LINE_BREAKS, " ") }
                Text(
                    plain, Modifier.padding(start = 10.dp), style = MaxType.Body,
                    color = if (running) c.ink else c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun FailedCard(text: String, onRetry: () -> Unit) {
    val c = MaxTheme.colors
    Row(
        Modifier.fillMaxWidth().background(c.badSoft, MaxShapes.Card).padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, Modifier.weight(1f), style = MaxType.Body, color = c.bad)
        Box(
            Modifier.clip(MaxShapes.Button).background(c.bad).clickable(onClick = onRetry)
                .padding(horizontal = 16.dp, vertical = 8.dp).testTag("voicecall-retry"),
        ) {
            Text(stringResource(R.string.voicecall_retry), style = MaxType.Label, color = Color.White)
        }
    }
}

/**
 * Bottom console: sound bar (accent color when you speak, secondary ink color when MAX speak, lay flat when mute), expandable typing row,
 * A row of buttons: mute, typing, hang up (with timer), hands-free. Mute and typing are not available until connected.
 */
@Composable
private fun CallDock(
    active: Boolean,
    muted: Boolean,
    speakerOn: Boolean,
    level: Float,
    mikaSpeaking: Boolean,
    clock: String,
    onMute: () -> Unit,
    onSpeaker: () -> Unit,
    onSend: (String) -> Unit,
    onHangup: () -> Unit,
) {
    val c = MaxTheme.colors
    var typing by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().imePadding()
            .padding(horizontal = MaxSpace.S12, vertical = MaxSpace.S8)
            .background(c.surface, MaxShapes.Sheet).border(1.dp, c.hair, MaxShapes.Sheet)
            .padding(MaxSpace.S12),
    ) {
        LevelBars(level, color = if (mikaSpeaking) c.ink2 else if (muted) c.ink3 else c.accent, Modifier.fillMaxWidth().height(30.dp))
        if (typing && active) TypeLine(onSend, Modifier.padding(top = MaxSpace.S8))
        Row(Modifier.fillMaxWidth().padding(top = MaxSpace.S8), verticalAlignment = Alignment.CenterVertically) {
            RoundToggle(
                if (muted) MaxIcons.MicOff else MaxIcons.Mic,
                stringResource(if (muted) R.string.voicecall_unmute else R.string.voicecall_mute),
                on = muted, enabled = active, tag = "voicecall-mute", onClick = onMute,
            )
            Spacer(Modifier.size(MaxSpace.S8))
            RoundToggle(
                MaxIcons.Keyboard, stringResource(R.string.voicecall_keyboard),
                on = typing && active, enabled = active, tag = "voicecall-keyboard",
            ) { typing = !typing }
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.height(48.dp).clip(CircleShape).background(c.bad)
                    .clickable(onClickLabel = stringResource(R.string.voicecall_hangup), onClick = onHangup)
                    .padding(horizontal = 20.dp).testTag("voicecall-hangup"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(MaxIcons.HangUp, stringResource(R.string.voicecall_hangup), Modifier.size(22.dp), tint = Color.White)
                Text(clock, Modifier.padding(start = 6.dp).testTag("voicecall-clock"), style = MaxType.BodyStrong, color = Color.White)
            }
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.size(48.dp + MaxSpace.S8))
            RoundToggle(MaxIcons.Sound, stringResource(R.string.voicecall_speaker), on = speakerOn, enabled = true, tag = "voicecall-speaker", onClick = onSpeaker)
        }
    }
}

/** Circular switch button: Normally light ink color icon, reverse color when turned on (ink color background, background color icon). */
@Composable
private fun RoundToggle(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    on: Boolean,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val c = MaxTheme.colors
    Box(
        Modifier.size(48.dp).alpha(if (enabled) 1f else 0.4f).clip(CircleShape)
            .background(if (on) c.ink else c.fill)
            .clickable(enabled = enabled, onClickLabel = label, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(MaxSize.Icon), tint = if (on) c.bg else c.ink)
    }
}

/** Typing line: Typing goes the same way as speaking, and sending out the same words as speaking enters the conversation flow. */
@Composable
private fun TypeLine(onSend: (String) -> Unit, modifier: Modifier = Modifier) {
    val c = MaxTheme.colors
    var text by remember { mutableStateOf("") }
    Row(
        modifier.fillMaxWidth().background(c.fill, MaxShapes.Composer).padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f)) {
            if (text.isEmpty()) Text(stringResource(R.string.voicecall_input_hint), style = MaxType.Body, color = c.ink3, maxLines = 1)
            BasicTextField(
                text, { text = it }, Modifier.fillMaxWidth().testTag("voicecall-input"),
                textStyle = MaxType.Body.copy(color = c.ink), cursorBrush = SolidColor(c.accent), maxLines = 3,
            )
        }
        val canSend = text.isNotBlank()
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(if (canSend) c.accent else Color.Transparent)
                .clickable(enabled = canSend, onClickLabel = stringResource(R.string.chat_send)) {
                    onSend(text)
                    text = ""
                }
                .testTag("voicecall-send"),
            contentAlignment = Alignment.Center,
        ) {
            Icon(MaxIcons.Up, stringResource(R.string.chat_send), Modifier.size(18.dp), tint = if (canSend) c.onAccent else c.ink3)
        }
    }
}

/** Sound wave bar: a row of vertical bars, high in the middle and low on both sides. The height fluctuates with [level]. When the system turns off the animation, it only changes with the level and does not swing by itself. */
@Composable
private fun LevelBars(level: Float, color: Color, modifier: Modifier = Modifier) {
    val reduceMotion = MaxTheme.reduceMotion
    var timeNanos by remember { mutableLongStateOf(0L) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, reduceMotion) {
        if (reduceMotion) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) withFrameNanos { timeNanos = it }
        }
    }
    val smooth = remember { floatArrayOf(0f) }
    Canvas(modifier) {
        smooth[0] += (level - smooth[0]) * 0.3f
        val t = timeNanos / 1e9f
        val bars = BAR_COUNT
        val barW = 3.dp.toPx()
        val gap = 3.dp.toPx()
        val total = bars * barW + (bars - 1) * gap
        val startX = (size.width - total) / 2f
        val minH = 4.dp.toPx()
        for (i in 0 until bars) {
            val centerFall = 1f - abs(i - (bars - 1) / 2f) / (bars / 1.6f)
            val wobble = if (reduceMotion) 1f else 0.45f + 0.55f * abs(sin(i * 1.7f + t * 9f))
            val h = (minH + smooth[0] * 2.2f * centerFall * wobble * size.height).coerceIn(minH, size.height)
            drawRoundRect(
                color, Offset(startX + i * (barW + gap), (size.height - h) / 2f), Size(barW, h),
                cornerRadius = CornerRadius(barW / 2f),
            )
        }
    }
}

private const val BAR_COUNT = 28
private val LINE_BREAKS = Regex("\\s*\\n+\\s*")

@Composable
private fun PillButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = MaxTheme.colors
    Box(
        modifier.clip(MaxShapes.Button).background(c.accent).clickable(onClick = onClick)
            .padding(horizontal = 28.dp, vertical = 12.dp),
    ) {
        Text(label, style = MaxType.BodyStrong, color = c.onAccent)
    }
}

/**
 * Enter the door before the call: no permission, permission denied, no credentials, configured protocol does not support calls, each occupies one page;
 * All buttons are provided within the page, and no system boxes pop up automatically.
 */
enum class VoiceCallGateStage { NeedPermission, PermissionDenied, NeedCredentials, UnsupportedProtocol, NeedListenSpeak }

/**
 * Access control page: The same skeleton as the call page (App background color, the same top bar), a quiet ball in the middle + description + main button.
 * [stage] Decide on copywriting and main buttons: Request permission / Go to settings / Go to configuration.
 */
@Composable
fun VoiceCallGate(
    stage: VoiceCallGateStage,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onGoConfigure: () -> Unit,
    onCollapse: () -> Unit,
) {
    CallDialog {
        val c = MaxTheme.colors
        val ballColors = ballColors(c, failed = false)
        CallPage(
            onCollapse = onCollapse,
            header = { VoiceCallBall(VoiceCallShape.Globe, 0f, Modifier.size(34.dp), dotCount = 110, dotRadius = 0.055f, near = ballColors.first, far = ballColors.second) },
            status = null,
            statusColor = c.ink3,
        ) {
            val title: String
            val body: String
            val action: String
            val go: () -> Unit
            when (stage) {
                VoiceCallGateStage.NeedPermission -> {
                    title = stringResource(R.string.voicecall_mic_needed_title)
                    body = stringResource(R.string.voicecall_mic_needed_body)
                    action = stringResource(R.string.voicecall_mic_allow)
                    go = onRequestPermission
                }
                VoiceCallGateStage.PermissionDenied -> {
                    title = stringResource(R.string.voicecall_mic_needed_title)
                    body = stringResource(R.string.voicecall_mic_denied_body)
                    action = stringResource(R.string.voice_permission_open)
                    go = onOpenSettings
                }
                VoiceCallGateStage.NeedCredentials -> {
                    title = stringResource(R.string.voicecall_setup_title)
                    body = stringResource(R.string.voicecall_setup_body)
                    action = stringResource(R.string.voicecall_go_setup)
                    go = onGoConfigure
                }
                VoiceCallGateStage.NeedListenSpeak -> {
                    title = stringResource(R.string.voicecall_standard_title)
                    body = stringResource(R.string.voicecall_standard_body)
                    action = stringResource(R.string.voicecall_go_setup)
                    go = onGoConfigure
                }
                VoiceCallGateStage.UnsupportedProtocol -> {
                    title = stringResource(R.string.voicecall_protocol_title)
                    body = stringResource(R.string.voicecall_protocol_body)
                    action = stringResource(R.string.voicecall_go_setup)
                    go = onGoConfigure
                }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().navigationBarsPadding().padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                VoiceCallBall(VoiceCallShape.Globe, 0f, Modifier.size(160.dp).alpha(0.7f), near = ballColors.first, far = ballColors.second)
                Text(title, Modifier.padding(top = MaxSpace.S24), style = MaxType.Title, color = c.ink, textAlign = TextAlign.Center)
                Text(body, Modifier.padding(top = 10.dp), style = MaxType.Body, color = c.ink2, textAlign = TextAlign.Center)
                PillButton(action, Modifier.padding(top = MaxSpace.S20).testTag("voicecall-gate-action"), go)
            }
        }
    }
}

/** The words "stage" on the task card. */
private fun phaseText(phase: DeskTaskPhase): Int = when (phase) {
    DeskTaskPhase.Running, DeskTaskPhase.Queued -> R.string.voicecall_task_running
    DeskTaskPhase.NeedsYou -> R.string.voicecall_see_task_page
    DeskTaskPhase.Done -> R.string.voicecall_task_done
    DeskTaskPhase.Failed -> R.string.voicecall_task_failed
    DeskTaskPhase.Cancelled -> R.string.voicecall_task_cancelled
}

/** Make the content that existed before the call started (and what was said in the middle of the conversation) lighter and separate from what was said on the phone. */
private const val PARTIAL_ALPHA = 0.6f

/** The number of steps usually shown on the task card. */
private const val VISIBLE_STEPS = 2

/** Before you can measure the height of the latest steps, press this height in the step window first. */
private val STEPS_WINDOW_FALLBACK = 64.dp

/** The task I was looking at had no screen (finished, screen released), and the panel stopped at the last frame for so long and then closed. */
private const val SCREEN_LINGER_MS = 2_000L

/**
 * The virtual screen panel at the top of the call page: it only appears after the user clicks "View Screen" on the task card, and can only be viewed;
 * The title is that task, × Close. There is no screen for that task. It stops at the last frame [SCREEN_LINGER_MS] and then closes itself.
 */
@Composable
private fun WatchedScreen(call: VoiceCallHolder, items: List<VoiceCallFeedItem>, screens: Set<String>) {
    val watching = call.watching ?: return
    val source = remember(watching) { call.frames(watching) }
    val live = watching in screens && source != null
    LaunchedEffect(watching, live) {
        if (!live) {
            if (source != null) delay(SCREEN_LINGER_MS)
            if (call.watching == watching) call.watching = null
        }
    }
    if (source == null) return
    val c = MaxTheme.colors
    val title = items.filterIsInstance<VoiceCallFeedItem.Task>().firstOrNull { it.taskId == watching }?.title.orEmpty()
    val frames = remember(source) { source.filterNotNull().previewFrames(same = ::sameFrame) }
    val frame by frames.collectAsState(initial = null)
    Column(
        Modifier.fillMaxWidth().padding(start = MaxSpace.Page, end = MaxSpace.Page, top = MaxSpace.S8)
            .clip(MaxShapes.Card).background(c.surface, MaxShapes.Card).border(1.dp, c.hair, MaxShapes.Card)
            .testTag("voicecall-screen-panel"),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(MaxIcons.Screens, null, Modifier.size(14.dp), tint = c.accent)
            Text(
                title, Modifier.weight(1f).padding(start = 6.dp), style = MaxType.Label, color = c.ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Box(
                Modifier.size(MaxSize.IconButton).clip(CircleShape)
                    .clickable(onClickLabel = stringResource(R.string.voicecall_screen_close)) { call.watching = null }
                    .testTag("voicecall-screen-close"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(MaxIcons.Close, stringResource(R.string.voicecall_screen_close), Modifier.size(16.dp), tint = c.ink2)
            }
        }
        Box(
            Modifier.fillMaxWidth().height(SCREEN_PANEL_HEIGHT).padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
                .clip(MaxShapes.Tile).background(c.fill),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = frame
            if (bmp == null) {
                CircularProgressIndicator(Modifier.size(20.dp), color = c.accent, strokeWidth = 2.dp)
            } else {
                Image(bmp.asImageBitmap(), title, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            }
        }
    }
}

/** The height of the image in the virtual screen panel on the call page. */
private val SCREEN_PANEL_HEIGHT = 260.dp
