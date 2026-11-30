package com.hmx.assistant.core.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Q2 Prototype verification: When scrolling to find more (reveal), contentKey is still stable and can stop; ordinal is position-dependent and cannot be used as a cross-screen key.
 *
 * Simulate a scrollable list: `views` are elements that are read screen by screen during scrolling (each time you scroll, the window moves down to reveal new items).
 */
class ScrollCursorTest {

    private fun el(ref: String, role: String, name: String): JsonObject = buildJsonObject {
        put("ref", JsonPrimitive(ref))
        put("role", JsonPrimitive(role))
        put("name", JsonPrimitive(name))
    }

    private fun view(vararg names: String): List<JsonObject> =
        names.mapIndexed { i, n -> el("@e${i + 1}", "ViewGroup", n) }

    /** Drive once: press the cursor to decide do/roll, return the processing sequence, the final done set and the last step. */
    private fun simulate(views: List<List<JsonObject>>, role: String?, text: String?): Triple<List<String>, Set<String>, ScrollCursor.Step> {
        val cursor = ScrollCursor(role, text)
        val order = mutableListOf<String>()
        var idx = 0
        var justScrolled = false
        var final: ScrollCursor.Step = ScrollCursor.Step.Scroll
        repeat(1000) {
            if (idx >= views.size) return Triple(order, cursor.done.toSet(), ScrollCursor.Step.Scroll)
            when (val s = cursor.advance(views[idx], justScrolled)) {
                is ScrollCursor.Step.DoNext -> {
                    order += s.item.contentKey
                    cursor.finish(s.item)
                    justScrolled = false
                }
                ScrollCursor.Step.Scroll -> { idx++; justScrolled = true }
                ScrollCursor.Step.End -> { final = s; return Triple(order, cursor.done.toSet(), final) }
            }
        }
        return Triple(order, cursor.done.toSet(), final)
    }

    /** A unique list of 5 items: do it one by one, scroll to the end, and stop exactly. */
    @Test
    fun revealsAndStopsAtEnd() {
        val views = listOf(view("A", "B", "C"), view("B", "C", "D"), view("C", "D", "E"), view("D", "E"))
        val (order, done, final) = simulate(views, "ViewGroup", null)

        // Each item is exactly once, in visible order A→E; A/B/C that rolls out of the screen are not redone.
        assertEquals(listOf("ViewGroup|A", "ViewGroup|B", "ViewGroup|C", "ViewGroup|D", "ViewGroup|E"), order)
        assertEquals(5, done.size)
        assertTrue(final is ScrollCursor.Step.End)
    }

    /** Items with the same name (contentKey are the same) will converge to "do it once" - there is not enough element information to distinguish two items with the same name across scrolls, which is a known boundary. */
    @Test
    fun identicalContentCollapsesToOnce() {
        val cursor = ScrollCursor("ViewGroup", null)
        val two = listOf(el("@e1", "ViewGroup", "运营"), el("@e2", "ViewGroup", "运营"))

        val s1 = cursor.advance(two, false)
        assertTrue(s1 is ScrollCursor.Step.DoNext)
        cursor.finish((s1 as ScrollCursor.Step.DoNext).item)

        // The second entry with the same name contentKey has been done and is skipped as "done"; the root cause depends on a more detailed item match (making contentKey unique)
        val s2 = cursor.advance(two, false)
        assertTrue(s2 is ScrollCursor.Step.Scroll)
        assertEquals(setOf("ViewGroup|运营"), cursor.done)
    }

    /** ordinal is position-dependent: after scrolling out of an entry with the same name, the remaining ordinal changes from 1 to 0, so it cannot be used as a cross-screen key. */
    @Test
    fun ordinalIsNotStableAcrossScroll() {
        val cursor = EachCursor()
        val first = cursor.match(listOf(el("@e1", "ViewGroup", "运营"), el("@e2", "ViewGroup", "运营"), el("@e3", "ViewGroup", "C")), "ViewGroup", null)
        assertEquals(listOf(0, 1, 0), first.map { it.ordinal })

        // After scrolling: the first "Operation" scrolls out of the screen, and the remaining "Operation" ordinal becomes 0 (the position changes, and the key changes accordingly)
        val after = cursor.match(listOf(el("@e9", "ViewGroup", "运营"), el("@e4", "ViewGroup", "C")), "ViewGroup", null)
        assertEquals(listOf(0, 0), after.map { it.ordinal })
        // But contentKey has not changed - it is the cross-screen identity
        assertEquals(listOf("ViewGroup|运营", "ViewGroup|C"), after.map { it.contentKey })
    }
}
