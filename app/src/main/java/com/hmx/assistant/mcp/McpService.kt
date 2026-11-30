package com.hmx.assistant.mcp

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import com.hmx.assistant.MaxApp
import com.hmx.assistant.R
import com.hmx.assistant.enterForeground
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.task.TaskService

/**
 * Foreground service while the computer connection is open: just to keep the process alive in the background and the port always open; the received tasks are still handed over to [TaskService] to run.
 * The task service will exit itself when it has no tasks, so the monitoring is not placed in it. You can directly turn off the computer connection on the permanent notification (both types are turned off).
 * After being recycled by the system, it will be rebuilt (START_STICKY); if the switches are turned off, it will exit on the spot.
 *
 * The computer is turned on and off through USB debugging. The USB method also starts this service: it is open to the outside world in the list, but the caller is required to hold
 * INTERACT_ACROSS_USERS_FULL. This permission shell is available, but ordinary App cannot get it (only for system signatures and installers, adb cannot grant it either),
 * Therefore, only those initiated by `adb shell am start-foreground-service` as shell can afford it; MAX can initiate it by themselves without restrictions.
 * Starting from the foreground service method: App in the background starting from Android 12 generally cannot open the foreground service by itself, but this is not the case for startup initiated by shell.
 */
class McpService : Service() {
    private val runtime get() = (application as MaxApp).mcp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TaskService.ensureChannels(this)
        val quitting = FeatureFlags.get(this).quitRequested()
        val applied = !quitting && runCatching { McpModes.apply(intent?.action, runtime.settings, runtime.usb, runtime.relaySettings) }
            .onFailure { Log.w("MaxMcp", "could not update computer access settings", it) }.isSuccess
        // startForegroundService After that, you must enter the foreground as soon as possible, even if you are about to exit; if the system does not allow you to enter the foreground, exit to prevent the process from crashing.
        val foreground = enterForeground(
            NOTIFICATION_ID,
            onFailure = { Log.w("MaxMcp", "computer access service could not enter the foreground", it) },
        ) { notification() }
        val ready = foreground && !FeatureFlags.get(this).quitRequested() && applied && runCatching { runtime.sync() }
            .onFailure { Log.w("MaxMcp", "could not start computer access", it) }.getOrDefault(false)
        if (!ready) {
            runtime.stopServer()
            runtime.usb.unpublish()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runtime.stopServer()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val port = runtime.settings.port
        val body = when {
            runtime.relaySettings.config.value.enabled -> R.string.relay_notif_body
            runtime.settings.enabled.value && runtime.usb.enabled.value -> R.string.mcp_notif_body_both
            runtime.usb.enabled.value -> R.string.mcp_notif_body_usb
            else -> R.string.mcp_notif_body
        }
        val open = TaskService.openApp(this)
        val off = PendingIntent.getService(this, 1, Intent(this, McpService::class.java).setAction(McpModes.ACTION_TURN_OFF),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, TaskService.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr(R.string.mcp_notif_title))
            .setContentText(tr(body, port))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, tr(R.string.mcp_turn_off), off).build())
            .build()
    }

    companion object {
        /** Staggered with task notification (slot number, result number section). */
        private const val NOTIFICATION_ID = 30_001
    }
}
