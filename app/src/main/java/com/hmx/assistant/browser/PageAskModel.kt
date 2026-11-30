package com.hmx.assistant.browser

import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.task.TaskGate
import com.hmx.assistant.task.TaskService.Companion.isActive

/** What is at the bottom of the browser page at the moment: the usual input bar, a half-screen dialogue panel, and a small folded card. */
enum class PageAskMode { Bar, Panel, Card }

/**
 * Ask MAX on the browser page how to display that piece (pure logic). [state] is the status of the matter at this moment in the dialogue on this page (not null),
 * [open] means the panel is open (opened when the user asks, clicks on the small card, MAX wants you to reply; closed when the user closes it, or when you take action on the page).
 * - When the panel is open, it is the panel;
 * - Collect it, that thing is not over yet: a small card at the bottom (saying what it is doing at the moment); when you are working on the page and pause it, the card says "Paused", and the top one says "You are operating, MAX Paused·Continue";
 * - The rest (no tasks, completed and put away): the usual input bar.
 */
object PageAskModel {
    fun mode(state: TaskState?, open: Boolean): PageAskMode = when {
        open -> PageAskMode.Panel
        state != null && state.isActive() -> PageAskMode.Card
        else -> PageAskMode.Bar
    }

    /** You operate the page yourself, MAX is waiting for you to click "Continue". */
    fun pausedForUser(state: TaskState?): Boolean =
        state is TaskState.Held && state.reason.code == "paused" && state.reason.why == TaskGate.USER_ON_PAGE

    /** There is a light border around the page: MAX is working (not waiting for you, not paused). */
    fun glow(state: TaskState?): Boolean = state is TaskState.Running

    /** MAX Wants you to reply (answer, agree, take over, move a hand): The panel opens by itself when entering here from other states. */
    fun needsYou(state: TaskState?): Boolean = when (state) {
        is TaskState.WaitingInput, is TaskState.WaitingConfirmation, is TaskState.WaitingTakeover -> true
        is TaskState.Held -> state.reason.needsYou
        else -> false
    }

    /**
     * How does the panel change when the status changes from [before] to [after]: true opens, false closes, null does not move.
     * When you are on the page and paused, it is folded into a small card (get out of the way of the page); MAX is opened when you are asked to reply.
     */
    fun follow(before: TaskState?, after: TaskState?): Boolean? = when {
        pausedForUser(after) && !pausedForUser(before) -> false
        needsYou(after) && !needsYou(before) -> true
        else -> null
    }
}
