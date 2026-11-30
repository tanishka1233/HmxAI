package com.hmx.assistant.core.agent

import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.testing.TOOLS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextRecoveryTest {
    private val task = Message(Role.User, listOf(Part.Text("把每一屏都看一遍")), Author.User)
    private val state = ContextBuilder.envelope(ContextKind.RuntimeState, "运行时", "当前界面:App com.x\n步数:第 3 步")

    private fun round(n: Int) = listOf(
        Message(Role.Assistant, listOf(Part.ToolCall("c$n", "phone_tap", """{"target":"按钮$n"}""")), Author.MAX),
        Message(Role.Tool, listOf(Part.ToolResult("c$n", """{"ok":true,"pad":"${"x".repeat(400)}"}""", false)), Author.MAX),
    )

    @Test fun restoresDuplicateUserLinesAndPinnedRule() {
        val user = Message(Role.User, listOf(Part.Text("再看一次")), Author.User)
        val rule = Message(Role.User, listOf(Part.Text(ContextBuilder.envelope(ContextKind.Memory, "用户", "只读"))), Author.MAX)
        assertEquals(listOf(user, user, rule), ContextRecovery.ensure(listOf(user, user, rule), listOf(user)))
    }

    // The runtime state is connected to the end of the interrupt; after folding and removing it, the interrupt is still counted and will no longer be connected to the latest message.
    @Test fun steerWithRuntimeStateStaysInPlaceAfterCompaction() {
        val steer = Message(Role.User, listOf(Part.Text("<user_interjection>\n顺便看下设置"), Part.Text(state)), Author.User)
        val full = listOf(task) + (1..3).flatMap(::round) + steer + (4..20).flatMap(::round)
        for (structured in listOf(false, true)) {
            val compressed = ContextCompressor(TOOLS, structured = structured).compress(full, contextTokens = 1000).messages
            assertTrue(compressed.any { ContextCompressor.HEADER in it.toString() })
            val sent = ContextRecovery.ensure(full, compressed)
            assertEquals(compressed, sent)
            val at = sent.indexOfFirst { m -> m.author == Author.User && "顺便看下设置" in m.toString() }
            assertEquals(1, sent.count { m -> m.author == Author.User && "顺便看下设置" in m.toString() })
            // Before the most recent steps retained, the last one is still the latest tool result
            assertTrue(at < sent.indexOfFirst { it.role == Role.Assistant })
            assertEquals(full.last(), sent.last())
        }
    }

    @Test fun genuinelyMissingMessageGoesBackToItsPosition() {
        val steer = Message(Role.User, listOf(Part.Text("<user_interjection>\n换个城市"), Part.Text(state)), Author.User)
        val summary = Message(Role.User, listOf(Part.Text(ContextBuilder.envelope(ContextKind.Notice, "之前的步骤", ContextCompressor.HEADER))), Author.MAX)
        val full = listOf(task) + round(1) + steer + round(2) + round(3)
        val compressed = listOf(task, summary) + round(2) + round(3)
        val sent = ContextRecovery.ensure(full, compressed)
        assertEquals(listOf(task, summary, ContextBuilder.withoutRuntimeState(steer)) + round(2) + round(3), sent)
    }

    @Test fun neverInsertsBetweenACallAndItsResult() {
        val steer = Message(Role.User, listOf(Part.Text("<user_interjection>\n停一下")), Author.User)
        val r2 = round(2)
        // In the complete history, the interpolation is sandwiched between the call and the result (this may be noted when writing in parallel)
        val full = listOf(task) + r2[0] + steer + r2[1] + round(3)
        val sent = ContextRecovery.ensure(full, listOf(task) + r2 + round(3))
        assertEquals(listOf(task) + r2 + steer + round(3), sent)
    }
}
