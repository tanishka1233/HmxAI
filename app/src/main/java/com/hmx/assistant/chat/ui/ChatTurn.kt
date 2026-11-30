package com.hmx.assistant.chat.ui

import com.hmx.assistant.core.agent.GoalChecklist
import com.hmx.assistant.core.agent.QuoteMessage
import com.hmx.assistant.core.agent.AttachedPage
import com.hmx.assistant.ui.components.DirectionalIcon
import android.widget.Toast
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.cap.web.KeptPage
import com.hmx.assistant.takeover.Takeover
import com.hmx.assistant.task.SteerNote
import com.hmx.assistant.task.SteerState
import com.hmx.assistant.task.unconsumed
import com.hmx.assistant.ui.components.floatShadow
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.hmx.assistant.browser.ui.SentPage
import com.hmx.assistant.settings.ui.StatusCopy
import com.hmx.assistant.ui.MarkdownModel
import com.hmx.assistant.ui.MarkdownText

/** Brief highlight of the jump target row: a full-width light background that fades out after about 1.8 seconds. */
@Composable
internal fun JumpHighlight(active: Boolean, reduceMotion: Boolean, content: @Composable () -> Unit) {
    val c = MaxTheme.colors
    val alpha by animateFloatAsState(if (active) 1f else 0f, if (reduceMotion) snap() else tween(260), label = "jump-highlight")
    Box(
        Modifier.fillMaxWidth()
            .background(c.accent.copy(alpha = 0.12f * alpha), MaxShapes.Card),
    ) { content() }
}

internal fun LazyListScope.exchange(
    index: Int, ex: Exchange, conversationId: String?, stage: Takeover.Stage, vm: ChatViewModel, reduceMotion: Boolean, backgroundNote: Boolean,
    openRun: (String) -> Unit,
    kept: KeptPage? = null,
    /** Line key to highlight when jumping from search or library. */
    highlightKey: String? = null,
    /** Two new running entries after the final state: true continue from the summary breakpoint, false restart according to the original target. */
    recover: (Boolean) -> Unit = {},
    /** The front desk reply is immediately below the previous front desk reply (MAX burst): the upper left corner is smaller and closer to the previous one. */
    joinedAbove: Boolean = false,
    /** The next front desk reply is immediately below this one. */
    joinedBelow: Boolean = false,
) {
    // One round at the front desk: the user’s words, the front desk’s reply; do not follow the set of steps and status cards of the task
    if (ex.deskReply != null) {
        deskExchange(index, ex, conversationId, reduceMotion, highlightKey, joinedAbove, joinedBelow)
        return
    }
    if (ex.goal.isNotEmpty()) item("u$index") {
        JumpHighlight(highlightKey == "u$index", reduceMotion) { UserBubble(ex.goal, conversationId, key = "u$index") }
    }
    val paused = ex.status is ExchangeStatus.Paused || ex.status is ExchangeStatus.WaitingUnlock ||
        ex.status is ExchangeStatus.NeedsTakeover || ex.status is ExchangeStatus.NeedsConfirmation ||
        ex.status is ExchangeStatus.NeedsInput || ex.status is ExchangeStatus.Queued
    val active = ex.status.isActive()
    val answering = ex.status == ExchangeStatus.Working && !ex.draft.isNullOrBlank()
    // Interjection: Inserting into a step as a step on the right side while working (see [StepLine]); not following up when running the step (ending, or writing a summary)
    // A weakened small text below the user message distinguishes the master from the previous master dialogue. Withdrawn comments are not displayed.
    val steers = ex.steers.filterNot { it.state == SteerState.Withdrawn }
    if (active && !answering) {
        item("s$index") { WorkBlock(ex, steers.map { it.text }, reduceMotion, backgroundNote, vm::openConversation, openRun) }
    } else {
        steers.forEach { n ->
            item("m$index-${n.id}") {
                JumpHighlight(highlightKey == "m$index-${n.id}", reduceMotion) { SteerSupplement(n.text) }
            }
        }
    }
    ex.draft?.takeIf(String::isNotBlank)?.let { draft -> item("d$index") { DraftText(draft, ex.waitingForModel) } }
    item("r$index") {
        JumpHighlight(highlightKey == "r$index", reduceMotion) {
            StatusCard(ex.status, stage, vm, ex.recordedRun, "r$index", conversationId = conversationId, recover = recover)
        }
    }
    // The page left running in the background after this round: If it is still open, there is a green line (it can be turned off), and if it is turned off, there is a reason.
    keptPageRow(index, ex, kept, vm::closeKeptPage)
    if (ex.audios.isNotEmpty()) item("au$index") { GeneratedAudioCards(ex.audios, vm) }
    if (ex.photos.isNotEmpty()) item("p$index") {
        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) { GeneratedPhotos(ex.photos, conversationId, 292.dp) }
    }
    if (ex.videos.isNotEmpty()) item("vi$index") { GeneratedVideoCards(ex.videos, vm) }
    if (ex.files.isNotEmpty()) item("f$index") {
        JumpHighlight(highlightKey == "f$index", reduceMotion) { FileCards(ex.files) }
    }
    learningNotes(index, ex, vm)
}

