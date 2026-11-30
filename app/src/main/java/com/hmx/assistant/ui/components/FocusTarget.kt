package com.hmx.assistant.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.hmx.assistant.ui.theme.MaxTheme
import kotlinx.coroutines.delay

/** An in-page positioning request: [id] is the entry identifier agreed by the caller (see `SettingsFocusKey` in the settings), [nonce] ensures that even clicking on the same item can trigger it again. */
data class FocusTarget(val id: String, val nonce: Long)

/**
 * Coordinate the positioning and highlighting of "jump to a certain item on a certain page" (currently used to set up search): write [request] before jumping,
 * After the target row actually enters the combination and takes over the animation, it is consumed through [consume] to avoid being cleared in advance before it is loaded (such as asynchronously read blocks).
 */
class FocusTargetHost {
    var current by mutableStateOf<FocusTarget?>(null)
        private set
    private var seq = 0L

    fun request(id: String) {
        current = FocusTarget(id, ++seq)
    }

    fun clear() {
        current = null
    }

    fun consume(target: FocusTarget) {
        if (current == target) current = null
    }
}

val LocalFocusTarget = staticCompositionLocalOf<FocusTargetHost?> { null }

/**
 * Mark a row or a group of settings to be searched and located: when [LocalFocusTarget] points to [id],
 * First automatically scroll into the field of view (leave a little more space above and below to avoid sticking to the edge), then use the accent color to fade in and highlight and slowly fade out.
 * To hang on the row or inner container inside the card, it cannot be hung on the `GroupCard` outer layer with a solid background, otherwise it will be covered by the background color of the card.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.focusHighlightTarget(id: String): Modifier {
    val host = LocalFocusTarget.current ?: return this
    val pending = host.current?.takeIf { it.id == id }
    var activeNonce by remember { mutableLongStateOf(0L) }
    LaunchedEffect(pending) {
        if (pending != null) {
            // Write down nonce first before consuming: Do not share pending with animation as LaunchedEffect with key as LaunchedEffect, otherwise the animation will be canceled immediately after consumption.
            activeNonce = pending.nonce
            host.consume(pending)
        }
    }
    val highlight = remember { Animatable(0f) }
    val requester = remember { BringIntoViewRequester() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val reduceMotion = MaxTheme.reduceMotion
    LaunchedEffect(activeNonce) {
        if (activeNonce == 0L) return@LaunchedEffect
        // Wait for two frames, let the first measurement and simplified list expand by one frame, and the card footnotes are all typed before rolling.
        withFrameNanos { }
        withFrameNanos { }
        val padPx = with(density) { 72.dp.toPx() }
        val rect = if (size.width > 0 && size.height > 0) {
            Rect(0f, -padPx, size.width.toFloat(), size.height.toFloat() + padPx)
        } else null
        requester.bringIntoView(rect)
        if (reduceMotion) {
            // The system turns off the animation: it will light up directly, and then turn off directly after staying, without fading in and out.
            highlight.snapTo(1f)
            delay(650L)
            highlight.snapTo(0f)
        } else {
            highlight.snapTo(0f)
            highlight.animateTo(1f, tween(durationMillis = 180, easing = FastOutSlowInEasing))
            delay(650L)
            highlight.animateTo(0f, tween(durationMillis = 600, easing = FastOutSlowInEasing))
        }
    }
    val colors = MaxTheme.colors
    val peakAlpha = if (colors.isDark) 0.28f else 0.16f
    return this
        .onSizeChanged { size = it }
        .bringIntoViewRequester(requester)
        .drawBehind {
            val a = highlight.value
            if (a > 0f) drawRect(colors.accent.copy(alpha = peakAlpha * a))
        }
}
