package com.hmx.assistant.chat.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hmx.assistant.R
import com.hmx.assistant.core.frontdesk.DeskStep
import com.hmx.assistant.core.frontdesk.DeskTaskPhase
import com.hmx.assistant.core.frontdesk.DeskTaskView
import com.hmx.assistant.ui.components.GlassBackdrop
import com.hmx.assistant.ui.components.GlassSurface
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType

private val TrayShape = RoundedCornerShape(16.dp)

/** The items that are being processed are arranged in order: the items you want to handle are at the front, then the items that are being processed (the items that have been recently moved are at the front), and the last in the queue. */
internal fun trayOrder(tasks: List<DeskTaskView>): List<DeskTaskView> =
    tasks.filter { it.inProgress }.sortedWith(
        compareBy<DeskTaskView> {
            when (it.state) {
                DeskTaskPhase.NeedsYou -> 0
                DeskTaskPhase.Running -> 1
                else -> 2
            }
        }.thenByDescending { it.updatedAt },
    )

/**
 * A glass progress bar above the input field: The tasks sent by the front desk will only appear when they are being done, queued, or for you to handle.
 * When folded, there is a line: status point (the blue circle expands when doing it, and the orange point breathes when you are asked to handle it), the name of the first item, the step at the moment, the time, how many more items are left, and arrows.
 * The expansion is a paragraph for each item: the name and stage, the original words given to the background, the steps of a vertical line (gray dots when finished, blue dots at this moment, orange dots waiting for you, each with a time),
 * "Stop" and "View detailed process" at the bottom.
 */
@Composable
internal fun DeskTray(
    tasks: List<DeskTaskView>, reduceMotion: Boolean, backdrop: GlassBackdrop?,
    onStop: (String) -> Unit, onDetail: (String) -> Unit,
    onJump: (String) -> Unit = {},
) {
    val active = trayOrder(tasks)
    if (active.isEmpty()) return
    val c = MaxTheme.colors
    var expanded by rememberSaveable { mutableStateOf(false) }
    val head = active.first()
    val needsYou = head.state == DeskTaskPhase.NeedsYou
    val now by produceState(System.currentTimeMillis(), active.any { it.startedAt != null }) {
        while (true) {
            value = System.currentTimeMillis()
            kotlinx.coroutines.delay(1000)
        }
    }
    GlassSurface(Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("desk-tray"), backdrop, TrayShape) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().height(46.dp)
                    .clickable(
                        role = Role.Button,
                        onClickLabel = stringResource(if (expanded) R.string.desk_tray_collapse else R.string.desk_tray_expand),
                    ) { expanded = !expanded }
                    .padding(start = 14.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StatusDot(head.state, reduceMotion)
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        head.title, Modifier.widthIn(max = 150.dp), style = TrayText, fontWeight = FontWeight.Medium, color = c.ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        currentStep(head),
                        head.jumpTo?.let { to -> Modifier.clickable(role = Role.Button) { onJump(to) } } ?: Modifier,
                        style = TrayText, color = if (needsYou) c.warn else c.ink2,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (active.size > 1) {
                    Text(
                        "+${active.size - 1}",
                        Modifier.background(c.neutralSoft, RoundedCornerShape(8.dp)).padding(horizontal = 6.dp),
                        style = MaxType.Micro, color = c.ink2, maxLines = 1,
                    )
                }
                head.startedAt?.let { Text(ChatCopy.clock((now - it).coerceAtLeast(0L)), style = ClockText, color = c.ink3, maxLines = 1) }
                Icon(MaxIcons.Chevron, null, Modifier.size(16.dp).rotate(if (expanded) 90f else -90f), tint = c.ink3)
            }
            if (expanded) {
                HorizontalDivider(thickness = 0.5.dp, color = c.hair)
                Column(Modifier.fillMaxWidth().heightIn(max = 330.dp).verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 6.dp)) {
                    active.forEachIndexed { i, view ->
                        if (i > 0) HorizontalDivider(thickness = 0.5.dp, color = c.hair)
                        TrayTask(view, { onStop(view.taskId) }, { onDetail(view.taskId) }, onJump)
                    }
                }
            }
        }
    }
}

private val TrayText = MaxType.Caption.copy(fontSize = 13.sp, lineHeight = 18.sp)

/** This step at this moment: this sentence in the mission report, if not, it is the last step recorded, and if it is not, it is the stage name. */
@Composable
private fun currentStep(view: DeskTaskView): String =
    view.line ?: view.steps.lastOrNull()?.text ?: deskPhaseStyle(view).label

