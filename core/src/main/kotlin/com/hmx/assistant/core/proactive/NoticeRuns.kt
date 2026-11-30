package com.hmx.assistant.core.proactive

import com.hmx.assistant.core.general.NOTICES_READ
import com.hmx.assistant.core.learn.memory.TaskMemory
import com.hmx.assistant.core.learn.memory.TaskMemoryRecorder
import com.hmx.assistant.core.run.record.RunEvent

/**
 * Whether the notification has been read in a run, and what is left in the cross-session summary if it has been read. Pure function.
 *
 * "Read" means that the original text of the notification has reached the hands of the model: notices_read was adjusted in this run, or there is a notification in this conversation to remind that round
 * ([com.hmx.assistant.core.agent.NoticeTurn], the original text of the reminder is above). It's just the part with "from notification" when starting work
 * Summarization ([ObservedContext]) does not count - in that case, almost every task in the non-conservative mode will count, and summary will be turned off.
 */
object NoticeRuns {
    /** [noticeTurnInContext]: There is a notification in this conversation to remind you of that round. */
    fun readNotices(events: List<RunEvent>, noticeTurnInContext: Boolean): Boolean =
        noticeTurnInContext || events.any { it is RunEvent.Activity && it.label == NOTICES_READ }

    /**
     * How should the cross-session summary of this run (the one written down by [TaskMemoryRecorder.record] be saved: For those who have read the notice, only the ending word will be left in the conclusion.
     * No words of answers or reasons are left - most of the answers describe the content of the notice, and the summary can be found in the tasks after that. At that time, it is no longer obvious that it comes from the notice.
     * The target (the user's own words) and the steps are retained: the step of reading the notification does not remember the object, nor does it produce the original text read.
     */
    fun summary(task: TaskMemory, events: List<RunEvent>, noticeTurnInContext: Boolean): TaskMemory =
        if (readNotices(events, noticeTurnInContext)) task.copy(conclusion = TaskMemoryRecorder.outcome(events)) else task
}
