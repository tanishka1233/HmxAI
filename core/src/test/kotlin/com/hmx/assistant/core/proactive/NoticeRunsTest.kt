package com.hmx.assistant.core.proactive

import com.hmx.assistant.core.general.NOTICES_READ
import com.hmx.assistant.core.learn.memory.TaskMemory
import com.hmx.assistant.core.learn.memory.TaskMemoryRecorder
import com.hmx.assistant.core.run.record.RunEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticeRunsTest {
    private val private = "妈妈说她周五在医院复查"

    private fun act(step: Int, kind: String, label: String, target: String? = null) =
        RunEvent.Activity(step * 100L, step, kind, label, target = target)

    private fun recorded(events: List<RunEvent>): TaskMemory =
        TaskMemoryRecorder.record("今天有什么要紧的消息", events, now = 9_000L, id = "r1")!!

    private fun everyWord(m: TaskMemory) = listOf(m.goal, m.conclusion) + m.steps.flatMap { listOf(it.label, it.detail) }

    @Test fun aRunThatCalledTheNoticeToolKeepsOnlyTheOutcomeWord() {
        val events: List<RunEvent> = listOf(
            act(1, "observe", NOTICES_READ), act(2, "observe", NOTICES_READ),
            RunEvent.TaskEnded(500L, "succeeded", "有一条要紧的:$private"),
        )
        val before = recorded(events)
        assertTrue("没处理之前回答在摘要里", before.conclusion.contains(private))
        val m = NoticeRuns.summary(before, events, noticeTurnInContext = false)
        assertEquals("Succeeded", m.conclusion)
        assertFalse(everyWord(m).any { it.contains(private) })
        // Other considerations: If the target is the user himself, the steps only have the name of the tool.
        assertEquals(before.goal, m.goal)
        assertEquals(before.steps, m.steps)
        assertEquals(before.id, m.id)
    }

    @Test fun theJudgedReasonGoesTooNotJustTheAnswer() {
        val events: List<RunEvent> = listOf(
            act(1, "observe", NOTICES_READ), act(2, "act", "tap", target = "com.example.chat"),
            RunEvent.TaskEnded(400L, "succeeded", "已回复:$private"),
            RunEvent.OutcomeJudged(500L, "done", "回答提到了$private"),
        )
        val m = NoticeRuns.summary(recorded(events), events, noticeTurnInContext = false)
        assertEquals("Done", m.conclusion)
        assertFalse(everyWord(m).any { it.contains(private) })
    }

    @Test fun aRunInAReminderConversationCountsAsHavingReadThem() {
        // There is no tool to read notifications, but the reminder (the original text of the notification) is above
        val events: List<RunEvent> = listOf(
            act(1, "act", "launch_app", target = "com.example.chat"), act(2, "act", "tap", target = "com.example.chat"),
            RunEvent.TaskEnded(500L, "failed", "没找到「$private」那条"),
        )
        assertTrue(NoticeRuns.readNotices(events, noticeTurnInContext = true))
        assertEquals("Failed", NoticeRuns.summary(recorded(events), events, noticeTurnInContext = true).conclusion)
    }

    @Test fun carryingTheDigestBlockAloneDoesNotCount() {
        // When I started work, I carried the summary "from the notice" but did not read the original text of the notice: Remember as usual. Otherwise, the summary of almost every task under the non-conservative file will be unanswered.
        val events: List<RunEvent> = listOf(
            RunEvent.State(10L, ObservedContext.RUN_STATE, "420"),
            act(1, "act", "launch_app", target = "com.example.shop"), act(2, "act", "tap", target = "com.example.shop"),
            RunEvent.TaskEnded(500L, "succeeded", "已下单一杯美式"),
        )
        assertFalse(NoticeRuns.readNotices(events, noticeTurnInContext = false))
        val before = recorded(events)
        assertEquals("Succeeded：已下单一杯美式", before.conclusion)
        assertEquals(before, NoticeRuns.summary(before, events, noticeTurnInContext = false))
    }

    @Test fun anOrdinaryRunIsLeftAsItWas() {
        val events: List<RunEvent> = listOf(
            act(1, "observe", "list_elements", target = "com.example.shop"), act(2, "act", "tap", target = "com.example.shop"),
            RunEvent.OutcomeJudged(500L, "partial", "只加了购物车"),
        )
        val before = recorded(events)
        assertEquals("Partially done：只加了购物车", before.conclusion)
        assertEquals(before, NoticeRuns.summary(before, events, noticeTurnInContext = false))
    }

    @Test fun outcomeAloneCoversEveryEndingAndAnEmptyOne() {
        fun ended(outcome: String) = TaskMemoryRecorder.outcome(listOf(RunEvent.TaskEnded(1L, outcome, private)))
        assertEquals(listOf("Succeeded", "Succeeded (unverified)", "Failed", "Cancelled", "Error", ""),
            listOf("succeeded", "unverified", "failed", "cancelled", "error", "something_else").map(::ended))
        assertEquals("", TaskMemoryRecorder.outcome(emptyList()))
        assertEquals("Not done", TaskMemoryRecorder.outcome(listOf(RunEvent.OutcomeJudged(1L, "not_possible", private))))
    }
}