/**
 * The interjection is divided into two paragraphs: the one before the first sentence ([SteerState.unconsumed]) that has not yet been handed over to the model, and the one after it together with it.
 * The answer to "Growing Out" is listed in the middle of the two paragraphs.
 */
internal fun steersAroundDraft(steers: List<SteerNote>): Pair<List<SteerNote>, List<SteerNote>> {
    val visible = steers.filterNot { it.state == SteerState.Withdrawn }
    val first = visible.indexOfFirst { it.state.unconsumed }.let { if (it < 0) visible.size else it }
    return visible.take(first) to visible.drop(first)
}

/**
 * The long-pressed [key] is given when the mobile phone that has not been taken away from the model is interfering in the ongoing Q&A. The menu provides withdrawal and editing accordingly (see [editableSteer] for editing).
 * The computer-added ([SteerNote.remote]) will not be given: the editor will turn the words that only belong to the current task into mobile phone interruptions, and may be converted to the next thing; whether to withdraw or not is decided by the computer.
 */
internal fun withdrawableSteer(exchanges: List<Exchange>, key: String): SteerNote? = exchanges.mapIndexedNotNull { i, ex ->
    if (ex.status.isActive()) ex.steers.firstOrNull { key == "m$i-${it.id}" && it.state.unconsumed && !it.remote } else null
}.firstOrNull()

internal fun ExchangeStatus.isActive() =
    this !is ExchangeStatus.Done && this !is ExchangeStatus.Failed && this !is ExchangeStatus.Cancelled

/**
 * User's words: Light blue background bubble (dark characters), rounded corners 20, bottom right corner 6, maximum width 80%. [note] is where the interjection goes.
 * When taking the user's current screen, there is a screenshot thumbnail and "Your current screen · App · Moment", with the postscript in the bubble below (see [UserMessage]).
 * When you bring attachments, there are photo grids and file cards on top (see [SentAttachments]). Click on the view page in App to see it. If you are writing, a new bubble will appear below, and the lines of the path will not be displayed.
 * When a previous message is quoted, the top one is quoted (see [SentQuote]). Long press the bubble to pop up copy/quote/select text ([key] to identify which one, see [MessageArea]).
 * When asked about a page on the browser page, the top is "webpage·website" and the selected word (see [SentPage]), but those lines of the page description are not displayed.
 */
