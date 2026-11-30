package com.hmx.assistant.core.frontdesk

import com.hmx.assistant.core.agent.FailKind
import com.hmx.assistant.core.agent.GateReason
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.safety.gate.ConfirmationRequest
import com.hmx.assistant.core.safety.gate.IrrevAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FrontDeskTest {
    /** Only fake ports are given for status and queuing position; the front desk for order dispatch and replenishment is not used here. */
    private class FakePort : DeskTaskPort {
        val states = HashMap<String, MutableStateFlow<TaskState>>()
        val positions = HashMap<String, Int>()

        fun add(taskId: String, state: TaskState = TaskState.Idle) = MutableStateFlow(state).also { states[taskId] = it }

        override fun dispatch(words: String, note: String, parentConversation: String): DispatchOutcome = error("unused")
        override fun state(taskId: String): StateFlow<TaskState>? = states[taskId]
        override fun queuePosition(taskId: String): Int? = positions[taskId]
        override fun steer(taskId: String, words: String) = false
        override fun answer(taskId: String, words: String) = false
        override fun cancel(taskId: String) = false
    }

    /** Note down the received report; when [online] is false, it means it is not online; when [gate] is not empty, each delivery will be suspended waiting for it to be released (simulating talking). */
    private class FakeSurface(var online: Boolean = true) : DeskSurface {
        val delivered = mutableListOf<DeskReport>()
        val gates = ArrayDeque<CompletableDeferred<Unit>>()
        var hold = false

        override suspend fun deliver(report: DeskReport): Boolean {
            if (hold) CompletableDeferred<Unit>().also { gates.addLast(it) }.await()
            if (online) delivered += report
            return online
        }
    }

    private class FakeSink : DeskSink {
        val recorded = mutableListOf<Pair<String, DeskReport>>()
        override suspend fun record(conversationId: String, report: DeskReport) {
            recorded += conversationId to report
        }
    }

    private val port = FakePort()
    private val ledger = DeskLedger()
    private val sink = FakeSink()
    private var now = 0L

    private fun TestScope.desk() = FrontDesk("c1", backgroundScope, port, ledger, ReportPolicy(clock = { now }), sink, clock = { now })

    private fun running(narration: String? = null) = TaskState.Running(step = 1, note = "", narration = narration)

    @Test
    fun trackSubscribesAndEmitsReportsToSurface() = runTest {
        val state = port.add("t1")
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "订会议室")
        runCurrent()

        state.value = TaskState.WaitingInput("订几点的?", listOf("十点", "十一点"))
        runCurrent()

        assertEquals(listOf(DeskReport(DeskEvent.NeedsAnswer("t1", "订几点的?", listOf("十点", "十一点")), "订会议室")), surface.delivered)
        assertTrue(sink.recorded.isEmpty())
        assertEquals(DeskTaskPhase.NeedsYou, desk.active.value.single().state)
    }

    @Test
    fun reportsFallBackToSinkWhenNoSurface() = runTest {
        val state = port.add("t1")
        val desk = desk()
        desk.track("t1", "订会议室")
        runCurrent()
        state.value = TaskState.WaitingInput("订几点的?")
        runCurrent()

        val offline = FakeSurface(online = false)
        desk.attach(offline)
        state.value = TaskState.Failed("会议室都满了", FailKind.GaveUp)
        runCurrent()

        assertEquals(
            listOf(
                "c1" to DeskReport(DeskEvent.NeedsAnswer("t1", "订几点的?", null), "订会议室"),
                "c1" to DeskReport(DeskEvent.Failed("t1", "会议室都满了"), "订会议室"),
            ),
            sink.recorded,
        )
        assertTrue(offline.delivered.isEmpty())
    }

    @Test
    fun reportWaitsForCurrentReplyAndIsDeliveredOnce() = runTest {
        val state = port.add("t1")
        port.positions["t1"] = 1
        val desk = desk()
        val first = FakeSurface().apply { hold = true }
        desk.attach(first)
        desk.track("t1", "订会议室")
        runCurrent()

        port.positions.remove("t1")
        state.value = running()
        runCurrent()
        state.value = TaskState.WaitingInput("订几点的?")
        runCurrent()
        state.value = TaskState.WaitingConfirmation(confirmation())
        runCurrent()
        // The first one is being said, the last two are lined up, and none of them have been delivered yet.
        assertEquals(1, first.gates.size)
        assertTrue(first.delivered.isEmpty())

        first.gates.removeFirst().complete(Unit)
        runCurrent()
        first.gates.removeFirst().complete(Unit)
        runCurrent()
        assertEquals(
            listOf(DeskEvent.Started("t1"), DeskEvent.NeedsAnswer("t1", "订几点的?", null)),
            first.delivered.map { it.event },
        )

        // The third article was interrupted in the middle: the replaced entrance will receive it again, and neither the original entrance nor sink will receive it again.
        val second = FakeSurface()
        desk.attach(second)
        first.gates.removeFirst().completeExceptionally(CancellationException("用户开口了"))
        runCurrent()
        assertEquals(listOf(DeskEvent.NeedsAction("t1", ActionKind.Confirm)), second.delivered.map { it.event })
        assertEquals(2, first.delivered.size)
        assertTrue(sink.recorded.isEmpty())

        // When interrupted, if no new entrance is connected, it is handed over to sink, again only once.
        second.hold = true
        state.value = TaskState.Succeeded("订好了十点的会议室")
        runCurrent()
        desk.attach(FakeSurface(online = false)).close()
        second.gates.removeFirst().completeExceptionally(CancellationException("用户开口了"))
        runCurrent()
        assertEquals(listOf(DeskEvent.Succeeded("t1", "订好了十点的会议室")), sink.recorded.map { it.second.event })
        assertEquals(1, second.delivered.size)
    }

    // You can see who is succeeding at the moment: the replaced entrance will push out the previous one; if the previous one closes its own handle, it will not affect the new one, and the new one will be free.
    @Test
    fun attachedShowsWhoHoldsTheDesk() = runTest {
        val desk = desk()
        val first = FakeSurface()
        val second = FakeSurface()
        assertEquals(null, desk.attached.value)
        val a = desk.attach(first)
        assertTrue(desk.attached.value === first)
        val b = desk.attach(second)
        a.close()
        assertTrue(desk.attached.value === second)
        b.close()
        assertEquals(null, desk.attached.value)
    }

    @Test
    fun terminalStopsSubscriptionAndActiveDropsAfterDone() = runTest {
        val state = port.add("t1", running("打开日历"))
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "订会议室")
        runCurrent()
        assertEquals(DeskTaskView("t1", "订会议室", DeskTaskPhase.Running, "打开日历", null, listOf("打开日历"), startedAt = 0L, steps = listOf(DeskStep("打开日历", 0L))), desk.active.value.single())

        state.value = TaskState.Succeeded("订好了")
        runCurrent()
        state.value = TaskState.Failed("不该再看到", FailKind.GaveUp)
        runCurrent()

        assertEquals(listOf(DeskEvent.Succeeded("t1", "订好了")), surface.delivered.map { it.event })
        assertEquals(DeskTaskPhase.Done, desk.active.value.single().state)
    }

    /**
     * The order dispatch started on the spot (no queue): the order dispatch result has already said that it is being processed, and the front desk will no longer report "started";
     * The quiet period of progress is still calculated from the beginning, and the progress will not be reported immediately after the beginning.
     */
    @Test
    fun taskStartedRightAwayIsNotReportedAsStarted() = runTest {
        val state = port.add("t1")
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "订会议室")
        runCurrent()

        state.value = running("打开日历")
        runCurrent()
        now = 10_000
        state.value = running("找日程")
        runCurrent()
        assertTrue(surface.delivered.isEmpty())

        now = 90_000
        state.value = running("选时间")
        runCurrent()
        assertEquals(listOf(DeskEvent.Progress("t1", "选时间")), surface.delivered.map { it.event })
    }

    @Test
    fun activeKeepsLastThreeDistinctCleanedProgressLines() = runTest {
        val state = port.add("t1", running("打开「日历」 [10,20]"))
        val desk = desk()
        desk.track("t1", "订会议室")
        runCurrent()
        assertEquals(listOf("打开"), desk.active.value.single().recent)

        // Details that only lack coordinates and quotation marks are not counted as a new line; repeated details are moved to the end and are not recorded repeatedly.
        for (narration in listOf("打开「日程」 [1,2]", "找日程", "选时间", "找日程", "填标题")) {
            state.value = running(narration)
            runCurrent()
        }
        val view = desk.active.value.single()
        assertEquals(listOf("选时间", "找日程", "填标题"), view.recent)
        assertEquals("填标题", view.line)

        state.value = TaskState.WaitingInput("要订哪一间?", null)
        runCurrent()
        assertEquals(listOf("找日程", "填标题", "要订哪一间?"), desk.active.value.single().recent)
    }

    @Test
    fun activeKeepsEveryStepWithItsTimeAndWhatItWaitsOn() = runTest {
        ledger.add(DeskTaskEntry("t1", "订会议室", "帮我订明天十点的会议室", 0L))
        now = 1_000L
        val state = port.add("t1", running("打开「日历」 [10,20]"))
        val desk = desk()
        desk.track("t1", "订会议室")
        runCurrent()
        for ((at, narration) in listOf(3_000L to "打开「日程」 [1,2]", 5_000L to "找日程", 9_000L to "选时间", 12_000L to "找日程")) {
            now = at
            state.value = running(narration)
            runCurrent()
        }
        now = 15_000L
        state.value = TaskState.WaitingInput("要订「三楼」还是「五楼」那间?", listOf("三楼", "五楼"))
        runCurrent()

        val view = desk.active.value.single()
        assertEquals("帮我订明天十点的会议室", view.goal)
        assertEquals(1_000L, view.startedAt)
        // What's missing is not a new step; what's missing is not a new step; what's missing is a new step
        assertEquals(
            listOf(DeskStep("打开", 1_000L), DeskStep("找日程", 5_000L), DeskStep("选时间", 9_000L), DeskStep("找日程", 12_000L),
                DeskStep("要订还是那间?", 15_000L)),
            view.steps,
        )
        assertEquals(DeskNeed("要订「三楼」还是「五楼」那间?", listOf("三楼", "五楼")), view.need)
        assertEquals(15_000L, view.updatedAt)

        now = 20_000L
        state.value = TaskState.WaitingTakeover("pay", "要你本人确认付款")
        runCurrent()
        assertEquals(DeskNeed("要你本人确认付款", action = ActionKind.Takeover), desk.active.value.single().need)

        state.value = TaskState.Succeeded("x".repeat(DESK_RESULT_MAX_CHARS + 5))
        runCurrent()
        val done = desk.active.value.single()
        assertEquals(null, done.need)
        assertEquals(6, done.steps.size)
    }

    @Test
    fun seatWaitLineKeepsHolderTitleAndJumpTarget() = runTest {
        port.add("t3", TaskState.Held(GateReason.waitingSeat("等「买菜」用完手机", "c2")))
        val desk = desk()
        desk.track("t3", "订票")
        runCurrent()
        val view = desk.active.value.single()
        assertEquals("等「买菜」用完手机", view.line)
        assertEquals("c2", view.jumpTo)
    }

    @Test
    fun queuedTaskShowsPositionAndReportsStartWhenItsTurnComes() = runTest {
        val state = port.add("t2", TaskState.Held(GateReason.queued("前面还有 1 个")))
        port.positions["t2"] = 1
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t2", "查快递")
        runCurrent()
        assertEquals(DeskTaskView("t2", "查快递", DeskTaskPhase.Queued, null, 1), desk.active.value.single().copy(line = null))

        port.positions.remove("t2")
        state.value = running()
        runCurrent()
        assertEquals(listOf(DeskEvent.Started("t2")), surface.delivered.map { it.event })
        assertEquals(DeskTaskView("t2", "查快递", DeskTaskPhase.Running, null, null, startedAt = 0L), desk.active.value.single())
    }

    /**
     * It has just been dispatched, and the task service has not yet taken over (the status is still Idle), and it is not in the start queue: it is starting, not queued.
     * When the queue is recorded, the card will flash "queuing" first, and the front desk will tell the user "still queuing" when looking at the task board.
     */
    @Test
    fun startingTaskIsNotShownAsQueued() = runTest {
        val state = port.add("t1")
        val desk = desk()
        desk.track("t1", "看设置首页")
        runCurrent()
        assertEquals(DeskTaskView("t1", "看设置首页", DeskTaskPhase.Running, null, null, startedAt = 0L), desk.active.value.single())

        state.value = running()
        runCurrent()
        assertEquals(DeskTaskPhase.Running, desk.active.value.single().state)
    }

    /** The tasks in the follow-up (sent or received) [FrontDesk.tracks] are true; the tasks that the port does not recognize and have never been handed over to it are false. */
    @Test
    fun tracksOnlyTasksItFollows() = runTest {
        port.add("t1")
        val desk = desk()
        assertFalse(desk.tracks("t1"))
        desk.track("t1", "看设置首页")
        desk.track("nope", "不认识")
        assertTrue(desk.tracks("t1"))
        assertFalse(desk.tracks("nope"))
    }

    /** As soon as it is dispatched, it is predicted that the queue will be queued (the port is given the ranking): Idle It is still queued with a position. */
    @Test
    fun idleTaskWithAQueuePositionIsQueued() = runTest {
        port.add("t2")
        port.positions["t2"] = 2
        val desk = desk()
        desk.track("t2", "查快递")
        runCurrent()
        assertEquals(DeskTaskView("t2", "查快递", DeskTaskPhase.Queued, null, 2), desk.active.value.single())
    }

    @Test
    fun restoreResubscribesRunningTasks() = runTest {
        val live = port.add("t1", running("打开日历"))
        port.add("t2", TaskState.Succeeded("查到了"))
        port.add("t3", TaskState.Failed("没网", FailKind.GaveUp))
        val entries = listOf(
            DeskTaskEntry("t1", "订会议室", "帮我订会议室", 1),
            DeskTaskEntry("t2", "查快递", "查一下快递", 2),
            DeskTaskEntry("t3", "看天气", "明天天气", 3),
        )
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.restore(entries)
        runCurrent()

        assertEquals(
            listOf(DeskTaskPhase.Running, DeskTaskPhase.Done, DeskTaskPhase.Failed),
            desk.active.value.map { it.state },
        )
        assertEquals(listOf("t1", "t2", "t3"), desk.active.value.map { it.taskId })
        assertTrue(surface.delivered.isEmpty())
        assertTrue(sink.recorded.isEmpty())
        assertEquals(entries, ledger.all())

        live.value = TaskState.WaitingInput("订几点的?")
        runCurrent()
        assertEquals(listOf(DeskReport(DeskEvent.NeedsAnswer("t1", "订几点的?", null), "订会议室")), surface.delivered)
    }

    @Test
    fun trackingATaskThatAlreadyEndedStillReportsItsResult() = runTest {
        port.add("t1", TaskState.Failed("没网", FailKind.GaveUp))
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "看天气")
        runCurrent()

        assertEquals(listOf(DeskReport(DeskEvent.Failed("t1", "没网"), "看天气")), surface.delivered)
        assertEquals(DeskTaskPhase.Failed, desk.active.value.single().state)
    }

    @Test
    fun trackingTheSameTaskTwiceSubscribesOnce() = runTest {
        val state = port.add("t1")
        val desk = desk()
        val surface = FakeSurface()
        desk.attach(surface)
        desk.track("t1", "订会议室")
        desk.track("t1", "订会议室")
        runCurrent()
        state.value = TaskState.WaitingInput("订几点的?")
        runCurrent()

        assertEquals(1, surface.delivered.size)
        assertEquals(1, desk.active.value.size)
        assertTrue(ledger.all().isEmpty())
    }

    private fun confirmation() = ConfirmationRequest(IrrevAction.order, target = "会议室", content = "十点", amount = null, app = "calendar")
}
