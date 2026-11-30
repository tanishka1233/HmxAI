package com.hmx.assistant.voicecall

import com.hmx.assistant.core.frontdesk.DeskWords

/** Echo window capacity: Only the most recent words spoken by the assistant are retained, and earlier content will no longer participate in echo determination. */
const val ECHO_WINDOW_CAPACITY_CHARS = 500

/**
 * Voice request execution security gate: The user's original words (words) when the model is transferred to the front-end tool during the call must pass these five rules before execution is allowed.
 * It is better to refuse execution than to execute it by mistake.
 *
 * ① No current turn writing → Reject;② callId Seen (including cross-turn replay) → Reject;③ utterance After normalization, it is not current turn writing
 * substring → Reject - One-way inclusion: the model can only extract the fragments said by the user, and cannot add words that the user did not say;
 * ④ When the entire sentence is transcribed, most of it is what the assistant just said in the echo window (the broadcast is re-translated by the user) → Reject. Judgment will be based on the entire sentence, not fragments extracted from the model:
 * The user chooses an answer from the question just read ("Seven o'clock or eight o'clock?" → "Seven o'clock") does not count as an echo; a sentence that is too short (less than
 * [ECHO_MIN_CHARS] words) cannot tell whether it is an echo or a short answer, and it does not count;
 * ⑤ Pass → Accept (the user’s entire sentence). What is handed over to the backend is always the entire sentence - the model extracts fragments only for verification. Removing negative words and conditions cannot change the user's meaning.
 * One sentence can do several things: release without consumption, transliteration, each call in the same round contains the entire sentence, and which part of each item is handled is explained by the title and remarks at the front desk;
 * When the user speaks in the next round ([onUserTurnStart]) or registers a new transcription, the previous round of transcription will be invalidated.
 *
 * It is also the original sentence verification of this call to the front-end executor ([DeskWords]): when passing the gate, words has been changed into a whole sentence, and it is checked again during execution and it has been released.
 *
 * @param echoWindow The assistant has said that the content of the ring buffer is [ECHO_WINDOW_CAPACITY_CHARS] words.
 */
class VoiceCallRequest(
    private val echoWindow: RingBuffer<String> = RingBuffer(ECHO_WINDOW_CAPACITY_CHARS),
) : DeskWords {
    /** offer passed callId will be immediately invalidated: even if it is rejected at the time, subsequent replays with the same callId will be Reject. */
    private val seenCallIds = mutableSetOf<String>()

    /** When the user transcribes in the current round, only the latest one will be retained; it will be invalidated when the user opens the next round. */
    private var currentTranscript: String? = null

    /** The original words that have been released recently (the transliteration of the gate, the words typed by the user) will be checked accordingly when the front desk executes the tool; only the most recent [ACCEPTED_KEPT] entries will be retained. */
    private val accepted = ArrayDeque<String>()

    /** This sentence is the original sentence of the user who has been released recently and is returned as it is (the sentence is complete when it passes the gate). */
    @Synchronized
    override fun said(fragment: String): String? = fragment.takeIf { it in accepted }

    /** Cancel only recognizes the most recently released sentence: what the user said now, not earlier. */
    @Synchronized
    override fun saidNow(fragment: String): String? = fragment.takeIf { it == accepted.lastOrNull() }

    /** The typewritten text written by the user is a personal statement (the gate prevents model forgery), and is directly recorded as the original words that have been released. */
    @Synchronized
    fun acceptTyped(text: String) {
        remember(text)
    }

    private fun remember(text: String) {
        if (accepted.lastOrNull() == text) return
        accepted.addLast(text)
        while (accepted.size > ACCEPTED_KEPT) accepted.removeFirst()
    }

    /** The user spoke again: the previous round of transcription could no longer authorize any calls. */
    @Synchronized
    fun onUserTurnStart() {
        currentTranscript = null
    }

    /** Register the user transcriptions of final+complete in the current round; the new round overwrites the old transcriptions. */
    @Synchronized
    fun onUserTranscript(text: String) {
        currentTranscript = text
    }

    @Synchronized
    fun offer(callId: String, utterance: String): VoiceCallDecision {
        if (!seenCallIds.add(callId)) return VoiceCallDecision.Reject
        val transcript = currentTranscript ?: return VoiceCallDecision.Reject
        val normalizedUtterance = normalizeForMatch(utterance)
        val normalizedTranscript = normalizeForMatch(transcript)
        // An empty string is a substring of any string. If it is empty after normalization, it will be rejected.
        if (normalizedUtterance.isEmpty() || normalizedTranscript.isEmpty()) {
            return VoiceCallDecision.Reject
        }
        // ③ One-way inclusion: utterance given by the model must fall into the current round of transcription; if it is longer than the transcription, it means that words that the user did not say are inserted.
        if (normalizedUtterance !in normalizedTranscript) {
            return VoiceCallDecision.Reject
        }
        val echo = normalizeForMatch(echoWindow.snapshot().joinToString(""))
        if (isMostlyEcho(normalizedTranscript, echo)) return VoiceCallDecision.Reject
        remember(transcript)
        return VoiceCallDecision.Accept(transcript)
    }

    private companion object {
        const val ACCEPTED_KEPT = 16
    }
}

