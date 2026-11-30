package com.hmx.assistant.setup

import com.hmx.assistant.cap.phone.setup.BootRestoreHandler
import com.hmx.assistant.task.TriggerRuntime
import android.content.Context
import android.content.Intent
import android.app.AlarmManager

/** Entrance to boot broadcast: The full name is registered in the list; it is implemented in the mobile phone capabilities. */
class BootRestoreReceiver : BootRestoreHandler() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_TIME_CHANGED ||
            intent.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ||
            intent.action == Intent.ACTION_TIMEZONE_CHANGED) TriggerRuntime.rearm(context)
        // Time zone changed: The local time plan following the device time zone is immediately recalculated according to the new time zone (the alarm clock will be rearranged internally), and other time zones are explicitly pinned.
        if (intent.action == Intent.ACTION_TIMEZONE_CHANGED) TriggerRuntime.syncTimeZone(context)
        // When booting up, the LAN type computer connection is open and the monitor is re-monitored (USB type without restarting: the boot number is changed, it is counted as off here, and the last connection information is also cleared)
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) (context.applicationContext as com.hmx.assistant.MaxApp).mcp.ensureRunning()
        // AI The phone has been set up before: pull up the call running time, and after the built-in assistant restores the connection, it will automatically redo the step that was lost after powering on.
        if (intent.action == Intent.ACTION_BOOT_COMPLETED &&
            com.hmx.assistant.calls.CallTelecomAccess(context.applicationContext).preparedOnEarlierBoot()
        ) (context.applicationContext as com.hmx.assistant.MaxApp).calls
    }
}
