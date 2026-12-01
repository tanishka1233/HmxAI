package com.hmx.assistant.task

import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.learn.knowledge.GuideCatalog
import com.hmx.assistant.core.learn.memory.MemoryExtractor
import com.hmx.assistant.core.learn.memory.MemoryKind
import com.hmx.assistant.core.learn.memory.MemorySource
import com.hmx.assistant.settings.MemorySwitches
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.hmx.assistant.core.assembly.knownTools

class RunLearningMemoryTest {
    private val catalog = GuideCatalog.loadBundled()
    private val extractJson = """{"ops":[{"op":"add","kind":"preference","content":"用户点外卖不要香菜","quote":"以后都不要香菜"}]}"""

    private fun aftermath(utterances: List<String>, saved: List<com.hmx.assistant.core.learn.memory.Change> = emptyList()) = RunAftermath(
        "conv-1", "run-1", "点外卖", TaskState.Succeeded("ok"), utterances, saved, listOf("x"), emptySet(), knownTools(), events = { emptyList() },
    )

    @Test fun extractsFromUserWordsWithConversationSource() {
        val store = memoryStore()
        val model = TextModel(extractJson)
        val notes = runBlocking {
            RunLearning(MemorySwitches(), store, MapSkills(), catalog, MemoryExtractor(model), null, { "d" }).learn(aftermath(listOf("点外卖,以后都不要香菜")))
        }
        assertEquals(listOf("Remembered: 用户点外卖不要香菜"), notes.memoryNotes.map { n -> n.text(store.items.value.find { it.id == n.memoryId }) })
        assertEquals(listOf("x"), notes.usedMemory)
        assertEquals("conv-1", store.items.value.single().source.conversationId)
        assertEquals("Ui", store.items.value.single().source.channel)
        assertEquals("run-1", notes.runId)
    }

    @Test fun autoRememberOffSkipsExtractionButKeepsSavedNotes() {
        val store = memoryStore()
        val saved = store.add(MemoryKind.fact, "用户住在张江", emptyList(), MemorySource("user_said", "我住在张江", atMs = 1)).getOrThrow()
        val model = TextModel(extractJson)
        val notes = runBlocking {
            RunLearning(MemorySwitches(autoRemember = false), store, MapSkills(), catalog, MemoryExtractor(model), null, { "d" })
                .learn(aftermath(listOf("以后都不要香菜"), listOf(saved)))
        }
        assertTrue(model.requests.isEmpty())
        assertEquals(listOf("Remembered: 用户住在张江"), notes.memoryNotes.map { n -> n.text(store.items.value.find { it.id == n.memoryId }) })
    }

    @Test fun noUtterancesNoCall() {
        val model = TextModel(extractJson)
        runBlocking { RunLearning(MemorySwitches(), memoryStore(), MapSkills(), catalog, MemoryExtractor(model), null, { "d" }).learn(aftermath(emptyList())) }
        assertTrue(model.requests.isEmpty())
    }

    @Test fun noRunIdNoExtraction() {
        val model = TextModel(extractJson)
        runBlocking {
            RunLearning(MemorySwitches(), memoryStore(), MapSkills(), catalog, MemoryExtractor(model), null, { "d" })
                .learn(aftermath(listOf("以后都不要香菜")).copy(runId = null))
        }
        assertTrue(model.requests.isEmpty())
    }

    // There are notification reminders in the conversation (words written by others): what the user says here is not automatically extracted into memory; what is explicitly stated in the task to be remembered (written down by memory_save) remains as usual
    @Test fun conversationWithNoticesIsNotMinedForMemory() {
        val store = memoryStore()
        val saved = store.add(MemoryKind.fact, "用户住在张江", emptyList(), MemorySource("user_said", "我住在张江", atMs = 1)).getOrThrow()
        val model = TextModel(extractJson)
        val notes = runBlocking {
            RunLearning(MemorySwitches(), store, MapSkills(), catalog, MemoryExtractor(model), null, { "d" })
                .learn(aftermath(listOf("好,就按他说的,以后都不要香菜"), listOf(saved)).copy(noticeTainted = true))
        }
        assertTrue(model.requests.isEmpty())
        assertEquals(listOf("Remembered: 用户住在张江"), notes.memoryNotes.map { n -> n.text(store.items.value.find { it.id == n.memoryId }) })
    }

