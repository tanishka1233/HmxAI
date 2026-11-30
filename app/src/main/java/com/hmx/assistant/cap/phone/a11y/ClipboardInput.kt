package com.hmx.assistant.cap.phone.a11y

import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.hmx.assistant.cap.phone.a11y.AndroidScreen.Companion.PASTE_WAIT_MS
import com.hmx.assistant.cap.phone.a11y.AndroidScreen.Companion.POLL_MS
import com.hmx.assistant.cap.phone.a11y.AndroidScreen.Companion.WEB_VIEW
import com.hmx.assistant.cap.phone.shell.AsciiTextKeys
import com.hmx.assistant.cap.phone.shell.ShellService

// Write into the input box: directly SET_TEXT, or select the original content and paste it through the clipboard. They are all extensions on [AndroidScreen] and are included in the same package.

/**
 * The editing area (contenteditable) in the web page only requires true input: SET_TEXT only changes the words on the web page, and the editor cannot receive the input event.
 * App will be treated as if there is no input ("Complete" will not light up, exit will not save). For this type of input box, select the original content and then paste it or press the delete key.
 */
internal fun AndroidScreen.inWebView(node: AccessibilityNodeInfo) = ancestorOrSelf(node) { it.className == WEB_VIEW } != null

/**
 * Select the original content and paste it (or press the delete key to clear it). Returning null means that the clipboard cannot be used safely and no text has been changed;
 * The remaining results are represented by the [AsciiTextKeys] tristate. Do not delete or paste when the selection fails to avoid deleting just one character or inserting at the cursor.
 */
internal fun AndroidScreen.inputText(node: AccessibilityNodeInfo, text: String): Int? {
    if (!node.refresh() || !visibleInputTarget(node)) return AsciiTextKeys.NOT_SENT
    val before = node.text?.toString().orEmpty()
    fun selectAll(): Boolean {
        if (!node.refresh() || !visibleInputTarget(node) || node.text?.toString().orEmpty() != before) return false
        if (before.isEmpty()) return true
        val range = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, before.length)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, range)
    }
    if (text.isEmpty()) {
        if (before.isEmpty()) return AsciiTextKeys.DISPATCHED
        if (!selectAll()) return AsciiTextKeys.NOT_SENT
        if (!node.refresh() || !visibleInputTarget(node)) return AsciiTextKeys.NOT_SENT
        return if (shell.injectKey(displayId, KeyEvent.KEYCODE_DEL)) AsciiTextKeys.DISPATCHED else AsciiTextKeys.UNCONFIRMED
    }
    return withClipboardText(text) {
        if (!selectAll()) return@withClipboardText AsciiTextKeys.NOT_SENT
        if (!node.refresh() || !visibleInputTarget(node)) return@withClipboardText AsciiTextKeys.NOT_SENT
        // The standard action may have already produced an effect when it returns to false; it will be treated as uncertain and the shortcut key will not be reissued.
        if (!node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) return@withClipboardText AsciiTextKeys.UNCONFIRMED
        // App reads the clipboard asynchronously: wait for the word to change and then restore it. Wait a while at most.
        val deadline = SystemClock.uptimeMillis() + PASTE_WAIT_MS
        while (SystemClock.uptimeMillis() < deadline) {
            if (node.refresh() && node.text?.toString().orEmpty() != before) break
            Thread.sleep(POLL_MS)
        }
        AsciiTextKeys.DISPATCHED
    }
}

/** Holding the global clipboard lock is performed synchronously; after setting, try to keep the result regardless of the result. Only when the recovery is confirmed to be completed will the holding mark and encryption keep be cleared. */
internal fun AndroidScreen.withClipboardText(text: String, action: () -> Int): Int? {
    clipLock.lock()
    try {
        clipHeld(true)
        val set = runCatching { shell.setClipText(text) }.getOrDefault(ShellService.CLIP_FAILED)
        runCatching { shell.savedClipText() }.getOrNull()?.let { clipSaved(it, text) }
        if (set != ShellService.CLIP_SET) return null
        return action()
    } finally {
        val restored = runCatching { shell.restoreClip() }.getOrDefault(false)
        try {
            if (restored) clipHeld(false)
        } finally {
            clipLock.unlock()
        }
    }
}

internal fun AndroidScreen.setText(node: AccessibilityNodeInfo, text: String): Boolean {
    if (!node.refresh() || !visibleInputTarget(node)) return false
    val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
    return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
}
