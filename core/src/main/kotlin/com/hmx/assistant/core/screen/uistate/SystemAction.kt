package com.hmx.assistant.core.screen.uistate

/**
 * System actions performed through the Android standard interface (intent): set alarm clocks and timers, open alarm clock lists, and open prefilled new schedules.
 * The clock and calendar App installed on the mobile phone take over; if there is no App, the time port reports [SystemActionResult.NOT_SUPPORTED], and the model returns to the operation interface.
 */
sealed interface SystemAction {
    /** [days] Days that repeat every week are written as java.util.Calendar (1 = Sunday... 7 = Saturday), empty = only rings once. */
    data class SetAlarm(val hour: Int, val minute: Int, val label: String? = null, val days: List<Int> = emptyList(), val vibrate: Boolean? = null) : SystemAction
    data class SetTimer(val seconds: Int, val label: String? = null) : SystemAction
    data object ShowAlarms : SystemAction
    /** The starting and ending time stamps are milliseconds; only the date is displayed when [allDay]. */
    data class AddCalendarEvent(
        val title: String, val beginMs: Long, val endMs: Long? = null, val allDay: Boolean = false,
        val location: String? = null, val description: String? = null,
    ) : SystemAction

    /** After handing it over to App, no interface (alarm clock, timer) is left; the rest opens the App page on the screen of MAX. */
    val silent: Boolean get() = this is SetAlarm || this is SetTimer
}

/**
 * The result of a system action. [result] fails due to [NOT_SUPPORTED](no App handles this action), app_in_use_by_user, launch_failed, etc.;
 * [handledBy] takes over the package name of App; [nextAlarmBefore] / [nextAlarmAfter] is the next alarm clock reported by the system before and after the action (millisecond timestamp, not null),
 * Cannot be read when [alarmReadable] is false; [showing]: After the action, the [handledBy] page opens on the screen of [handledBy] (it should have been set quietly, but App opened the interface).
 */
data class SystemActionResult(
    val result: ActionResult,
    val handledBy: String? = null,
    val nextAlarmBefore: Long? = null,
    val nextAlarmAfter: Long? = null,
    val alarmReadable: Boolean = false,
    val showing: Boolean = false,
    /** After the batch direct writing of schedules is successful, the calendar provider returns event addresses one by one. */
    val eventUris: List<String> = emptyList(),
) {
    companion object {
        const val NOT_SUPPORTED = "not_supported"
    }
}
