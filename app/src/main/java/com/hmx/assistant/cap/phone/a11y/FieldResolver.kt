package com.hmx.assistant.cap.phone.a11y

import android.view.accessibility.AccessibilityNodeInfo
import com.hmx.assistant.cap.phone.a11y.AndroidScreen.Companion.EDITOR_NOT_VISIBLE
import com.hmx.assistant.cap.phone.a11y.AndroidScreen.Companion.FOCUS_WAIT_MS
import com.hmx.assistant.cap.phone.a11y.AndroidScreen.Companion.NO_FOCUS
import com.hmx.assistant.cap.phone.a11y.AndroidScreen.Companion.QUIET_MS
import com.hmx.assistant.cap.phone.a11y.AndroidScreen.Companion.SAME_FIELD_SIZE
import com.hmx.assistant.cap.phone.a11y.AndroidScreen.Companion.SEARCH_WORDS
import com.hmx.assistant.cap.phone.a11y.AndroidScreen.Field
import com.hmx.assistant.cap.phone.a11y.AndroidScreen.FieldShape
import com.hmx.assistant.core.screen.uistate.RELOCATE_MAX_SHIFT
import com.hmx.assistant.core.screen.uistate.Relocation
import com.hmx.assistant.core.screen.uistate.relocate
import kotlin.math.min

// Number parsing and finding the input box: parse the number in the snapshot back to the node, find the box to be input, and the box holding the input focus. They are all extensions on [AndroidScreen] and are included in the same package.

/**
 * Parse the number into an operable node; the second value is the current name of the retrieved element after relocation, otherwise it is null.
 * If the node in the latest snapshot is still there and has not changed, use it directly; if the snapshot expires or the node changes, find the unique corresponding one in the current interface based on the characteristics of the original element.
 */
internal fun AndroidScreen.resolve(ref: String, snapshotId: String): Pair<AccessibilityNodeInfo, String?>? {
    val (entry, snapshot) = when (val l = ids.lookup(ref, snapshotId)) {
        is NodeIds.Lookup.Unknown -> return null
        is NodeIds.Lookup.Current -> {
            if (unchanged(l.entry)) return l.entry.node to null
            l.entry to l.snapshot
        }
        is NodeIds.Lookup.Old -> l.entry to l.snapshot
    }
    val now = read()
    return when (val r = relocate(entry.locator, snapshot.locators, now.entries.map { it.locator }, min(screenWidth, screenHeight))) {
        is Relocation.Found -> now.entries[r.index].let { it.node to it.element.name }
        else -> null
    }
}

/** The node is still there, and the type, name, resource ID, and location are the same as in the snapshot (the same node may have changed content after the list is reused). */
internal fun AndroidScreen.unchanged(entry: NodeEntry): Boolean {
    val n = entry.node
    if (!n.refresh()) return false
    val now = ScreenReader.locatorOf(n, screenWidth, screenHeight) ?: return false
    return now == entry.locator.copy(context = null)
}


/**
 * Find the box to enter. Given the number: neither the element itself nor the input box inside it, but it looks like an input entrance (the "fake search box" on the home page:
 * If it is clickable (not a button, has a prompt, or has a name like search), click it first. Only when the click is successful and an input box with focus appears that was not there before, use that box.
 * Not numbered: The box currently holding input focus.
 */
internal suspend fun AndroidScreen.findField(ref: String?, snapshotId: String?, tapToFocus: Boolean = true): Field {
    if (ref != null && snapshotId != null) {
        val (node, relocatedTo) = resolve(ref, snapshotId) ?: return Field.Missing("ref_expired")
        val editable = if (ScreenReader.canSetText(node)) node
            else descendant(node) { ScreenReader.canSetText(it) && visibleInputTarget(it) }
        if (editable != null) {
            if (!editable.refresh() || !visibleInputTarget(editable)) return Field.Missing(EDITOR_NOT_VISIBLE)
            return Field.Found(editable, relocatedTo = relocatedTo)
        }
        if (!tapToFocus || !looksLikeInputEntry(node)) return Field.Missing("not_editable")
        val focusedBefore = focusedEditable()
        val clicked = withEventClock { clock ->
            clock.mark()
            click(node).also { if (it) clock.awaitQuiet(QUIET_MS, FOCUS_WAIT_MS) }
        }
        val now = focusedField()
        return when {
            clicked && now is Field.Found && now.node != focusedBefore ->
                Field.Found(now.node, tapped = true, relocatedTo = relocatedTo)
            clicked && now is Field.Missing && now.reason == EDITOR_NOT_VISIBLE -> now
            else -> Field.Missing("not_editable")
        }
    }
    return focusedField()
}


