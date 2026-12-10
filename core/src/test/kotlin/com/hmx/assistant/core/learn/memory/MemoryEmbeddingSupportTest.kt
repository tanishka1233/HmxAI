package com.hmx.assistant.core.learn.memory

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryEmbeddingSupportTest {
    private fun item(id: String, content: String): MemoryItem {
        val src = MemorySource("user_said", content, "c", 1L)
        return MemoryItem(
            id = id,
            kind = MemoryKind.fact,
            content = content,
            keywords = emptyList(),
            source = src,
            status = MemoryStatus.active,
            createdAt = 1L,
            updatedAt = 1L,
        )
    }

    @Test
    fun fallsBackWhenEmbedderNull() = runBlocking {
        val result = MemoryEmbeddingSupport.embeddingsForSearch("hi", listOf(item("1", "hello")), null, null)
        val q: FloatArray? = result.first
        val items: Map<String, FloatArray> = result.second
        assertNull(q)
        assertTrue(items.isEmpty())
    }

    @Test
    fun cachesEmbeddings() = runBlocking {
        var embedCalls = 0
        var embeddedTexts = 0
        val embedder = MemoryEmbedder { texts: List<String> ->
            embedCalls++
            embeddedTexts += texts.size
            texts.map { t -> floatArrayOf(t.length.toFloat(), 1f) }
        }
        val persistence = object : MemoryEmbeddingPersistence {
            var stored: Map<String, MemoryEmbeddingRecord> = emptyMap()
            override fun load(): Map<String, MemoryEmbeddingRecord> = stored
            override fun save(items: Map<String, MemoryEmbeddingRecord>) { stored = items }
        }
        val cache = MemoryEmbeddingCache(persistence)
        val items = listOf(item("1", "hello world"))

        val (q1, m1) = MemoryEmbeddingSupport.embeddingsForSearch("hello", items, embedder, cache)
        assertTrue(q1 != null)
        assertTrue(m1.containsKey("1"))
        assertEquals(1, embedCalls)
        assertEquals(2, embeddedTexts) // query + 1 item
        assertEquals(1, persistence.stored.size)

        val (q2, m2) = MemoryEmbeddingSupport.embeddingsForSearch("hello", items, embedder, cache)
        assertTrue(q2 != null)
        assertTrue(m2.containsKey("1"))
        assertEquals(2, embedCalls)
        assertEquals(3, embeddedTexts) // only query embedded second time
    }
}
