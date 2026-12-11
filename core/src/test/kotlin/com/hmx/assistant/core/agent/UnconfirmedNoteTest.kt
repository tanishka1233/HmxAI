package com.hmx.assistant.core.agent

import com.hmx.assistant.core.safety.verify.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UnconfirmedNoteTest {
    @Test fun namesTheMissingItems() {
        assertEquals("Unconfirmed: 42%, tomorrow", unconfirmedNote(listOf("42%", "tomorrow"), null, null))
    }

    @Test fun showsTheVerifierReasonWhenThereAreNoItems() {
        assertEquals(
            "Couldn't verify: the page did not load",
            unconfirmedNote(emptyList(), Verdict.CannotVerify, "the page did not load"),
        )
    }

    @Test fun fallsBackWhenTheReasonIsBlank() {
        assertEquals(
            "Couldn't verify: the evidence MAX read does not prove the answer",
            unconfirmedNote(emptyList(), Verdict.CannotVerify, "   "),
        )
    }

    @Test fun aFailureVerdictAlsoKeepsItsReason() {
        assertEquals(
            "Couldn't verify: contradicts the read screen",
            unconfirmedNote(emptyList(), Verdict.Fail, "contradicts the read screen"),
        )
    }

    @Test fun aVerifiedAnswerHasNoNote() {
        assertNull(unconfirmedNote(emptyList(), Verdict.Pass, null))
    }
}
