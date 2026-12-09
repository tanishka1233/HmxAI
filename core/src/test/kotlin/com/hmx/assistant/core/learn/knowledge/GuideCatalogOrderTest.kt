package com.hmx.assistant.core.learn.knowledge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Search ties must not depend on the order rows were loaded in. */
class GuideCatalogOrderTest {
    private fun row(name: String) = IndexEntry(
        kind = KnowledgeIndex.APP,
        name = name,
        display = name,
        description = "shared topic",
        terms = listOf("shared"),
    )

    private val rows = listOf(row("zulu"), row("alpha"), row("mike"), row("bravo"))

    private fun catalog(order: List<IndexEntry>) = GuideCatalog(
        GuideCatalog::class.java.classLoader,
        order,
    )

    @Test fun equalScoresUseAStableTieBreak() {
        val forward = catalog(rows).find("shared", limit = 4).map { it.name }
        val backward = catalog(rows.reversed()).find("shared", limit = 4).map { it.name }
        val shuffled = catalog(listOf(rows[2], rows[0], rows[3], rows[1])).find("shared", limit = 4).map { it.name }
        assertEquals(listOf("alpha", "bravo", "mike", "zulu"), forward)
        assertEquals(forward, backward)
        assertEquals(forward, shuffled)
    }

    @Test fun limitKeepsTheSamePreferredSubsetForEveryInputOrder() {
        val all = (1..20).map { row("item%02d".format(it)) }
        val first = catalog(all).find("shared", limit = 10).map { it.name }
        val last = catalog(all.reversed()).find("shared", limit = 10).map { it.name }
        assertEquals(10, first.size)
        assertEquals(first, last)
        assertTrue(first.first() < first.last())
    }
}
