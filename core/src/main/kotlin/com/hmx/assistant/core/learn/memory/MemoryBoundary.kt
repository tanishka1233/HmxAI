package com.hmx.assistant.core.learn.memory

import com.hmx.assistant.core.agent.AgentMemoryPolicy
import com.hmx.assistant.core.agent.MemoryBoundary
import com.hmx.assistant.core.model.TokenEstimate
import java.util.UUID
import kotlin.math.max

/** The exact owner of a memory entry. Global boundaries ignore the fields that do not apply to them. */
data class MemoryScope(
    val conversationId: String? = null,
    val agentId: String? = null,
    val taskId: String? = null,
)

data class MemoryEntry(
    val id: String,
    val boundary: MemoryBoundary,
    val scope: MemoryScope,
    val content: String,
    val keywords: List<String>,
    val importance: Double,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val tokens: Int,
)

data class MemoryBoundaryPolicy(
    val boundaryBudgets: Map<MemoryBoundary, Int> = mapOf(
        MemoryBoundary.SharedPreferences to 300,
        MemoryBoundary.ConversationContext to 700,
        MemoryBoundary.AgentWorking to 500,
        MemoryBoundary.Task to 400,
        MemoryBoundary.PersistentKnowledge to 900,
    ),
    /** Only these boundaries may be handed to durable storage; working/task memory is intentionally ephemeral. */
    val persistentBoundaries: Set<MemoryBoundary> = setOf(
        MemoryBoundary.SharedPreferences,
        MemoryBoundary.ConversationContext,
        MemoryBoundary.PersistentKnowledge,
    ),
    val maxEntryChars: Int = 8_000,
)

enum class MemoryRejection { BlankContent, TooLong, Sensitive, MissingScope, BoundaryNotAllowed, PersistenceNotAllowed, BudgetExceeded }

sealed interface MemoryWriteResult {
    /** [persisted] is true only when durable storage confirmed the write. Ephemeral writes are stored with persisted = false. */
    data class Stored(
        val entry: MemoryEntry,
        val persisted: Boolean,
        val evictedIds: List<String> = emptyList(),
        val warning: String? = null,
    ) : MemoryWriteResult

    data class Rejected(val reason: MemoryRejection, val detail: String) : MemoryWriteResult
}

data class MemoryReadResult(
    val entries: List<MemoryEntry>,
    val message: String,
    val usedIds: List<String>,
    val tokens: Int,
    val truncated: Int,
)

/**
 * Reference shared-memory store enforcing the five memory boundaries, sensitivity filtering, per-agent policy,
 * relevance ranking, and token budgets. It never reports durable persistence unless the supplied callback confirmed it.
 */
