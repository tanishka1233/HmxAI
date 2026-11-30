package com.hmx.assistant.core.agent

import com.hmx.assistant.core.screen.user.UserScreenMessage

/**
 * Can one run be regarded as "completed" for learning: drafting of personal skills and App knowledge, recording of experience routes and success counting,
 * To transfer the trial skills and App knowledge to the formal level, this is the only question.
 *
 * Looking at the ending after handing in the answer ([OutcomeJudge]), without looking at the final verification: handing over the answer ([TaskState.Succeeded]), the ending is [RunOutcome.Done],
 * There is no return of values that have not matched after one time; if you check the passed ([TaskState.Succeeded.reviewed]), you must also verify the passed - you have run but failed and still blocked, if you have not run, you will not block.
 */
object LearnGate {
    fun done(end: TaskState, outcome: RunOutcome): Boolean =
        end is TaskState.Succeeded && outcome == RunOutcome.Done && end.unconfirmed.isEmpty() && !end.doubtful

    /**
     * Whether this run is recorded as an experience route: the route is open, completed ([done]), and has a run number (the route is taken from the placed event).
     * The goal is not to memorize the user's screen: the meaning is on the screen, and the route of the word memorization will not match next time.
     */
    fun shouldSaveRoute(routesOn: Boolean, end: TaskState, outcome: RunOutcome, runId: String?, goal: String): Boolean =
        routesOn && done(end, outcome) && runId != null && !UserScreenMessage.has(goal)
}