/** One piece after unfolding. */
@Composable
private fun TrayTask(view: DeskTaskView, onStop: () -> Unit, onDetail: () -> Unit, onJump: (String) -> Unit) {
    val c = MaxTheme.colors
    val style = deskPhaseStyle(view)
    Column(Modifier.fillMaxWidth().testTag("desk-tray-row").padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                view.title, Modifier.weight(1f), style = MaxType.BodyStrong.copy(fontSize = 15.sp, lineHeight = 20.sp), color = c.ink,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                style.label, Modifier.background(style.bg, RoundedCornerShape(7.dp)).padding(horizontal = 7.dp),
                style = MaxType.Micro, fontWeight = FontWeight.Medium, color = style.fg, maxLines = 1,
            )
        }
        view.goal?.takeIf { it.isNotBlank() }?.let {
            Text(it, Modifier.padding(top = 2.dp), style = MaxType.Hint, color = c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (view.steps.isNotEmpty()) {
            // While waiting for the phone to be seated, click the steps to jump to the conversation occupying the phone.
            val jump = view.jumpTo?.let { to -> Modifier.clickable(role = Role.Button) { onJump(to) } } ?: Modifier
            Column(Modifier.padding(top = 8.dp).then(jump)) {
                view.steps.forEachIndexed { i, step ->
                    val last = i == view.steps.lastIndex
                    val kind = when {
                        !last -> StepKind.Done
                        view.state == DeskTaskPhase.NeedsYou -> StepKind.Waiting
                        else -> StepKind.Current
                    }
                    StepRow(step, view.startedAt, kind, last)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                stringResource(R.string.desk_tray_stop),
                Modifier.clip(MaxShapes.Pill).clickable(role = Role.Button, onClick = onStop).padding(vertical = 6.dp),
                style = TrayText, fontWeight = FontWeight.Medium, color = c.bad,
            )
            Text(
                stringResource(R.string.desk_tray_detail),
                Modifier.clip(MaxShapes.Pill).clickable(role = Role.Button, onClick = onDetail).padding(vertical = 6.dp),
                style = TrayText, fontWeight = FontWeight.Medium, color = c.accent,
            )
        }
    }
}

private enum class StepKind { Done, Current, Waiting }

/** One step on the vertical line: the dot on the left (the vertical line below connects to the next step), the middle step, the time from the beginning to this step on the right. */
@Composable
private fun StepRow(step: DeskStep, startedAt: Long?, kind: StepKind, last: Boolean) {
    val c = MaxTheme.colors
    val (dot, halo, ink) = when (kind) {
        StepKind.Done -> Triple(c.ink3.copy(alpha = 0.55f), Color.Transparent, c.ink2)
        StepKind.Current -> Triple(c.accent, c.accentSoft, c.ink)
        StepKind.Waiting -> Triple(c.warnSolid, c.warnSoft, c.warn)
    }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(top = 3.dp, bottom = 5.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.width(8.dp).fillMaxHeight().padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(7.dp).drawBehind { if (halo != Color.Transparent) drawCircle(halo, radius = size.minDimension / 2 + 3.dp.toPx()) }
                    .background(dot, CircleShape),
            )
            if (!last) {
                Spacer(Modifier.height(4.dp))
                Box(Modifier.width(1.dp).weight(1f).background(c.hair))
            }
        }
        Text(step.text, Modifier.weight(1f), style = TrayText, color = ink)
        startedAt?.let {
            Text(ChatCopy.clock((step.atMs - it).coerceAtLeast(0L)), style = ClockText.copy(fontSize = 11.5.sp, lineHeight = 18.sp), color = c.ink3)
        }
    }
}

/** The status point at the front of the progress bar: the blue dot spreads out in a circle when you are doing it, the orange dot takes a breath in a circle when you are processing, the gray dot when queuing, and it stays still when the animation is turned off. */
@Composable
private fun StatusDot(phase: DeskTaskPhase, reduceMotion: Boolean) {
    val c = MaxTheme.colors
    val color = when (phase) {
        DeskTaskPhase.NeedsYou -> c.warnSolid
        DeskTaskPhase.Running -> c.accent
        else -> c.ink3
    }
    val t = if (reduceMotion || phase == DeskTaskPhase.Queued) 0f else {
        val spec = if (phase == DeskTaskPhase.Running) infiniteRepeatable<Float>(tween(1600, easing = LinearEasing))
        else infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse)
        rememberInfiniteTransition(label = "tray-dot").animateFloat(0f, 1f, spec, label = "tray-dot-t").value
    }
    Box(
        Modifier.size(8.dp).drawBehind {
            val r = size.minDimension / 2
            when {
                reduceMotion -> Unit
                phase == DeskTaskPhase.Running -> drawCircle(
                    color.copy(alpha = 0.7f * (1f - t)), radius = (r + 4.dp.toPx()) * (0.5f + 0.9f * t), style = Stroke(2.dp.toPx()),
                )
                phase == DeskTaskPhase.NeedsYou -> drawCircle(color.copy(alpha = 0.25f - 0.2f * t), radius = (r + 4.dp.toPx()) * (1f + 0.3f * t))
            }
        }.background(color, CircleShape),
    )
}
