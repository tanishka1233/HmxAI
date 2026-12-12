package com.hmx.assistant.core.learn.memory

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryConfirmationsTest {
    @Test fun hinglishYesAndProposalAreRecognized() {
        assertTrue(MemoryConfirmations.confirms("haan theek hai"))
        assertTrue(MemoryConfirmations.confirms("bilkul, kar do"))
        assertTrue(MemoryConfirmations.negates("nahi mat karo"))
        assertTrue(MemoryConfirmations.isProposal("Kya main ise yaad rakhun?"))
        assertTrue(MemoryConfirmations.languages.contains("hi"))
    }

    @Test fun devanagariHindiYesNoAndProposalAreRecognized() {
        assertTrue(MemoryConfirmations.confirms("हाँ, ठीक है"))
        assertTrue(MemoryConfirmations.confirms("बिल्कुल कर दो"))
        assertTrue(MemoryConfirmations.negates("नहीं, मत करो"))
        assertFalse(MemoryConfirmations.negates("हाँ, ठीक है"))
        assertTrue(MemoryConfirmations.isProposal("क्या मैं इसे याद रखूँ?"))
    }

    @Test fun hinglishConfirmationIsQuotableAcrossTurns() {
        val u = UserUtterances()
        u.addPreviousConfirmation("haan, yaad rakhna", "Kya main ise yaad rakhun?", "succeeded")
        assertTrue(u.containsMemoryQuote("yaad rakhna"))
    }

    @Test fun hinglishNegationIsNotAConfirmation() {
        val u = UserUtterances()
        u.addPreviousConfirmation("haan, mat karo", "Kya main ise yaad rakhun?", "succeeded")
        assertFalse(u.containsMemoryQuote("mat karo"))
    }

    @Test fun assistantProposalWithoutQuestionMarkStillCounts() {
        val u = UserUtterances()
        u.addPreviousConfirmation("theek hai", "Main ise yaad rakh sakta hoon", "succeeded")
        assertTrue(u.containsMemoryQuote("theek hai"))
    }
}
