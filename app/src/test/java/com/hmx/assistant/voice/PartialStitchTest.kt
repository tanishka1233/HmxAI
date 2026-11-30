package com.hmx.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Test

/** How to connect the intermediate results when the decoding window is moved back; the example with the word "real" is the form that appears in the real service response. */
class PartialStitchTest {
    private fun stitch(vararg parts: Triple<String, Long, Long>): PartialStitch =
        PartialStitch().also { s -> for ((text, start, duration) in parts) s.feed(text, start, duration) }

    private fun assertShown(carried: String, tail: String, s: PartialStitch) = assertEquals(carried to tail, s.carried to s.tail)

    @Test fun windowThatHasNotMovedReplacesTheWholeText() {
        val s = stitch(Triple("今天我们", 0, 1000), Triple("今天我们来聊一聊", 0, 2000))
        assertShown("", "今天我们来聊一聊", s)
    }

    // The first few words of the new copy have been rewritten (actually: "its success rate" has become "his success rate"): they are still correct, no words are repeated.
    @Test fun rewrittenHeadStillAlignsWithoutRepeatingText() {
        val s = stitch(
            Triple("你刚刚讲到的手机，它的更它的成功率更低。我觉得今天", 0, 15000),
            Triple("他的成功率更低。我觉得今天能用到的", 5000, 20000),
        )
        assertShown("你刚刚讲到的手机，它的更它的成功率更低。我", "觉得今天能用到的", s)
    }

    // The beginning of the new one is at the front of the window, the previous text is cut off, and the interpretation is wrong (real: "actually different ideas, and the experience is different" becomes "just different ideas but also different"):
    // This section will be used as shown, only change it when the two copies are the same.
    @Test fun headOfTheNewWindowKeepsTheTextAlreadyShown() {
        val s = stitch(
            Triple("最近在用的几个工具，它们其实是不同的思路，体验也不一样，比如这个功能", 0, 15000),
            Triple("只是不同的思路体但也不一样，比如这个功能它可以直接操作", 4000, 19000),
        )
        assertShown("最近在用的几个工具，它们其实是不同的思路，体验", "也不一样，比如这个功能它可以直接操作", s)
    }

    // The overlap is too short, and there is no comparison after the beginning: replace the entire copy from the beginning of the window with a new one
    @Test fun shortOverlapSwitchesAtTheWindowStart() {
        val s = stitch(Triple("甲乙丙丁戊己庚辛", 0, 8000), Triple("丙丁戊己庚辛壬癸", 2000, 10000))
        assertShown("甲乙", "丙丁戊己庚辛壬癸", s)
    }

    // The new copy cannot be found among the displayed words (the recognition result has completely changed): estimate the beginning of the window based on time proportion
    @Test fun unalignedTextFallsBackToTime() {
        assertShown("甲乙", "子丑寅卯辰巳", stitch(Triple("甲乙丙丁戊己庚辛壬癸", 0, 10000), Triple("子丑寅卯辰巳", 2000, 12000)))
        // The last one has no comparable duration: don’t keep it
        assertShown("", "子丑", stitch(Triple("甲乙", 0, 0), Triple("子丑", 1000, 1000)))
    }

    // Do not change between English words, leave spaces in the first half
    @Test fun latinWordsAreNotSplit() {
        val s = stitch(
            Triple("比如说 computer use 这个功能可以直接操作电脑", 0, 15000),
            Triple("computer use 这个功能可以直接操作电脑界面，但是", 1500, 16500),
        )
        assertShown("比如说 computer ", "use 这个功能可以直接操作电脑界面，但是", s)
    }

    // The whole sentence is composed of words separated by spaces: changing between words without splitting the words or repeating the words (the capitalization at the beginning of the new copy will still match if it is changed)
    @Test fun spaceSeparatedTextSwitchesBetweenWords() {
        val s = stitch(
            Triple("I have been using a few tools lately because they take quite different approaches", 0, 15000),
            Triple("Using a few tools lately because they take quite different approaches and the experience", 1000, 16000),
        )
        assertShown("I have been using a few ", "tools lately because they take quite different approaches and the experience", s)
    }

    // Punctuation, spaces, and capitalization are not involved in positioning.
    @Test fun punctuationAndCaseAreIgnoredWhenAligning() {
        val s = stitch(
            Triple("今天，我们来聊一聊 API 的用法和它的限制还有价格", 0, 15000),
            Triple("我们来聊一聊api的用法，和它的限制还有价格以及", 1000, 16000),
        )
        assertShown("今天，我们来聊一聊 API ", "的用法，和它的限制还有价格以及", s)
    }

    @Test fun emptyPartialChangesNothingAndResetStartsOver() {
        val s = stitch(Triple("今天我们来聊一聊", 0, 15000), Triple("我们来聊一聊语音", 1000, 16000))
        s.feed("", 2000, 17000)
        assertShown("今天", "我们来聊一聊语音", s)
        s.reset()
        assertShown("", "", s)
        s.feed("第二段", 19000, 20000)
        assertShown("", "第二段", s)
    }
}
