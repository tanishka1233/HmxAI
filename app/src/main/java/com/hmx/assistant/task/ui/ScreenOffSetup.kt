package com.hmx.assistant.task.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hmx.assistant.R
import com.hmx.assistant.device.ui.DeviceAccessSection
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.settings.DeviceAccessSettings
import com.hmx.assistant.task.TriggerRuntime
import com.hmx.assistant.ui.components.FooterNote
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.GroupLabel
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.components.RowChevron
import com.hmx.assistant.ui.components.RowValue
import com.hmx.assistant.ui.components.ValueTone
import com.hmx.assistant.ui.theme.MaxIcons

/**
 * "Run when the screen is off": List three items (accurate alarm clock, battery strategy, lock screen unlock) that are necessary to turn off the screen and run on time when the screen is locked. Which one is not good and which one should be dealt with.
 * Read-only status, jump to the system standard settings page; unlock credentials are set with [DeviceAccessSection] in the dialog box with FLAG_SECURE, which is the same as the task running page.
 * The precise alarm is not listed when [showAlarm] is false (there is already that reminder card at the top of the planning page).
 */
@Composable
internal fun ScreenOffSetupCard(settings: DeviceAccessSettings, showAlarm: Boolean = true) {
    val context = LocalContext.current
    val config by settings.config.collectAsState()
    // Read it again when you come back from system settings: the newly changed permissions, battery policy, and lock screen method should be reflected immediately
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose {}
    }
    val system = remember(resumes) { readSystem(context) }
    val readiness = ScreenOffReadiness(system.exactAlarm, system.battery, unlockReadiness(config, system.deviceSecure))
    var configuring by remember { mutableStateOf(false) }
    var openFailed by remember { mutableStateOf(false) }
    fun open(vararg intents: Intent) {
        openFailed = !openFirst(context, *intents)
    }
    val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

    GroupLabel(tr(R.string.plans_screen_off_title))
    GroupCard {
        if (showAlarm) {
            ListRow(
                MaxIcons.Alarm, tr(R.string.plans_screen_off_alarm), first = true,
                onClick = { open(TriggerRuntime.exactAlarmSettings(context), appDetails) },
                modifier = Modifier.testTag("plan-screen-off-alarm"),
            ) {
                RowValue(tr(if (readiness.exactAlarm) R.string.state_on else R.string.state_off),
                    if (readiness.exactAlarm) ValueTone.Ok else ValueTone.Warn)
                RowChevron()
            }
        }
        ListRow(
            MaxIcons.Leaf, tr(R.string.plans_screen_off_battery), first = !showAlarm,
            subtitle = if (readiness.battery == PlanBatteryPolicy.Restricted) tr(R.string.plans_screen_off_battery_restricted_sub) else null,
            // Restrictions need to be changed in the battery page of the application details; for the rest, go to the system standard "Battery Optimization" list
            onClick = {
                if (readiness.battery == PlanBatteryPolicy.Restricted) open(appDetails)
                else open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appDetails)
            },
            modifier = Modifier.testTag("plan-screen-off-battery"),
        ) {
            when (readiness.battery) {
                PlanBatteryPolicy.Restricted -> RowValue(tr(R.string.plans_screen_off_battery_restricted), ValueTone.Bad)
                PlanBatteryPolicy.Managed -> RowValue(tr(R.string.plans_screen_off_battery_optimized))
                PlanBatteryPolicy.Unrestricted -> RowValue(tr(R.string.plans_screen_off_battery_unrestricted), ValueTone.Ok)
                PlanBatteryPolicy.Unknown -> Unit
            }
            RowChevron()
        }
        ListRow(
            MaxIcons.Lock, tr(R.string.plans_screen_off_unlock),
            subtitle = tr(when (readiness.unlock) {
                PlanUnlockReadiness.Ready -> R.string.plans_screen_off_ready
                PlanUnlockReadiness.NeedsCredential -> R.string.plans_screen_off_needs_setup
                PlanUnlockReadiness.Blocked -> R.string.plans_screen_off_blocked
                PlanUnlockReadiness.Off -> R.string.plans_screen_off_disabled
            }),
            onClick = { configuring = true },
            modifier = Modifier.testTag("plan-screen-off-unlock"),
        ) {
            when (readiness.unlock) {
                PlanUnlockReadiness.Ready -> RowValue(tr(R.string.state_on), ValueTone.Ok)
                PlanUnlockReadiness.NeedsCredential, PlanUnlockReadiness.Blocked -> RowValue(tr(R.string.plans_screen_off_fix), ValueTone.Warn)
                PlanUnlockReadiness.Off -> RowValue(tr(R.string.state_off))
            }
            RowChevron()
        }
    }
    FooterNote(tr(if (openFailed) R.string.plans_screen_off_open_failed else R.string.plans_screen_off_foot))

    if (configuring) ScreenOffUnlockDialog(settings, onDismiss = { configuring = false })
}

/**
 * Unlock the settings dialog. The dialog box is an independent window, and FLAG_SECURE on the active window cannot control it: open [SecureFlagPolicy.SecureOn] by yourself here,
 * Screenshots, screen recordings, and recent task thumbnails are not displayed when entering credentials. Failure to save switches and credentials is shown by [DeviceAccessSection] itself.
 */
@Composable
private fun ScreenOffUnlockDialog(settings: DeviceAccessSettings, onDismiss: () -> Unit) {
    MaxDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.plans_screen_off_unlock)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                DeviceAccessSection(settings, localTasks = true)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss, modifier = Modifier.testTag("plan-screen-off-done")) { Text(tr(R.string.done)) } },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
    )
}

private data class SystemState(val exactAlarm: Boolean, val battery: PlanBatteryPolicy, val deviceSecure: Boolean)

private fun readSystem(context: Context): SystemState {
    val battery = runCatching {
        val activity = context.getSystemService(ActivityManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        when {
            activity?.isBackgroundRestricted == true -> PlanBatteryPolicy.Restricted
            power == null -> PlanBatteryPolicy.Unknown
            power.isIgnoringBatteryOptimizations(context.packageName) -> PlanBatteryPolicy.Unrestricted
            else -> PlanBatteryPolicy.Managed
        }
    }.getOrDefault(PlanBatteryPolicy.Unknown)
    // If you can’t read it, you should assume that you have set a lock screen password: I would rather prompt you to save the credentials than falsely report “Ready”
    val secure = runCatching { context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure }.getOrNull() ?: true
    return SystemState(TriggerRuntime.canScheduleExactly(context), battery, secure)
}

/** Try the system standard setting pages in sequence, and stop after opening one; if none can be opened, return to false. */
private fun openFirst(context: Context, vararg intents: Intent): Boolean {
    for (intent in intents) {
        try {
            context.startActivity(intent)
            return true
        } catch (_: ActivityNotFoundException) {
            // This page does not exist for this model, try the next page
        } catch (_: SecurityException) {
            // Some systems do not allow third parties to open this page. Please try the next page.
        }
    }
    return false
}
