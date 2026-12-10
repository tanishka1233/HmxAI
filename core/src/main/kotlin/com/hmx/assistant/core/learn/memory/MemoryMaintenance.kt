package com.hmx.assistant.core.learn.memory

import kotlin.math.max

/** Deterministic maintenance for memory hygiene (R15): dedupe, decay, conflict flags. */
object MemoryMaintenance {
    data class Report(val removedIds: List<String> = emptyList(), val demotedIds: List<String> = emptyList())
    internal data class Plan(val items: List<MemoryItem>, val removedIds: List<String>, val demotedIds: List<String>, val changed: Boolean)

    fun maintain(store: MemoryStore, now: Long = store.clock()): Report {
        store.maintain(now)
        return Report()
    }

    internal fun plan(itemsInput: List<MemoryItem>, now: Long): Plan {
        val items = itemsInput.toMutableList()
        if (items.isEmpty()) return Plan(emptyList(), emptyList(), emptyList(), false)

        val removed = mutableListOf<String>()
        val kept = mutableListOf<MemoryItem>()

        // Dedupe by normalized content+kind. Keep the most recently used/updated, preserve pins.
        val groups = items.groupBy { dedupeKey(it) }
        for ((_, group) in groups) {
            if (group.size == 1) {
                kept += group.single()
                continue
            }
            val sorted = group.sortedWith(compareByDescending<MemoryItem> { if (it.pinned) 1 else 0 }
                .thenByDescending { it.lastUsedAt ?: it.updatedAt }
                .thenByDescending { it.useCount })
            val winner = sorted.first()
            kept += mergeDuplicates(winner, sorted.drop(1))
            removed += sorted.drop(1).map { it.id }
        }

        // Contradiction/refresh hint: if newer active memory has opposite polarity on same subject, demote older active one.
        val demoted = mutableListOf<String>()
        val active = kept.filter { it.status == MemoryStatus.active }.sortedByDescending { it.updatedAt }
        for (i in active.indices) {
            val a = active[i]
            val aPol = polarity(a) ?: continue
            for (j in i + 1 until active.size) {
                val b = active[j]
                if (b.pinned) continue
                if (a.kind != b.kind) continue
                val bPol = polarity(b) ?: continue
                if (aPol.subject != bPol.subject || aPol.positive == bPol.positive) continue
                val idx = kept.indexOfFirst { it.id == b.id }
                if (idx >= 0 && kept[idx].status == MemoryStatus.active) {
                    kept[idx] = kept[idx].copy(status = MemoryStatus.pending, updatedAt = now)
                    demoted += b.id
                }
            }
        }

        // Decay: very old, never-used, unpinned active memories become pending (not deleted).
        val decayed = kept.map { item ->
            if (item.pinned || item.status != MemoryStatus.active) return@map item
            val last = item.lastUsedAt ?: item.updatedAt
            val ageDays = (now - last) / DAY_MS
            if (item.useCount == 0 && ageDays >= UNUSED_DECAY_DAYS) {
                demoted += item.id
                item.copy(status = MemoryStatus.pending, updatedAt = now)
            } else item
        }

        val changed = removed.isNotEmpty() || demoted.isNotEmpty() || decayed != itemsInput
        if (!changed) return Plan(itemsInput, emptyList(), emptyList(), false)
        return Plan(decayed.sortedBy { it.createdAt }, removed.distinct(), demoted.distinct(), true)
    }

    private fun dedupeKey(item: MemoryItem): String =
        normalize(item.content) + "|" + item.kind.name

    private fun mergeDuplicates(winner: MemoryItem, rest: List<MemoryItem>): MemoryItem {
        val keywords = (winner.keywords + rest.flatMap { it.keywords })
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MemoryStore.MAX_KEYWORDS)
        val useCount = max(winner.useCount, rest.maxOfOrNull { it.useCount } ?: 0)
        val lastUsed = listOfNotNull(winner.lastUsedAt) + rest.mapNotNull { it.lastUsedAt }
        return winner.copy(
            keywords = keywords,
            useCount = useCount + rest.sumOf { it.useCount }.coerceAtMost(3),
            lastUsedAt = lastUsed.maxOrNull() ?: winner.lastUsedAt,
            pinned = winner.pinned || rest.any { it.pinned },
        )
    }

    private data class Polarity(val subject: String, val positive: Boolean)

    private fun polarity(item: MemoryItem): Polarity? {
        val n = normalize(item.content)
        val positive = when {
            POSITIVE.any { it in n } -> true
            NEGATIVE.any { it in n } -> false
            else -> return null
        }
        val subject = n
            .replace(Regex("(用户|user|prefers?|likes?|dislikes?|does not|doesn't|do not|don't|不要|不吃|不喝|不爱|喜欢|爱吃|爱喝|记住|please remember|remember that)"), " ")
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.length >= 2 }
            .take(4)
            .joinToString(" ")
        if (subject.isBlank()) return null
        return Polarity(subject, positive)
    }

    private fun normalize(s: String): String = s.lowercase()
        .replace(Regex("[\\s\\p{Punct}]+"), " ")
        .trim()

    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val UNUSED_DECAY_DAYS = 90L
    private val POSITIVE = listOf("喜欢", "爱吃", "爱喝", "偏好", "prefer", "likes", "like ", "love ")
    private val NEGATIVE = listOf("不要", "不吃", "不喝", "不爱", "别放", "dislike", "does not like", "don't like", "do not like", "no ")
}
