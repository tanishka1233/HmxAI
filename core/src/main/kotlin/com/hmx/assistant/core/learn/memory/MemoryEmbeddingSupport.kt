package com.hmx.assistant.core.learn.memory

import kotlinx.coroutines.withTimeoutOrNull

/** Best-effort embeddings for hybrid retrieval. Never throws; returns nulls on failure/unavailability. */
object MemoryEmbeddingSupport {
    private const val TIMEOUT_MS = 2_500L
    private const val MAX_ITEMS = 64

    suspend fun embeddingsForSearch(
        query: String,
        items: List<MemoryItem>,
        embedder: MemoryEmbedder?,
        cache: MemoryEmbeddingCache?,
    ): Pair<FloatArray?, Map<String, FloatArray>> {
        if (embedder == null) return null to emptyMap()
        val active = items.filter { it.status == MemoryStatus.active }.take(MAX_ITEMS)
        val cachedRecords = cache?.getRecords(active.map { it.id }).orEmpty()
        val cached = LinkedHashMap<String, FloatArray>()
        val missing = mutableListOf<MemoryItem>()
        for (item in active) {
            val rec = cachedRecords[item.id]
            if (rec != null && rec.key == MemoryIndex.semanticKey(item)) {
                cached[item.id] = rec.vector.toFloatArray()
            } else {
                missing += item
            }
        }
        val texts = buildList {
            add(query.trim())
            missing.forEach { add(it.embeddingText()) }
        }
        val vectors = withTimeoutOrNull(TIMEOUT_MS) {
            runCatching { embedder.embed(texts) }.getOrNull()
        } ?: return null to cached

        val queryEmb = vectors.getOrNull(0)
        if (cache != null && missing.isNotEmpty()) {
            val toStore = linkedMapOf<String, MemoryEmbeddingRecord>()
            missing.forEachIndexed { index, item ->
                val v = vectors.getOrNull(index + 1) ?: return@forEachIndexed
                cached[item.id] = v
                toStore[item.id] = MemoryEmbeddingRecord(MemoryIndex.semanticKey(item), v.toList())
            }
            if (toStore.isNotEmpty()) runCatching { cache.putAll(toStore) }
            runCatching { cache.prune(active.map { it.id }.toSet()) }
        }
        return queryEmb to cached
    }
}
