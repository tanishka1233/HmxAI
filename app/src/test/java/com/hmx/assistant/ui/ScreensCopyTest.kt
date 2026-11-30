package com.hmx.assistant.ui

import com.hmx.assistant.core.agent.FailKind
import com.hmx.assistant.core.agent.GateReason
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.i18n.ChineseTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import com.hmx.assistant.chat.ui.ScreenRow
import com.hmx.assistant.chat.ui.ScreensCopy
import com.hmx.assistant.chat.ui.orderedScreens

/** The sorting and text of the "Backstage Screen" page (does not touch the interface or real tasks). */
class ScreensCopyTest {
    @get:Rule val texts = ChineseTexts()

    private fun row(displayId: Int, key: String = "k$displayId", foreground: String? = null, web: Boolean = false) =
        ScreenRow(key, "c$displayId", "做点什么", displayId, TaskState.Running(0, "打开设置"), foreground, web)

    /** Those with screens built are in front (according to the order of screen creation); those with screens not yet built (-1) are listed at the back, maintaining the original order of each other. */
    @Test fun screensAreOrderedWithUnbuiltOnesLast() {
        val rows = listOf(row(-1, "a"), row(15), row(-1, "b"), row(12))
        assertEquals(listOf("k12", "k15", "a", "b"), orderedScreens(rows).map { it.key })
        assertEquals(emptyList<ScreenRow>(), orderedScreens(emptyList()))
    }

    /** The second line says which App is being used, and does not include things such as screen number, pixels, and density used for development. */
    @Test fun placeSaysWhichAppNotDisplayInternals() {
        assertEquals("正在用微信", ScreensCopy.place(row(12, foreground = "微信")))
        assertEquals("正在用浏览器", ScreensCopy.place(row(-1, web = true)))
        assertEquals("还没打开 App", ScreensCopy.place(row(-1)))
        assertEquals("暂时看不到在用哪个 App", ScreensCopy.place(row(12)))
        listOf(row(12, foreground = "微信"), row(12), row(-1)).map(ScreensCopy::place).forEach {
            assertFalse(it, it.contains("12") || it.contains("dpi") || it.contains("×"))
        }
    }

    /** There is a saying for every state; those who are waiting, those who want you to take action, and those who are actually working can be separated. */
    @Test fun everyStateHasALabel() {
        assertEquals("正在执行", ScreensCopy.state(TaskState.Running(1, "点了一下")))
        assertEquals("任务完成", ScreensCopy.state(TaskState.Succeeded("好了")))
        assertEquals("任务没有完成", ScreensCopy.state(TaskState.Failed("出错了", FailKind.Model)))
        assertEquals("任务已停止", ScreensCopy.state(TaskState.Cancelled))
        val needsYou = listOf(
            TaskState.WaitingInput("密码是什么"),
            TaskState.WaitingTakeover("payment", "要你付款"),
            TaskState.Held(GateReason("waiting_user", "在系统的选择框里选一个", needsYou = true)),
        )
        assertEquals(listOf("等你处理", "等你处理", "等你处理"), needsYou.map(ScreensCopy::state))
        // Just waiting for conditions (lock screen, assistant not connected) does not count as "requiring you to handle it"
        assertEquals("等待中", ScreensCopy.state(TaskState.Held(GateReason("locked", "锁屏了"))))
        assertEquals("等待中", ScreensCopy.state(TaskState.Idle))
    }
}