internal fun AndroidScreen.sameField(a: FieldShape, n: AccessibilityNodeInfo): Boolean {
    val b = FieldShape.of(n)
    if (a.pkg != b.pkg || a.windowId != b.windowId || a.cls != b.cls || a.rid != b.rid) return false
    // The sizes should be almost the same; the position allows the entire page to move a little (the page often moves up when typing), and the same upper limit is used for number retrieval.
    val short = min(screenWidth, screenHeight)
    val sizeTol = short * SAME_FIELD_SIZE
    val moveTol = short * RELOCATE_MAX_SHIFT
    return kotlin.math.abs(a.rect.width() - b.rect.width()) <= sizeTol && kotlin.math.abs(a.rect.height() - b.rect.height()) <= sizeTol &&
        kotlin.math.hypot((a.rect.centerX() - b.rect.centerX()).toDouble(), (a.rect.centerY() - b.rect.centerY()).toDouble()) <= moveTol
}

/** Image input entrance: clickable, not button type, and with prompts or names like search. */
internal fun AndroidScreen.looksLikeInputEntry(n: AccessibilityNodeInfo): Boolean {
    val target = ancestorOrSelf(n) { it.isClickable } ?: return false
    val cls = target.className?.toString().orEmpty()
    if (cls.endsWith("Button")) return false
    if (ScreenReader.placeholderOf(n) != null || !n.hintText.isNullOrBlank()) return true
    val name = ScreenReader.ownLabel(n) ?: ScreenReader.ownLabel(target) ?: return false
    return SEARCH_WORDS.any { name.contains(it, ignoreCase = true) }
}

/**
 * There is something on this screen holding the input focus (even if it is not an input box in the tree, such as App, the entire interface I drew holds the focus), or the input method is playing.
 * When there are none, there is no box to press the button: the input box that cannot be seen in the tree can only be received and pasted by holding the focus.
 */
internal fun AndroidScreen.somethingHoldsInputFocus(): Boolean =
    textInput.imeBounds() != null || focusedInput() != null

internal fun AndroidScreen.focusedInput(): AccessibilityNodeInfo? {
    val content = ScreenReader.contentWindows(windows())
    val focusedWindow = content.firstOrNull { it.isFocused }
    if (focusedWindow != null) return focusedWindow.root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
    return content.firstNotNullOfOrNull { it.root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }
}

internal fun AndroidScreen.visibleInputTarget(node: AccessibilityNodeInfo): Boolean =
    node.isEnabled && ScreenReader.locatorOf(node, screenWidth, screenHeight) != null

/** Keep a known hidden native editor distinct from a custom editor absent from the tree. */
internal fun AndroidScreen.focusedField(): Field {
    val focus = focusedInput() ?: return Field.Missing(NO_FOCUS)
    val editor = if (ScreenReader.canSetText(focus)) focus
        else descendant(focus) { it.isFocused && ScreenReader.canSetText(it) } ?: return Field.Missing(NO_FOCUS)
    return if (editor.refresh() && visibleInputTarget(editor)) Field.Found(editor) else Field.Missing(EDITOR_NOT_VISIBLE)
}

internal fun AndroidScreen.focusedEditable(): AccessibilityNodeInfo? = (focusedField() as? Field.Found)?.node

internal fun AndroidScreen.blockedFocusedEditor(): Boolean = (focusedField() as? Field.Missing)?.reason == EDITOR_NOT_VISIBLE
