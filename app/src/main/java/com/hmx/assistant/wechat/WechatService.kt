package com.hmx.assistant.wechat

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

/** Only keep-alive WeChat long polling; task execution is still managed by TaskService. */
class WechatService : Service() {
    private val runtime get() = (application as MaxApp).wechat

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TaskService.ensureChannels(this)
        if (intent?.action == ACTION_TURN_OFF && !FeatureFlags.get(this).quitRequested()) runtime.setEnabled(false)
        val foreground = enterForeground(
            NOTIFICATION_ID,
            onFailure = { Log.w("MaxWechat", "WeChat service could not enter the foreground", it) },
        ) { notification() }
        if (!foreground || FeatureFlags.get(this).quitRequested() || !runtime.sync()) {
            runtime.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runtime.stop()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val off = PendingIntent.getService(this, 1, Intent(this, WechatService::class.java).setAction(ACTION_TURN_OFF),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, TaskService.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr(R.string.wechat_notif_title))
            .setContentText(tr(R.string.wechat_notif_body))
            .setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(TaskService.openApp(this))
            .addAction(Notification.Action.Builder(null, tr(R.string.wechat_turn_off), off).build())
            .build()
    }

    companion object {
        const val ACTION_TURN_OFF = "com.hmx.assistant.wechat.TURN_OFF"
        private const val NOTIFICATION_ID = 30_002
    }
}
