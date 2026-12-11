package com.hmx.assistant.core.agent

import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.model.StopReason
import com.hmx.assistant.core.model.StreamingChatModel
import com.hmx.assistant.core.model.ToolSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FallbackChatModelTest {
    private val caps = Capabilities(toolCalls = true, vision = false, contextTokens = 8192, reasoning = false)

    private class FakeChatModel(
        override val name: String,
        private val onComplete: suspend () -> ModelReply,
        private val onStream: (suspend ((String) -> Unit) -> ModelReply)? = null,
    ) : StreamingChatModel {
        var calls = 0
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8192, reasoning = false)

        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            calls++
            return onComplete()
        }

        override suspend fun completeStreaming(
            system: String,
            messages: List<Message>,
            tools: List<ToolSpec>,
            onText: (String) -> Unit,
        ): ModelReply {
            calls++
            return onStream?.invoke(onText) ?: onComplete().also { reply ->
                val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                if (text.isNotEmpty()) onText(text)
            }
        }
    }

    private fun textReply(text: String) = ModelReply(listOf(Part.Text(text)), StopReason.EndTurn, usage = null)

    @Test
    fun primarySuccessSkipsFallbacks() = runBlocking {
        val primary = FakeChatModel("primary", onComplete = { textReply("from-primary") })
        val backup = FakeChatModel("backup", onComplete = { textReply("from-backup") })
        val model = FallbackChatModel(listOf(primary, backup))

        val reply = model.complete("sys", emptyList(), emptyList())
        assertEquals("from-primary", (reply.parts.first() as Part.Text).text)
        assertEquals(1, primary.calls)
        assertEquals(0, backup.calls)
    }

    @Test
    fun failsOverOnRecoverableErrorInCompleteAndStreaming() = runBlocking {
        val primary = FakeChatModel("primary", onComplete = { throw ModelError.Server(503, "down") })
        val second = FakeChatModel("second", onComplete = { throw ModelError.RateLimited(null) })
        val third = FakeChatModel(
            "third",
            onComplete = { textReply("from-third") },
            onStream = { onText ->
                onText("from-third")
                textReply("from-third")
            },
        )
        val model = FallbackChatModel(listOf(primary, second, third))

        val reply = model.complete("sys", emptyList(), emptyList())
        assertEquals("from-third", (reply.parts.first() as Part.Text).text)

        val chunks = mutableListOf<String>()
        val streamReply = model.completeStreaming("sys", emptyList(), emptyList()) { chunks += it }
        assertEquals("from-third", (streamReply.parts.first() as Part.Text).text)
        // Every time the model is changed, a "" is sent first to clear the words that have been spoken, and the last is the backup answer.
        assertEquals(listOf("", "", "from-third"), chunks)
        assertEquals(2, primary.calls)
        assertEquals(2, second.calls)
        assertEquals(2, third.calls)
    }

    @Test
    fun cancellationIsNeverSwallowedOrRetriedOnBackup() = runBlocking {
        val primary = FakeChatModel("primary", onComplete = { throw CancellationException("stopped") })
        val backup = FakeChatModel("backup", onComplete = { textReply("should-not-run") })
        val model = FallbackChatModel(listOf(primary, backup))

        var caught: Throwable? = null
        try {
            model.completeStreaming("sys", emptyList(), emptyList()) {}
        } catch (e: CancellationException) {
            caught = e
        }
        assertTrue(caught is CancellationException)
        assertEquals(0, backup.calls)
    }

    @Test
    fun nonFailoverErrorStopsImmediately() = runBlocking {
        val primary = FakeChatModel("primary", onComplete = { throw ModelError.ContentRefused() })
        val backup = FakeChatModel("backup", onComplete = { textReply("should-not-run") })
        val model = FallbackChatModel(listOf(primary, backup))

        var caught: Throwable? = null
        try {
            model.complete("sys", emptyList(), emptyList())
        } catch (e: Throwable) {
            caught = e
        }
        assertTrue(caught is ModelError.ContentRefused)
        assertEquals(0, backup.calls)
    }

    /**
     * The whole chain failed: the error handed back is the primary's, so a request sent to Gemini cannot be
     * reported as "ChatGPT quota used up" just because the backup failed last. Every member is still listed.
     */
    @Test
    fun chainFailureReportsThePrimaryErrorNotTheLastBackup() = runBlocking {
        val primary = FakeChatModel("gemini", onComplete = { throw ModelError.Server(503, "down") })
        val backup = FakeChatModel("chatgpt", onComplete = { throw ModelError.ChatGptLimitReached() })
        val model = FallbackChatModel(listOf(primary, backup))

        var caught: Throwable? = null
        try {
            model.complete("sys", emptyList(), emptyList())
        } catch (e: Throwable) {
            caught = e
        }
        val chain = caught as ModelError.ChainFailed
        assertEquals("Model service error (HTTP 503): down", chain.message)
        assertEquals(listOf("gemini", "chatgpt"), chain.entries.map { it.first })
        assertEquals("ChatGPT quota used up", chain.entries.last().second.message)
    }

    /** A task/daily budget error is handed over as is, like [ModelCaller]. */
    @Test
    fun budgetErrorIsNotWrappedInAChain() = runBlocking {
        val primary = FakeChatModel("primary", onComplete = { throw ModelError.TaskBudgetExceeded(10L, 10L) })
        val backup = FakeChatModel("backup", onComplete = { textReply("should-not-run") })
        val model = FallbackChatModel(listOf(primary, backup))

        var caught: Throwable? = null
        try {
            model.complete("sys", emptyList(), emptyList())
        } catch (e: Throwable) {
            caught = e
        }
        assertTrue(caught is ModelError.TaskBudgetExceeded)
        assertEquals(0, backup.calls)
    }

    /** When switching to backup, remove other's thinking content and tool call private fields, and stream the words that have been spat out first (consistent with the bypass transfer of GroupPool). */
    @Test
    fun backupSeesStrippedHistoryAndStreamIsReset() = runBlocking {
        val history = listOf(
            Message(Role.User, listOf(Part.Text("hi")), Author.User),
            Message(Role.Assistant, listOf(Part.Thinking("t", opaque = "sig"), Part.ToolCall("c1", "tool", "{}", opaque = "x")), Author.MAX),
        )
        var primarySaw: List<Message>? = null
        var backupSaw: List<Message>? = null
        val primary = object : StreamingChatModel {
            override val name = "primary"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8192, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = error("unused")
            override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit): ModelReply {
                primarySaw = messages
                onText("half")
                throw ModelError.Server(503, "down")
            }
        }
        val backup = object : StreamingChatModel {
            override val name = "backup"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8192, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = error("unused")
            override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit): ModelReply {
                backupSaw = messages
                onText("ok")
                return textReply("ok")
            }
        }
        val streamed = mutableListOf<String>()
        FallbackChatModel(listOf(primary, backup)).completeStreaming("sys", history, emptyList()) { streamed += it }

        assertEquals(history, primarySaw)
        val assistant = backupSaw!![1].parts
        assertTrue(assistant.none { it is Part.Thinking })
        assertEquals(null, (assistant.single() as Part.ToolCall).opaque)
        assertEquals(listOf("half", "", "ok"), streamed)
    }
}
