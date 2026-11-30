package com.hmx.assistant.core.agent

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Q1 Prototype verification: whether the stable key (contentKey = role|name can "agree on one item and skip the completed one" across snapshots.
 *
 * The element structure is based on the actual screen reading result (ref/role/name/center/bounds), here only read ref/role/name——center/bounds
 * It belongs to the positioning when actually clicking, and does not participate in deduplication keys. The "rearrangement ref" between snapshots simulates real behavior (ref is redistributed every time the screen is read).
 */
class EachCursorTest {

    private val cursor = EachCursor()

    private fun el(ref: String, role: String, name: String): JsonObject = buildJsonObject {
        put("ref", JsonPrimitive(ref))
        put("role", JsonPrimitive(role))
        put("name", JsonPrimitive(name))
    }

    /** The same list is read twice: ref are all rearranged, but contentKey are consistent across snapshots. */
    @Test
    fun refsChangeAcrossSnapshotsButContentKeysStayStable() {
        val first = cursor.match(
            listOf(el("@e1", "ViewGroup", "Java工程师"), el("@e2", "ViewGroup", "产品经理"), el("@e3", "ViewGroup", "运营")),
            role = "ViewGroup", text = null,
        )
        val second = cursor.match(
            listOf(el("@e9", "ViewGroup", "Java工程师"), el("@e4", "ViewGroup", "产品经理"), el("@e7", "ViewGroup", "运营")),
            role = "ViewGroup", text = null,
        )
        // ref has changed (this is why ref cannot be used as a key)
        assertEquals(listOf("@e1", "@e2", "@e3"), first.map { it.ref })
        assertEquals(listOf("@e9", "@e4", "@e7"), second.map { it.ref })
        // But stable keys are consistent across snapshots
        assertEquals(first.map { it.contentKey }, second.map { it.contentKey })
        assertEquals(listOf("ViewGroup|Java工程师", "ViewGroup|产品经理", "ViewGroup|运营"), first.map { it.contentKey })
    }

    /** Entries with the same name are distinguished by ordinal in the same snapshot, so there is no duplication or omission. */
    @Test
    fun identicalNamesGetOrdinalWithinSnapshot() {
        val items = cursor.match(
            listOf(el("@e1", "ViewGroup", "运营"), el("@e2", "ViewGroup", "运营"), el("@e3", "ViewGroup", "产品经理")),
            role = "ViewGroup", text = null,
        )
        // contentKey are the same (indicating that the content is indistinguishable), ordinal is the only way to distinguish them on the same screen
        assertEquals(listOf("ViewGroup|运营", "ViewGroup|运营", "ViewGroup|产品经理"), items.map { it.contentKey })
        assertEquals(listOf(0, 1, 0), items.map { it.ordinal })
    }

    /** Filter entries by text: only match those with keywords in their names, and ignore the rest. */
    @Test
    fun matchFiltersByText() {
        val items = cursor.match(
            listOf(el("@e1", "Button", "打招呼"), el("@e2", "ViewGroup", "Java工程师 · 打招呼"), el("@e3", "Button", "打招呼")),
            role = "Button", text = "打招呼",
        )
        assertEquals(listOf("@e1", "@e3"), items.map { it.ref })
        assertEquals(listOf(0, 1), items.map { it.ordinal })
    }

    /** The click should land on a clickable ancestor: actionRef takes precedence over itself ref (when hitting a non-clickable text node, ref is the non-clickable one). */
    @Test
    fun actionRefPreferredOverOwnRef() {
        val items = cursor.match(
            listOf(buildJsonObject {
                put("ref", JsonPrimitive("@t1"))
                put("actionRef", JsonPrimitive("@e1"))
                put("role", JsonPrimitive("TextView"))
                put("name", JsonPrimitive("打招呼"))
            }),
            role = null, text = null,
        )
        assertEquals(listOf("@e1"), items.map { it.ref })
    }
}
