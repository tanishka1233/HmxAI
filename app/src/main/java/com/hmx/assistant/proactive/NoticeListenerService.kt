package com.hmx.assistant.proactive

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.hmx.assistant.MaxApp

/**
 * Notification listening for active capabilities. The component is disabled by default and is enabled by [ProactiveRuntime] when the function is turned on (MAX is only available in the system "Notification Rights" list).
 * Here we only transfer the system callback to [ProactiveRuntime], and do nothing before connecting.
 */
class NoticeListenerService : NotificationListenerService() {
    private val runtime get() = (application as MaxApp).proactive

    override fun onListenerConnected() {
        runtime.onConnected(this)
    }

    override fun onListenerDisconnected() {
        // After disconnection, you cannot adjust any method of this monitoring; after that, it can only be done by [ProactiveRuntime] via static requestRebind. Please ask the system to rebind it.
        runtime.onDisconnected(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        sbn?.let(runtime::onPosted)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) {
        // The user clicks on, crosses out, and clears: it has been viewed and removed from the inbox; App Self-retraction, timeout, etc. do not count
        if (sbn != null && reason in SEEN_REASONS) runtime.onSeen(sbn.key, reason)
    }

    /** Please unbind the system; it is only valid when connected. If called when not connected, an exception will be thrown. Swallow it here. Returns whether the request has been sent. */
    fun unbindQuietly(): Boolean = runCatching { requestUnbind() }.isSuccess

    /**
     * The existing notification in the notification bar cannot be read as null - the system may give null, or it may throw an exception (not connected yet, just disconnected).
     * Unable to read and "the notification bar is empty" should be separated: the former means that the supplementary payment has not been done this time, and you have to try again.
     */
    fun activeOrNull(): Array<StatusBarNotification>? = runCatching { activeNotifications }.getOrNull()

    /** The system ranks the importance of this notification (NotificationManager.IMPORTANCE_*); the importance that cannot be read (not connected yet, the system does not give it) is null. */
    fun importanceOf(key: String): Int? = runCatching {
        val ranking = Ranking()
        if (currentRanking.getRanking(key, ranking)) ranking.importance else null
    }.getOrNull()

    companion object {
        val SEEN_REASONS = setOf(REASON_CLICK, REASON_CANCEL, REASON_CANCEL_ALL)
    }
}
