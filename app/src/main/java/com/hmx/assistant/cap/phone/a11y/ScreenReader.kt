package com.hmx.assistant.cap.phone.a11y

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.hmx.assistant.core.cap.phone.WheelMath
import com.hmx.assistant.core.screen.uistate.ElementLocator
import com.hmx.assistant.core.screen.uistate.UiElement
import com.hmx.assistant.core.screen.uistate.UiStates
import com.hmx.assistant.core.screen.uistate.UiTreeNode
import com.hmx.assistant.core.screen.uistate.UiWindowTree
import com.hmx.assistant.core.screen.uistate.ambiguousFieldReadback
import com.hmx.assistant.core.screen.uistate.normalize

/**
 * Read the result of the screen once. [hash] Covers the text, type, position, check, and
 * Input focus and cursor/selection are used to determine whether the interface has changed: clicking on the input box only changes the focus, which counts as a change.
 */
internal class ScreenRead(
    val entries: List<NodeEntry>,
    val hash: Long,
    val texts: List<String>,
    val passwordField: Boolean,
    val hasAppWindow: Boolean,
    val topPackage: String?,
    val windows: List<UiWindowTree> = emptyList(),
    /** There is an application window (regardless of whether the root node is readable or not). */
    val anyAppWindow: Boolean = hasAppWindow,
)

/** Read the element list, interface fingerprint and diagnostic text from the window of a certain screen. */
internal object ScreenReader {
    private const val MIN_SIZE = 5
    private const val MAX_DEPTH = 80
    private const val AGGREGATE_MAX = 60

    // The input method and accessibility floating layer are not operated App
    private val SKIPPED_TYPES = setOf(
        AccessibilityWindowInfo.TYPE_INPUT_METHOD,
        AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY,
        AccessibilityWindowInfo.TYPE_MAGNIFICATION_OVERLAY,
        AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER,
    )

    /** Windows arranged from top to bottom and belonging to the interface content. */
    fun contentWindows(windows: List<AccessibilityWindowInfo>): List<AccessibilityWindowInfo> =
        windows.filter { it.type !in SKIPPED_TYPES }.sortedByDescending { it.layer }

    // The top application window may be a floating layer with unreadable content (pop-up menu, word selection floating window of input box, etc.), skip them
    fun topPackage(windows: List<AccessibilityWindowInfo>): String? =
        contentWindows(windows).filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .firstNotNullOfOrNull { it.root?.packageName?.toString() }