class BoundedMemoryStore(
    private val policy: MemoryBoundaryPolicy = MemoryBoundaryPolicy(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val idFactory: () -> String = { UUID.randomUUID().toString() },
    private val persist: ((MemoryBoundary, MemoryEntry) -> Boolean)? = null,
) {
    private val store = LinkedHashMap<String, MemoryEntry>()

    @Synchronized
    fun entries(): List<MemoryEntry> = store.values.toList()

    @Synchronized
    fun clear(boundary: MemoryBoundary? = null, scope: MemoryScope? = null) {
        val iterator = store.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            if ((boundary == null || entry.boundary == boundary) &&
                (scope == null || matchesOwner(entry, scope))) {
                iterator.remove()
            }
        }
    }

    private fun matchesOwner(entry: MemoryEntry, scope: MemoryScope): Boolean = when (entry.boundary) {
        MemoryBoundary.SharedPreferences, MemoryBoundary.PersistentKnowledge -> true
        MemoryBoundary.ConversationContext -> entry.scope.conversationId == scope.conversationId
        MemoryBoundary.AgentWorking -> entry.scope.agentId == scope.agentId &&
            (entry.scope.conversationId == null || scope.conversationId == null || entry.scope.conversationId == scope.conversationId)
        MemoryBoundary.Task -> entry.scope.taskId == scope.taskId
    }

    private fun scopeError(boundary: MemoryBoundary, scope: MemoryScope): String? = when (boundary) {
        MemoryBoundary.SharedPreferences, MemoryBoundary.PersistentKnowledge -> null
        MemoryBoundary.ConversationContext -> if (scope.conversationId.isNullOrBlank()) "conversationId is required" else null
        MemoryBoundary.AgentWorking -> if (scope.agentId.isNullOrBlank()) "agentId is required" else null
        MemoryBoundary.Task -> if (scope.taskId.isNullOrBlank()) "taskId is required" else null
    }

    @Synchronized
    fun write(
        boundary: MemoryBoundary,
        scope: MemoryScope,
        content: String,
        keywords: List<String> = emptyList(),
        importance: Double = 0.5,
        persistRequested: Boolean = false,
        agentPolicy: AgentMemoryPolicy? = null,
    ): MemoryWriteResult {
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return MemoryWriteResult.Rejected(MemoryRejection.BlankContent, "content is blank")
        if (trimmed.length > policy.maxEntryChars) {
            return MemoryWriteResult.Rejected(MemoryRejection.TooLong, "content exceeds ${policy.maxEntryChars} characters")
        }
        val sensitive = SensitiveFilter.hit(trimmed)
        if (sensitive != null) {
            return MemoryWriteResult.Rejected(MemoryRejection.Sensitive, "blocked sensitive value ($sensitive)")
        }
        scopeError(boundary, scope)?.let { return MemoryWriteResult.Rejected(MemoryRejection.MissingScope, it) }
        if (agentPolicy != null && boundary !in agentPolicy.writable) {
            return MemoryWriteResult.Rejected(MemoryRejection.BoundaryNotAllowed, "${boundary.name} is not writable by this agent")
        }
        if (persistRequested && boundary !in policy.persistentBoundaries) {
            return MemoryWriteResult.Rejected(MemoryRejection.PersistenceNotAllowed, "${boundary.name} is ephemeral and cannot be persisted")
        }
        val now = clock()
        val tokens = TokenEstimate.of(trimmed).coerceAtLeast(1)
        val budget = policy.boundaryBudgets[boundary] ?: Int.MAX_VALUE
        if (tokens > budget) {
            return MemoryWriteResult.Rejected(MemoryRejection.BudgetExceeded, "entry needs $tokens tokens, budget is $budget")
        }
        val entry = MemoryEntry(
            id = idFactory(), boundary = boundary, scope = scope, content = trimmed,
            keywords = keywords.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct(),
            importance = importance.coerceIn(0.0, 1.0),
            createdAtMs = now, updatedAtMs = now, tokens = tokens,
        )
        store[entry.id] = entry
        val evicted = trimBoundary(boundary)
        var persisted = false
        var warning: String? = null
        if (persistRequested) {
            val callback = persist
            if (callback == null) {
                warning = "durable storage is not attached; entry kept only in this process"
            } else {
                persisted = runCatching { callback(boundary, entry) }.getOrDefault(false)
                if (!persisted) warning = "durable storage rejected the write; entry kept only in this process"
            }
        }
        return MemoryWriteResult.Stored(entry, persisted = persisted, evictedIds = evicted, warning = warning)
    }

    /** Evict lowest-priority entries in this boundary (lowest importance, then oldest) until under budget. */
    private fun trimBoundary(boundary: MemoryBoundary): List<String> {
        val budget = policy.boundaryBudgets[boundary] ?: return emptyList()
        val evicted = mutableListOf<String>()
        while (true) {
            val group = store.values.filter { it.boundary == boundary }
            if (group.sumOf { it.tokens } <= budget) break
            val victim = group.sortedWith(compareBy<MemoryEntry> { it.importance }.thenBy { it.updatedAtMs }.thenBy { it.id }).firstOrNull() ?: break
            store.remove(victim.id)
            evicted += victim.id
        }
        return evicted
    }

    /**
     * Read accessible entries for [scope], rank by relevance to [query], and pack within both the global
     * [tokenBudget] and each boundary budget. The returned message is ready for prompt injection.
     */
    @Synchronized
    fun read(
        query: String,
        scope: MemoryScope,
        boundaries: Set<MemoryBoundary> = MemoryBoundary.entries.toSet(),
        tokenBudget: Int? = null,
        limit: Int = 12,
    ): MemoryReadResult {
        val terms = termsOf(query)
        val accessible = store.values.filter { it.boundary in boundaries && matchesOwner(it, scope) }
        val ranked = accessible.map { e -> e to score(e, terms) }
            .filter { (_, s) -> terms.isEmpty() || s > 0.0 }
            .sortedWith(compareByDescending<Pair<MemoryEntry, Double>> { it.second }
                .thenByDescending { it.first.importance }
                .thenByDescending { it.first.updatedAtMs }
                .thenBy { it.first.id })
        val boundaryUsed = HashMap<MemoryBoundary, Int>()
        val picked = mutableListOf<MemoryEntry>()
        var used = 0
        var truncated = 0
        for ((entry, _) in ranked) {
            val boundaryBudget = policy.boundaryBudgets[entry.boundary] ?: Int.MAX_VALUE
            val bUsed = boundaryUsed[entry.boundary] ?: 0
            val totalBudget = tokenBudget ?: Int.MAX_VALUE
            if (picked.size >= limit || used + entry.tokens > totalBudget || bUsed + entry.tokens > boundaryBudget) {
                truncated++
                continue
            }
            picked += entry
            boundaryUsed[entry.boundary] = bUsed + entry.tokens
            used += entry.tokens
        }
        val message = if (picked.isEmpty()) "" else buildString {
            appendLine("Relevant memory (respect boundaries and freshness; user statements win when facts conflict):")
            MemoryBoundary.entries.forEach { boundary ->
                val items = picked.filter { it.boundary == boundary }
                if (items.isNotEmpty()) {
                    appendLine("- ${boundary.name}:")
                    items.forEach { appendLine("  - ${it.content}") }
                }
            }
        }.trim()
        return MemoryReadResult(picked, message, picked.map { it.id }, used, truncated)
    }

    private fun termsOf(query: String): Set<String> =
        WORD.findAll(query.lowercase()).map { it.value }.filter { it.length > 1 || it[0].code > 0x2E80 }.toSet()

    private fun score(entry: MemoryEntry, terms: Set<String>): Double {
        if (terms.isEmpty()) return entry.importance
        val content = entry.content.lowercase()
        val keywordText = entry.keywords.joinToString(" ")
        var hits = 0.0
        for (term in terms) {
            if (term in entry.keywords || term in keywordText) hits += 2.0
            else if (term in content) hits += 1.0
        }
        if (hits == 0.0) return 0.0
        return hits + entry.importance * 0.5 + max(0.0, 0.1 - ageHours(entry) * 0.0001)
    }

    private fun ageHours(entry: MemoryEntry): Double = (clock() - entry.updatedAtMs).coerceAtLeast(0L) / 3_600_000.0

    companion object {
        private val WORD = Regex("[\\p{L}\\p{N}]+")
    }
}