@Composable
internal fun UserBubble(text: String, conversationId: String?, note: String? = null, key: String = "") {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val paged = remember(text) { AttachedPage.parse(text) }
    val quoted = remember(text) { QuoteMessage.parse(paged.words) }
    val attached = remember(text) { AttachmentMessage.parse(quoted.words) }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 14.dp), contentAlignment = Alignment.CenterEnd) {
        val max = maxWidth * 0.8f
        Column(horizontalAlignment = Alignment.End) {
            paged.page?.let { SentPage(it, max) }
            quoted.quote?.let { SentQuote(it, max) }
            if (attached.hasAttachments) {
                SentAttachments(attached, conversationId, max) { item ->
                    val id = conversationId ?: return@SentAttachments
                    scope.launch { if (!AttachFiles.openSent(context, id, item.path)) Toast.makeText(context, AttachCopy.GONE, Toast.LENGTH_SHORT).show() }
                }
            }
            if (attached.hasAttachments && attached.words.isNotEmpty()) Spacer(Modifier.size(6.dp))
            if ((!attached.hasAttachments || attached.words.isNotEmpty()) && (paged.page == null || quoted.words.isNotEmpty())) UserMessage(conversationId, attached.words.takeIf { attached.hasAttachments } ?: quoted.words, ChatThumbWidth) { words ->
                // The user bubble is a solid light accent color + dark text: the selected background color is a slightly darker accent color, and the handle is still the accent color (drawn outside the bubble)
                val colors = MaxTheme.colors
                val bubble = colors.userBubble
                CompositionLocalProvider(LocalTextSelectionColors provides TextSelectionColors(colors.accent, colors.accent.copy(alpha = 0.3f))) {
                    MessageArea(
                        key, QuoteMessage.From.You, words, "selectable-user",
                        Modifier.widthIn(max = max).background(bubble, MaxShapes.UserBubble),
                        lifted = { LiftedMessage(MaxShapes.UserBubble, bubble) { UserBubbleText(words) } },
                    ) { UserBubbleText(words) }
                }
            }
            note?.let { Text(it, Modifier.padding(top = 3.dp, end = 4.dp), style = MaxType.Hint, color = MaxTheme.colors.ink3) }
        }
    }
}

@Composable
private fun UserBubbleText(words: String) {
    Text(words, Modifier.padding(horizontal = 13.dp, vertical = 9.dp), style = BubbleText, color = MaxTheme.colors.ink)
}

/** The message raised by long pressing: [color] bottom, with shadow; when it is too long (up to half the screen) only the top is exposed, and the bottom is cropped. */
@Composable
private fun LiftedMessage(shape: Shape, color: Color, content: @Composable () -> Unit) {
    Box(
        Modifier.floatShadow(MaxTheme.colors, shape).background(color, shape).clip(shape)
            .wrapContentHeight(Alignment.Top, unbounded = true),
    ) { content() }
}

/** The width of the screenshot thumbnail in the conversation page. */
private val ChatThumbWidth = 110.dp

/** Generating answers: placed on the same light gray background as completed answers. */
@Composable
private fun DraftText(text: String, generating: Boolean) {
    MarkdownText(
        text, AnswerText.copy(color = MaxTheme.colors.ink),
        Modifier.padding(bottom = ReplyGap).answerSurface(), streaming = generating,
    )
}

/** After the end of the interjection, weaken the small print: right-aligned, a little lighter than the main text, immediately below the user message, and distinguish the master from the main answer. */
@Composable
private fun SteerSupplement(text: String) {
    Box(
        Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Text(text, Modifier.padding(horizontal = 4.dp), style = SupplementText, color = MaxTheme.colors.inkSoft)
    }
}

