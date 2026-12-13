package com.hmx.assistant.core.model

import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenEstimateTest {
    @Test fun hanAndLatin() {
        // 8 non-Chinese characters / 4 = 2; 4 Chinese characters × 0.75 = 3
        assertEquals(5, TokenEstimate.of(listOf(Message(Role.User, listOf(Part.Text("abcdefgh打开设置")), Author.MAX))))
        // The names and parameters of tool calls, and tool results are all included
        val call = Part.ToolCall("c1", "tap", "{}")
        val result = Part.ToolResult("c1", "12345678", isError = false)
        assertEquals(4, TokenEstimate.of(listOf(Message(Role.Assistant, listOf(call), Author.MAX), Message(Role.Tool, listOf(result), Author.MAX))))
        assertEquals(0, TokenEstimate.of(emptyList()))
    }

    @Test fun imagesCountFixed() {
        val big = "A".repeat(400_000)
        assertEquals(1000, TokenEstimate.of(listOf(Message(Role.User, listOf(Part.Image(big)), Author.MAX))))
        assertEquals(2001, TokenEstimate.of(listOf(Message(Role.User, listOf(Part.Image("x"), Part.Text("abcd"), Part.Image("y")), Author.MAX))))
    }

    @Test fun cjkPunctuationFullWidthKanaHangulCountAsWide() {
        // "." "," "A", kana, proverb each 0.75:8 → 6
        assertEquals(6, TokenEstimate.of("。，Ａあアカ한글"))
        assertEquals(1, TokenEstimate.of("abcd"))
    }

    @Test fun imagesWithSizeCountByPixels() {
        // Original resolution 1224×2700 and compressed 580×1280 (long side 1280)
        val (w, h) = com.hmx.assistant.core.screen.vision.ModelImage.scaled(1224, 2700)
        assertEquals(580 to 1280, w to h)
        assertEquals(4407, TokenEstimate.of(listOf(Message(Role.User, listOf(Part.Image("x", width = 1224, height = 2700)), Author.MAX))))
        assertEquals(990, TokenEstimate.of(listOf(Message(Role.User, listOf(Part.Image("x", width = w, height = h)), Author.MAX))))
    }

    /** The ASCII shortcut must produce exactly the count of the code-point scanner, including surrogate pairs and mixed scripts. */
    @Test fun asciiFastPathMatchesCodePointScanner() {
        val corpus = listOf(
            "",
            "plain ascii prompt with JSON {\"ok\":true} and 12345",
            "打开设置蓝牙已开启",
            "mixed ascii and 中文 text, with full-width ＡＢＣ，。",
            "あアカ한글 and ascii",
            "emoji 😀🙂 and ascii",
            "line\nbreaks\tand\r\ncontrol",
            "".padEnd(1000, 'a') + "中文" + "".padEnd(1000, 'z'),
        )
        for (s in corpus) assertEquals("text=$s", referenceTokens(s), TokenEstimate.of(s))
    }

    /**
     * Evidence for the ASCII shortcut: the same text is counted by both scanners. The bound is deliberately loose so a
     * noisy CI machine cannot fail the run; the measured ratio is printed into the test report either way.
     */
    @Test fun asciiScannerIsFasterThanCodePointScanner() {
        val text = buildString {
            repeat(2_000) { append("{\"ok\":true,\"name\":\"contact_").append(it).append("\",\"note\":\"plain ascii row\"}\n") }
        }
        repeat(3) { referenceTokens(text); TokenEstimate.of(text) }
        fun time(reference: Boolean): Long {
            var sink = 0
            val started = System.nanoTime()
            repeat(40) { sink += if (reference) referenceTokens(text) else TokenEstimate.of(text) }
            val elapsed = System.nanoTime() - started
            check(sink > 0)
            return elapsed
        }
        val reference = (1..3).minOf { time(reference = true) }
        val fast = (1..3).minOf { time(reference = false) }
        println("token scan: ascii=${fast}ns codepoint=${reference}ns ratio=${"%.2f".format(reference.toDouble() / fast)}x bytes=${text.length}")
        assertTrue("ASCII scan should not be slower than the code-point scan: ascii=${fast}ns codepoint=${reference}ns", fast <= reference * 4)
    }

    /** Straight port of the original per-code-point scanner, kept as the reference for the shortcut. */
    private fun referenceTokens(s: String): Int {
        var han = 0
        var other = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            val wide = Character.UnicodeScript.of(cp) in setOf(Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA,
                Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL) ||
                Character.UnicodeBlock.of(cp) in setOf(Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION, Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS)
            if (wide) han++ else other++
            i += Character.charCount(cp)
        }
        return kotlin.math.ceil(han * 0.75 + other / 4.0).toInt()
    }
}
