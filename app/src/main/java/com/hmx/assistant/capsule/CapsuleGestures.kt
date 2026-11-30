package com.hmx.assistant.capsule

import android.util.Log
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import com.hmx.assistant.task.TaskRun
import com.hmx.assistant.task.TaskService
import com.hmx.assistant.ui.theme.animationsOff
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.hmx.assistant.capsule.CapsuleController.Touch
import com.hmx.assistant.capsule.CapsuleController.Companion.TAG

// Capsule: click, expand, collapse and card actions
/** Click it when a sentence flashes on the capsule: if the sentence says to open MAX, open it, otherwise just close that sentence; this time it does not participate in the click or double-click timing. */
internal fun CapsuleController.tapCapsule() {
    val n = note
    clearNote()
    if (n != null) {
        resetTaps()
        if (n.opensMax) open(null)
        return
    }
    val touch = capsuleTouch
    capsuleTouch = null
    val age = touch?.let { SystemClock.uptimeMillis() - it.at }
    if (touch == null || age == null || age !in 0..taps.timeoutMs) {
        // Reading the screen directly executes onClick. Without MotionEvent:, it is a clear click, not a double click like touching the capsule before.
        resetTaps()
        expand()
        return
    }
    tap(touch)
}

/** Real touch points or capsules: the two clicks must be within the system time limit, near the same location, and from the same source; the single click must wait until the double-click time limit has passed before expanding. */
internal fun CapsuleController.tap(touch: Touch) {
    if (capturing) return
    when (taps.tap(touch.at, touch.x, touch.y, touch.source)) {
        DoubleTap.Tap.Double -> {
            tapJob?.cancel()
            previewScreen()
        }
        DoubleTap.Tap.First -> {
            tapJob?.cancel()
            tapJob = scope.launch {
                delay(taps.timeoutMs)
                if (taps.settle(SystemClock.uptimeMillis())) expand()
            }
        }
    }
}

/** Expand the card (the idle icon is an idle card). Each time it is expanded, the idle card is reread according to which conversation the user is in at the moment, without taking the last copy. */
internal fun CapsuleController.expand() {
    val v = view ?: return
    // Worth reminding: Click to write the selected notifications into today's reminder conversation (a message of MAX, do not adjust the model), and that conversation becomes the current conversation;
    // Expand the card again just like when you are free, and the next card will be it. Even if it is not written (an error occurred), it will be unfolded as usual. Double-click to post the screen and long-press to speak are the same as when idle.
    if (v.kind == CapsuleKind.Notice) {
        scope.launch {
            com.hmx.assistant.proactive.NoticeHintList.openTalk(context)
            idle = loadIdle()
            open()
            refresh()
        }
        return
    }
    if (v.kind == CapsuleKind.Idle) {
        openIdle()
        return
    }
    open()
    refresh()
    scope.launch {
        val fresh = loadIdle()
        if (fresh != idle) {
            idle = fresh
            refresh()
        }
    }
}

/** Expand the card: first note the position of the one at the moment, and the card will grow from there. */
internal fun CapsuleController.open() {
    if (!expanded) anchorY = placedY + (window?.height ?: 0) / 2
    expanded = true
    closing = false
    syncWindowVisibility()
}

/** Return to the dialogue at MAX (the same entry as the click notification). */
internal fun CapsuleController.open(conversationId: String?) {
    runCatching { context.startActivity(TaskService.openAppIntent(context, conversationId)) }
        .onFailure { Log.w(TAG, "could not open MAX from capsule", it) }
}

/** Click outside the window: first close the enlarged screen, then close the card. */
internal fun CapsuleController.outside() {
    when {
        zoomed -> zoom(false)
        expanded -> collapse()
    }
}

internal fun CapsuleController.freshChat(fresh: Boolean) {
    idle = idle?.copy(fresh = fresh)
    refresh()
}

/** Collect the card: The input box is immediately closed (the focus is returned to the App below), and the card is really closed only after it is retracted to that position ([closed]); it is closed directly when the animation is turned off. */
internal fun CapsuleController.collapse() {
    if (!expanded) return
    closeInput()
    if (closing) return
    if (animationsOff(context) || card == null) {
        resetCard()
        refresh()
        return
    }
    closing = true
    syncWindowVisibility()
}

internal fun CapsuleController.closed() {
    if (!closing) return
    resetCard()
    refresh()
}

/** The origin of the card scaling: the side where the card is docked, and the height is the position of the center of the card on the card (take the upper and lower sides when it exceeds the card). */
internal fun CapsuleController.cardOrigin(size: Size): TransformOrigin {
    val y = if (size.height > 0f) ((anchorY - cardTop) / size.height).coerceIn(0f, 1f) else 0f
    return TransformOrigin(if (dock.side == DockSide.Right) 1f else 0f, y)
}

internal fun CapsuleController.runFor(key: String): TaskRun? = tasks.runs.value.firstOrNull { it.key == key }