/** Interjection during work as "right-side insertion step": light blue capsule, right-aligned, differentiated from the model step on the left. */
@Composable
private fun SteerStepPill(text: String) {
    val c = MaxTheme.colors
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.End) {
        Text(
            text,
            Modifier.background(c.accentSoft, SteerPillShape).clip(SteerPillShape).padding(horizontal = 12.dp, vertical = 6.dp),
            style = StepText, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * An answer from MAX: Press and hold to pop up copy/quote/select text (see [MessageArea]). What you copy and quote is the plain text without the Markdown symbol;
 * [modifier] is the bottom of the answer, and the one that is lifted up is the same word on the white card. When selecting text, the selection handle is in a separate pop-up window, and dragging the handle will not bring out the sidebar.
 */
@Composable
internal fun AnswerArea(key: String, answer: String, modifier: Modifier, content: @Composable () -> Unit) {
    val plain = remember(answer) { MarkdownModel.toPlainText(answer) }
    MessageArea(
        key, QuoteMessage.From.MAX, plain, "selectable-answer", modifier,
        lifted = {
            LiftedMessage(MaxShapes.AnswerBubble, MaxTheme.colors.surface) {
                MarkdownText(answer, AnswerText.copy(color = MaxTheme.colors.ink), Modifier.padding(horizontal = 14.dp, vertical = 12.dp), streaming = false)
            }
        },
    ) { content() }
}

/** The distance between several replies following the same sentence. */
internal val ReplyGap = 8.dp

/**
 * MAX The bottom line of the answer: The light color is a light gray solid color, and the dark color is a one-level brighter solid color; no transparency or shadowing. Lower left tail corner.
 * The short one is close to the width of the word, and the long one is full; this is used for front desk replies, reports, and traditional responses.
 */
@Composable
internal fun Modifier.answerSurface(joinedAbove: Boolean = false): Modifier =
    background(MaxTheme.colors.answer, if (joinedAbove) MaxShapes.AnswerBubbleJoined else MaxShapes.AnswerBubble)
        .padding(horizontal = 13.dp, vertical = 10.dp)

/** MAX The distance between two replies in a burst. */
internal val JoinedReplyGap = 3.dp

/**
 * Is the [i] round of front-end replies immediately below the previous round of front-end replies: If there is no user in this round, the previous round of replies will be drawn.
 * There is no time line or call line in between.
 */
internal fun replyJoinsAbove(exchanges: List<Exchange>, i: Int, calls: CallMarks): Boolean {
    if (i <= 0 || i > exchanges.lastIndex) return false
    val ex = exchanges[i]
    val prev = exchanges[i - 1]
    if (ex.deskReply == null || ex.goal.isNotEmpty() || !deskReplyShown(ex) || !deskReplyShown(prev)) return false
    return calls.before(i).isEmpty() && timeMarkAt(exchanges, i, calls) == null
}

// ---------- Progress ----------

/**
 * In progress: a line of status (breathing point + current progress + time), and a vertical line of steps below (finished gray dots, current blue dots; when I stop and wait for you, the current step is an orange dot).
 * The bottom line of small words when operating the phone in the background.
 */
@Composable
internal fun WorkBlock(
    ex: Exchange, steers: List<String>, reduceMotion: Boolean, backgroundNote: Boolean,
    openConversation: (String) -> Unit = {}, openRun: (String) -> Unit,
) {
    val c = MaxTheme.colors
    val paused = ChatCopy.paused(ex.status)
    val elapsed = rememberElapsed(ex.startedAt)
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 24.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BreathingDot(paused, reduceMotion)
            Text(
                ChatCopy.progressLine(ex),
                // While waiting for the phone to be seated, click this line to occupy the conversation on the phone
                Modifier.weight(1f).then(ex.seatHolder?.let { id -> Modifier.clickable(role = Role.Button) { openConversation(id) } } ?: Modifier),
                style = NowText, color = c.ink,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (elapsed != null) Text(ChatCopy.clock(elapsed), style = ClockText, color = c.ink3)
        }
        ex.goals?.let { GoalChecklistRow(it, ex.runId) }
        if (ex.steps.isNotEmpty() || steers.isNotEmpty()) StepLine(ex.steps, ex.stepActions, steers, live = true, paused = paused)
        // When running, you can enter the running process (the page continues to grow by the second); after the end, the line "Done N steps · View process" is included.
        ex.recordedRun?.let { id ->
            Row(
                Modifier.padding(top = 2.dp).clip(MaxShapes.Pill).clickable(role = Role.Button) { openRun(id) }
                    .padding(horizontal = 4.dp, vertical = 4.dp).testTag("work-view-process"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.chat_view_process), style = DoneText, color = c.ink3)
                DirectionalIcon(MaxIcons.Chevron, null, Modifier.size(12.dp), tint = c.ink3)
            }
        }
        if (backgroundNote) {
            Row(
                Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(MaxIcons.Eye, null, Modifier.size(15.dp), tint = c.ink3)
                Text(ChatCopy.BACKGROUND_NOTE, style = NoteText, color = c.ink3)
            }
        }
    }
}