sealed interface VoiceCallDecision {
    /** Release, carrying the original (unnormalized) full sentence transcription of the current user. */
    data class Accept(val text: String) : VoiceCallDecision

    data object Reject : VoiceCallDecision
}

/** Normalization: remove whitespace, remove punctuation, unify lowercase, leaving only letters and numbers (including CJK ideographic characters. */
private fun normalizeForMatch(text: String): String =
    text.lowercase().filter(Char::isLetterOrDigit)

/** A sentence with at least this many words (after normalization) can be judged as an echo. */
private const val ECHO_MIN_CHARS = 4

/** To the extent that the echo covers a sentence, this sentence is considered to be a broadcast echo. */
private const val ECHO_COVER_RATIO = 0.8

/** After normalization, the entire sentence [turn], and the longest common continuous content of the echo [echo] cover most of the sentence (and this paragraph is not too short). */
private fun isMostlyEcho(turn: String, echo: String): Boolean {
    if (turn.length < ECHO_MIN_CHARS || echo.isEmpty()) return false
    val covered = longestCommonRun(turn, echo)
    return covered >= ECHO_MIN_CHARS && covered >= turn.length * ECHO_COVER_RATIO
}

/** The length of the longest common continuous substring of two strings (dynamic programming with row rolling). */
private fun longestCommonRun(a: String, b: String): Int {
    var best = 0
    var previous = IntArray(b.length + 1)
    for (i in 1..a.length) {
        val row = IntArray(b.length + 1)
        for (j in 1..b.length) {
            if (a[i - 1] == b[j - 1]) {
                row[j] = previous[j - 1] + 1
                if (row[j] > best) best = row[j]
            }
        }
        previous = row
    }
    return best
}

/**
 * Ring buffer with capacity based on characters: append one by one, and discard the entire oldest one when the total number of characters exceeds [capacityChars];
 * If a single item exceeds the capacity, only the latest content at the end will be retained.
 */
class RingBuffer<T : CharSequence>(private val capacityChars: Int) {
    init {
        require(capacityChars > 0) { "capacityChars must be positive" }
    }

    private val entries = ArrayDeque<T>()
    private var totalChars = 0

    @Synchronized
    fun append(item: T) {
        if (item.isEmpty()) return
        if (item.length >= capacityChars) {
            @Suppress("UNCHECKED_CAST")
            val tail = item.subSequence(item.length - capacityChars, item.length) as T
            entries.clear()
            entries.addLast(tail)
            totalChars = tail.length
            return
        }
        entries.addLast(item)
        totalChars += item.length
        while (totalChars > capacityChars) {
            totalChars -= entries.removeFirst().length
        }
    }

    @Synchronized
    fun snapshot(): List<T> = entries.toList()
}
