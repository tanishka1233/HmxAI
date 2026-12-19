package com.hmx.assistant.core.agent

import com.hmx.assistant.core.assembly.toolDispatcher
import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.testing.answerReply
import com.hmx.assistant.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The system prompt and the tool definitions are identical at every attempt within one tool offer; their token estimate
 * used to be recomputed on every attempt, scanning the whole fixed surface again. It is now reused until either changes.
 */
class ModelCallerOverheadTest {
    private class Scripted : ChatModel {
        override val name = "main"
        override val capabilities = Capabilities(toolCalls = true, vision = true, contextTokens = 32_000, reasoning = false)
        var calls = 0
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            calls++
            return answerReply("ok")
        }
    }

    private val history = listOf(Message(Role.User, listOf(Part.Text("看看蓝牙开没开")), Author.User))
    private val specs = listOf(
        ToolSpec("phone_observe", "Read the screen.", """{"type":"object"}"""),
        ToolSpec("phone_tap", "Tap an element.", """{"type":"object"}"""),
    )

    private fun caller(model: ChatModel = Scripted()) =
        ModelCaller(model, toolDispatcher(FakeScreen()), null, SpeedFlags.OFF, RetryPolicy.NONE, {}, { 0 })
            .also { it.reset(SystemPrompt.identity()) }

    @Test fun fixedSurfaceIsScannedOncePerToolOffer() = runTest {
        val caller = caller()
        caller.ask(history, specs, step = 1)
        caller.ask(history, specs, step = 2)
        assertEquals("the same prompt and tool list must not be rescanned", 1, caller.overheadScans)

        // A group expanding replaces the prompt and the list: one new scan, then reuse again.
        caller.systemPrompt = SystemPrompt.identity() + "\nphone group"
        val expanded = specs + ToolSpec("phone_type_text", "Type text.", """{"type":"object"}""")
        caller.ask(history, expanded, step = 3)
        caller.ask(history, expanded, step = 4)
        assertEquals(2, caller.overheadScans)

        // A new task starts from a fresh surface.
        caller.reset(SystemPrompt.identity())
        assertEquals(0, caller.overheadScans)
        caller.ask(history, specs, step = 1)
        assertEquals(1, caller.overheadScans)
    }
}
