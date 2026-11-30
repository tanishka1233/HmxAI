package com.hmx.assistant.core.learn.teach

/**
 * How to continue using the session on the hard disk after the process is restarted.
 *
 * Collection and pause cannot be continued after restarting, and are changed to stopped.
 * Conversations that are already being summarized but the draft has not been saved must be returned to the summary and sorted again: only the summary is allowed to write the draft and the reason for the failure.
 * If you stop at the summary, the demonstration will always be stuck in "Failed to write a draft." Even if the draft is written, it will not be displayed.
 */
object TeachRecovery {
    fun afterLoad(session: TeachSession): TeachSession = when {
        session.phase == TeachPhase.Recording || session.phase == TeachPhase.Paused ->
            session.copy(phase = TeachPhase.Interrupted)
        session.phase == TeachPhase.Reviewing && session.draftId == null ->
            session.copy(phase = TeachPhase.Drafting)
        else -> session
    }
}
