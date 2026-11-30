package com.hmx.assistant.selfcheck

import com.hmx.assistant.core.selfcheck.Advice
import com.hmx.assistant.core.selfcheck.CheckStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/** The main screen is not disturbed: When the virtual screen does not have its own focus, the main screen is passive due to known system limitations, and partial support is reported instead of failure (#393, #80). */
class MainScreenOutcomeTest {
    @Test fun unchangedMainScreenPasses() {
        val outcome = MainScreenOutcome.of(emptyList(), focusShared = true, who = "Mika")
        assertEquals(CheckStatus.Pass, outcome.status)
    }

    @Test fun changeWithSharedFocusIsKnownLimitNotFailure() {
        val outcome = MainScreenOutcome.of(listOf("actions", "end"), focusShared = true, who = "Mika")
        assertEquals(CheckStatus.Partial, outcome.status)
        assertEquals(Advice.FocusShared, outcome.advice)
        assertEquals("top task changed during: actions, end (virtual display has no own focus)", outcome.detail)
    }

    @Test fun changeWithOwnFocusStillFails() {
        val outcome = MainScreenOutcome.of(listOf("end"), focusShared = false, who = "Mika")
        assertEquals(CheckStatus.Fail, outcome.status)
        assertEquals(Advice.MainScreenChanged, outcome.advice)
    }
}
