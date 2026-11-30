package com.hmx.assistant.settings.ui

import android.content.Context
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.cap.phone.PhoneServices
import com.hmx.assistant.cap.phone.a11y.ScreenAccessibility
import com.hmx.assistant.core.device.shell.BuiltinShellStatus
import com.hmx.assistant.settings.MaxPause
import com.hmx.assistant.task.MaxPauseControl
import com.hmx.assistant.task.PauseResult
import com.hmx.assistant.task.ResumeStep
import com.hmx.assistant.task.planResumeSteps
import kotlinx.coroutines.launch
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.GroupLabel
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.components.PageScaffold
import com.hmx.assistant.ui.components.RowValue
import com.hmx.assistant.ui.components.StateCard
import com.hmx.assistant.ui.components.TileTone
import com.hmx.assistant.ui.components.ValueTone
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType

/**
 * "Pause MAX" page: Stop all work of MAX with one click, and then resume with one click.
 *
 * Pause and stop tasks, block new tasks and scheduled tasks, turn off MAX's accessibility services and wireless debugging, and stop the built-in assistant; keep the pairing of wireless debugging,
 * Reconnect directly during recovery without requiring a new pairing code. When the accessibility service can automatically repair it, wait until it is repaired; if it cannot be repaired, it will be listed in one step and handed over to the user.
 * The system is reread every time the pause flag, assistant status, or accessibility instance changes. The interface is always the actual one measured, not the one recorded last time.
 */
