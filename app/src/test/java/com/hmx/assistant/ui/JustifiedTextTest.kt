package com.hmx.assistant.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** Alignment in Chinese only spreads the spacing between characters. What determines "where to spread" is [cjkGapRanges]. */
class JustifiedTextTest {
    private fun ranges(text: String) = cjkGapRanges(text, 0, text.length)

    @Test
    fun gapsBetweenHanCharacters() {
        // There are 3 adjacent word pairs between the four words.
        assertEquals(listOf(0..0, 1..1, 2..2), ranges("中文字数"))
    }

    @Test
    fun noGapsAroundPunctuation() {
        // "," is not spread out on both sides: Chinese punctuation has a full-width gap, and it will fall apart if you pull it.
        assertEquals(listOf(0..0), ranges("中文，字"))
    }

    @Test
    fun noGapsAroundLatinAndDigits() {
        assertEquals(emptyList<IntRange>(), ranges("App123"))
        // Chinese characters and English words cannot be separated when they are adjacent to each other, nor can they be separated within English words.
        assertEquals(emptyList<IntRange>(), ranges("读PDF"))
        assertEquals(listOf(1..1), ranges("a中文b"))
    }

    @Test
    fun kanaCounted() {
        assertEquals(listOf(0..0, 1..1, 2..2), ranges("かなカナ"))
    }

    @Test
    fun surrogatePairsStayWhole() {
        // The words in the extended B area are surrogate pairs, and the interval cannot be split
        val text = "𠀀𠀁" // 𠀀𠀁
        assertEquals(listOf(0..1), ranges(text))
    }

    @Test
    fun clampedToLineWindow() {
        val text = "一二三四五"
        assertEquals(listOf(1..1, 2..2), cjkGapRanges(text, 1, 4))
    }
}
