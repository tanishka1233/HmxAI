package com.hmx.assistant.core.learn.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryMaintenanceTest {
    private class FakePersistence(var stored: List<MemoryItem> = emptyList()) : MemoryPersistence {
        override fun load(): List<MemoryItem> = stored
        override fun save(items: List<MemoryItem>) { stored = items }
    }

    private var now = 10_000L
    private fun store(items: List<MemoryItem>) = MemoryStore(FakePersistence(items.toMutableList()), clock = { now }, ids = { "new" })

    private fun item(id: String, content: String, kind: MemoryKind = MemoryKind.fact, updatedAt: Long = now, useCount: Int = 0, pinned: Boolean = false, status: MemoryStatus = MemoryStatus.active): MemoryItem {
        val src = MemorySource("user_said", content, "c", updatedAt)
        return MemoryItem(id, kind, content, emptyList(), src, status, createdAt = updatedAt, updatedAt = updatedAt, useCount = useCount, pinned = pinned)
    }

    @Test fun dedupesNearIdenticalActiveMemories() {
        val s = store(listOf(
            item("a", "User likes tea without sugar", updatedAt = 1_000L),
            item("b", "User likes tea without sugar", updatedAt = 2_000L, useCount = 2),
        ))
        s.maintain(now)
        assertEquals(1, s.items.value.size)
        assertEquals("b", s.items.value.single().id)
    }

    @Test fun demotesContradictingOlderPreference() {
        val s = store(listOf(
            item("new", "User likes spicy food", kind = MemoryKind.preference, updatedAt = 5_000L),
            item("old", "User does not like spicy food", kind = MemoryKind.preference, updatedAt = 1_000L),
        ))
        s.maintain(now)
        val old = s.items.value.first { it.id == "old" }
        assertEquals(MemoryStatus.pending, old.status)
        assertEquals(MemoryStatus.active, s.items.value.first { it.id == "new" }.status)
    }

    @Test fun decaysUnusedOldMemoryToPending() {
        val old = 1L
        val s = store(listOf(item("old", "User used to live in Berlin", updatedAt = old, useCount = 0)))
        s.maintain(now = old + 100L * 24 * 60 * 60 * 1000)
        assertEquals(MemoryStatus.pending, s.items.value.single().status)
    }
}
