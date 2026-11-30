package com.hmx.assistant.core.agent

import com.hmx.assistant.core.assembly.toolDispatcher
import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.run.record.RunSink
import com.hmx.assistant.core.run.InputReceipt
import com.hmx.assistant.core.run.RunId
import com.hmx.assistant.core.run.RunInbox
import com.hmx.assistant.core.run.RunInput
import com.hmx.assistant.core.run.RunSpec
import com.hmx.assistant.core.testing.InterruptibleStream
import com.hmx.assistant.core.testing.answerReply
import com.hmx.assistant.core.testing.fakeModel
import com.hmx.assistant.core.tool.FakeScreen
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * When the interrupt cancels the request that is being streamed, the words that the user has already seen are recorded in the history and connected before the interrupt;
 * The reply should be finished first, followed by the interruption, and the finished part should be hung above the interruption (the interface will not be lost).
 */
class InterruptedReplyTest {
    private fun spec() = RunSpec(RunId("r1"), "查今天的天气", "thread-1")
    private val steerText = "改成查明天"

    private class Events : RunSink {
        val interrupted = mutableListOf<String>()
        override fun event(e: RunEvent) {
            if (e is RunEvent.State && e.name == "reply_interrupted") interrupted += e.detail
        }
    }

    /** Run once: After the first request flows out [chunks], stop, insert a sentence, and the model will then answer. Returns the message seen on the second request. */
    private suspend fun kotlinx.coroutines.test.TestScope.steerDuring(
        chunks: List<String>, events: Events = Events(), streamReplies: Boolean = true,
    ): List<Message> {
        val inner = fakeModel("main") { answer("明天多云。") }
        val model = InterruptibleStream(inner, chunks)
        val inbox = RunInbox()
        val running = async {
            AgentLoop(model, toolDispatcher(FakeScreen()), "BASE", streamReplies = streamReplies, sink = events).run(spec(), inbox)
        }
        model.entered.await()
        assertEquals(InputReceipt.Accepted, inbox.send(RunInput.Steer("m1", steerText)))
        val end = running.await()
        assertTrue(model.cancelled)
        assertTrue(end is TaskState.Succeeded)
        assertEquals(1, inner.requests.size)
        return inner.requests[0].messages
    }

    private fun List<Message>.mikaTexts() =
        filter { it.role == Role.Assistant && it.author == Author.MAX }.map { m -> m.parts.filterIsInstance<Part.Text>().joinToString("") { it.text } }

    @Test fun keepsTheTextTheUserSawRightBeforeTheSteer() = runTest {
        val events = Events()
        val messages = steerDuring(listOf("好的,我先", "好的,我先查今天的天气 "), events)
        val kept = messages.indexOfLast { it.role == Role.Assistant }
        assertEquals(listOf("好的,我先查今天的天气"), messages.mikaTexts())
        assertEquals(listOf(Part.Text("好的,我先查今天的天气")), messages[kept].parts)
        val next = messages[kept + 1]
        assertEquals(Author.User, next.author)
        assertEquals("${AgentLoop.STEER_MARKER}\n$steerText", (next.parts.first() as Part.Text).text)
        assertEquals(listOf("好的,我先查今天的天气"), events.interrupted)
    }

    @Test fun nothingIsKeptWhenNoTextWasShown() = runTest {
        val events = Events()
        val messages = steerDuring(emptyList(), events)
        assertTrue(messages.mikaTexts().isEmpty())
        assertTrue(events.interrupted.isEmpty())
    }

    @Test fun textClearedByARetryIsNotKept() = runTest {
        val events = Events()
        val messages = steerDuring(listOf("先看一下", ""), events)
        assertTrue(messages.mikaTexts().isEmpty())
        assertTrue(events.interrupted.isEmpty())
    }

    @Test fun nothingIsKeptWhenRepliesAreNotStreamedToTheScreen() = runTest {
        val events = Events()
        val messages = steerDuring(listOf("好的,我先查今天的天气"), events, streamReplies = false)
        assertTrue(messages.mikaTexts().isEmpty())
        assertTrue(events.interrupted.isEmpty())
    }

    @Test fun aModelThatDoesNotStreamLeavesNothingBehind() = runTest {
        val entered = CompletableDeferred<Unit>()
        val requests = mutableListOf<List<Message>>()
        val model = object : ChatModel {
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                requests += messages
                if (requests.size == 1) { entered.complete(Unit); awaitCancellation() }
                return answerReply("明天多云。")
            }
        }
        val inbox = RunInbox()
        val running = async { AgentLoop(model, toolDispatcher(FakeScreen()), "BASE", streamReplies = true).run(spec(), inbox) }
        entered.await()
        inbox.send(RunInput.Steer("m1", steerText))
        running.await()
        assertTrue(requests[1].mikaTexts().isEmpty())
    }

    private class AllStates : RunSink {
        val states = mutableListOf<Pair<String, String>>()
        override fun event(e: RunEvent) { if (e is RunEvent.State) states += e.name to e.detail }
        fun detail(name: String) = states.filter { it.first == name }.map { it.second }
    }

    // The reply happens to be finished first, and the interruption comes later: the reply is recorded in the history as usual, and the part that is finished (full text, not truncated) is sent to the interface and hung above the interruption, so it does not count as being interrupted.
    @Test fun aReplyThatFinishedJustBeforeTheSteerIsKeptOnScreen() = runTest {
        val full = "今天晴,最高 25 度,傍晚有风。"
        val inbox = RunInbox()
        val all = AllStates()
        val sink = object : RunSink {
            override fun event(e: RunEvent) {
                all.event(e)
                if (e is RunEvent.ModelReply && e.step == 1) runBlocking { inbox.send(RunInput.Steer("late", steerText)) }
            }
        }
        val model = FakeModel(answerReply(full), answerReply("明天多云。"))
        val end = AgentLoop(model, toolDispatcher(FakeScreen()), "BASE", streamReplies = true, sink = sink).run(spec(), inbox)
        assertEquals("明天多云。", (end as TaskState.Succeeded).answer)
        assertEquals(listOf(full), model.requests[1].mikaTexts())
        assertEquals(listOf(full), all.detail("reply_finished_before_steer"))
        assertTrue(all.detail("reply_interrupted").isEmpty())
        assertEquals(listOf("reply_finished_before_steer", "steer_received"),
            all.states.map { it.first }.filter { it == "reply_finished_before_steer" || it == "steer_received" })
    }

    // When no words are displayed (no streaming display), there is nothing to hang up. Interruptions are connected as usual.
    @Test fun nothingIsAttachedWhenTheFinishedReplyWasNotShown() = runTest {
        val inbox = RunInbox()
        val all = AllStates()
        val sink = object : RunSink {
            override fun event(e: RunEvent) {
                all.event(e)
                if (e is RunEvent.ModelReply && e.step == 1) runBlocking { inbox.send(RunInput.Steer("late", steerText)) }
            }
        }
        val model = FakeModel(answerReply("今天晴。"), answerReply("明天多云。"))
        AgentLoop(model, toolDispatcher(FakeScreen()), "BASE", sink = sink).run(spec(), inbox)
        assertEquals(2, model.requests.size)
        assertTrue(all.detail("reply_finished_before_steer").isEmpty())
        assertEquals(1, all.detail("steer_received").size)
    }
}
