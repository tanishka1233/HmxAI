package com.hmx.assistant.chat.ui

import com.hmx.assistant.core.agent.DeskTurn
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.frontdesk.DeskNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rounds written into the conversation by the front desk are re-read: the front desk's questions and answers carry the tasks it assigned, and the report is a normal reply, not a failure. */
class ChatReduceDeskReportTest {
    @Test fun deskReportRowRendersAsAReply() {
        val exchange = ChatReduce.fromTurn(Turn(userText = "", outcome = "订票：办好了：明早 8 点", status = DeskNotifier.STATUS))
        val status = exchange.status
        assertTrue("desk_report 不能显示成失败: $status", status is ExchangeStatus.Done)
        assertEquals("订票：办好了：明早 8 点", (status as ExchangeStatus.Done).answer)
        assertEquals("", exchange.goal)
        // Draw it as a reply to the front desk
        assertEquals("订票：办好了：明早 8 点", exchange.deskReply)
    }

    @Test fun deskTurnRestoresBubbleReplyAndCards() {
        val ex = ChatReduce.fromTurn(Turn("帮我订日料,再查汇率", "好,两件都交给后面了。", DeskTurn.STATUS, runId = "desk:1",
            deskTasks = listOf("c1", "c2")))
        assertEquals("帮我订日料,再查汇率", ex.goal)
        assertEquals("好,两件都交给后面了。", ex.deskReply)
        assertEquals(listOf("c1", "c2"), ex.deskTasks)
        assertTrue(ex.status is ExchangeStatus.Done)
        assertEquals("desk:1", ex.runId)
        assertEquals(null, ex.recordedRun)
    }

    @Test fun restoredDeskRowsKeepOrderAndNoEmptyDoneBubble() {
        val turns = listOf(
            Turn("帮我订日料", "好,我让后面去订。", DeskTurn.STATUS, runId = "desk:1", deskTasks = listOf("c1")),
            // Only an order was dispatched, and the front desk didn't say a word (common in calls): only user bubbles, no empty "Done"
            Turn("顺便查汇率", "", DeskTurn.STATUS, deskTasks = listOf("c2")),
            Turn("", "订日料:办好了", DeskTurn.REPORT_STATUS, deskTasks = listOf("c1")),
            Turn("谢谢", "不客气。", DeskTurn.STATUS, runId = "desk:3"),
        )
        val exchanges = turns.map(ChatReduce::fromTurn)
        assertEquals(listOf("好,我让后面去订。", "", "订日料:办好了", "不客气。"), exchanges.map { it.deskReply })
        assertTrue(exchanges.all { it.status is ExchangeStatus.Done })
        assertTrue(deskReplyShown(exchanges[0]))
        assertTrue(!deskReplyShown(exchanges[1]))
        // The line of the report refers to the one that has been assigned before, and is not considered a new one ("Things in this conversation" are not repeated); there are no task cards included in the conversation.
        assertEquals(emptyList<String>(), exchanges[2].deskCards)
        assertEquals("c1", exchanges[2].deskRef)
        assertEquals(
            listOf("u0", "r0", "u1", "r1", "r2", "u3", "r3"),
            chatItemKeys(exchanges, kept = null, phoneSetupRow = null, hasBlocked = false),
        )
    }
}
