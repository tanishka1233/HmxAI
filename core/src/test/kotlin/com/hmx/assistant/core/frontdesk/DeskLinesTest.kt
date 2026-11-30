package com.hmx.assistant.core.frontdesk

import org.junit.Assert.assertEquals
import org.junit.Test

class DeskLinesTest {
    // Apostrophes in words are not quotation marks: "don't" and "it's" cannot be stripped off as quotation marks
    @Test
    fun apostrophesInsideWordsAreNotQuotes() {
        assertEquals("I don't think it's ready", stripDetails("I don't think it's ready"))
    }

    @Test
    fun singleQuotedDetailsAreStillStripped() {
        assertEquals("Opened the event", stripDetails("Opened the event 'Dinner with Sam'"))
    }

    @Test
    fun quotedTitlesAndCoordinatesAreStripped() {
        assertEquals("打开了 点了", stripDetails("打开了「周五晚饭」 点了 [120, 340]"))
    }
}
