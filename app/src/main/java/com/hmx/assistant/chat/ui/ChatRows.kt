package com.hmx.assistant.chat.ui

import com.hmx.assistant.cap.phone.setup.PhoneSetupPrompt
import com.hmx.assistant.cap.web.KeptPage
import com.hmx.assistant.task.SteerNote
import com.hmx.assistant.task.SteerState

/**
 * Which round does the "Go to Setup" line follow: The one that matches the running number follows that round; the one that doesn't match (the number has not yet been synchronized into the dialogue, or it has not been opened that time)
 * Running record) returns -1 and still hangs at the end. If it does not return to the current dialogue, is not triggered, or has no rounds to hang up, it returns null and is not displayed.
 */
internal fun phoneSetupRow(need: PhoneSetupPrompt.Need?, conversationId: String?, exchanges: List<Exchange>): Int? {
    if (need == null || exchanges.isEmpty()) return null
    if (need.conversationId != null && need.conversationId != conversationId) return null
    val match = need.runId?.let { rid -> exchanges.indexOfFirst { it.runId == rid } } ?: -1
    return if (match >= 0) match else -1
}

/**
 * The current UI state will generate lines key, in the order LazyColumn. This one is used for automatically scrolling to the end and "jumping to a certain round of messages".
 * No more counting each one again. The conditions correspond to ChatScreen.exchange and its associated lines one-to-one; the final status line occupies one LazyList item even if there is no visible content for the time being.
 */
internal fun chatItemKeys(
    exchanges: List<Exchange>,
    kept: KeptPage?,
    phoneSetupRow: Int?,
    hasBlocked: Boolean,
    calls: CallMarks = CallMarks.None,
    needs: List<String> = emptyList(),
): List<String> = buildList {
    if (exchanges.isEmpty() && !hasBlocked && calls.isEmpty()) add("empty")
    exchanges.forEachIndexed { index, ex ->
        calls.before(index).forEach { add(it.key) }
        if (timeMarkAt(exchanges, index, calls) != null) add(timeMarkKey(index))
        // One line in the front desk: user bubbles, words in the front desk (it also occupies one line when there are no words)
        if (ex.deskReply != null) {
            if (ex.goal.isNotEmpty()) add("u$index")
            add("r$index")
            return@forEachIndexed
        }
        if (ex.goal.isNotEmpty()) add("u$index")
        val active = ex.status.isActive()
        val answering = ex.status == ExchangeStatus.Working && !ex.draft.isNullOrBlank()
        val showSteps = active && !answering
        // When you are not running a step (finished, or writing a summary), interrupt and harvest the small words immediately below the user message.
        if (!showSteps) {
            ex.steers.filterNot { it.state == SteerState.Withdrawn }.forEach { note -> add("m$index-${note.id}") }
        }
        if (showSteps) add("s$index")
        if (!ex.draft.isNullOrBlank()) add("d$index")
        add("r$index")
        if (KeptRow.of(ex, kept) != null) add("k$index")
        if (ex.files.isNotEmpty()) add("f$index")
        if (ex.runId != null && (ex.memoryNotes.isNotEmpty() || ex.skillNotes.isNotEmpty())) add("m$index")
        if (phoneSetupRow == index) add("ps$index")
    }
    calls.tail.forEach { add(it.key) }
    needs.forEach { add(needCardKey(it)) }
    if (phoneSetupRow == -1 && exchanges.isNotEmpty()) add("phone-setup")
    if (hasBlocked) add("blocked")
}

/**
 * How many lines will the current UI state generate in LazyColumn. Automatically scrolling to the end must use this current state to calculate the target, and cannot read the previous frame.
 * A side effect after LazyListLayoutInfo.totalItemsCount: is sent may be executed before the new row count, leaving the new round outside the viewport.
 */
internal fun chatItemCount(
    exchanges: List<Exchange>,
    kept: KeptPage?,
    phoneSetupRow: Int?,
    hasBlocked: Boolean,
    calls: CallMarks = CallMarks.None,
    needs: List<String> = emptyList(),
): Int = chatItemKeys(exchanges, kept, phoneSetupRow, hasBlocked, calls, needs).size

/** When the task [taskId] sent by the front desk is for you to handle, the line of the question card at the end of the dialogue is key. */
internal fun needCardKey(taskId: String) = "need-$taskId"

/** If two adjacent rounds are separated by more than this long, draw a line of time in the middle. */
internal const val TIME_MARK_GAP_MS = 5 * 60_000L

/** key for the row above [index] in round [index]. */
internal fun timeMarkKey(index: Int) = "t$index"

/** The time of this round: the time when the recovered rotation was saved, and the time when the new use started this time; none of them are null. */
internal val Exchange.timeMs: Long? get() = atMs ?: startedAt.takeIf { it > 0L }

/**
 * The time in the row above [index] in the first round: draw when there is time in the first round, and then draw when [TIME_MARK_GAP_MS] is more than [TIME_MARK_GAP_MS] away from the previous round with time;
 * When this round is immediately preceded by a call line (the call line carries its own time), or there is no time in this round, it is null.
 */
internal fun timeMarkAt(exchanges: List<Exchange>, index: Int, calls: CallMarks): Long? {
    if (calls.before(index).isNotEmpty()) return null
    val at = exchanges.getOrNull(index)?.timeMs ?: return null
    val previous = (index - 1 downTo 0).firstNotNullOfOrNull { exchanges[it].timeMs }
    return at.takeIf { previous == null || at - previous > TIME_MARK_GAP_MS }
}

/** The target message is key in [chatItemKeys]; null is returned when the round or message is no longer available. */
internal fun chatTargetKey(exchanges: List<Exchange>, target: ChatTarget): String? {
    if (target is ChatTarget.Call) return callStartKey(target.callId)
    val turn = target.turnIndex
    val ex = exchanges.getOrNull(turn) ?: return null
    return when (target) {
        is ChatTarget.Message -> {
            val note = target.steerIndex?.let { visibleSteer(ex, it) }
            val showSteps = ex.status.isActive() && !(ex.status == ExchangeStatus.Working && !ex.draft.isNullOrBlank())
            // Interjection is a step in the steps when working (no independent line). There is an independent line to jump to after collecting the fine print (end/write summary)
            if (target.steerIndex != null && note != null && !showSteps) "m$turn-${note.id}" else turnStartKey(turn, ex)
        }
        is ChatTarget.Reply -> turnStartKey(turn, ex)
        is ChatTarget.Files -> if (ex.files.isNotEmpty()) "f$turn" else turnStartKey(turn, ex)
        is ChatTarget.Status -> "r$turn"
        is ChatTarget.Call -> callStartKey(target.callId)
    }
}

/** The withdrawn interruption will not be displayed on the chat page and will be skipped when searching by location. */
private fun visibleSteer(ex: Exchange, index: Int): SteerNote? =
    ex.steers.filterNot { it.state == SteerState.Withdrawn }.getOrNull(index)

/** At the beginning of this round: if there is a user bubble, jump to the bubble, otherwise return to the result card. */
private fun turnStartKey(turnIndex: Int, ex: Exchange): String =
    if (ex.goal.isNotEmpty()) "u$turnIndex" else "r$turnIndex"

private val ChatTarget.turnIndex: Int
    get() = when (this) {
        is ChatTarget.Message -> this.turnIndex
        is ChatTarget.Reply -> this.turnIndex
        is ChatTarget.Files -> this.turnIndex
        is ChatTarget.Status -> this.turnIndex
        is ChatTarget.Call -> -1
    }