@Composable
private fun GoalChecklistRow(goals: GoalChecklist, runId: String?) {
    val c = MaxTheme.colors
    var expanded by rememberSaveable(runId) { mutableStateOf(false) }
    Column {
        Row(
            Modifier.clickable(role = Role.Button) { expanded = !expanded }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(StatusCopy.goals(goals), style = NoteText, color = c.ink2)
            Icon(MaxIcons.Chevron, null, Modifier.size(16.dp).rotate(if (expanded) -90f else 90f), tint = c.ink3)
        }
        if (expanded) goals.items.forEachIndexed { i, goal ->
            Text("${if (i + 1 in goals.confirmed) "✓" else "○"}  $goal", style = NoteText, color = c.ink2)
        }
    }
}

/** The elapsed time from [startedAt] is updated every second; when the starting time is unknown (0), it is null. */
@Composable
private fun rememberElapsed(startedAt: Long): Long? {
    if (startedAt <= 0L) return null
    val now by produceState(System.currentTimeMillis(), startedAt) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000L - value % 1_000L)
        }
    }
    return (now - startedAt).coerceAtLeast(0L)
}

private enum class Dot { Done, Current, Paused, Dim }

/**
 * Vertical steps. When [live], the last step is marked with a blue or orange dot according to the current status of the task; when running, only the most recent [ChatCopy.VISIBLE_STEPS] step is listed.
 * Click on the harvest line in front to see it all.
 */
