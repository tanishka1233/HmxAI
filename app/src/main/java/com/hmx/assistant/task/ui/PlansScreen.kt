package com.hmx.assistant.task.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.i18n.trPlural
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.hmx.assistant.chat.ConversationStore
import com.hmx.assistant.ui.components.MaxDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hmx.assistant.core.trigger.CONDITION_COOLDOWN
import com.hmx.assistant.core.run.PauseFlag
import com.hmx.assistant.core.trigger.CONDITION_NOT_MET
import com.hmx.assistant.core.trigger.CONDITION_PLAN_EDITED
import com.hmx.assistant.core.trigger.ConditionNotify
import com.hmx.assistant.core.trigger.TriggerDefinition
import com.hmx.assistant.core.trigger.TriggerSource
import com.hmx.assistant.core.trigger.TriggerSnapshot
import com.hmx.assistant.core.trigger.TriggerWindow
import com.hmx.assistant.core.trigger.TriggerWindowState
import com.hmx.assistant.core.trigger.canToggle
import com.hmx.assistant.core.trigger.toCopyPlanDraft
import com.hmx.assistant.core.trigger.upcoming
import com.hmx.assistant.task.ExactAlarmGuide
import com.hmx.assistant.task.TriggerRuntime
import com.hmx.assistant.ui.components.ActionSheet
import com.hmx.assistant.ui.components.BarIconButton
import com.hmx.assistant.ui.components.ButtonKind
import com.hmx.assistant.ui.components.ButtonSize
import com.hmx.assistant.ui.components.EmptyNote
import com.hmx.assistant.ui.components.FooterNote
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.GroupLabel
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.components.MaxButton
import com.hmx.assistant.ui.components.MaxSwitch
import com.hmx.assistant.ui.components.SegmentedControl
import com.hmx.assistant.ui.components.SheetAction
import com.hmx.assistant.ui.components.StateCard
import com.hmx.assistant.ui.components.SubPage
import com.hmx.assistant.ui.components.TileTone
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import java.time.Instant
import com.hmx.assistant.i18n.uiLocale
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import com.hmx.assistant.chat.ui.draft
import com.hmx.assistant.settings.ui.models.refresh

/**
 * Saved scheduled tasks: divided into two sections: "In progress" and "Disabled", each with three lines (what to do, when and next time, last result), with a switch on the right.
 * Click a line to raise the operation panel and view execution records. You can manually create a new one in the upper right corner; after saving, let the scheduler rearrange the system alarm clock.
 */
