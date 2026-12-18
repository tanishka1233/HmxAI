package com.hmx.assistant.core.learn.memory

import com.hmx.assistant.core.agent.AgentMemoryPolicy
import com.hmx.assistant.core.agent.MemoryBoundary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryBoundaryTest {
    private var now = 100L
    private var ids = 0
    private fun store(
        persist: ((MemoryBoundary, MemoryEntry) -> Boolean)? = null,
        policy: MemoryBoundaryPolicy = MemoryBoundaryPolicy(),
    ) = BoundedMemoryStore(policy, clock = { now }, idFactory = { "m${++ids}" }, persist = persist)

    private val conversation = MemoryScope(conversationId = "c1", agentId = "opencode", taskId = "t1")

    @Test fun writesValidateContentScopeSensitivityAndAgentPolicy() {
        val s = store()
        assertTrue((s.write(MemoryBoundary.ConversationContext, conversation, "  ") as MemoryWriteResult.Rejected).reason == MemoryRejection.BlankContent)
        assertTrue((s.write(MemoryBoundary.ConversationContext, conversation, "password: 12345678") as MemoryWriteResult.Rejected).reason == MemoryRejection.Sensitive)
        assertTrue((s.write(MemoryBoundary.ConversationContext, MemoryScope(agentId = "opencode"), "hello") as MemoryWriteResult.Rejected).reason == MemoryRejection.MissingScope)
        assertTrue((s.write(MemoryBoundary.AgentWorking, MemoryScope(conversationId = "c1"), "scratch") as MemoryWriteResult.Rejected).reason == MemoryRejection.MissingScope)
        val readOnly = AgentMemoryPolicy(writable = setOf(MemoryBoundary.Task))
        assertTrue((s.write(MemoryBoundary.ConversationContext, conversation, "hello", agentPolicy = readOnly) as MemoryWriteResult.Rejected).reason == MemoryRejection.BoundaryNotAllowed)
        assertTrue(s.entries().isEmpty())
    }

    @Test fun persistenceIsReportedOnlyWhenConfirmed() {
        var accept = true
        val persisted = mutableListOf<Pair<MemoryBoundary, MemoryEntry>>()
        val s = store(persist = { boundary, entry ->
            if (accept) persisted += boundary to entry
            accept
        })
        val ok = s.write(MemoryBoundary.SharedPreferences, MemoryScope(), "Prefers concise answers", listOf("concise"), persistRequested = true) as MemoryWriteResult.Stored
        assertTrue(ok.persisted)
        assertEquals(1, persisted.size)

        accept = false
        val failed = s.write(MemoryBoundary.SharedPreferences, MemoryScope(), "Prefers dark mode", persistRequested = true) as MemoryWriteResult.Stored
        assertFalse(failed.persisted)
        assertTrue(failed.warning!!.contains("only in this process"))

        val noStore = store().write(MemoryBoundary.PersistentKnowledge, MemoryScope(), "Fact", persistRequested = true) as MemoryWriteResult.Stored
        assertFalse(noStore.persisted)
        assertTrue(noStore.warning != null)
    }

    @Test fun workingAndTaskMemoryCannotClaimPersistence() {
        val s = store(persist = { _, _ -> true })
        val working = s.write(MemoryBoundary.AgentWorking, conversation, "scratch", persistRequested = true)
        assertTrue(working is MemoryWriteResult.Rejected && working.reason == MemoryRejection.PersistenceNotAllowed)
        val task = s.write(MemoryBoundary.Task, conversation, "task note", persistRequested = true)
        assertTrue(task is MemoryWriteResult.Rejected && task.reason == MemoryRejection.PersistenceNotAllowed)
        assertTrue(s.entries().isEmpty())
    }

    @Test fun readsStayInsideBoundaryScopes() {
        val s = store()
        s.write(MemoryBoundary.ConversationContext, conversation, "alpha project uses Kotlin")
        s.write(MemoryBoundary.AgentWorking, conversation, "alpha working note")
        s.write(MemoryBoundary.AgentWorking, conversation.copy(agentId = "writer"), "alpha writer scratch")
        s.write(MemoryBoundary.Task, conversation, "alpha task note")
        s.write(MemoryBoundary.Task, conversation.copy(taskId = "t2"), "alpha other task")
        s.write(MemoryBoundary.SharedPreferences, MemoryScope(), "alpha global preference")
        s.write(MemoryBoundary.ConversationContext, conversation.copy(conversationId = "c2"), "alpha other conversation")

        val result = s.read("alpha", conversation)
        val contents = result.entries.map { it.content }
        assertTrue("alpha project uses Kotlin" in contents)
        assertTrue("alpha working note" in contents)
        assertTrue("alpha task note" in contents)
        assertTrue("alpha global preference" in contents)
        assertFalse("alpha writer scratch" in contents)
        assertFalse("alpha other task" in contents)
        assertFalse("alpha other conversation" in contents)
        assertEquals(4, result.entries.size)
    }

    @Test fun relevanceRankingAndTokenBudgetsTruncateDeterministically() {
        val policy = MemoryBoundaryPolicy(boundaryBudgets = MemoryBoundary.entries.associateWith { 40 })
        val s = store(policy = policy)
        s.write(MemoryBoundary.PersistentKnowledge, MemoryScope(), "Kotlin coroutines guide", keywords = listOf("kotlin", "coroutines"), importance = 0.9)
        now = 200L
        s.write(MemoryBoundary.PersistentKnowledge, MemoryScope(), "Unrelated gardening note", keywords = listOf("garden"), importance = 0.2)
        now = 300L
        s.write(MemoryBoundary.PersistentKnowledge, MemoryScope(), "Kotlin coroutines cancellation", keywords = listOf("kotlin"), importance = 0.4)

        val ranked = s.read("kotlin coroutines", MemoryScope(), setOf(MemoryBoundary.PersistentKnowledge), tokenBudget = 10)
        assertEquals("Kotlin coroutines guide", ranked.entries.first().content)
        assertTrue(ranked.tokens <= 10)
        assertTrue(ranked.truncated >= 1)
        assertEquals("Kotlin coroutines guide", ranked.entries.first().content)
        assertTrue(ranked.message.contains("PersistentKnowledge"))
    }

    @Test fun boundaryBudgetEvictsLowestPriorityEntry() {
        val policy = MemoryBoundaryPolicy(boundaryBudgets = mapOf(MemoryBoundary.AgentWorking to 3))
        val s = store(policy = policy)
        s.write(MemoryBoundary.AgentWorking, conversation, "old note", importance = 0.1)
        val stored = s.write(MemoryBoundary.AgentWorking, conversation, "new note", importance = 0.9) as MemoryWriteResult.Stored
        assertEquals(listOf("m1"), stored.evictedIds)
        assertEquals(listOf("m2"), s.entries().map { it.id })
    }
}
