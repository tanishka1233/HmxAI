package com.hmx.assistant.chat.ui

import com.hmx.assistant.chat.ConversationCall

/**
 * The few lines of small light-colored text for the voice call on the chat page: The words spoken in the call are arranged in the conversation as usual, with one line before and after "Voice call · 9:41" and "Call ended · 3:12";
 * Calls without a single sentence occupies only one line "Voice call · 0:05 · No speaking", and the conversation is arranged according to the connection time.
 */
internal sealed interface CallMark {
    val call: ConversationCall
    /** The line before the first round of words spoken during the call; this line is also used when the person is still on the call, or has not spoken but has not hung up. */
    data class Start(override val call: ConversationCall) : CallMark
    /** The line after the last round mentioned in the call. */
    data class End(override val call: ConversationCall) : CallMark
    /** I didn't say anything after hanging up: just this line. */
    data class Silent(override val call: ConversationCall) : CallMark
}

/** This line is key in the list. Use [callStartKey] for the beginning line (and the silent line) to jump to it from the call record. */
internal val CallMark.key: String
    get() = when (this) {
        is CallMark.End -> "call-end-${call.id}"
        else -> callStartKey(call.id)
    }

internal fun callStartKey(callId: String) = "call-$callId"

/** The call line to be inserted before each round ([before] by round subscript), and the line after all rounds ([tail]). */
internal class CallMarks(private val before: Map<Int, List<CallMark>>, val tail: List<CallMark>) {
    fun before(index: Int): List<CallMark> = before[index].orEmpty()
    fun isEmpty() = before.isEmpty() && tail.isEmpty()

    companion object {
        val None = CallMarks(emptyMap(), emptyList())
    }
}

/**
 * Call rows are arranged according to the saved turns ([Exchange.callId], [Exchange.atMs] and call records.
 * - A call with rounds: start with the line before the first round and end with the line after the last round (if the call has not been hung yet, do not draw the end); even if the call record is lost, the beginning will still be drawn, and the first round will be taken at all times.
 * - A pass without a round: ranked in front of the first round saved after the connection; subsequent rounds not saved are ranked last.
 */
internal fun callMarks(exchanges: List<Exchange>, calls: List<ConversationCall>): CallMarks {
    if (calls.isEmpty() && exchanges.none { it.callId != null }) return CallMarks.None
    val byId = calls.associateBy { it.id }
    // (Place it in front of which round, sorting time, row); the subscript equal to the number of rounds is ranked last
    val placed = mutableListOf<Triple<Int, Long, CallMark>>()
    val segments = exchanges.withIndex().filter { it.value.callId != null }.groupBy { it.value.callId!! }
    segments.forEach { (id, rows) ->
        val first = rows.first().index
        val last = rows.last().index
        val call = byId[id] ?: ConversationCall(id, rows.first().value.atMs ?: 0L)
        placed += Triple(first, call.startMs, CallMark.Start(call))
        call.endMs?.let { placed += Triple(last + 1, it, CallMark.End(call)) }
    }
    calls.filter { it.id !in segments }.forEach { call ->
        val at = exchanges.indexOfFirst { ex -> ex.atMs.let { it == null || it > call.startMs } }.let { if (it < 0) exchanges.size else it }
        placed += Triple(at, call.startMs, if (call.endMs == null) CallMark.Start(call) else CallMark.Silent(call))
    }
    val sorted = placed.sortedWith(compareBy({ it.first }, { it.second }))
    val before = sorted.filter { it.first < exchanges.size }.groupBy({ it.first }, { it.third })
    return CallMarks(before, sorted.filter { it.first >= exchanges.size }.map { it.third })
}
