package com.hmx.assistant.capsule

import android.util.Log
import android.view.Gravity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.hmx.assistant.cap.phone.a11y.OverlayPlacement
import com.hmx.assistant.cap.phone.a11y.OverlayWindow
import com.hmx.assistant.cap.phone.a11y.ScreenAccessibility
import com.hmx.assistant.capsule.CapsuleController.Snapshot
import com.hmx.assistant.capsule.CapsuleController.Touch
import com.hmx.assistant.capsule.CapsuleController.Companion.TAG

// Capsule: Rendering windows by state, synchronization of visible and hidden images, and reset
internal fun CapsuleController.render(s: Snapshot) {
    last = s
    val service = s.service
    if (windowOn != null && windowOn !== service) {
        talk.abort()
        window = null
        cardWindow = null
        panelWindow = null
        windowOn = null
    }
    val inputs = CapsuleInputs(
        s.runs, s.mode, s.mikaInForeground, screenInteractive = !s.locked,
        serviceAvailable = service != null && service !== failedOn, cardOpen = expanded, kept = s.kept, fullscreen = s.fullscreen,
        notices = s.notices,
    )
    val shown = model.update(inputs, System.currentTimeMillis()) as? CapsuleView.Shown
    schedule(model.nextChangeAt)
    if (shown == null || service == null) {
        val suppressed = s.mode == CapsuleMode.Off || service == null || service === failedOn ||
            s.fullscreen || s.mikaInForeground || s.locked
        hide(clearLastLook = s.mode == CapsuleMode.Off || !suppressed)
        return
    }
    // App has been handed to you: the top one replaces the card
    if (shown.kind == CapsuleKind.HandedOver) resetCard()
    view = shown
    card = if (expanded) CapsuleCards.of(model.cardRuns(), follow, idle, s.kept) else null
    if (expanded && card == null) resetCard()
    updateThread(card as? CardView.Chat, s.runs)
    // Changed to content without an input box (for example, it requires your consent): the input box is closed and the focus is returned to the App below
    if (inputUi.open && card?.let(CapsuleCards::input) == null) closeInput()
    val detail = card as? CardView.Detail
    val keptCard = card as? CardView.Kept
    if (keptCard != null) watchKept(keptCard.page.id)
    else watchPreview(detail?.takeIf { CapsuleCards.showsScreen(it.content) }?.run?.run?.key)
    val nowLook = CapsuleLook.of(shown)
    val previousLook = look
    val wakeOnShow = CapsuleEdge.shouldWake(
        hideAtEdge = s.hideAtEdge,
        visible = previousLook != null,
        previous = previousLook ?: lastLook,
        current = nowLook,
    )
    if (nowLook != previousLook) resetTaps()
    look = nowLook
    if (wakeOnShow) wake() else fade()
    val w = window ?: openWindows(service)
    if (w == null) {
        fadeJob?.cancel()
        look = null
        lastActive = 0L
        edgeHidden = false
        view = null
        card = null
        _showing.value = false
        return
    }
    lastLook = nowLook
    applyDrag()
    place()
    _showing.value = true
}

/** Add two windows (first the one with the icon, then the one with the card, with the card on top); if you can’t add one, don’t use either, and you’ll be notified. */
internal fun CapsuleController.openWindows(service: ScreenAccessibility): OverlayWindow? {
    val overlays = service.overlays()
    // Add the panel first, under one capsule: press the darkened layer so that it does not cover the capsule
    val panel = overlays.open(OverlayPlacement(Gravity.TOP or Gravity.LEFT), touchable = false) { VoicePanelOverlay() }
    val ball = overlays.open(OverlayPlacement(Gravity.TOP or Gravity.RIGHT), allowOffscreen = true) { CapsuleOverlay() }
    val cardW = ball?.let { overlays.open(OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL), ::outside) { CardOverlay() } }
    if (ball == null || cardW == null) {
        ball?.close()
        panel?.close()
        failedOn = service
        Log.w(TAG, "capsule overlay unavailable, falling back to notifications")
        return null
    }
    window = ball
    cardWindow = cardW
    panelWindow = panel
    windowOn = service
    syncWindowVisibility()
    // The newly added panel window should be hidden first: it should not leave anything on the screen when you are not talking.
    syncPanelWindow()
    for (it in listOf(ball, cardW)) it.onResize(::place)
    ball.onTouch { e ->
        // Replacing the half-circle on ACTION_DOWN would turn the same touch into a full-ball click.
        if (!edgeHidden) wake()
        capsuleTouch = Touch(e.eventTime, e.rawX, e.rawY, e.source)
    }
    cardW.onTouch { wake() }
    cardW.onBack(::back)
    watchIme(service)
    return ball
}

