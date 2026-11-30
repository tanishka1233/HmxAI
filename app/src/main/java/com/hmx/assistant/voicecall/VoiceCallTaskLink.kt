package com.hmx.assistant.voicecall

import com.hmx.assistant.core.agent.Turn as ChatTurn
import com.hmx.assistant.core.frontdesk.DeskTaskPhase

/** When you click the task card on the call page, the "running process" of which task will be opened; if it cannot be displayed, it will return to the session that opened that task. */
object VoiceCallTaskLink {
    /**
     * [liveRun] is the current run of this task, and [savedTurns] is the round saved in its session.
     * The ones in the queue have not started running yet, so the last run is stored in the session and will not be used for impersonation; the ones in the queue only recognize the current run;
     * The last one is the one that was run (it has just finished but has not been taken down yet), otherwise it is the last recorded run in the session.
     */
    fun runFor(phase: DeskTaskPhase, liveRun: String?, savedTurns: () -> List<ChatTurn>): String? = when (phase) {
        DeskTaskPhase.Queued -> null
        DeskTaskPhase.Running, DeskTaskPhase.NeedsYou -> liveRun
        DeskTaskPhase.Done, DeskTaskPhase.Failed, DeskTaskPhase.Cancelled ->
            liveRun ?: savedTurns().lastOrNull { it.runId != null }?.runId
    }
}
