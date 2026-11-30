package com.hmx.assistant.core.trigger

import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

/** Duplicate methods common to manual editors and model editors. */
enum class PlanRepeat { Once, Interval, Daily, Weekly }

enum class PlanExecutionWindow { Anytime, DeepSeekOffPeak, Custom }

enum class PlanValidation {
    MissingContent,
    ContentTooLong,
    ConditionTooLong,
    ReminderWithCondition,
    InvalidFirstTime,
    TimeNotFuture,
    InvalidInterval,
    InvalidClock,
    InvalidZone,
    InvalidWeekdays,
    InvalidCooldown,
    InvalidExecutionWindow,
    InvalidCallNumber,
}

private val CALL_NUMBER_SEPARATORS = Regex("[ ().-]")
private val CALL_NUMBER = Regex("\\+?[0-9]{7,15}")

/** The standard way of writing a pre-authorization number: after removing spaces, brackets, dots and dashes, it is a 7-15 digit number (can have a leading +); if it is not a number, it is null. */
fun normalizedCallNumber(value: String): String? =
    value.trim().replace(CALL_NUMBER_SEPARATORS, "").takeIf(CALL_NUMBER::matches)

class PlanValidationException(val reason: PlanValidation) : IllegalArgumentException(reason.name)

/** The original input on the page is concentrated here, and the preview and final save must follow the same conversion rules. */
data class PlanDraft(
    val content: String,
    val reminder: Boolean = false,
    val condition: String = "",
    val repeat: PlanRepeat = PlanRepeat.Once,
    val firstAt: String,
    val intervalMinutes: String = "60",
    val clock: String = "09:00",
    val zone: String,
    val executionZone: String = zone,
    val weekdays: Set<Int> = emptySet(),
    val whenIdle: Boolean = false,
    val enabled: Boolean = true,
    val notifyWhen: ConditionNotify = ConditionNotify.BecomesMet,
    val cooldownMinutes: String = "",
    val executionWindow: PlanExecutionWindow = PlanExecutionWindow.Anytime,
    val windowStart: String = "22:00",
    val windowEnd: String = "02:00",
    val preauthorizedCallNumber: String = "",
)

private val EDIT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
    .withResolverStyle(ResolverStyle.STRICT)

fun formatPlanEditorTime(atMs: Long, zone: String): String =
    EDIT_TIME.format(Instant.ofEpochMilli(atMs).atZone(ZoneId.of(zone)))

fun formatPlanEditorTime(at: LocalDateTime): String = EDIT_TIME.format(at)

/** The "first execution" in the edit box is converted to the local date and time; the ISO time written by the model is also recognized and cannot be parsed and returns null. */
fun parsePlanEditorTime(text: String, zone: String): LocalDateTime? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    val zoneId = runCatching { ZoneId.of(zone.trim()) }.getOrNull() ?: return null
    runCatching { Instant.parse(trimmed) }.getOrNull()?.let { return it.atZone(zoneId).toLocalDateTime() }
    return runCatching { LocalDateTime.parse(trimmed, EDIT_TIME) }.getOrNull()
}

private val PLAN_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

/** The local time in the edit box; as long as there is an incorrect entry, null will be returned, and the page will continue to allow the user to change the original text. */
fun planClockEntries(text: String): List<LocalTime>? = runCatching {
    normalizedCalendarTimes(text.split(',', '，', '、', ';', '；', '،', '\n')).map(LocalTime::parse)
}.getOrNull()

fun formatPlanClock(time: LocalTime): String = PLAN_CLOCK.format(time)

/** The time selector is written back to the edit box: zero padding, deduplication, sorting, and the hour rules when saving are consistent. */
fun normalizedClockText(times: List<LocalTime>): String =
    times.map(::formatPlanClock).distinct().sorted().joinToString(", ")

fun newPlanDraft(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): PlanDraft {
    val first = Instant.ofEpochMilli(nowMs).atZone(zone).plusHours(1).withSecond(0).withNano(0)
    return PlanDraft(
        content = "",
        firstAt = EDIT_TIME.format(first),
        zone = zone.id,
        weekdays = setOf(first.dayOfWeek.value),
    )
}