@Composable
fun PlansScreen(context: Context, onBack: () -> Unit, onOpenConversation: (String) -> Unit) {
    BackHandler(onBack = onBack)
    var snapshot by remember { mutableStateOf(TriggerRuntime.snapshot(context)) }
    var creating by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<TriggerDefinition?>(null) }
    var copying by remember { mutableStateOf<TriggerDefinition?>(null) }
    var deleting by remember { mutableStateOf<TriggerDefinition?>(null) }
    var acting by remember { mutableStateOf<TriggerDefinition?>(null) }
    var viewingHistory by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var segment by rememberSaveable { mutableIntStateOf(0) }
    val deviceAccess = remember(context) {
        (context.applicationContext as? com.hmx.assistant.MaxApp)?.deviceAccess?.settings
    }
    // Reread it when you come back from system settings: As soon as you open the permissions, the prompt should disappear
    var exact by remember { mutableStateOf(TriggerRuntime.canScheduleExactly(context)) }
    LifecycleResumeEffect(Unit) {
        exact = TriggerRuntime.canScheduleExactly(context)
        snapshot = TriggerRuntime.snapshot(context)
        onPauseOrDispose {}
    }
    fun refresh() { snapshot = TriggerRuntime.snapshot(context) }
    fun act(block: () -> Unit = {}): Boolean =
        runCatching { block(); refresh(); error = null }
            .onFailure { error = it.message ?: tr(R.string.op_failed) }
            .isSuccess

    // Running: open. Completed: The single-shot schedule (no interval, no calendar time) is turned off and the time has passed - the scheduler will turn it off after the end of the run.
    // Stopped: The rest are closed, including the user's manual pause and the single-time plan that has not yet reached the end (it can be opened again).
    val nowMs = System.currentTimeMillis()
    val sorted = snapshot.triggers.sortedBy { it.nextAtMs }
    val running = sorted.filter { it.enabled }
    val completed = sorted.filter { !it.enabled && it.intervalMs == null && it.calendarTime == null && it.nextAtMs <= nowMs }
    val stopped = sorted.filter { !it.enabled && it !in completed }
    val shown = when (segment) {
        0 -> running
        2 -> completed
        else -> stopped
    }

    SubPage(
        tr(R.string.drawer_plans), onBack,
        right = {
            BarIconButton(MaxIcons.Plus, tr(R.string.plans_add), {
                creating = ConversationStore.shared(context).newConversation()
            })
        },
    ) {
        if (!exact) {
            StateCard(
                MaxIcons.Alarm, ExactAlarmGuide.TITLE, tr(R.string.plans_alarm_body),
                tone = TileTone.Warn,
            ) { MaxButton(tr(R.string.turn_on_go), { act { context.startActivity(TriggerRuntime.exactAlarmSettings(context)) } }, kind = ButtonKind.Primary, size = ButtonSize.Small) }
        }
        SegmentedControl(
            listOf(
                tr(R.string.plans_running_n, running.size),
                tr(R.string.plans_stopped_n, stopped.size),
                tr(R.string.plans_completed_n, completed.size),
            ),
            segment, { segment = it },
            tags = listOf("plans-segment-running", "plans-segment-stopped", "plans-segment-completed"),
        )
        error?.let { Text(it, Modifier.padding(top = 8.dp), style = MaxType.Caption, color = MaxTheme.colors.bad) }
        if (shown.isEmpty()) {
            GroupLabel("")
            EmptyNote(
                when {
                    snapshot.triggers.isEmpty() -> tr(R.string.plans_empty)
                    segment == 0 -> tr(R.string.plans_none_running)
                    segment == 2 -> tr(R.string.plans_none_completed)
                    else -> tr(R.string.plans_none_stopped)
                },
            )
        } else {
            GroupLabel(trPlural(R.plurals.settings_count_tasks, shown.size))
            GroupCard {
                shown.forEachIndexed { i, plan ->
                    val last = snapshot.windows.filter { it.triggerId == plan.id }.maxByOrNull { it.dueAtMs }
                    // Completed one-shots (segment == 2) shouldn't be re-enabled via toggle: their
                    // nextAtMs is in the past, and enabling them would immediately misfire or be a
                    // no-op. The user should use "Copy as new plan" to reschedule instead.
                    val canToggleHere = segment != 2 && plan.canToggle(snapshot.windows)
                    PlanRow(plan, last, first = i == 0, canToggle = canToggleHere,
                        onClick = { acting = plan }, onToggle = { on -> act { TriggerRuntime.setEnabled(context, plan.id, on) } })
                }
            }
        }
        FooterNote(tr(R.string.plans_footer))
        // When the accurate alarm clock is not turned on, there is a reminder card on the top. Only battery and unlock are listed here.
        if (deviceAccess != null) ScreenOffSetupCard(deviceAccess, showAlarm = false)
    }

    acting?.let { plan ->
        ActionSheet(
            plan.reminderText ?: plan.goal,
            listOf(
                SheetAction(tr(R.string.plans_open_chat)) { onOpenConversation(plan.threadId) },
                SheetAction(tr(R.string.plans_run_history)) {
                    if (act()) viewingHistory = plan.id
                },
                SheetAction(tr(R.string.plans_run_now)) {
                    if (act { TriggerRuntime.runNow(context, plan.id) }) {
                        Toast.makeText(context, tr(R.string.plans_started_toast), Toast.LENGTH_SHORT).show()
                    }
                },
                SheetAction(tr(R.string.plans_edit_time)) { editing = plan },
                SheetAction(tr(R.string.plans_copy)) { copying = plan },
                SheetAction(tr(R.string.confirm_delete), destructive = true) { deleting = plan },
            ),
            onDismiss = { acting = null },
        )
    }

    viewingHistory?.let { id ->
        PlanRunHistoryDialog(snapshot, id, onDismiss = { viewingHistory = null })
    }

    creating?.let { threadId ->
        PlanEditorDialog(
            original = null,
            newThreadId = threadId,
            onDismiss = { creating = null },
            onSave = { plan ->
                if (act { TriggerRuntime.schedule(context, plan) }) creating = null
            },
            deviceAccess = deviceAccess,
        )
    }

    copying?.let { plan ->
        val draft = remember(plan.id) { plan.toCopyPlanDraft(System.currentTimeMillis()) }
        PlanEditorDialog(
            original = null,
            newThreadId = plan.threadId,
            onDismiss = { copying = null },
            onSave = { copy ->
                if (act { TriggerRuntime.schedule(context, copy) }) {
                    segment = if (copy.enabled) 0 else 1
                    copying = null
                }
            },
            initialDraft = draft,
            deviceAccess = deviceAccess,
        )
    }

    editing?.let { plan ->
        PlanEditorDialog(
            original = plan,
            newThreadId = plan.threadId,
            onDismiss = { editing = null },
            onSave = { updated ->
                if (act { TriggerRuntime.schedule(context, updated, replaceExisting = true) }) editing = null
            },
            deviceAccess = deviceAccess,
        )
    }
    deleting?.let { plan ->
        MaxDialog(onDismissRequest = { deleting = null }, title = { Text(tr(R.string.plans_delete_title)) },
            text = { Text(plan.goal) },
            confirmButton = { TextButton(onClick = { act { TriggerRuntime.remove(context, plan.id) }; deleting = null }) {
                Text(tr(R.string.confirm_delete), color = MaxTheme.colors.bad)
            } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text(tr(R.string.cancel)) } })
    }
}