internal fun CapsuleController.refresh() {
    last?.let(::render)
}

/**
 * Dialogue [id] is deleted: the task it just ended is immediately removed from the capsule and card, and the card no longer continues it (the one that just sent the message in the card; the idle card continues it,
 * When expanded, change it to the one that opens the new conversation), press [CapsuleCards.of] to re-select the expanded card (if there is nothing, close it). To delete a conversation, first stop its task.
 * Wait for it to finish (up to 15 seconds) before deleting the record, so its task is generally over by this time; if you cannot wait for it to finish, or you will continue to say something in the card after finishing but before deleting the record
 * (A new task will be opened in this conversation), and subsequent save rounds will recreate the conversation and the capsule will display it as usual.
 */
internal fun CapsuleController.forget(id: String) {
    model.forget(id)
    if (follow == id) follow = null
    if (idle?.conversationId == id) idle = if (expanded) CardView.Chat(null) else null
    refresh()
}

internal fun CapsuleController.hide(clearLastLook: Boolean = false) {
    resetTaps()
    snap?.cancel()
    fadeJob?.cancel()
    look = null
    if (clearLastLook) lastLook = null
    lastActive = 0L
    imeJob?.cancel()
    imeJob = null
    imeTop = null
    cardImeTop = null
    dragging = false
    tucking = false
    tuckJob?.cancel()
    tuckPending = false
    revealInstant = false
    edgeHidden = false
    talk.abort()
    talkIdle = null
    noteJob?.cancel()
    note = null
    window?.close()
    window = null
    cardWindow?.close()
    cardWindow = null
    panelWindow?.close()
    panelWindow = null
    windowOn = null
    view = null
    resetCard()
    card = null
    _showing.value = false
}

internal fun CapsuleController.resetCard() {
    expanded = false
    closing = false
    cardOut = false
    syncWindowVisibility()
    follow = null
    zoomed = false
    quitConfirm = false
    cardHandle = null
    closeInput()
    inputUi = inputUi.collapsed()
    watchPreview(null)
    updateThread(null, emptyList())
}

/** The two windows are explicitly shown and hidden when they alternate; the empty content is only responsible for typesetting and does not bear the responsibility of removing the old frame of the system window from the screen. */
internal fun CapsuleController.syncWindowVisibility() {
    val visible = capsuleWindowVisibility(expanded, cardOut, closing)
    window?.setVisible(visible.capsule)
    cardWindow?.setVisible(visible.card)
}

/**
 * Talk panel window: When talking, it fills the entire screen (dark the back) before appearing; when folded, it is first explicitly set to invisible and then retracted to no size.
 * Just like a card or a card, empty content and zero size cannot be regarded as invisible: Compose New frames may no longer appear after the content is cleared.
 * The last frame "Convert to text..." will remain on the system canvas, and the panel will appear to be stuck on the screen.
 */
internal fun CapsuleController.syncPanelWindow() {
    val w = panelWindow ?: return
    if (talk.active) {
        w.setFullScreen(true)
        w.setVisible(true)
    } else {
        w.setVisible(false)
        w.setFullScreen(false)
    }
}
