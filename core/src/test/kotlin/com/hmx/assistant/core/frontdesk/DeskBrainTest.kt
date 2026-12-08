package com.hmx.assistant.core.frontdesk

import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.model.StopReason
import com.hmx.assistant.core.model.StreamingChatModel
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.model.TokenEstimate
import com.hmx.assistant.core.model.Usage
import com.hmx.assistant.core.model.usage.ConversationMeter
import com.hmx.assistant.core.model.usage.ConversationUsage
import com.hmx.assistant.core.model.usage.UsagePurpose
import com.hmx.assistant.core.model.usage.UsageSink
import com.hmx.assistant.core.model.usage.UsageSource
import com.hmx.assistant.core.model.usage.metered
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskBrainTest {
    /** Fake streaming model: record every messages received and reply with a fixed sentence. */
    private class FakeModel(val answer: String = "好的", contextTokens: Int = 8_000) : StreamingChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = contextTokens, reasoning = false)
        val seen = mutableListOf<List<Message>>()
        val systems = mutableListOf<String>()
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("unused")
        override suspend fun completeStreaming(
            system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
        ): ModelReply {
            seen += messages
            systems += system
            onText(answer)
            return ModelReply(listOf(Part.Text(answer)), StopReason.EndTurn, null)
        }
    }

    private class Recorder : ReplyContext {
        val said = StringBuilder()
        override suspend fun say(delta: String) { said.append(delta) }
        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject? = null
    }

    private fun Message.text() = parts.filterIsInstance<Part.Text>().joinToString("") { it.text }

    @Test
    fun noticeIsAddedAsMikaNoteAndAnswered() = runBlocking {
        val model = FakeModel("订好了，七点。")
        val ctx = Recorder()
        LlmBrain(model, "rules", emptyList()).notice("Task A finished: booked", ctx)
        val last = model.seen.single().last()
        assertEquals(Role.User, last.role)
        assertEquals(Author.MAX, last.author)
        assertTrue(last.text().startsWith("[update] "))
        assertEquals("[update] Task A finished: booked", last.text())
        assertEquals("订好了，七点。", ctx.said.toString())
    }

    @Test
    fun seedPutsPriorTurnsBeforeFirstReply() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(Turn("订日料", "好，我让后面去订", "desk")))
        brain.reply("几点？", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User, Role.Assistant, Role.User), messages.map { it.role })
        assertEquals(listOf("订日料", "好，我让后面去订", "几点？"), messages.map { it.text() })
        assertEquals(Author.User, messages[0].author)
    }

    @Test
    fun seedMergesSameRoleNeighboursAndDropsALeadingAssistantMessage() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        // The beginning of the conversation is the progress of the background write-back (only the results, no user's original words), and there is a round in the middle where the user spoke but did not answer.
        brain.seed(listOf(
            Turn("", "任务开始了", "desk"),
            Turn("订日料", "", "desk"),
            Turn("七点的", "好，我让后面去订", "desk"),
            Turn("", "订好了", "desk"),
        ))
        brain.reply("几点？", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User, Role.Assistant, Role.User), messages.map { it.role })
        assertEquals(listOf("订日料\n七点的", "好，我让后面去订\n订好了", "几点？"), messages.map { it.text() })
        assertEquals(Author.User, messages[0].author)
    }

    @Test
    fun seedEndingOnUnansweredUserTurnMergesTheNextUserMessage() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        // In the last round, the front desk only dispatched work and did not speak (or failed or was stopped): the last line saved only contains the user's original words
        brain.seed(listOf(Turn("订日料", "好，我让后面去订", "desk"), Turn("再查下天气", "", "desk")))
        brain.reply("几点？", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User, Role.Assistant, Role.User), messages.map { it.role })
        assertEquals(listOf("订日料", "好，我让后面去订", "再查下天气\n几点？"), messages.map { it.text() })
        assertEquals(Author.User, messages.last().author)
    }

    @Test
    fun noticeAfterUnansweredUserTurnKeepsRolesAlternating() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(Turn("再查下天气", "", "desk")))
        brain.notice("Task A finished: sunny", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User), messages.map { it.role })
        assertEquals("再查下天气\n[update] Task A finished: sunny", messages.single().text())
        // The one with the user's original words is still counted as what the user said, and will not be discarded as a front-end explanation when truncating the history.
        assertEquals(Author.User, messages.single().author)
    }

    @Test
    fun seedAfterHistoryIsIgnored() = runBlocking {
        val model = FakeModel("你好")
        val brain = LlmBrain(model, "rules", emptyList())
        brain.reply("在吗", Recorder())
        brain.seed(listOf(Turn("订日料", "好，我让后面去订", "succeeded")))
        brain.reply("几点？", Recorder())
        assertEquals(listOf("在吗", "你好", "几点？"), model.seen.last().map { it.text() })
    }

    // The long result of the conversation has just been written. The user is looking at it and asking: the latest one has the full text, and the earlier one is still truncated.
    @Test
    fun seedKeepsTheLatestResultWholeAndClipsOlderOnes() = runBlocking {
        val model = FakeModel(contextTokens = 32_000)
        val brain = LlmBrain(model, "rules", emptyList(), maxHistoryTokens = 20_000)
        val older = "旧".repeat(DESK_RESULT_MAX_CHARS + 500)
        val latest = "新".repeat(DESK_SEED_LATEST_MAX_CHARS - "第八条".length) + "第八条"
        brain.seed(listOf(
            Turn("查一下上周的", "", "desk"),
            Turn("", older, "desk_report"),
            Turn("再列一份清单", "好，我去列", "desk"),
            Turn("", latest, "desk_report"),
        ))
        brain.reply("第八条是什么？", Recorder())
        val texts = model.seen.single().map { it.text() }
        assertTrue("seeded messages did not retain latest result: ${texts.map { it.takeLast(80) }}",
            texts.any { it.endsWith(latest) })
        assertTrue(texts.none { older in it })
        assertTrue(texts.any { it.endsWith(older.take(DESK_RESULT_MAX_CHARS)) })
    }

    @Test
    fun seedClipsEvenTheLatestResultAtItsOwnCap() = runBlocking {
        val model = FakeModel(contextTokens = 32_000)
        val brain = LlmBrain(model, "rules", emptyList(), maxHistoryTokens = 20_000)
        brain.seed(listOf(Turn("列一份很长的", "长".repeat(DESK_SEED_LATEST_MAX_CHARS + 100), "desk")))
        brain.reply("还有吗？", Recorder())
        assertTrue("seeded messages did not retain capped latest result: ${model.seen.single().map { it.text().takeLast(80) }}",
            model.seen.single().any { it.text().endsWith("长".repeat(DESK_SEED_LATEST_MAX_CHARS)) })
    }

    @Test
    fun historyTrimsByTokensAtWholeUserTurnBoundariesWithSummary() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList(), maxHistoryTokens = 80)
        val ctx = Recorder()
        brain.reply("first request " + "alpha ".repeat(30), ctx)
        brain.reply("second request " + "beta ".repeat(30), ctx)
        brain.reply("current request", ctx)
        val messages = model.seen.last()
        assertTrue(messages.any { it.text().contains("Earlier conversation summary (context only") })
        assertTrue(messages.last().text().contains("current request"))
        assertTrue(messages.none { it.text().contains("second request " + "beta ".repeat(30)) })
        assertEquals(Role.User, messages.first().role)
    }

    @Test
    fun backgroundIsTrailingNoteNotSystemNorHistory() = runBlocking {
        val model = FakeModel()
        val asked = mutableListOf<String>()
        var version = 0
        val background = DeskBackground { last -> asked += last; "BOARD v${++version}" }
        val brain = LlmBrain(model, "rules", emptyList(), background = background)
        brain.reply("订日料", Recorder())
        brain.notice("Task A started", Recorder())
        brain.reply("几点？", Recorder())

        // system Correct every time, cache prefix is stable.
        assertEquals(listOf("rules", "rules", "rules"), model.systems)
        assertEquals(listOf("订日料", "订日料", "几点？"), asked)
        model.seen.forEachIndexed { i, messages ->
            val last = messages.last()
            assertEquals(Role.User, last.role)
            assertEquals(Author.MAX, last.author)
            assertTrue(last.uncached)
            assertTrue(last.text().startsWith(LlmBrain.BACKGROUND_PREFIX))
            assertTrue(last.text().endsWith("BOARD v${i + 1}"))
            // The background is only in the last one, and none of the previous ones (including the last background) are there.
            messages.dropLast(1).forEach { assertFalse(it.text().contains("BOARD")); assertFalse(it.uncached) }
        }
        // The next prefix is ​​the history after removing the background last time and then continuing.
        assertEquals(model.seen[0].dropLast(1), model.seen[1].take(model.seen[0].size - 1))
    }

    @Test
    fun noBackgroundKeepsSystemAsIs() = runBlocking {
        val model = FakeModel()
        LlmBrain(model, "rules", emptyList(), background = DeskBackground { null }).reply("在吗", Recorder())
        LlmBrain(model, "rules", emptyList()).reply("在吗", Recorder())
        assertEquals(listOf("rules", "rules"), model.systems)
        assertEquals(listOf(listOf("在吗"), listOf("在吗")), model.seen.map { m -> m.map { it.text() } })
    }

    @Test
    fun backgroundWithoutUserTurnGetsEmptyText() = runBlocking {
        val model = FakeModel()
        val asked = mutableListOf<String>()
        LlmBrain(model, "rules", emptyList(), background = DeskBackground { asked += it; null }).notice("Task A started", Recorder())
        assertEquals(listOf(""), asked)
    }

    @Test
    fun refreshedBackgroundConsumesTheHistoryBudgetBeforeRequest() = runBlocking {
        val model = FakeModel()
        val bg = "board ".repeat(45)
        val brain = LlmBrain(model, "rules", emptyList(), maxHistoryTokens = 100,
            background = DeskBackground { bg })
        brain.reply("first request " + "alpha ".repeat(35), Recorder())
        brain.reply("second request " + "beta ".repeat(35), Recorder())
        brain.reply("current request", Recorder())
        val messages = model.seen.last()
        assertTrue(messages.last().text().contains(bg))
        val firstRequest = "first request " + "alpha ".repeat(35)
        assertFalse(messages.any { it.text().contains(firstRequest) })
        assertTrue("history plus the refreshed note exceeded its request budget: ${TokenEstimate.of(messages)}",
            TokenEstimate.of(messages) <= 100)
    }

    // The background cannot be drawn (the task board or the memory source throws an error), only this note is missing, and the reply will be finished as usual this time.
    @Test
    fun throwingBackgroundDoesNotFailReply() = runBlocking {
        val model = FakeModel()
        val said = Recorder()
        val logged = mutableListOf<String>()
        LlmBrain(model, "rules", emptyList(), background = DeskBackground { error("board broke") }, log = { logged += it })
            .reply("在吗", said)
        assertEquals("好的", said.said.toString())
        assertTrue(logged.single().contains("board broke"))
        assertEquals(listOf(listOf("在吗")), model.seen.map { m -> m.map { it.text() } })
    }

    @Test
    fun meteredReplyWithBackgroundAndToolCallRecordsTokensAndComposition() = runBlocking {
        var call = 0
        val inner = object : StreamingChatModel {
            override val name = "desk-main"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 32_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("unused")
            override suspend fun completeStreaming(
                system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
            ): ModelReply = when (++call) {
                1 -> ModelReply(
                    listOf(Part.ToolCall("c1", "desk_dispatch", """{"words":"查天气"}""")),
                    StopReason.ToolUse, Usage(100, 15, 60, cacheReported = true),
                )
                else -> {
                    onText("好，在查。")
                    ModelReply(listOf(Part.Text("好，在查。")), StopReason.EndTurn, Usage(150, 20, 120, cacheReported = true))
                }
            }
        }.metered(UsageSource("p1", "Provider", "desk-main", UsagePurpose.Main), UsageSink { _, _ -> })
        val background = DeskBackground {
            "${DeskBackground.TASKS_HEADING}\n- child-1: running\n\n${DeskBackground.MEMORY_HEADING}\nUser likes tea"
        }
        val tool = ToolSpec("desk_dispatch", "Dispatch background work", "{}")
        var totals = ConversationUsage()
        val meter = ConversationMeter { change -> totals = change(totals) }
        val ctx = object : ReplyContext {
            override suspend fun say(delta: String) {}
            override suspend fun callTool(name: String, arguments: JsonObject): JsonObject =
                buildJsonObject { put("status", "started") }
        }

        withContext(meter) {
            LlmBrain(inner, "You are Mika", listOf(tool), background = background).reply("帮我查天气", ctx)
        }

        assertEquals(250L, totals.input)
        assertEquals(35L, totals.output)
        assertEquals(180L, totals.cached)
        assertEquals(250L, totals.cacheReportedInput)
        val latest = totals.latest!!
        assertEquals("desk-main", latest.model)
        assertEquals(2, latest.step)
        assertEquals(32_000, latest.window)
        assertTrue(latest.instructions > 0)
        assertTrue(latest.dialogue > 0)
        assertTrue(latest.references > 0)
        assertTrue(latest.runtime > 0)
        assertTrue(latest.toolsAndMedia > 0)
    }

    @Test
    fun noticeLateResultAndRecordRequestFlagClassifyAndRespectSetting() = runBlocking {
        val plain = object : ChatModel {
            override val name = "plain-desk"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 16_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) =
                ModelReply(listOf(Part.Text("收到")), StopReason.EndTurn, Usage(80, 10, 40, cacheReported = true))
        }.metered(UsageSource("p1", "Provider", "plain-desk", UsagePurpose.Main), UsageSink { _, _ -> })
        var totals = ConversationUsage()
        val meter = ConversationMeter { change -> totals = change(totals) }

        withContext(meter) {
            LlmBrain(plain, "rules", emptyList(), recordRequest = false).reply("你好", Recorder())
            assertEquals(80L, totals.input)
            assertEquals(10L, totals.output)
            assertNull(totals.latest)

            LlmBrain(plain, "rules", emptyList()).notice("Task A failed", Recorder())
            val noticeSnap = totals.latest!!
            assertEquals("plain-desk", noticeSnap.model)
            assertEquals(1, noticeSnap.step)
            assertEquals(16_000, noticeSnap.window)
            assertTrue(noticeSnap.runtime > 0)
            assertEquals(0L, noticeSnap.references)
            assertEquals(0L, noticeSnap.toolsAndMedia)

            LlmBrain(plain, "rules", emptyList()).lateResult("desk_dispatch", buildJsonObject { put("status", "ok") }, Recorder())
            assertTrue(totals.latest!!.toolsAndMedia > 0)
        }
    }
}
