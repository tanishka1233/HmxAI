package com.hmx.assistant.core.trigger

/** Schedule management for native users; host is responsible for persistence and rescheduling alarms. */
interface ScheduleAdmin {
    fun list(threadId: String): List<TriggerDefinition>
    fun setEnabled(threadId: String, id: String, enabled: Boolean): Boolean
    fun remove(threadId: String, id: String): Boolean
    fun reschedule(threadId: String, id: String, atMs: Long): Boolean
    fun runNow(threadId: String, id: String): Boolean
    /** Save the same plan after complete editing; the host checks the current ownership again and retains the latest execution ledger. */
    fun edit(threadId: String, id: String, change: (TriggerDefinition) -> TriggerDefinition): EditedSchedule? = null
}

data class EditedSchedule(val plan: TriggerDefinition, val scheduled: Scheduled)

/**
 * The situation after saving a scheduled task: [onTime] is false which means the system does not allow the alarm clock to be on time (it may not be on time or it may not wake up);
 * At this time [userNotified] asked whether the user was actually prompted to open it this time.
 */
data class Scheduled(val onTime: Boolean, val userNotified: Boolean = false)
