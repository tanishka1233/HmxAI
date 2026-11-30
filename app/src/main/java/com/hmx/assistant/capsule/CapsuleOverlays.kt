package com.hmx.assistant.capsule

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.TransformOrigin
import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.task.ConfirmationNotifier
import com.hmx.assistant.task.TaskService
import com.hmx.assistant.chat.ui.ChatCopy
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.animationsOff
import kotlinx.coroutines.delay

// Capsule: the interface between card, voice panel and capsule body
/** In the card window: when it is expanded, it is a card. When it is collapsed, the window is first explicitly hidden and the content is then cleared. The power button in the title bar is replaced with a confirmation to exit when clicked.
 * In non-standard mode, the entire card is converted to [Density.zoomed] density rendering: width, font, and spacing are scaled proportionally; the upper limit of height is still converted according to the real screen height (toDp in Provider. */
@Composable
internal fun CapsuleController.CardOverlay() {
    val c = card ?: return
    MaxTheme(reduceMotion = animationsOff(context)) {
        val scale = last?.cardScale ?: CapsuleCardScale.DEFAULT
        CompositionLocalProvider(
            LocalDensity provides LocalDensity.current.zoomed(scale.factor),
            LocalCapsuleCardScale provides scale,
        ) {
            val height = if (cardHeight > 0) with(LocalDensity.current) { cardHeight.toDp() } else Dp.Unspecified
            OverlayMotion(open = !closing, origin = ::cardOrigin, onClosed = ::closed, onOpened = {
                cardOut = true
                syncWindowVisibility()
            }) {
                if (quitConfirm) QuitCard(actions, height)
                else CapsuleCard(
                    c, preview, zoomed, actions, { elapsed(it) }, input = inputUi, thread = thread, height = height, onHandle = ::onHandle,
                    queuedCount = CapsuleCards.conversationOf(c)?.let { id ->
                        followUps.count { it.conversationId == id && !it.claimed && it.source == com.hmx.assistant.task.QueuedSource.Explicit }
                    } ?: 0,
                    onQueued = { CapsuleCards.conversationOf(c)?.let(::open) },
                )
            }
        }
    }
}

/** In the panel window: press the layer that fills the screen when speaking, and stick to the position of the star at the moment; usually there is nothing. */
@Composable
internal fun CapsuleController.VoicePanelOverlay() {
    if (!talk.active) return
    val a = windowOn?.overlays()?.area()
    val top = placedY + room()
    val bottom = placedY + (window?.height ?: 0) - room()
    MaxTheme(reduceMotion = animationsOff(context)) {
        CapsuleVoicePanel(talk, top, bottom.coerceAtLeast(top), a?.insetTop ?: 0, a?.insetBottom ?: 0)
    }
}

/** In the window on the side: a pill, a capsule or that one; when the card comes out, it is empty, and when the card is retracted, a pill pops out from the side at the same time. Display that sentence when the sentence is flashing on the capsule. */
@Composable
internal fun CapsuleController.CapsuleOverlay() {
    val shown = view ?: return
    if (card != null && cardOut && !closing) return
    val n = note
    val v = if (n == null || shown.kind == CapsuleKind.HandedOver) shown
        else shown.copy(kind = n.kind, text = n.text, detail = null, count = 0, needCount = 0, pill = true, widthEpoch = -n.id)
    if (edgeHidden) {
        MaxTheme(reduceMotion = animationsOff(context)) {
            // The window is as big as a star. When hidden, the entire window is moved outside the screen, leaving only the 20dp semicircle next to the solid edge:
            // The window size remains unchanged when changing states, and the system will not run a window zoom transition (which will cause the capsule to be nailed to the edge first, and then follow after a while)
            Box(
                Modifier.size(CapsuleController.BALL_DP.dp),
                contentAlignment = if (dock.side == DockSide.Right) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                CapsuleEdgeContent(dock.side, alpha) {
                    resetTaps()
                    wake()
                    place()
                }
            }
        }
        return
    }
    val talking = talk.active && !talk.released
    MaxTheme(reduceMotion = animationsOff(context)) {
        // When retracting, the retracting animation will be played, and after playing, it will be replaced with a welted semicircle ([finishTuck]); [tuckPending] Don't release another one in that frame.
        // Drag it out from the semicircle and put it directly into place (instant)
        OverlayMotion(open = !tucking && !tuckPending, origin = { TransformOrigin(if (dock.side == DockSide.Right) 1f else 0f, 0.5f) },
            onClosed = { finishTuck() }, instant = revealInstant) {
            CapsuleContent(
                v,
                onTap = ::tapCapsule,
                onSendScreen = ::previewScreen,
                flash = flash,
                onStop = { v.runKey?.let { TaskService.cancel(context, it) } },
                onHandBack = { v.runKey?.let { TaskService.handBack(context, runKey = it) } },
                side = dock.side,
                tapLabel = when {
                    n?.opensMax == true -> tr(R.string.capsule_voice_open)
                    v.kind == CapsuleKind.Idle -> CapsuleCopy.TALK
                    v.kind == CapsuleKind.Notice -> tr(R.string.notice_hint_open)
                    else -> CapsuleCopy.EXPAND
                },
                onSwapSide = if (v.kind == CapsuleKind.HandedOver) null else ::swapSide,
                alpha = alpha,
                holding = talking && talk.byTouch,
                onTalk = if (canTalk()) ::toggleTalk else null,
                talkLabel = tr(if (talking && !talk.byTouch) R.string.capsule_voice_send else R.string.capsule_voice_talk),
            )
        }
    }
}

/** The usage time is updated every second; when the usage time is not displayed, it is null. */
@Composable
internal fun CapsuleController.elapsed(startedAt: Long?): String? {
    if (startedAt == null) return null
    val now by produceState(System.currentTimeMillis(), startedAt) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000L - value % 1_000L)
        }
    }
    return ChatCopy.clock(now - startedAt)
}

internal fun CapsuleController.appLabel(pkg: String): String = appLabels.getOrPut(pkg) { ConfirmationNotifier.appLabel(context, pkg) }

internal fun CapsuleController.reasonLabel(reason: String): String? = when (reason) {
    "captcha" -> R.string.takeover_reason_captcha
    "login" -> R.string.takeover_reason_login
    "access_blocked" -> R.string.takeover_reason_access_blocked
    "payment" -> R.string.takeover_reason_payment
    // "I need you to decide" is repeated after "I need you:", if it is written in a model
    else -> null
}?.let(context::getString)