    fun read(windows: List<AccessibilityWindowInfo>, width: Int, height: Int): ScreenRead {
        val content = contentWindows(windows)
        val entries = mutableListOf<NodeEntry>()
        val texts = mutableListOf<String>()
        val seen = HashSet<String>()
        var hash = FNV_OFFSET
        var password = false
        var lastLabel: String? = null
        val rect = Rect()

        fun visit(n: AccessibilityNodeInfo, depth: Int, inList: Boolean): List<UiTreeNode> {
            if (depth > MAX_DEPTH) return emptyList()
            val visible = n.isVisibleToUser
            val editable = visible && canSetText(n)
            var ref: String? = null
            var clippedBounds = listOf(0, 0, 0, 0)
            if (visible) {
                n.getBoundsInScreen(rect)
                hash = mixNode(hash, n, rect)
                if (n.isPassword) password = true
                val own = if (n.isPassword) n.hintText?.toString()?.trim()?.ifEmpty { null } else ownLabel(n)
                own?.let(texts::add)
                clip(rect, width, height)
                clippedBounds = listOf(normalize(rect.left, width), normalize(rect.top, height),
                    normalize(rect.right, width), normalize(rect.bottom, height))
                val usable = rect.width() >= MIN_SIZE && rect.height() >= MIN_SIZE
                val interactive = n.isClickable || editable || n.isScrollable
                if (usable && (own != null || interactive)) {
                    val label = labelOf(n, own)
                    val role = roleOf(n)
                    if (seen.add("$role|$label|${rect.flattenToString()}")) {
                        val id = "@e${entries.size + 1}"
                        ref = id
                        val rid = n.viewIdResourceName
                        val element = UiElement(
                            ref = id, role = role, name = label,
                            centerX = rect.centerX(), centerY = rect.centerY(),
                            bounds = listOf(
                                normalize(rect.left, width), normalize(rect.top, height),
                                normalize(rect.right, width), normalize(rect.bottom, height),
                            ),
                            // The input box always carries the resource ID:, which is used to identify the search box before pressing Enter (the name is often just a recommended word)
                            resourceId = if (label.isEmpty() || editable) readableResourceId(rid) else null,
                            clickable = n.isClickable, editable = editable, scrollable = n.isScrollable,
                            hint = own != null && showingHint(n),
                            focused = n.isFocused,
                            secret = n.isPassword,
                            placeholder = if (editable) n.hintText?.toString()?.trim()?.ifEmpty { null } else null,
                            // Android's search box control (input box in SearchView) is recognized by class name
                            searchField = editable && n.className?.toString()?.contains("Search", ignoreCase = true) == true,
                            states = uiStates(n),
                        )
                        val locator = ElementLocator(role, label, rid, rect.centerX(), rect.centerY(), lastLabel, element.hint, inList)
                        entries += NodeEntry(element, locator, n)
                        if (label.isNotEmpty()) lastLabel = label
                    }
                }
            }
            val childrenInList = inList || isList(n)
            val children = buildList {
                for (i in 0 until n.childCount) n.getChild(i)?.let { addAll(visit(it, depth + 1, childrenInList)) }
            }
            if (!visible) return children
            return listOf(UiTreeNode(
                role = roleOf(n), bounds = clippedBounds, ref = ref,
                text = n.text?.toString()?.takeUnless { n.isPassword || it.isBlank() },
                description = n.contentDescription?.toString()?.takeUnless { n.isPassword || it.isBlank() },
                hintText = n.hintText?.toString()?.takeUnless { it.isBlank() },
                resourceId = n.viewIdResourceName,
                clickable = n.isClickable, editable = editable, scrollable = n.isScrollable,
                checkable = n.isCheckable, checked = n.isChecked, selected = n.isSelected,
                enabled = n.isEnabled, focused = n.isFocused, secret = n.isPassword,
                wheel = isWheel(n),
                children = children,
            ))
        }

        val trees = content.map { w ->
            val root = w.root
            UiWindowTree(
                id = w.id,
                type = when (w.type) {
                    AccessibilityWindowInfo.TYPE_APPLICATION -> "application"
                    AccessibilityWindowInfo.TYPE_SYSTEM -> "system"
                    else -> "other"
                },
                layer = w.layer, title = w.title?.toString(), packageName = root?.packageName?.toString(),
                active = w.isActive, focused = w.isFocused,
                nodes = root?.let { visit(it, 0, false) }.orEmpty(),
            )
        }
        return ScreenRead(
            entries = entries,
            hash = hash,
            texts = texts,
            passwordField = password,
            hasAppWindow = content.any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root != null },
            anyAppWindow = content.any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION },
            topPackage = topPackage(windows),
            windows = trees,
        )
    }

    /** The current characteristics of a single node (without context); null when the node is not visible or too small. */
    fun locatorOf(n: AccessibilityNodeInfo, width: Int, height: Int): ElementLocator? {
        if (!n.isVisibleToUser) return null
        val rect = Rect().also { n.getBoundsInScreen(it) }
        clip(rect, width, height)
        if (rect.width() < MIN_SIZE || rect.height() < MIN_SIZE) return null
        val own = ownLabel(n)
        return ElementLocator(
            roleOf(n), labelOf(n, own), n.viewIdResourceName, rect.centerX(), rect.centerY(), null,
            hint = own != null && showingHint(n), inList = inList(n),
        )
    }

    /**
     * It looks like a scroll wheel selector: the original digital scroll wheel control, or it can scroll, and there are several short values arranged equidistantly vertically in the center (for rules, see [WheelMath.looksLikeWheel],
     * would rather miss it). If you can't pronounce the words for one item, it won't count.
     */
    fun isWheel(n: AccessibilityNodeInfo): Boolean {
        if (n.className?.toString()?.endsWith("NumberPicker") == true) return true
        if (!n.isScrollable || n.childCount !in 3..12) return false
        val box = Rect().also(n::getBoundsInScreen)
        val r = Rect()
        val items = mutableListOf<WheelMath.Item>()
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            if (!c.isVisibleToUser) continue
            val label = ownLabel(c) ?: c.takeIf { it.childCount == 1 }?.getChild(0)?.let(::ownLabel) ?: return false
            c.getBoundsInScreen(r)
            items += WheelMath.Item(label, r.centerX(), r.centerY())
        }
        return WheelMath.looksLikeWheel(items.sortedBy { it.centerY }, box.left, box.right)
    }

    /** List container: sub-items will be reused, and the same position may be replaced by other items. */
    private fun isList(n: AccessibilityNodeInfo): Boolean {
        if (n.collectionInfo != null) return true
        val cls = n.className?.toString() ?: return false
        return cls.endsWith("RecyclerView") || cls.endsWith("ListView") || cls.endsWith("GridView")
    }

    private fun inList(n: AccessibilityNodeInfo): Boolean = n.ancestors(MAX_DEPTH).any(::isList)

    private fun clip(rect: Rect, width: Int, height: Int) {
        if (!rect.intersect(0, 0, width, height)) rect.setEmpty()
    }

    private fun roleOf(n: AccessibilityNodeInfo) = n.className?.toString()?.substringAfterLast('.')?.ifEmpty { null } ?: "View"

    fun labelOf(n: AccessibilityNodeInfo, own: String? = ownLabel(n)) = own ?: if (n.isClickable) descendantLabel(n) else ""

    /** Only interface fingerprints are calculated, and element tables are not built (used for comparison before and after actions). */
    fun hash(windows: List<AccessibilityWindowInfo>): Long {
        var hash = FNV_OFFSET
        val rect = Rect()
        fun visit(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > MAX_DEPTH) return
            if (n.isVisibleToUser) {
                n.getBoundsInScreen(rect)
                hash = mixNode(hash, n, rect)
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1) }
        }
        for (w in contentWindows(windows)) w.root?.let { visit(it, 0) }
        return hash
    }

    /** Control status used to determine action effects (the same batch as [hash]. */
    @Suppress("DEPRECATION")
    private fun uiStates(n: AccessibilityNodeInfo): Set<String> = buildSet {
        if (n.isChecked) add(UiStates.CHECKED)
        if (n.isSelected) add(UiStates.SELECTED)
        if (!n.isEnabled) add(UiStates.DISABLED)
    }

    /**
     * Incorporate a visible node into the interface fingerprint: class name, text, description, screen position ([rect], the caller has just read it) and control status.
     * The position and status are directly mixed in by numerical values, without spelling out strings; fingerprints are only compared before and after in the same process, and changes in the algorithm will not affect other places.
     */
    // isChecked was replaced by the three-state checked in API 36; minSdk 29 still needs to use it
    @Suppress("DEPRECATION")
    private fun mixNode(h0: Long, n: AccessibilityNodeInfo, rect: Rect): Long {
        var h = mix(h0, n.className)
        h = mix(h, n.text)
        h = mix(h, n.contentDescription)
        h = mixInt(h, rect.left)
        h = mixInt(h, rect.top)
        h = mixInt(h, rect.right)
        h = mixInt(h, rect.bottom)
        h = mixBool(h, n.isChecked)
        h = mixBool(h, n.isSelected)
        h = mixBool(h, n.isEnabled)
        h = mixBool(h, n.isFocused)
        h = mixInt(h, n.textSelectionStart)
        return mixInt(h, n.textSelectionEnd)
    }

    /** The node's own name: text (the prompt also counts, and the input box relies on it to explain its purpose). If not, use the content description. */
    fun ownLabel(n: AccessibilityNodeInfo): String? {
        val text = n.text?.toString()?.trim()
        if (!text.isNullOrEmpty()) return text
        val desc = n.contentDescription?.toString()?.trim()
        if (!desc.isNullOrEmpty()) return desc
        return n.hintText?.toString()?.trim()?.ifEmpty { null }
    }

    /**
     * The prompt displayed on the node is: the system is marked showingHintText, or there is no actual text or name from the prompt.
     * Or the text reported is the prompt itself (some input boxes do not have that mark).
     */
    private fun showingHint(n: AccessibilityNodeInfo): Boolean {
        if (n.isShowingHintText) return true
        val hint = n.hintText?.toString()?.trim()
        if (hint.isNullOrEmpty()) return false
        val text = n.text?.toString()?.trim()
        return if (text.isNullOrEmpty()) n.contentDescription.isNullOrBlank() else text == hint
    }

    /** The prompt displayed in the input box; when the prompt is not displayed, it is null. */
    fun placeholderOf(n: AccessibilityNodeInfo): String? =
        if (showingHint(n)) n.text?.toString()?.trim()?.ifEmpty { null } ?: n.hintText?.toString()?.trim() else null

    /** Some accessibility providers expose the action without setting the editable flag. */
    fun canSetText(n: AccessibilityNodeInfo): Boolean =
        n.isEditable || n.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }

    /**
     * The actual text visible to the user in the input box; when the prompt is displayed, it is an empty string, and when the password box cannot be read, it is null.
     * [placeholder] is the prompt you see before typing: some input boxes are no longer marked "Show Prompt" after typing, but they are still reported as text, which is considered empty at this time.
     * However, when the [typing] to be entered is itself equal to the prompt, the same text without the "Show Prompt" mark will be deemed to have been entered.
     * When reading back "prompt + blank + target text", the label and user text cannot be distinguished, and null is returned, without deleting the prefix and triggering rewriting.
     */
    fun fieldText(n: AccessibilityNodeInfo, placeholder: String? = null, typing: String? = null): String? {
        if (n.isPassword) return null
        if (n.isShowingHintText) return ""
        val text = n.text?.toString() ?: return ""
        val shown = text.trim()
        if (typing != null && shown == typing.trim()) return text
        if (showingHint(n) || (placeholder != null && shown == placeholder)) return ""
        if (ambiguousFieldReadback(shown, placeholder, typing)) return null
        return text
    }

    /** Clickable containers without names use the text of the child nodes as names. */
    private fun descendantLabel(n: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()
        fun walk(c: AccessibilityNodeInfo, depth: Int) {
            if (depth > 6 || parts.joinToString(" ").length > AGGREGATE_MAX) return
            for (i in 0 until c.childCount) {
                val child = c.getChild(i) ?: continue
                if (!child.isVisibleToUser) continue
                ownLabel(child)?.let { if (it !in parts) parts += it }
                walk(child, depth + 1)
            }
        }
        walk(n, 0)
        val joined = parts.joinToString(" ")
        return if (joined.length > AGGREGATE_MAX) joined.take(AGGREGATE_MAX) + "…" else joined
    }

    // Each node must be judged once, and the regular expression is only compiled once.
    private val ID_WORD = Regex("^[A-Za-z0-9_]{4,}$")
    private val ID_LETTERS = Regex("[A-Za-z]{3}")

    /** `com.x:id/cart_icon` → `cart_icon`; The confusing short name cannot be recognized and will not be used. */
    private fun readableResourceId(id: String?): String? {
        val short = id?.substringAfterLast('/') ?: return null
        return short.takeIf { ID_WORD.matches(it) && ID_LETTERS.containsMatchIn(it) }
    }

    private const val FNV_OFFSET = -0x340d631b7bdddcdbL
    private const val FNV_PRIME = 0x100000001b3L

    // Mix a separation value after each paragraph to prevent the content of two adjacent paragraphs from being moved and calculating the same result.
    private fun end(h: Long) = (h xor 0x1f) * FNV_PRIME

    /** Text is mixed character by character; null is distinguished from the empty string. */
    private fun mix(h0: Long, s: CharSequence?): Long {
        if (s == null) return end(h0 * FNV_PRIME) // Equivalent to mixing in a single 0 character
        var h = h0
        for (i in 0 until s.length) h = (h xor s[i].code.toLong()) * FNV_PRIME
        return end(h)
    }

    /** Integers are mixed in by 4 bytes. */
    private fun mixInt(h0: Long, v: Int): Long {
        var h = h0
        for (shift in 0 until 32 step 8) h = (h xor ((v ushr shift) and 0xff).toLong()) * FNV_PRIME
        return end(h)
    }

    private fun mixBool(h: Long, b: Boolean) = end((h xor if (b) 1L else 2L) * FNV_PRIME)
}
