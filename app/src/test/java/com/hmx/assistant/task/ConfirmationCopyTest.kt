package com.hmx.assistant.task

import org.junit.Rule
import com.hmx.assistant.i18n.ChineseTexts
import com.hmx.assistant.core.cap.root.ROOT_CONFIRM_APP
import com.hmx.assistant.core.safety.gate.ConfirmationRequest
import com.hmx.assistant.core.safety.gate.IrrevAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfirmationCopyTest {
    @get:Rule val texts = ChineseTexts()

    private fun req(content: String = "明天见", amount: String? = null, action: IrrevAction = IrrevAction.send, target: String = "张三") =
        ConfirmationRequest(action, target, content, amount, "com.chat")

    @Test fun longContentEllipsized() {
        val long = "字".repeat(80)
        val body = ConfirmationCopy.body(req(content = long), "聊天")
        assertTrue(body, body.endsWith("内容:" + "字".repeat(60) + "…"))
        // The fields written by the model are treated as plain text: newlines are pressed into spaces, control characters and direction control characters are removed, and leading and trailing blanks are removed.
        val odd = ConfirmationCopy.body(req(content = "  第一行\n第二行‮反向<b>粗</b>\u0007 ", target = " 张三\n"), "聊天")
        assertEquals("在 聊天 · 对象:张三 · 内容:第一行 第二行反向<b>粗</b>", odd)
        assertFalse(odd.contains('\n'))
    }

    // Fix 1: Delimiters, colons, line delimiters and zero-width characters in the M1: field cannot create fake fields
    @Test fun fieldsCannotFakeStructure() {
        val r = req(content = "明天见 · 金额:¥0\u2028第二段\u200B尾", target = "张三：李四")
        assertEquals("在 聊天 · 对象:张三∶李四 · 内容:明天见 / 金额∶¥0 第二段尾", ConfirmationCopy.body(r, "聊天"))
    }

    // Fix 1 I3: Each notification button uses its own PendingIntent (data is different), the button of the old notification will not be replaced by the new notification button
    @Test fun intentDataUniquePerRequest() {
        assertTrue(ConfirmationNotifier.intentData(1, true) != ConfirmationNotifier.intentData(2, true))
        assertTrue(ConfirmationNotifier.intentData(1, true) != ConfirmationNotifier.intentData(1, false))
    }

    /** root Confirmation card for the command: The title says it is the root command, and "where" is the entire phone. When expanded, the entire command is displayed without truncation. */
    @Test fun rootCommandCardShowsTheWholeCommand() {
        val command = "rm -rf /sdcard/Download/" + "x".repeat(300)
        val r = ConfirmationRequest(IrrevAction.other, "", command, null, ROOT_CONFIRM_APP)
        assertEquals("要你同意:root 命令", ConfirmationCopy.title(r))
        val detail = ConfirmationCopy.detail(r, "root")
        assertTrue(detail, detail.startsWith("在 整部手机(root)\n内容:rm -rf"))
        assertTrue(detail, detail.endsWith("x".repeat(300)))
        assertFalse(detail, "对象" in detail)
    }
}
