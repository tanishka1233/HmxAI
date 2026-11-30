package com.hmx.assistant.chat.ui

import com.hmx.assistant.core.agent.GateReason
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.task.TaskGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** On the question card of the main chat, press the draw button according to the current status of the thing you are doing: take over, draw something if you need to do it first, queue, lock the screen, and do not draw while running. */
class DeskNeedStatusTest {
    @Test fun takeoverKeepsReasonMessageAndPaymentLines() {
        val status = ChatReduce.needStatus(TaskState.WaitingTakeover("payment", "确认付款", "电影票", "¥45", "万达影城"), { it })
        assertEquals(ExchangeStatus.NeedsTakeover("payment", "确认付款", "电影票", "¥45", "万达影城"), status)
    }

    @Test fun heldThatNeedsYouIsAPausedCard() {
        val status = ChatReduce.needStatus(TaskState.Held(GateReason("x", "先打开无障碍", resumable = true, needsYou = true)), { it })
        assertEquals(ExchangeStatus.Paused("先打开无障碍", true), status)
    }

    @Test fun queuedLockedAndRunningDrawNothing() {
        assertNull(ChatReduce.needStatus(TaskState.Held(GateReason(GateReason.QUEUED, "排第 2")), { it }))
        assertNull(ChatReduce.needStatus(TaskState.Held(TaskGate.LOCKED), { it }))
        assertNull(ChatReduce.needStatus(TaskState.Idle, { it }))
    }

    @Test fun seatWaitDrawsNoCardAndShowsAWorkingLine() {
        val held = TaskState.Held(GateReason.waitingSeat("等「买菜」用完手机", "c2"))
        assertNull(ChatReduce.needStatus(held, { it }))
        val ex = ChatReduce.state(Exchange("订票", emptyList(), ExchangeStatus.Working, live = true), held, { it })
        assertEquals(ExchangeStatus.Working, ex.status)
        assertEquals("等「买菜」用完手机", ex.line)
    }

    @Test fun seatWaitLineKnowsHolderUntilTheSeatIsGranted() {
        val held = TaskState.Held(GateReason.waitingSeat("等「买菜」用完手机", "c2"))
        val waiting = ChatReduce.state(Exchange("订票", emptyList(), ExchangeStatus.Working, live = true), held, { it })
        assertEquals("c2", waiting.seatHolder)
        assertNull(ChatReduce.state(waiting, TaskState.Running(step = 1, note = ""), { it }).seatHolder)
    }
}
