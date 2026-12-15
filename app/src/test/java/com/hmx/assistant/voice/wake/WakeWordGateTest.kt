package com.hmx.assistant.voice.wake

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordGateTest {
    @Test fun startsClosed() {
        val gate = WakeWordGate()
        assertFalse(gate.open)
        assertFalse(gate.isOpen(1_000))
        assertEquals(0, gate.detections)
    }

    @Test fun detectionOpensForOneWindowThenCloses() {
        val gate = WakeWordGate(openMs = 15_000)
        assertTrue(gate.onDetected(10_000))
        assertTrue(gate.isOpen(10_000))
        assertTrue(gate.isOpen(24_999))
        // One millisecond past the open duration the gate is closed again.
        assertFalse(gate.isOpen(25_000))
        assertFalse(gate.open)
    }

    @Test fun redetectionExtendsTheWindow() {
        val gate = WakeWordGate(openMs = 15_000)
        gate.onDetected(0)
        gate.onDetected(10_000)
        assertTrue(gate.isOpen(24_999))
        assertFalse(gate.isOpen(25_000))
        assertEquals(2, gate.detections)
    }

    @Test fun closeAndResetShutTheGate() {
        val gate = WakeWordGate()
        gate.onDetected(100)
        gate.close()
        assertFalse(gate.open)
        gate.onDetected(200)
        gate.reset()
        assertFalse(gate.open)
        assertEquals(0, gate.detections)
    }

    @Test fun keywordPiecesMatchTheRealPackVocabulary() {
        // Real gigaspeech pack pieces: " HEY MAX" -> ▁HE Y ▁MA X.
        val vocab = WakeKeywords.vocab(
            """
            <blk> 0
            ▁HE 49
            Y 17
            ▁MA 110
            X 193
            """.trimIndent(),
        )
        assertEquals(listOf("▁HE", "Y", "▁MA", "X"), WakeKeywords.pieces("HEY MAX", vocab))
        assertEquals("▁HE Y ▁MA X", WakeKeywords.content(vocab))
    }

    @Test fun greedySegmentationMatchesSentencePieceOnTheRealTokens() {
        // The full 500-piece vocabulary cannot ship in a unit test, but the pieces competing for
        // " HEY MAX" can: ▁HEY and ▁MAX do not exist, so the longest match splits them.
        val vocab = setOf("▁", "HE", "Y", "▁MA", "X", "▁HE", "▁HER", "▁MAY", "MA", "▁H", "▁M")
        assertEquals("▁HE Y ▁MA X", WakeKeywords.content(vocab))
    }

    @Test fun missingVocabPieceRefusesInsteadOfGuessing() {
        assertNull(WakeKeywords.pieces("HEY MAX", setOf("▁HE", "Y")))
        assertNull(WakeKeywords.content(emptySet()))
    }

    @Test fun keywordsFileIsOneLineOfPiecesInSherpaOnnxFormat() {
        val line = WakeKeywords.content(setOf("▁HE", "Y", "▁MA", "X"))
        assertEquals("▁HE Y ▁MA X", line)
        // sherpa-onnx reads one keyword per line, pieces separated by single spaces. No `:`/`#`
        // overrides and no `@phrase`: the phrase item cannot hold a space, and the spotter accepts any
        // non-blank hit from a single-keyword file.
        assertEquals(1, line!!.lines().size)
        assertFalse(line.contains("  "))
        assertFalse(line.contains(":"))
        assertFalse(line.contains("#"))
        assertFalse(line.contains("@"))
    }

    @Test fun tokensFileParsingKeepsPiecesAndIds() {
        val tokens = WakeKeywords.parseTokens("▁HE 49\nY 17\n\nbroken line\n")
        assertEquals(mapOf("▁HE" to 49, "Y" to 17), tokens)
        assertEquals(setOf("▁HE", "Y"), WakeKeywords.vocab("▁HE 49\nY 17\n"))
    }
}
