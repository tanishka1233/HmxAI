package com.hmx.assistant.selfcheck

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Self-test to identify text on the page: Even if the uppercase and lowercase letters and blank spaces provided by the screen reader are different from those written on the page, it will still be recognized, and other text will not be recognized. */
class SelfCheckTextTest {
    @Test
    fun buttonTextReadBackInCapitalsStillMatches() {
        assertTrue(SelfCheckText.same("TAP ME", "Tap me"))
        assertTrue(SelfCheckText.same("tap me", "Tap me"))
    }

    @Test
    fun extraOrOddWhitespaceStillMatches() {
        assertTrue(SelfCheckText.same("  Tap  me\n", "Tap me"))
        assertTrue(SelfCheckText.same("Mika  self-check\tpage", "Mika self-check page"))
    }

    @Test
    fun differentTextDoesNotMatch() {
        assertFalse(SelfCheckText.same("Tap me now", "Tap me"))
        assertFalse(SelfCheckText.same("Tapme", "Tap me"))
    }

    @Test
    fun nonLatinTextMatchesAsIs() {
        assertTrue(SelfCheckText.same("点我", "点我"))
        assertTrue(SelfCheckText.same("НАЖМИ МЕНЯ", "Нажми меня"))
    }

    @Test
    fun containsIgnoresCaseAndWhitespace() {
        assertTrue(SelfCheckText.contains("MIKA 123", "Mika 123"))
        assertTrue(SelfCheckText.contains("text  CLICKED 1 here", "Clicked 1"))
        assertFalse(SelfCheckText.contains("Clicked 0", "Clicked 1"))
    }

    @Test
    fun numberedTextIgnoresCaseAndWhitespace() {
        val taps = SelfCheckText.Numbered("Taps: 987654321", "987654321")
        assertTrue(taps.matches("Taps: 0"))
        assertTrue(taps.matches("TAPS:  12"))
        assertFalse(taps.matches("Taps: "))
        assertFalse(taps.matches("Taps: x"))
        assertFalse(taps.matches("Ticks: 3"))
    }

    @Test
    fun numberedTextWithWordsAfterTheNumber() {
        val taps = SelfCheckText.Numbered("点了 987654321 次", "987654321")
        assertTrue(taps.matches("点了 3 次"))
        assertFalse(taps.matches("点了 3"))
    }

    @Test
    fun numberedTextMatchesArabicIndicDigits() {
        // In languages ​​such as Arabic, %d will be rendered as Arabic-Hindu numerals, and it will be reported by screen readers.
        val taps = SelfCheckText.Numbered("النقرات: ٩٨٧٦٥٤٣٢١", "987654321")
        assertTrue(taps.matches("النقرات: ٠"))
        assertTrue(taps.matches("النقرات: ١٢"))
        assertFalse(taps.matches("النبضة: ٠"))
    }

    @Test
    fun digitsToAsciiNormalizesVariants() {
        assertTrue(SelfCheckText.same("Taps: ٠", "Taps: 0"))
        assertTrue(SelfCheckText.same("Taps: ٩٨٧", "Taps: 987"))
        assertFalse(SelfCheckText.same("Taps: ٠", "Taps: 1"))
    }
}