@Composable
private fun PlanRunHistoryDialog(snapshot: TriggerSnapshot, planId: String, onDismiss: () -> Unit) {
    val windows = remember(snapshot, planId) { snapshot.recentWindows(planId, 10) }
    val is24Hour = systemUses24Hour()
    MaxDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.plans_run_history)) },
        text = {
            if (windows.isEmpty()) {
                Text(tr(R.string.plans_never_run))
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    windows.forEachIndexed { index, window ->
                        ListRow(
                            icon = null,
                            title = formatPlanTime(window.claimedAtMs, is24Hour),
                            subtitle = windowLabel(window),
                            first = index == 0,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr(R.string.ok_got_it)) } },
    )
}

@Composable
private fun PlanRow(plan: TriggerDefinition, last: TriggerWindow?, first: Boolean, canToggle: Boolean,
    onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    val status = when {
        plan.enabled -> tr(R.string.drawer_running)
        last?.state == TriggerWindowState.Delivered -> tr(R.string.plans_done)
        last?.state == TriggerWindowState.Skipped -> tr(R.string.plans_checked)
        last?.state == TriggerWindowState.Failed -> tr(R.string.step_failed)
        last?.state == TriggerWindowState.Unknown -> tr(R.string.plans_result_pending)
        else -> tr(R.string.chat_paused)
    }
    val repeat = when {
        plan.calendarTime != null -> {
            val days = if (plan.calendarDays.isEmpty()) tr(R.string.plans_every_day) else plan.calendarDays.joinToString(tr(R.string.list_sep)) {
                if (it in 1..7) java.time.DayOfWeek.of(it).getDisplayName(java.time.format.TextStyle.SHORT, uiLocale()) else "?"
            }
            "$days ${plan.calendarClocks().joinToString(tr(R.string.list_sep))} (${plan.calendarZone})"
        }
        plan.intervalMs != null -> trPlural(R.plurals.plans_every_minutes, (plan.intervalMs!! / 60_000).toInt())
        else -> tr(R.string.plans_once)
    }
    val is24Hour = systemUses24Hour()
    val nextMs = upcoming(plan, System.currentTimeMillis(), 1).firstOrNull() ?: plan.nextAtMs
    val when_ = if (plan.enabled) tr(R.string.plans_next, repeat, formatPlanTime(nextMs, is24Hour)) else "$repeat · $status"
    val subtitle = plan.conditionGoal?.let {
        tr(if (plan.notifyWhen == ConditionNotify.EachTimeMet) R.string.plans_condition_each else R.string.plans_condition, it, when_)
    } ?: when_
    val sourceSubtitle = "${planSourceLabel(plan.source)} · $subtitle"
    val c = MaxTheme.colors
    val detailColor = when {
        last?.state == TriggerWindowState.Delivered -> c.ok
        !plan.enabled && last?.state == TriggerWindowState.Failed -> c.bad
        !plan.enabled && last?.state == TriggerWindowState.Unknown -> c.warn
        else -> c.ink3
    }
    ListRow(
        null, plan.reminderText ?: plan.goal, sourceSubtitle, first = first,
        detail = last?.let { lastResult(plan, it, is24Hour) } ?: tr(R.string.plans_never_run),
        detailColor = detailColor,
        onClick = onClick,
    ) { MaxSwitch(plan.enabled, onToggle, enabled = canToggle) }
}

