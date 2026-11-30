package com.hmx.assistant.voicecall

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Execution safety gate: Each of the 5 rules has positive and negative examples, including cross-round replay, multiple times in the same round offer, echo judgment based on the entire sentence, and echo window ring boundary. */
class VoiceCallRequestTest {

    // Rule ①: No rotation → Reject
    @Test
    fun offerWithoutTranscriptRejects() {
        val gate = VoiceCallRequest(RingBuffer(10))
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "打开微信"))
    }

    // Rule ⑤ Positive example: Match → Accept (the user’s entire sentence, non-normalized result)
    @Test
    fun matchingUtteranceAcceptsWithOriginalTranscript() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("Open WeChat, please")
        assertEquals(
            VoiceCallDecision.Accept("Open WeChat, please"),
            gate.offer("c1", "open wechat please"),
        )
    }

    // Rule ③ Positive example: punctuation/blank/case normalization can pass as substrings of each other (CJK punctuation also counts)
    @Test
    fun punctuationWhitespaceAndCaseAreNormalized() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("你好,世界!")
        assertEquals(VoiceCallDecision.Accept("你好,世界!"), gate.offer("c1", "你好 世界"))
    }

    // Rule ③ Positive example: One-way inclusion, equal length is not required - utterance is a transcribed fragment, and the complete original words of the user are executed.
    @Test
    fun partialOverlapAccepts() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("帮我打开微信好吗")
        assertEquals(VoiceCallDecision.Accept("帮我打开微信好吗"), gate.offer("c1", "打开微信"))
    }

    // Rule ⑤: The model cannot change the user's meaning even if it only extracts fragments - negative words will not be removed, and the whole sentence will always be handed over to the background.
    @Test
    fun aFragmentCannotDropANegation() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("千万别帮我给他转账")
        assertEquals(VoiceCallDecision.Accept("千万别帮我给他转账"), gate.offer("c1", "帮我给他转账"))
        assertEquals("千万别帮我给他转账", gate.said("千万别帮我给他转账"))
        assertNull(gate.said("帮我给他转账"))
    }

    // Rule 3 Counterexample: utterance is longer than the current round of rewriting - the model adds words that the user did not say → Reject and does not consume the rewriting
    @Test
    fun utteranceLongerThanTranscriptRejectsAndKeepsTranscript() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("打开微信")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "打开微信再发个红包"))
        assertEquals(VoiceCallDecision.Accept("打开微信"), gate.offer("c2", "打开微信"))
    }

    // Rule 3 Counterexample: does not match → Reject and does not consume the transliteration. Subsequent matching offer can still use this transliteration
    @Test
    fun mismatchedUtteranceRejectsAndKeepsTranscript() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("打开微信")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "打开支付宝"))
        assertEquals(VoiceCallDecision.Accept("打开微信"), gate.offer("c2", "打开微信"))
    }

    // Rule ②: offer callId that has passed offer is invalid - even if it was rejected last time and the transcription matches this time, the replay will still be Reject
    @Test
    fun seenCallIdRejectsEvenWithMatchingTranscript() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("打开微信")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "打开支付宝"))
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "打开微信"))
        // Rejected replays do not consume transcription, and new callId can still pass normally.
        assertEquals(VoiceCallDecision.Accept("打开微信"), gate.offer("c2", "打开微信"))
    }

    // Rule ② Cross-round: callId accepted in the previous round, replayed after the new round of transfer registration will still be Reject
    @Test
    fun replayedCallIdAcrossTurnsRejects() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("打开微信")
        assertEquals(VoiceCallDecision.Accept("打开微信"), gate.offer("c1", "打开微信"))
        gate.onUserTranscript("打开支付宝")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "打开支付宝"))
        assertEquals(VoiceCallDecision.Accept("打开支付宝"), gate.offer("c2", "打开支付宝"))
    }

    // Rule ⑤: One sentence can do several things - the same round of rewriting will not be released and consumed, and each call will bring its own original sentence.
    @Test
    fun oneUtteranceAuthorizesSeveralCalls() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("帮我订晚饭,再叫个车")
        // Each item is accompanied by a complete sentence (the user's original words). Which item should be handled and which part is explained by the title and remarks at the front desk
        assertEquals(VoiceCallDecision.Accept("帮我订晚饭,再叫个车"), gate.offer("c1", "帮我订晚饭"))
        assertEquals(VoiceCallDecision.Accept("帮我订晚饭,再叫个车"), gate.offer("c2", "再叫个车"))
        assertEquals("帮我订晚饭,再叫个车", gate.said("帮我订晚饭,再叫个车"))
        // If the user has not said anything, it will still be rejected in the same round.
        assertEquals(VoiceCallDecision.Reject, gate.offer("c3", "顺便转账"))
    }

    // Rule ⑤: If the user speaks in the next round, the previous round of writing will be discarded.
    @Test
    fun nextUserTurnExpiresTheTranscript() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("打开微信")
        assertEquals(VoiceCallDecision.Accept("打开微信"), gate.offer("c1", "打开微信"))
        gate.onUserTurnStart()
        assertEquals(VoiceCallDecision.Reject, gate.offer("c2", "打开微信"))
    }

    // onUserTranscript Overwrite in each round, leaving only the latest: old transcription can no longer be used to pass verification
    @Test
    fun newerTranscriptOverwritesOlder() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("你好")
        gate.onUserTranscript("打开微信")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "你好"))
        assertEquals(VoiceCallDecision.Accept("打开微信"), gate.offer("c2", "打开微信"))
    }

    // Rule ④ Counterexample: utterance is a substring of the assistant content in the echo window → Reject (the punctuation difference is still considered an echo after normalization)
    @Test
    fun utteranceInsideEchoWindowRejects() {
        val window = RingBuffer<String>(20)
        val gate = VoiceCallRequest(window)
        window.append("好的,马上帮你打开微信")
        // The assistant's broadcast is treated as user transcribed backflow by the server VAD, and the model is adjusted as it is mika_request
        gate.onUserTranscript("马上帮你打开微信")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "马上帮你打开微信"))
    }

    // Rule ④ Positive example: The echo only covers a small part of the sentence → does not count as an echo (the user himself went on to say something else)
    @Test
    fun echoCoveringOnlyPartOfTheTurnDoesNotBlock() {
        val window = RingBuffer<String>(10)
        val gate = VoiceCallRequest(window)
        window.append("你好")
        gate.onUserTranscript("你好世界")
        assertEquals(VoiceCallDecision.Accept("你好世界"), gate.offer("c1", "你好世界"))
    }

    // Rule ④ Positive example: There are options in the question just read, the user chooses an answer → does not count as an echo
    @Test
    fun answeringWithAnOptionFromTheSpokenQuestionPasses() {
        val window = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(window)
        window.append("订日料那件,在问你:七点还是八点?")
        gate.onUserTranscript("七点吧")
        assertEquals(VoiceCallDecision.Accept("七点吧"), gate.offer("c1", "七点"))
        gate.onUserTranscript("七点")
        assertEquals(VoiceCallDecision.Accept("七点"), gate.offer("c2", "七点"))
    }

    // Rule ④ Counterexample: The entire sentence is almost the same as what was just said (the broadcast is replayed and the user transcribed it) → Reject, even if it is just a paragraph
    @Test
    fun aTurnMostlyMadeOfEchoRejectsEvenForAFragment() {
        val window = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(window)
        window.append("好的,马上帮你打开微信")
        gate.onUserTranscript("马上帮你打开微信吧")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "打开微信"))
    }

    // Rule ④ Positive example: The echo window has irrelevant content, utterance matches the transliteration and is not within the window → Accept
    @Test
    fun unrelatedEchoWindowContentDoesNotBlock() {
        val window = RingBuffer<String>(20)
        val gate = VoiceCallRequest(window)
        window.append("今天天气真不错")
        gate.onUserTranscript("打开微信")
        assertEquals(VoiceCallDecision.Accept("打开微信"), gate.offer("c1", "打开微信"))
    }

    // Echo window annular boundary: the content that happens to fill the capacity is still fully involved in the echo determination
    @Test
    fun echoWindowKeepsFullCapacityContent() {
        val window = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(window)
        window.append("甲".repeat(ECHO_WINDOW_CAPACITY_CHARS))
        gate.onUserTranscript("甲甲甲甲")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "甲甲甲甲"))
    }

    // Echo window 500-word circular boundary: if the capacity is exceeded, the oldest items will be discarded one by one. The discarded content will no longer be echoed, and the remaining content will still be judged.
    @Test
    fun echoWindowEvictsOldestEntryBeyondCapacity() {
        val window = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(window)
        window.append("甲".repeat(ECHO_WINDOW_CAPACITY_CHARS))
        window.append("乙乙乙乙")
        assertEquals(listOf("乙乙乙乙"), window.snapshot())
        gate.onUserTranscript("甲甲甲甲")
        assertEquals(VoiceCallDecision.Accept("甲甲甲甲"), gate.offer("c1", "甲甲甲甲"))
        gate.onUserTranscript("乙乙乙乙")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c2", "乙乙乙乙"))
    }

    // Echo window ring boundary: a single item exceeds the capacity and only the most recent content at the end is retained
    @Test
    fun oversizedEntryKeepsOnlyTail() {
        val window = RingBuffer<String>(ECHO_WINDOW_CAPACITY_CHARS)
        val gate = VoiceCallRequest(window)
        window.append("丙".repeat(100) + "丁".repeat(ECHO_WINDOW_CAPACITY_CHARS))
        assertEquals(listOf("丁".repeat(ECHO_WINDOW_CAPACITY_CHARS)), window.snapshot())
        gate.onUserTranscript("丙丙")
        assertEquals(VoiceCallDecision.Accept("丙丙"), gate.offer("c1", "丙丙"))
        gate.onUserTranscript("丁丁丁丁")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c2", "丁丁丁丁"))
    }

    // Reinforcement: utterance (pure punctuation) that is empty after normalization would rather refuse to be executed - the empty string is a substring of any string and cannot be released
    @Test
    fun emptyNormalizedUtteranceRejects() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("……")
        assertEquals(VoiceCallDecision.Reject, gate.offer("c1", "……"))
    }

    // Cancel only recognizes the most recently released sentence: after the user says another sentence, the previous sentence cannot be used to stop the task.
    @Test
    fun cancelOnlyTakesTheLatestAcceptedWords() {
        val gate = VoiceCallRequest(RingBuffer(10))
        gate.onUserTranscript("别订了")
        assertEquals(VoiceCallDecision.Accept("别订了"), gate.offer("c1", "别订了"))
        assertEquals("别订了", gate.saidNow("别订了"))
        gate.onUserTurnStart()
        gate.onUserTranscript("明天天气怎么样")
        assertEquals(VoiceCallDecision.Accept("明天天气怎么样"), gate.offer("c2", "天气"))
        assertEquals("别订了", gate.said("别订了"))
        assertNull(gate.saidNow("别订了"))
    }
}
