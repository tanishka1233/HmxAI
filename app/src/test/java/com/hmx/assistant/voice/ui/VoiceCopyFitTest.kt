package com.hmx.assistant.voice.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** There are too many words when speaking: remove the entire sentence that was previously spoken, and the latest words will always be visible. Here, the number of words is determined by whether it can fit in or not. The interface is based on the actual number of typeset lines. */
class VoiceCopyFitTest {
    private fun fits(max: Int): (String, String) -> Boolean = { s, t -> (s + t).length <= max }

    @Test fun shortTextIsUntouched() {
        assertEquals("你好。" to "打开", VoiceCopy.fitHeard("你好。", "打开", fits(20)))
        assertEquals("" to "", VoiceCopy.fitHeard("", "", fits(0)))
    }

    @Test fun finishedSentencesAreDroppedFromTheFrontOneByOne() {
        val stable = "第一句话。第二句话！第三句话？"
        // I can let go of the last two sentences and what I am still talking about.
        assertEquals("…第二句话！第三句话？" to "第四", VoiceCopy.fitHeard(stable, "第四", fits(13)))
        // I can only let go of the last sentence
        assertEquals("…第三句话？" to "第四", VoiceCopy.fitHeard(stable, "第四", fits(9)))
        // I can’t let go of what I’ve finished saying: I only keep what I’m still talking about.
        assertEquals("…" to "第四句话", VoiceCopy.fitHeard(stable, "第四句话", fits(6)))
    }

    // The sentence you are still talking about is very long: leave it at the end
    @Test fun aLongCurrentSentenceKeepsItsEnd() {
        assertEquals("…" to "五六七八", VoiceCopy.fitHeard("说完了。", "一二三四五六七八", fits(5)))
        assertEquals("…" to "", VoiceCopy.fitHeard("说完了。", "一二三", fits(1)))
    }

    // When there is no period to break (the whole paragraph has not yet been cut into sentences), just leave it at the end.
    @Test fun noSentenceBreakFallsBackToTheEnd() {
        assertEquals("…" to "丁戊", VoiceCopy.fitHeard("甲乙丙，", "丁戊", fits(3)))
    }

    @Test fun latinSentencesBreakAfterPeriods() {
        assertEquals("…Second one." to " third", VoiceCopy.fitHeard("First one. Second one.", " third", fits(20)))
    }
}