/** Time in the list: date in medium format of the interface language, hour and system 12/24 hour format. */
internal fun formatPlanTime(ms: Long, use24Hour: Boolean): String {
    val zdt = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(uiLocale()).format(zdt)
    return "$date ${PlanTimeFormat.formatTime(zdt.toLocalTime(), use24Hour, uiLocale())}"
}

/** Who built the plan? Mark the source in the list for easy tracing. */
private fun planSourceLabel(source: TriggerSource): String = when (source) {
    TriggerSource.User -> tr(R.string.plans_source_user)
    TriggerSource.Model -> tr(R.string.plans_source_model)
    TriggerSource.External -> tr(R.string.plans_source_external)
}
/** Last result: time, result; displayed together when the value was recorded in that check (there is no value for the check that failed and the result is unknown, and earlier recharges will not be used). */
private fun lastResult(plan: TriggerDefinition, w: TriggerWindow, use24Hour: Boolean): String {
    val value = plan.lastValue?.takeIf { w.state in setOf(TriggerWindowState.Skipped, TriggerWindowState.ActionDispatched, TriggerWindowState.Delivered) }
    return if (value != null) tr(R.string.plans_last_value, formatPlanTime(w.dueAtMs, use24Hour), windowLabel(w), value)
    else tr(R.string.plans_last, formatPlanTime(w.dueAtMs, use24Hour), windowLabel(w))
}

private fun windowLabel(w: TriggerWindow): String = when (w.state) {
    TriggerWindowState.Delivered -> tr(R.string.plans_delivered)
    TriggerWindowState.Skipped -> when (w.reason) {
        CONDITION_NOT_MET -> tr(R.string.plans_not_met)
        CONDITION_COOLDOWN -> tr(R.string.plans_cooldown)
        CONDITION_PLAN_EDITED -> tr(R.string.trace_cancelled)
        PauseFlag.REASON -> tr(R.string.plans_skipped_paused)
        else -> tr(R.string.plans_unchanged)
    }
    TriggerWindowState.Failed -> tr(R.string.step_failed)
    TriggerWindowState.Unknown -> tr(R.string.plans_result_pending)
    TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched -> tr(R.string.plans_running_now)
}