fun TriggerDefinition.toPlanDraft(): PlanDraft {
    val executionWindow = when {
        reminderText != null || executionWindows.isEmpty() -> PlanExecutionWindow.Anytime
        executionWindowZone == DEEPSEEK_OFF_PEAK_ZONE && executionWindows == DEEPSEEK_OFF_PEAK_WINDOWS -> PlanExecutionWindow.DeepSeekOffPeak
        else -> PlanExecutionWindow.Custom
    }
    val zone = calendarZone ?: executionWindowZone.takeIf { executionWindow == PlanExecutionWindow.Custom }
        ?: ZoneId.systemDefault().id
    val custom = executionWindows.firstOrNull().takeIf { executionWindow == PlanExecutionWindow.Custom }
    return PlanDraft(
        content = reminderText ?: goal,
        reminder = reminderText != null,
        condition = conditionGoal.orEmpty(),
        repeat = when {
            calendarTime != null && calendarDays.isEmpty() -> PlanRepeat.Daily
            calendarTime != null -> PlanRepeat.Weekly
            intervalMs != null -> PlanRepeat.Interval
            else -> PlanRepeat.Once
        },
        firstAt = formatPlanEditorTime(nextAtMs, zone),
        intervalMinutes = intervalMs?.let { (it / 60_000).toString() } ?: "60",
        clock = calendarClocks().takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "09:00",
        zone = zone,
        executionZone = executionWindowZone.takeIf { executionWindow == PlanExecutionWindow.Custom } ?: zone,
        weekdays = calendarDays.toSet(),
        whenIdle = idleOnly,
        enabled = enabled,
        notifyWhen = notifyWhen,
        cooldownMinutes = cooldownMs?.let { (it / 60_000).toString() }.orEmpty(),
        executionWindow = executionWindow,
        windowStart = custom?.let { formatExecutionWindowMinute(it.startMinute) } ?: "22:00",
        windowEnd = custom?.let { formatExecutionWindowMinute(it.endMinute) } ?: "02:00",
        preauthorizedCallNumber = preauthorizedCallNumber.orEmpty(),
    )
}

fun TriggerDefinition.toCopyPlanDraft(nowMs: Long): PlanDraft {
    val draft = toPlanDraft()
    val firstAt = when {
        draft.repeat == PlanRepeat.Daily || draft.repeat == PlanRepeat.Weekly -> draft.firstAt
        nextAtMs > nowMs -> copyFirstAt(nextAtMs, draft.zone)
        intervalMs != null -> copyFirstAt(upcoming(this, nowMs + 1, 1).single(), draft.zone)
        else -> newPlanDraft(nowMs, ZoneId.of(draft.zone)).firstAt
    }
    return draft.copy(firstAt = firstAt, enabled = false)
}

/**
 * When copying, "first execution" uses the local time format on the page; schedules with seconds are rounded up to the next minute.
 * In order to avoid truncating seconds and falling before the current time, it will be judged as "time is not in the future" when saving.
 */
private fun copyFirstAt(atMs: Long, zone: String): String {
    val time = Instant.ofEpochMilli(atMs).atZone(ZoneId.of(zone))
    val rounded = if (time.second == 0 && time.nano == 0) atMs
        else time.withSecond(0).withNano(0).plusMinutes(1).toInstant().toEpochMilli()
    return formatPlanEditorTime(rounded, zone)
}

/**
 * Turn the form into a durable plan. When editing, only replace the fields responsible for the form, retaining ID, dialogue and execution ledgers;
 * After the conditional semantics are changed, the old value cannot continue to be used as the comparison baseline for the new condition.
 */