    // Use the tool to read the notification for this task: just like reading the web page, the memory will not be automatically extracted from what the user said this time.
    @Test fun aRunThatReadNotificationsIsNotMinedForMemory() {
        val model = TextModel(extractJson)
        val read = com.hmx.assistant.core.run.record.RunEvent.Activity(0, 1, "observe", com.hmx.assistant.core.general.NOTICES_READ)
        runBlocking {
            RunLearning(MemorySwitches(), memoryStore(), MapSkills(), catalog, MemoryExtractor(model), null, { "d" })
                .learn(aftermath(listOf("好,就按他说的,以后都不要香菜")).copy(events = { listOf(read) }))
        }
        assertTrue(model.requests.isEmpty())
        // Other read-only tools are not affected
        val other = com.hmx.assistant.core.run.record.RunEvent.Activity(0, 1, "observe", "history_read")
        runBlocking {
            RunLearning(MemorySwitches(), memoryStore(), MapSkills(), catalog, MemoryExtractor(model), null, { "d" })
                .learn(aftermath(listOf("点外卖,以后都不要香菜")).copy(events = { listOf(other) }))
        }
        assertEquals(1, model.requests.size)
    }

    // This task was started with the paragraph from the notification: Most of what the user said this time was in response to what others had written in it, and the memory was not automatically retrieved.
    // Start by actually running the task: AgentLoop Run with that section, and there is that transaction in the running record. The learning after the task is not extracted accordingly.
    @Test fun aRunGivenNotificationContextIsNotMinedForMemory() = runBlocking {
        fun run(observed: String?): Int {
            val store = memoryStore()
            val utterances = com.hmx.assistant.core.learn.memory.UserUtterances()
            val events = mutableListOf<com.hmx.assistant.core.run.record.RunEvent>()
            val screen = java.lang.reflect.Proxy.newProxyInstance(
                com.hmx.assistant.core.screen.uistate.ScreenPort::class.java.classLoader, arrayOf(com.hmx.assistant.core.screen.uistate.ScreenPort::class.java),
            ) { _, m, _ ->
                when {
                    m.name == "getAppAccess" -> com.hmx.assistant.core.device.access.AppAccessPolicy.ALLOW
                    m.returnType == Boolean::class.javaPrimitiveType -> false
                    else -> error("Unexpected screen access: ${m.name}")
                }
            } as com.hmx.assistant.core.screen.uistate.ScreenPort
            val dispatcher = com.hmx.assistant.core.assembly.toolDispatcher(screen, memory = store, utterances = utterances)
            val agent = com.hmx.assistant.core.agent.AgentLoop(TextModel("好的"), dispatcher, "base", memory = store, observed = observed,
                sink = object : com.hmx.assistant.core.run.record.RunSink { override fun event(e: com.hmx.assistant.core.run.record.RunEvent) { events += e } })
            val goal = "好,就按他说的,以后都不要香菜"
            val end = runBlocking { agent.run(goal, emptyList()) }
            assertTrue(end is TaskState.Succeeded)
            assertEquals(observed != null, agent.carriedObserved)
            val extraction = TextModel(extractJson)
            // There is no notification reminder in the conversation (noticeTainted is false): only rely on the transaction in the running record
            val aftermath = RunAftermath("conv", "run", goal, end, utterances.all, emptyList(), emptyList(),
                dispatcher.definitions().map { it.name }.toSet(), dispatcher.index, events = { events })
            runBlocking { RunLearning(MemorySwitches(), store, MapSkills(), catalog, MemoryExtractor(extraction), null, { "id" }).learn(aftermath) }
            return extraction.requests.size
        }
        val observed = com.hmx.assistant.core.proactive.ObservedContext.render(listOf("群里的人点餐时说以后都不要香菜"), emptyList(), emptyList(), emptyList())!!
        assertEquals(0, run(observed))
        // The same task without that paragraph is extracted as usual.
        assertEquals(1, run(null))
    }
}
