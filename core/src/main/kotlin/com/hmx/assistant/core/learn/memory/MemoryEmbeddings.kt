package com.hmx.assistant.core.learn.memory

/**
 * Optional semantic embedding provider for hybrid memory retrieval.
 * Implementations may use a remote provider; callers must treat null/empty as "unavailable"
 * and fall back to BM25-only retrieval.
 */
fun interface MemoryEmbedder {
    suspend fun embed(texts: List<String>): List<FloatArray?>
}

/** Cached embedding for a memory item. [key] must match [MemoryIndex.semanticKey]. */
data class MemoryEmbeddingRecord(val key: String, val vector: List<Float>)

/** Persistence for cached memory embeddings (app layer stores encrypted). */
interface MemoryEmbeddingPersistence {
    fun load(): Map<String, MemoryEmbeddingRecord>
    fun save(items: Map<String, MemoryEmbeddingRecord>)
}

class MemoryEmbeddingCache(
    private val persistence: MemoryEmbeddingPersistence,
    private val maxItems: Int = 1_500,
) {
    private val lock = Any()
    @Volatile private var loaded = false
    private val map = linkedMapOf<String, MemoryEmbeddingRecord>()

    fun get(ids: Collection<String>): Map<String, FloatArray> = synchronized(lock) {
        ensureLoadedLocked()
        ids.mapNotNull { id -> map[id]?.let { id to it.vector.toFloatArray() } }.toMap()
    }

    fun getRecords(ids: Collection<String>): Map<String, MemoryEmbeddingRecord> = synchronized(lock) {
        ensureLoadedLocked()
        ids.mapNotNull { id -> map[id]?.let { id to it } }.toMap()
    }

    fun putAll(records: Map<String, MemoryEmbeddingRecord>) = synchronized(lock) {
        ensureLoadedLocked()
        records.forEach { (id, rec) ->
            map.remove(id)
            map[id] = rec
        }
        while (map.size > maxItems) {
            val eldest = map.entries.firstOrNull()?.key ?: break
            map.remove(eldest)
        }
        persistence.save(map.toMap())
    }

    fun prune(validIds: Set<String>) = synchronized(lock) {
        ensureLoadedLocked()
        val before = map.size
        val it = map.keys.iterator()
        while (it.hasNext()) if (it.next() !in validIds) it.remove()
        if (map.size != before) persistence.save(map.toMap())
    }

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        runCatching { persistence.load() }.getOrNull()?.forEach { (id, rec) -> map[id] = rec }
    }
}

/** Build the text used for semantic embedding. Keep it short and deterministic. */
fun MemoryItem.embeddingText(): String = buildString {
    append(kind.name)
    append(": ")
    append(content)
    if (keywords.isNotEmpty()) {
        append("\nKeywords: ")
        append(keywords.joinToString(", "))
    }
}
