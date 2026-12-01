package com.hmx.assistant.core.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Q1+Q2 Prototype: `do_each` Stable keys for "locate item + find next, skip what has been done" in the loop, and "scroll to find more".
 *
 * Conclusion (Q1 verified, Q2 continued):
 * - `ref` Each time the screen reading is rearranged, "the same item" cannot be recognized across snapshots;
 * - `resourceId` exists in the real a11y tree, but the list entries are isomorphic (same widget type, resourceId are exactly the same), and item 1 and item 2 cannot be distinguished;
 * - Across-snapshot, cross-scroll stable identity is `contentKey = role|name` (content);
 * - Entries with the same name are distinguished **within the same screen** by `ordinal` (the serial number with the same name in this snapshot), but ordinal is position-dependent, invalid after scrolling, and cannot be used across screens.
 *
 * This is an unwired prototype, just to verify the stable key and scrolling scheme; `do_each` will not be closed until it is officially implemented.
 */
internal class EachCursor {

    /** A matched entry: elements visible to the model + positioning information. */
    data class Item(
        val contentKey: String, // role|name — identity stable across snapshots and scrolling
        val ordinal: Int,       // index of same-named entries within this snapshot (0,1,…); distinguishes duplicates only within this snapshot, not across screens
        val role: String,
        val name: String,
        val ref: String,        // ref for tapping in this round (actionRef of a clickable ancestor; own ref only if none; valid within this snapshot)
    )

    /** Press pattern (role? / text?) to match [elements], and calculate contentKey and ordinal for each line. */
    fun match(elements: List<JsonObject>, role: String?, text: String?): List<Item> {
        val count = mutableMapOf<String, Int>()
        val out = mutableListOf<Item>()
        for (e in elements) {
            val r = (e["role"] as? JsonPrimitive)?.contentOrNull ?: ""
            val n = (e["name"] as? JsonPrimitive)?.contentOrNull ?: ""
            // The click must land on the clickable ancestor: find In the result, actionRef is the clickable ancestor and ref is the hit node itself.
            val ref = (e["actionRef"] as? JsonPrimitive)?.contentOrNull
                ?: (e["ref"] as? JsonPrimitive)?.contentOrNull ?: ""
            val roleOk = role == null || r == role
            val textOk = text == null || n.contains(text)
            if (!roleOk || !textOk) continue
            val ck = "$r|$n"
            val o = count.getOrDefault(ck, 0)
            count[ck] = o + 1
            out += Item(ck, o, r, n, ref)
        }
        return out
    }
}

/**
 * Q2 Prototype: Scroll cursor - read the screen multiple times, scroll multiple times, do each contentKey uniquely once, and stop when scrolling to the end.
 *
 * Usage (caller drives scrolling, cursor only makes decisions):
 * ```
 * var justScrolled = false
 * while (true) {
 *     val elements = readScreen()
 *     when (val s = cursor.advance(elements, justScrolled)) {
 *         is DoNext -> { doItem(s.item); cursor.finish(s.item); justScrolled = false }
 *         Scroll    -> { scrollDown(); justScrolled = true }
 *         End       -> break
 *     }
 * }
 * ```
 *
 * Stop condition: It has just been scrolled once, and no new contentKey appeared this time (it has reached the end).
 * Known boundaries: items with the same name (contentKey are the same) will converge to "do it once" - the element itself has insufficient information to distinguish two items with the same name across scrolls.
 * The cure lies in finer item matching (making contentKey unique), not in keys.
 */
internal class ScrollCursor(
    private val role: String?,
    private val text: String?,
) {
    private val each = EachCursor()
    val seen = mutableSetOf<String>()   // contentKeys seen (across scrolling)
    val done = mutableSetOf<String>()   // contentKeys already processed

    sealed class Step {
        data class DoNext(val item: EachCursor.Item) : Step()
        object Scroll : Step()
        object End : Step()
    }

    /** Given the [elements] read on the current screen and whether [justScrolled] has just been scrolled, return to the next step. */
    fun advance(elements: List<JsonObject>, justScrolled: Boolean): Step {
        val items = each.match(elements, role, text)
        val newContent = items.filter { it.contentKey !in seen }.map { it.contentKey }
        seen += items.map { it.contentKey }
        val next = items.firstOrNull { it.contentKey !in done }
        if (next != null) return Step.DoNext(next)
        return if (justScrolled && newContent.isEmpty()) Step.End else Step.Scroll
    }

    /** After processing [item], mark contentKey as done. */
    fun finish(item: EachCursor.Item) {
        done += item.contentKey
    }
}