@Composable
fun PauseScreen(onBack: () -> Unit, onFix: (Fix) -> Unit) {
    val context = LocalContext.current
    val control = remember { MaxPauseControl.create(context) }
    val phone = remember { PhoneServices.of(context) }
    val paused by MaxPause.get(context).state.collectAsState()
    val shellStatus by phone.shellControl.status.collectAsState()
    val a11yInstance by ScreenAccessibility.instance.collectAsState()
    var state by remember { mutableStateOf(control.snapshot()) }
    var notice by remember { mutableStateOf<String?>(null) }
    // Clicked on recovery, accessibility is still waiting for the result of automatic repair: during this period, "Go to system settings to open" is not listed as a step
    var a11yRestoring by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(paused, shellStatus, a11yInstance) { state = control.snapshot() }

    val helperText = when (state.helper) {
        BuiltinShellStatus.Running -> stringResource(R.string.pause_helper_running)
        BuiltinShellStatus.Paused -> stringResource(R.string.pause_helper_paused)
        BuiltinShellStatus.Connecting -> stringResource(R.string.pause_helper_connecting)
        else -> stringResource(R.string.pause_helper_not_running)
    }
    val helperTone = when (state.helper) {
        BuiltinShellStatus.Running -> ValueTone.Ok
        BuiltinShellStatus.Paused -> ValueTone.Plain
        else -> ValueTone.Bad
    }
    val wirelessText = stringResource(if (state.wirelessDebugging) R.string.state_on else R.string.state_off)
    val (a11yText, a11yTone) = StatusCopy.accessibilityValue(state.accessibility)
    // When there is no pause, the actual status is used to calculate the remaining steps for the user to do after recovery.
    val resumeSteps = if (state.paused) emptyList() else planResumeSteps(state).let { steps ->
        if (a11yRestoring) steps - ResumeStep.OpenAccessibilitySettings else steps
    }

    PageScaffold(stringResource(R.string.pause_title), onBack) {
        StateCard(
            MaxIcons.Power,
            stringResource(if (state.paused) R.string.pause_paused_title else R.string.pause_active_title),
            stringResource(if (state.paused) R.string.pause_paused_body else R.string.pause_active_body),
            if (state.paused) TileTone.Ok else TileTone.Warn,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(R.string.pause_explain),
            style = MaxType.Caption, color = MaxTheme.colors.ink2,
        )
        Spacer(Modifier.height(12.dp))

        GroupLabel(stringResource(R.string.pause_status_label))
        GroupCard {
            ListRow(
                MaxIcons.Shield, stringResource(R.string.pause_a11y_label), null, first = true,
            ) { RowValue(a11yText, a11yTone) }
            ListRow(
                MaxIcons.Wrench, stringResource(R.string.pause_wireless_label), null,
            ) { RowValue(wirelessText, if (state.paused && state.wirelessDebugging) ValueTone.Bad else ValueTone.Plain) }
            ListRow(
                MaxIcons.Phone, stringResource(R.string.pause_helper_label), null,
            ) { RowValue(helperText, helperTone) }
        }
        Spacer(Modifier.height(12.dp))

        GroupCard {
            if (state.paused) {
                ListRow(
                    MaxIcons.Power, stringResource(R.string.pause_resume),
                    stringResource(R.string.pause_resume_sub), first = true,
                    onClick = click@{
                        if (busy) return@click
                        busy = true
                        scope.launch {
                            try {
                                val result = control.resume()
                                state = control.snapshot()
                                if (result == null) {
                                    notice = context.getString(R.string.pause_save_failed)
                                    return@launch
                                }
                                notice = null
                                if (ResumeStep.OpenAccessibilitySettings in result.steps) {
                                    a11yRestoring = true
                                    try { control.awaitAccessibilityRepair() } finally { a11yRestoring = false }
                                    state = control.snapshot()
                                }
                                if (planResumeSteps(state).isEmpty()) notice = context.getString(R.string.pause_resumed)
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { }
            } else {
                ListRow(
                    MaxIcons.Power, stringResource(R.string.pause_action),
                    stringResource(R.string.pause_action_sub), first = true,
                    onClick = click@{
                        if (busy) return@click
                        busy = true
                        scope.launch {
                            try {
                                val result = control.pause()
                                state = control.snapshot()
                                notice = result?.let { pauseNotice(context, it) }
                                    ?: context.getString(R.string.pause_save_failed)
                            } finally {
                                busy = false
                            }
                        }
                    },
                ) { }
            }
        }

        if (!state.paused && a11yRestoring) {
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.pause_a11y_restoring),
                style = MaxType.Caption, color = MaxTheme.colors.ink2,
            )
        }

        // The remaining steps after recovery, App cannot be done by yourself: Each step is a button that leads directly to system settings.
        if (!state.paused && resumeSteps.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.pause_resume_note),
                style = MaxType.Caption, color = MaxTheme.colors.ink2,
            )
            Spacer(Modifier.height(12.dp))
            GroupCard {
                resumeSteps.forEachIndexed { index, step ->
                    val (icon, label, fix) = when (step) {
                        ResumeStep.OpenAccessibilitySettings ->
                            Triple(MaxIcons.Shield, stringResource(R.string.pause_step_a11y), Fix.OpenAccessibility)
                        ResumeStep.OpenWirelessDebuggingPage ->
                            Triple(MaxIcons.Wrench, stringResource(R.string.pause_step_wireless), Fix.OpenWirelessDebugging)
                        ResumeStep.RePairHelper ->
                            Triple(MaxIcons.Phone, stringResource(R.string.pause_step_repair), Fix.OpenPhoneSetup)
                    }
                    ListRow(
                        icon, label, null, first = index == 0,
                        onClick = { onFix(fix) },
                    ) { }
                }
            }
        }

        // The assistant has been paired but not connected yet (for example, it has just been restored and is waiting for Wi-Fi): Manually connect again.
        if (!state.paused && state.helperPaired &&
            state.helper != BuiltinShellStatus.Running && state.helper != BuiltinShellStatus.Connecting
        ) {
            Spacer(Modifier.height(12.dp))
            GroupCard {
                ListRow(
                    MaxIcons.Refresh, stringResource(R.string.pause_reconnect), null, first = true,
                    onClick = { onFix(Fix.RetryPhoneHelper) },
                ) { }
            }
        }

        notice?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, style = MaxType.Caption, color = MaxTheme.colors.ink2)
        }
    }
}

/** One sentence after the pause is completed: tell the user first if the task has been stopped; if it is not closed, tell the user where to close it one by one. */
private fun pauseNotice(context: Context, result: PauseResult): String = buildList {
    if (result.tasksStopped) add(context.getString(R.string.pause_tasks_stopped))
    if (result.complete) add(context.getString(R.string.pause_done))
    if (result.accessibilityNeedsManual) add(context.getString(R.string.pause_a11y_manual))
    if (result.wirelessNeedsManual) add(context.getString(R.string.pause_wireless_manual))
}.joinToString(" ")
