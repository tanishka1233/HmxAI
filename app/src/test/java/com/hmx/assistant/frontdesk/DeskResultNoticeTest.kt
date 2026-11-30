package com.hmx.assistant.frontdesk

import com.hmx.assistant.chat.ConversationStore
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.frontdesk.DeskTools
import com.hmx.assistant.core.run.Delivery
import com.hmx.assistant.i18n.ChineseTexts
import com.hmx.assistant.task.ownResultNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * At the end of a task, the total number of "Task Completed" notifications from the task itself and the front desk notifications: the front desk is following this run at the moment and there is only one from the front desk;
 * Tasks that are not being followed by the front desk (another task opened directly in a sub-session, a task that will be sent after the process is gone, or a task that has been deleted in the front desk session) are still sent by themselves.
 */
class DeskResultNoticeTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val texts = ChineseTexts()

    private class FakeRun(override val conversationId: String, override val key: String, initial: TaskState) : DeskRun {
        val flow = MutableStateFlow(initial)
        override val state: StateFlow<TaskState> get() = flow
        override fun steer(words: String) = true
        override fun answer(words: String) {}
        override fun cancel() {}
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun tearDown() = scope.cancel()

    private inner class Rig {
        val store = ConversationStore(tmp.newFolder())
        val runs = MutableStateFlow<List<DeskRun>>(emptyList())
        val notices = mutableListOf<DeskNotice>()
        val port = AppDeskTaskPort(store, runs, { runs.value }, { _, _, _ -> }, { 1 }, scope, { "没开始" }, { "中断了" })
        val registry = DeskRegistry(store, port, DeskNotifier(store) { synchronized(notices) { notices += it } }, { null })

        /** When the page is not available, the front desk will send one and return the sub-session number. */
        suspend fun dispatch(words: String): String =
            registry.executor("p", AnyWords).execute(DeskTools.DISPATCH, buildJsonObject { put("words", words) })["task_id"]!!.jsonPrimitive.content

        /** Run [run] and end with [end]. On the task side, press [ownResultNotice] to decide whether to send or not, and return how many messages it sent (0 or 1). */
        fun taskNotices(run: FakeRun, end: TaskState, restored: Boolean = false): Int {
            val delivery = Delivery.Result("result:${run.key}", run.conversationId, "好了", restored = restored)
            return if (ownResultNotice(delivery, run.key, end, registry::reportsEnding)) 1 else 0
        }

        fun deskNotices() = synchronized(notices) { notices.size }
    }

    private suspend fun eventually(what: String, check: () -> Boolean) {
        try {
            withTimeout(5_000) { while (!check()) delay(10) }
        } catch (e: Exception) {
            throw AssertionError("timed out waiting for $what", e)
        }
    }

    @Test fun aDeskFollowedRunNotifiesExactlyOnce() = runBlocking {
        val rig = Rig()
        val child = rig.dispatch("查天气")
        val run = FakeRun(child, "k1", TaskState.Running(1, "打开天气"))
        rig.runs.value = listOf(run)
        eventually("port binds the run") { rig.port.followedTaskOf("k1") == child }

        val end = TaskState.Succeeded("晴")
        run.flow.value = end
        val own = rig.taskNotices(run, end)
        eventually("desk report") { rig.deskNotices() == 1 }
        assertEquals(0, own)
        assertEquals(1, rig.deskNotices() + own)
    }

    // After the sub-session ended, the user directly typed and opened another one: the front desk will not run this time, and the task will be sent by itself.
    @Test fun aRunTypedInTheChildNotifiesItself() = runBlocking {
        val rig = Rig()
        val child = rig.dispatch("查天气")
        val first = FakeRun(child, "k1", TaskState.Running(1, "打开天气"))
        rig.runs.value = listOf(first)
        eventually("port binds the run") { rig.port.followedTaskOf("k1") == child }
        first.flow.value = TaskState.Succeeded("晴")
        eventually("desk report") { rig.deskNotices() == 1 }
        rig.runs.value = emptyList()

        val second = FakeRun(child, "k2", TaskState.Running(1, "再查明天"))
        rig.runs.value = listOf(second)
        val end = TaskState.Succeeded("明天多云")
        second.flow.value = end
        delay(200)
        assertEquals(1, rig.taskNotices(second, end))
        assertEquals("desk stays quiet about a run it does not follow", 1, rig.deskNotices())
    }

    // The result of restoring and re-delivering the process after it is gone: the task is sent by itself, and the front desk is the same whether it is at the moment or not.
    @Test fun aRecoveredResendNotifiesItself() = runBlocking {
        val rig = Rig()
        val child = rig.dispatch("查天气")
        val run = FakeRun(child, "k1", TaskState.Running(1, "打开天气"))
        rig.runs.value = listOf(run)
        eventually("port binds the run") { rig.port.followedTaskOf("k1") == child }
        assertEquals(1, rig.taskNotices(run, TaskState.Succeeded("晴"), restored = true))
        assertTrue(ownResultNotice(Delivery.Result("result:k1", child, "晴", restored = true), null, TaskState.Idle) { _, _ -> true })
    }

    // If the front-end session is deleted (the front-end has closed it), or the user cancels it (the front-end does not say anything), the task will be sent by itself.
    @Test fun noLiveDeskOrACancelMeansTheTaskNotifies() = runBlocking {
        val rig = Rig()
        val child = rig.dispatch("查天气")
        val run = FakeRun(child, "k1", TaskState.Running(1, "打开天气"))
        rig.runs.value = listOf(run)
        eventually("port binds the run") { rig.port.followedTaskOf("k1") == child }
        assertTrue(rig.registry.reportsEnding("k1", TaskState.Succeeded("晴")))
        assertFalse(rig.registry.reportsEnding("k1", TaskState.Cancelled))
        assertFalse(rig.registry.reportsEnding("k1", TaskState.Running(2, "还在做")))
        rig.registry.forget("p")
        assertFalse(rig.registry.reportsEnding("k1", TaskState.Succeeded("晴")))
    }

    // The one followed by the front desk stops and asks the user, and the page is not there: there is only the task's own notification with a reply box; the front desk does not write a line (there is a question card on the chat page), and it does not send another one.
    @Test fun aDeskFollowedQuestionWritesNoLineAndNoSecondNotification() = runBlocking {
        val rig = Rig()
        val child = rig.dispatch("订票")
        val run = FakeRun(child, "k1", TaskState.Running(1, "打开购票"))
        rig.runs.value = listOf(run)
        eventually("port binds the run") { rig.port.followedTaskOf("k1") == child }
        run.flow.value = TaskState.WaitingInput("要几点的车?")
        eventually("the desk sees the question") {
            rig.registry.desk("p").active.value.any { it.taskId == child && it.need?.prompt == "要几点的车?" }
        }
        assertTrue(rig.store.turns("p").none { it.status == DeskNotifier.STATUS })
        assertEquals(0, rig.deskNotices())
    }
}