@Composable
private fun StepLine(steps: List<StepRow>, actions: Map<Int, List<StepAction>>, steers: List<String>, live: Boolean, paused: Boolean) {
    val c = MaxTheme.colors
    var all by rememberSaveable { mutableStateOf(!live) }
    // Which steps have been clicked: Press the serial number on this screen to mark it, and the list will not become cluttered as it becomes longer.
    val expanded = remember { mutableStateMapOf<Int, Boolean>() }
    // Only give the "expand/collapse" switch when the number of steps is enough to be folded (more than the most recent steps listed on this screen)
    val collapsible = steps.size > ChatCopy.VISIBLE_STEPS
    val hidden = if (all) 0 else (steps.size - ChatCopy.VISIBLE_STEPS).coerceAtLeast(0)
    Column(
        Modifier.padding(top = 6.dp).fillMaxWidth().drawBehind {
            val x = StepRail.toPx()
            drawLine(c.hair, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
        },
    ) {
        // Top switch: "There are N steps ahead" when folded, "Collapse" when expanded, click to switch back and forth
        if (collapsible) {
            val label = if (all) stringResource(R.string.collapse) else ChatCopy.earlierSteps(hidden)
            StepItem(label, "", Dot.Dim, current = false, link = true, onClick = { all = !all })
        }
        val visible = steps.drop(hidden)
        visible.forEachIndexed { i, row ->
            val key = hidden + i
            val isLast = key == steps.lastIndex
            // User Interjection: One step on the right, inserted between the completed step and the current step
            if (isLast) steers.forEach { SteerStepPill(it) }
            val dot = when {
                live && isLast && paused -> Dot.Paused
                live && isLast && row.state == StepState.Run -> Dot.Current
                row.state == StepState.Dim -> Dot.Dim
                else -> Dot.Done
            }
            val open = expanded[key] == true
            val detail = actions[row.step].orEmpty()
            StepItem(
                row.text, row.subtitle, dot, current = dot == Dot.Current || dot == Dot.Paused,
                actions = detail, open = open,
                // You can click on it only if you have specific actions: Click on it to see what this step actually did, what it was correct for, and what the result was.
                onClick = if (detail.isEmpty()) null else ({ expanded[key] = !open }),
            )
        }
        // When there is no step yet (just handed over the task to interrupt), only the step of interrupting is displayed.
        if (visible.isEmpty()) steers.forEach { SteerStepPill(it) }
        // "Retract" at the bottom: After unfolding, you can slide it to the bottom and retract it without climbing back.
        if (all && collapsible) {
            StepItem(stringResource(R.string.collapse), "", Dot.Dim, current = false, link = true, onClick = { all = false })
        }
    }
}

@Composable
private fun StepItem(
    text: String, subtitle: String, dot: Dot, current: Boolean, link: Boolean = false, onClick: (() -> Unit)? = null,
    actions: List<StepAction> = emptyList(), open: Boolean = false,
) {
    val c = MaxTheme.colors
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Row(
        Modifier.fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClickLabel = stringResource(if (open) R.string.collapse else R.string.chat_expand_steps), onClick = onClick)
                } else Modifier,
            )
            .heightIn(min = 28.dp).padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(StepRail * 2), contentAlignment = Alignment.Center) { StepDot(dot) }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text, style = if (current) StepCurrentText else StepText,
                color = when {
                    link -> c.accent
                    current -> c.ink
                    else -> c.ink2
                },
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) Text(subtitle, style = MaxType.Hint, color = c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
            // Click on: Several things actually done in this step, one by one, "What was done·What was done·Result", the statement is the same as the running process page
            if (open) actions.forEach { a ->
                Text(
                    ChatCopy.actionLine(a), Modifier.padding(top = 2.dp),
                    style = MaxType.Hint, color = if (a.failed) c.bad else c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // The only ones that can be clicked are those with actions: a small arrow on the right, pointing down when clicked.
        if (actions.isNotEmpty()) DirectionalIcon(
            MaxIcons.Chevron, null,
            Modifier.padding(start = 6.dp).size(12.dp).graphicsLayer { rotationZ = if (open) if (rtl) -90f else 90f else 0f },
            tint = c.ink3,
        )
    }
}

/** Step point: 6dp solid; a 3dp light halo outside the current step. */
@Composable
private fun StepDot(dot: Dot) {
    val c = MaxTheme.colors
    val (fill, ring) = when (dot) {
        Dot.Done -> c.ink3 to null
        Dot.Dim -> c.hair to null
        Dot.Current -> c.accent to c.accentSoft
        Dot.Paused -> c.warnSolid to c.warnSoft
    }
    // The background color should cover the vertical lines first, then the dots will be clean
    val bg = c.bg
    Box(
        Modifier.size(12.dp).drawBehind {
            val center = Offset(size.width / 2, size.height / 2)
            if (ring != null) {
                drawCircle(bg, 6.dp.toPx(), center)
                drawCircle(ring, 6.dp.toPx(), center)
            }
            drawCircle(fill, 3.dp.toPx(), center)
        },
    )
}

/** Circle: light-colored ring with a solid color on top. Stop in place when [spinning] is false (turn off animation, stop and wait for you). */
@Composable
internal fun Spinner(modifier: Modifier, spinning: Boolean, track: Color, head: Color) {
    val turn = if (!spinning) 0f else rememberInfiniteTransition(label = "spin").animateFloat(
        0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "spin",
    ).value
    Box(
        modifier.graphicsLayer { rotationZ = turn }
            .border(2.dp, track, CircleShape)
            .border(
                2.dp,
                Brush.sweepGradient(0f to Color.Transparent, 0.62f to Color.Transparent, 0.63f to head, 0.88f to head, 0.89f to Color.Transparent),
                CircleShape,
            ),
    )
}

/** The "alive" signal of the line of work: a small dot of breath (light → solid, slightly enlarged); when it stops and waits for you, it turns orange and becomes still. */
@Composable
private fun BreathingDot(paused: Boolean, reduceMotion: Boolean) {
    val c = MaxTheme.colors
    val active = !paused && !reduceMotion
    val breathe = if (active) rememberInfiniteTransition(label = "breathe").animateFloat(
        0f, 1f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breathe",
    ).value else 1f
    val scale = if (active) 0.8f + 0.38f * breathe else 1f
    val alpha = if (active) 0.28f + 0.72f * breathe else 1f
    Box(
        Modifier.padding(top = 5.dp).size(9.dp).graphicsLayer { scaleX = scale; scaleY = scale; this.alpha = alpha }
            .background(if (paused) c.warnSolid else c.accent, CircleShape),
    )
}
