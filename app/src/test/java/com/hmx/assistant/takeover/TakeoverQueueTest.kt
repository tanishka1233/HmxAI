package com.hmx.assistant.takeover

import com.hmx.assistant.core.agent.TaskState
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TakeoverQueueTest {
    // The main screen only delivers one App: at a time. The takeover of the second task is ranked behind the first one.
    @Test fun secondWaitsForFirst() = runTest {
        val queue = TakeoverQueue()
        val portA = TakeoverControllerTest.FakePort()
        val portB = TakeoverControllerTest.FakePort()
        val a = Takeover(portA, backgroundScope, queue) { testScheduler.currentTime }
        val b = Takeover(portB, backgroundScope, queue) { testScheduler.currentTime }
        a.onState(TaskState.WaitingTakeover("login", "请登录"))
        b.onState(TaskState.WaitingTakeover("captcha", "请拖动滑块"))
        assertTrue(queue.isFirst(a))
        assertEquals(1, queue.behind(a))

        assertFalse(b.handOver())
        assertEquals(Takeover.Stage.Waiting, b.stage.value)
        assertTrue(portB.log.isEmpty())

        assertTrue(a.handOver())
        assertTrue(a.handBack())
        assertTrue(queue.isFirst(b))
        assertEquals(0, queue.behind(b))
        assertTrue(b.handOver())
        assertEquals(listOf("toMain:1", "unmute:a.app"), portB.log)
    }

    // There will be no reminder for takeovers at the back of the queue; the reminder interval will not be calculated until the end of the turn, and the reminder will not turn waiting into a timeout.
    @Test fun queuedTakeoverStartsRemindersAtTheFront() = runTest {
        val queue = TakeoverQueue()
        val portA = TakeoverControllerTest.FakePort()
        val portB = TakeoverControllerTest.FakePort()
        var reminders = 0
        val a = Takeover(portA, backgroundScope, queue) { testScheduler.currentTime }
        val b = Takeover(portB, backgroundScope, queue, now = { testScheduler.currentTime }, remind = { reminders++ })
        a.onState(TaskState.WaitingTakeover("login", "请登录"))
        b.onState(TaskState.WaitingTakeover("captcha", "请拖动滑块"))
        assertTrue(a.handOver())
        advanceTimeBy(Takeover.TAKEOVER_WAIT_TIMEOUT_MS + 1_000)
        runCurrent()
        assertEquals(Takeover.Stage.Waiting, b.stage.value)
        assertTrue(portB.results.isEmpty())
        assertEquals(0, reminders)

        assertTrue(a.handBack())
        runCurrent()
        advanceTimeBy(Takeover.TAKEOVER_WAIT_TIMEOUT_MS - 1_000)
        runCurrent()
        assertTrue(portB.results.isEmpty())
        assertEquals(0, reminders)
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(portB.results.isEmpty())
        assertEquals(Takeover.Stage.Waiting, b.stage.value)
        assertEquals(1, reminders)
    }
}