fun editedTrigger(
    draft: PlanDraft,
    original: TriggerDefinition?,
    newId: String,
    newThreadId: String,
    nowMs: Long,
    source: TriggerSource = TriggerSource.User,
): TriggerDefinition {
    val content = draft.content.trim()
    if (content.isEmpty()) invalid(PlanValidation.MissingContent)
    if (content.length > if (draft.reminder) 2_000 else 4_000) invalid(PlanValidation.ContentTooLong)
    val condition = draft.condition.trim().ifEmpty { null }
    if ((condition?.length ?: 0) > 2_000) invalid(PlanValidation.ConditionTooLong)
    if (draft.reminder && condition != null) invalid(PlanValidation.ReminderWithCondition)
    val zone = try { ZoneId.of(draft.zone.trim()) } catch (e: Exception) {
        invalid(PlanValidation.InvalidZone)
    }
    val execution = when {
        draft.reminder || draft.executionWindow == PlanExecutionWindow.Anytime -> null
        draft.executionWindow == PlanExecutionWindow.DeepSeekOffPeak ->
            DEEPSEEK_OFF_PEAK_ZONE to DEEPSEEK_OFF_PEAK_WINDOWS
        else -> try {
            ZoneId.of(draft.executionZone.trim()).id to listOf(customExecutionWindow(draft.windowStart, draft.windowEnd))
        } catch (e: Exception) {
            invalid(PlanValidation.InvalidExecutionWindow)
        }
    }
    val nextAt: Long
    var intervalMs: Long? = null
    var calendarTime: String? = null
    var calendarTimes: List<String> = emptyList()
    var calendarZone: String? = null
    var calendarDays: List<Int> = emptyList()
    when (draft.repeat) {
        PlanRepeat.Once, PlanRepeat.Interval -> {
            val firstAt = draft.firstAt.trim()
            // The form only displays to the minute; retains the originally planned seconds and milliseconds if the local time and time zone are not modified.
            val originalTime = original?.takeIf {
                it.calendarTime == null && zone.id == it.toPlanDraft().zone &&
                    firstAt == formatPlanEditorTime(it.nextAtMs, zone.id)
            }?.nextAtMs
            nextAt = originalTime ?: try {
                // The model inherits the ISO time to preserve seconds and offsets; the page continues to use the local yyyy-MM-dd HH:mm.
                runCatching { Instant.parse(firstAt).toEpochMilli() }.getOrElse {
                    LocalDateTime.parse(firstAt, EDIT_TIME).atZone(zone).toInstant().toEpochMilli()
                }
            } catch (e: Exception) {
                invalid(PlanValidation.InvalidFirstTime)
            }
            if (draft.repeat == PlanRepeat.Interval) {
                val minutes = draft.intervalMinutes.trim().toLongOrNull()
                if (minutes == null || minutes !in 1..525_600) invalid(PlanValidation.InvalidInterval)
                intervalMs = minutes * 60_000
            }
            val unchangedTime = original != null && original.calendarTime == null &&
                original.nextAtMs == nextAt && original.intervalMs == intervalMs &&
                (!draft.enabled || original.enabled)
            if (nextAt <= nowMs && !unchangedTime) invalid(PlanValidation.TimeNotFuture)
        }
        PlanRepeat.Daily, PlanRepeat.Weekly -> {
            val days = if (draft.repeat == PlanRepeat.Weekly) draft.weekdays.sorted() else emptyList()
            if (draft.repeat == PlanRepeat.Weekly && (days.isEmpty() || days.any { it !in 1..7 })) {
                invalid(PlanValidation.InvalidWeekdays)
            }
            val clocks = try {
                normalizedCalendarTimes(draft.clock.split(',', '，', '、', ';', '；', '،', '\n'))
            } catch (e: Exception) {
                invalid(PlanValidation.InvalidClock)
            }
            nextAt = nextCalendarAt(clocks, zone.id, days, nowMs)
            calendarTime = clocks.first()
            calendarTimes = clocks.takeIf { it.size > 1 }.orEmpty()
            calendarZone = zone.id
            calendarDays = days
        }
    }
    val cooldownMs = if (condition != null && draft.cooldownMinutes.isNotBlank()) {
        val minutes = draft.cooldownMinutes.trim().toLongOrNull()
        if (minutes == null || minutes !in 1..525_600) invalid(PlanValidation.InvalidCooldown)
        minutes * 60_000
    } else null
    val reminderText = content.takeIf { draft.reminder }
    val preauthorizedCallNumber = if (draft.reminder) null else draft.preauthorizedCallNumber.trim().ifEmpty { null }
        ?.let { normalizedCallNumber(it) ?: invalid(PlanValidation.InvalidCallNumber) }
    val base = original ?: TriggerDefinition(newId, newThreadId, content, nextAt, source = source)
    val updated = base.copy(
        goal = content,
        nextAtMs = nextAt,
        intervalMs = intervalMs,
        conditionGoal = condition,
        enabled = draft.enabled,
        idleOnly = draft.whenIdle,
        reminderText = reminderText,
        calendarTime = calendarTime,
        calendarZone = calendarZone,
        calendarDays = calendarDays,
        calendarTimes = calendarTimes,
        notifyWhen = draft.notifyWhen,
        cooldownMs = cooldownMs,
        executionWindowZone = execution?.first,
        executionWindows = execution?.second.orEmpty(),
        preauthorizedCallNumber = preauthorizedCallNumber,
    )
    return if (original == null) updated else updated.withConditionHistoryFrom(original)
}

private fun invalid(reason: PlanValidation): Nothing = throw PlanValidationException(reason)
