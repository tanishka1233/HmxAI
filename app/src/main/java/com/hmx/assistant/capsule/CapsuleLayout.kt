package com.hmx.assistant.capsule

import android.animation.ValueAnimator
import android.view.Gravity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.graphics.Rect
import com.hmx.assistant.cap.phone.a11y.OverlayPlacement
import com.hmx.assistant.ui.theme.animationsOff
import com.hmx.assistant.capsule.CapsuleController.Companion.EDGE_MARGIN_DP
import com.hmx.assistant.capsule.CapsuleController.Companion.TOP_GAP_DP
import com.hmx.assistant.capsule.CapsuleController.Companion.PILL_DP
import com.hmx.assistant.capsule.CapsuleController.Companion.BALL_DP
import com.hmx.assistant.capsule.CapsuleController.Companion.SLIVER_DP
import com.hmx.assistant.capsule.CapsuleController.Companion.BAR_DP
import com.hmx.assistant.capsule.CapsuleController.Companion.SNAP_MS

// Capsule: position calculation, dragging and welting
/** The range that can be moved; when [ime] is true, get out of the way of the input method ([at], the default is the input method at the moment). */
internal fun CapsuleController.area(ime: Boolean = true, at: Int? = imeTop): DockArea? = windowOn?.overlays()?.area()?.let {
    val room = room()
    DockArea.of(it, margin = dp(EDGE_MARGIN_DP), gap = dp(TOP_GAP_DP), room = room)
        .let { a -> if (ime) a.above(at, dp(TOP_GAP_DP), room) else a }
}

/** The scope of card use: let go of the highest input method in this round; when the Pinyin candidate line comes out and is withdrawn, the card will not become taller or move up or down. */
internal fun CapsuleController.cardArea(): DockArea? = area(at = cardImeTop)

internal fun CapsuleController.room() = dp(CapsuleShadowRoom.value.toInt())

internal fun CapsuleController.isBar() = view?.kind == CapsuleKind.HandedOver

/**
 * Arrange the window according to the position noted down: the capsule is attached to the side noted down, the "You handle it" line is in the center of the top, the cards are centered on the left and right, and the top is placed according to the proportion noted down;
 * If it cannot be placed or the input method cover is reached, move it up (the maximum height of the card will also become shorter). When the card changes height (the card is changed and the content changes), the window changes accordingly and is placed again, but the top does not move.
 */
internal fun CapsuleController.place() {
    val w = window ?: return
    if (dragging || snap?.isRunning == true) return
    val a = area() ?: return
    placeCard()
    val h = w.height.coerceAtLeast(dp(PILL_DP))
    if (isBar()) {
        placedY = CapsuleDocking.fitY(CapsuleDocking.y(barFraction, a, dp(BAR_DP)), a, h)
        w.place(OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, placedY))
        return
    }
    // When the card is unfolded, the window is empty and stays on the edge: when it is folded, one card will come out at the same place.
    val d = dock
    // Move the input method cover to its original position: move the capsules and cards to it, put it away and return it to its original position.
    val base = area(ime = false) ?: a
    val natural = CapsuleDocking.fitY(CapsuleDocking.y(d.fraction, base, dp(PILL_DP)), base, h)
    placedY = CapsuleDocking.fitY(natural, a, h)
    val side = if (d.side == DockSide.Left) Gravity.LEFT else Gravity.RIGHT
    // When hidden, the window is still as big as a small window, but the entire window is moved outside the screen, leaving only a semicircle (see [CapsuleEdge.tuckedOffset]): the window size remains unchanged when changing states.
    // [tuckPending]: After closing the animation, the content is still faded out. The window has been moved over first, and the semicircle will be changed in the next frame.
    val offset = if (edgeHidden || tuckPending) CapsuleEdge.tuckedOffset(d.side, a, room(), dp(BALL_DP - SLIVER_DP))
        else CapsuleDocking.edgeOffset(d.side, a)
    w.place(OverlayPlacement(Gravity.TOP or side, offset, placedY))
}

/**
 * Arrange the card window: center left and right, and the upper part according to the proportion noted down. The maximum height of the card is determined by the screen and input rules. If the content is changed, it will be rearranged, and the window will be resized and repositioned.
 * The input method is calculated based on the highest form in this round ([cardArea]): When typing, one extra line of Pinyin candidate lines will be retracted, and the card will not change in height or move up or down.
 * When it is just expanded and the window is still empty, place the cards according to their height (conversation cards are fixed at a fixed height; task cards are taller according to content, and the shortest one is calculated first), and there is no need to move it when the content comes out.
 */
internal fun CapsuleController.placeCard() {
    val w = cardWindow ?: return
    val c = card ?: return
    val a = cardArea() ?: return
    windowOn?.overlays()?.area()?.let { cardHeight = CardDocking.maxHeight(it.height, a, room()) }
    val base = area(ime = false) ?: a
    val expected = if (c is CardView.Chat) cardHeight + 2 * room() else dp(PILL_DP)
    cardY = CardDocking.y(cardFraction, base, a, cardFull(base), maxOf(w.height, expected))
    cardTop = cardY
    w.place(OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, cardY))
}

/** The window height of the tallest card (dialogue card) in the range [base] without input method (including the shaded edge): the proportion of the top of the card is calculated according to this. */
internal fun CapsuleController.cardFull(base: DockArea): Int =
    CardDocking.maxHeight(windowOn?.overlays()?.area()?.height ?: 0, base, room()) + 2 * room()

/**
 * Where can I drag: Capsules and the whole one can be dragged; cards can only be dragged by pressing the title bar (swiping up and down in the middle is scrolling), and cannot be dragged when the screen is enlarged.
 * You can also press and hold a capsule to talk (that one doesn't work; it also doesn't work when voice input is set to not be used, long pressing always means a tap).
 */
internal fun CapsuleController.applyDrag() {
    window?.draggable(drag)
    val talkable = canTalk()
    // You can’t say anything while talking (for example, when App is handed over to you and the capsule is changed to that one): this paragraph is discarded and will not be sent - the user has no chance to release the selected drop point.
    if (!talkable && talk.active) talk.abort()
    window?.holdable(talkHold.takeIf { talkable }, CapsuleTalk.HOLD_MS)
    cardWindow?.draggable(cardDrag, cardHandle.takeIf { !zoomed } ?: Rect())
}

/** The card reports the location of the title bar. */
internal fun CapsuleController.onHandle(r: Rect) {
    if (r == cardHandle) return
    cardHandle = r
    applyDrag()
}

/** After letting go, slide to the edge; when the animation is turned off, swing directly over. */
internal fun CapsuleController.snapTo(fromX: Int, y: Int, toX: Int) {
    val w = window ?: return
    placedY = y
    if (animationsOff(context) || fromX == toX) {
        place()
        return
    }
    snap = ValueAnimator.ofInt(fromX, toX).setDuration(SNAP_MS).apply {
        addUpdateListener { w.place(OverlayPlacement(Gravity.TOP or Gravity.LEFT, it.animatedValue as Int, y)) }
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) {
                snap = null
                place()
            }
        })
        start()
    }
}

/** Instead of dragging when reading the screen: switch to the other side. */
internal fun CapsuleController.swapSide() {
    resetTaps()
    dock = dock.copy(side = if (dock.side == DockSide.Left) DockSide.Right else DockSide.Left)
    flags.setCapsuleDock(dock)
    place()
}
