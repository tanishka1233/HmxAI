package com.hmx.assistant.core.run

/**
 * User manually "pause MAX" mark. The persistent part (App layer) is the only source of truth:
 * All entrances (scheduling, channels, tasks handed over by the computer, workflow, built-in assistant watchdog and automatic repair) only read it and do not save another copy.
 * Every time a new job is started, every asynchronous handover point is read again. Pause only blocks new work and automatically resumes. It does not unpair or delete existing data.
 */
fun interface PauseFlag {
    fun paused(): Boolean

    companion object {
        /** Where there is no pause (test, old caller) use: never pause. */
        val Never = PauseFlag { false }

        /** The machine code recorded by the work that was blocked during the pause: the reason for skipping the trigger period, the reason for the failure of the workflow attempt, and the reason for the rejection of the computer task. */
        const val REASON = "mika_paused"
        /** The computer (MCP, CLI interface) received instructions when it was paused: not started, not queued, and will be sent again after recovery. */
        const val REMOTE_MESSAGE = "MAX is paused on the phone, so it did not start or queue this request. Resume MAX on the phone, then send it again."
    }
}
