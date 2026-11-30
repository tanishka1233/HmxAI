package com.hmx.assistant.ui

import com.hmx.assistant.about.Diagnostics
import com.hmx.assistant.core.selfcheck.Advice
import com.hmx.assistant.core.selfcheck.CheckResult
import com.hmx.assistant.core.selfcheck.CheckStatus
import com.hmx.assistant.core.selfcheck.DeviceFacts
import com.hmx.assistant.core.selfcheck.SelfCheck
import com.hmx.assistant.core.selfcheck.SelfCheckReport
import com.hmx.assistant.core.selfcheck.SelfCheckState
import com.hmx.assistant.i18n.ChineseTexts
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SelfCheckCopyTest {
    @get:Rule val texts = ChineseTexts()

    private val jargon = listOf("shell", "Binder", "uid", "adb", "SDK", "ABI")

    /** The report "Copy Diagnostic Information" shows the same set of desensitization: IP, port, email, and values ​​like credentials do not appear. */
    @Test
    fun reportIsSanitizedLikeDiagnostics() {
        val facts = DeviceFacts("Acme", "Phone 7", "14", 34, listOf("arm64-v8a"), 8L shl 30, 1080, 2400, true, "0.1.21", "abc1234")
        val state = SelfCheckState(
            SelfCheckState.Phase.Done,
            SelfCheck.entries.map { CheckResult(it, CheckStatus.Pass, "ok") }.toMutableList().also {
                it[SelfCheck.HELPER.ordinal] = CheckResult(SelfCheck.HELPER, CheckStatus.Fail, "connect 192.168.1.20:37011 failed, token=abcdef123456 me@example.com", Advice.Error)
            },
            facts, 30_000,
        )
        val text = SelfCheckReport.render(state, Diagnostics::sanitize)
        assertFalse(text.contains("192.168"))
        assertFalse(text.contains("me@example.com"))
        assertFalse(text.contains("abcdef123456"))
        assertTrue(text.contains("3 helper: FAIL — connect <ip> failed"))
    }
}
