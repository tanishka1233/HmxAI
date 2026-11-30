package com.hmx.assistant.task

import com.hmx.assistant.i18n.tr
import android.app.Notification
import android.app.NotificationManager
import com.hmx.assistant.R
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import com.hmx.assistant.task.TaskService.Companion.ensureChannels
import com.hmx.assistant.task.TaskService.Companion.openApp
import com.hmx.assistant.task.TaskService.Companion.nextResultId
import com.hmx.assistant.task.TaskService.Companion.CHANNEL_ATTENTION
import com.hmx.assistant.task.TaskService.Companion.ID_RELOCK
import com.hmx.assistant.task.TaskService.Companion.RELOCK_IDLE_GRACE_MS
import com.hmx.assistant.task.TaskService.Companion.RELOCK_POLL_TRIES
import com.hmx.assistant.task.TaskService.Companion.RELOCK_POLL_MS
import com.hmx.assistant.task.TaskService.Companion.cancel

// Mission service: unlocking during the mission and re-locking after the mission ends
/** A task-driven unlock is completed: take the home screen interaction count at this moment as the baseline, and hang up a permanent reminder (see [startUnlockGuard]). */
internal fun TaskService.noteTaskUnlock() = taskRelock.unlocked(
    com.hmx.assistant.cap.phone.a11y.ScreenAccessibility.mainInteractionCount())

/**
 * Called when the task is finished ([ignore] is the one being finished). There are other tasks occupying or waiting for the mobile phone seat (those who only chat do not need to wait); only after letting them go will the decision be made:
 * Locked → Closed; Unable to lock (no barrier, or one page left) → Warning; The user moved the home screen during the waiting period → Wait for a period of free time before cutting;
 * Otherwise, it will be locked back through global actions and polled to wait for system confirmation. If it is not confirmed twice, it will be replaced by a permanent warning.
 */
internal suspend fun TaskService.finishTaskRelock(ignore: TaskRun? = null) = relockMutex.withLock {
    val keyguard = getSystemService(android.app.KeyguardManager::class.java)
    fun count() = com.hmx.assistant.cap.phone.a11y.ScreenAccessibility.mainInteractionCount()
    fun runsRemain() = center.phoneUsers(ignore).isNotEmpty()
    fun accessibility() = com.hmx.assistant.cap.phone.a11y.ScreenAccessibility.instance.value
    fun decision() = taskRelock.decide(
        runsRemain = runsRemain(), locked = systemLockConfirmed(keyguard), interactions = count(),
        canLock = accessibility() != null && keeper.page.value == null,
    )
    var result = decision()
    if (result == TaskRelock.Decision.WAIT_IDLE) {
        val before = count()
        delay(RELOCK_IDLE_GRACE_MS)
        if (!taskRelock.acceptIdle(before, count())) { notifyRelockFailed(); return@withLock }
        result = decision()
    }
    when (result) {
        TaskRelock.Decision.NONE -> { clearUnlockGuardIfSafe(); return@withLock }
        TaskRelock.Decision.WAIT -> return@withLock
        TaskRelock.Decision.WARN, TaskRelock.Decision.WAIT_IDLE -> { notifyRelockFailed(); return@withLock }
        TaskRelock.Decision.LOCK -> Unit
    }
    repeat(2) {
        // If a new task comes during the retry interval, or the user moves the phone: this time the lock will be given up and the decision will be made again.
        when (decision()) {
            TaskRelock.Decision.NONE -> { clearUnlockGuardIfSafe(); return@withLock }
            TaskRelock.Decision.WAIT -> return@withLock
            TaskRelock.Decision.WARN, TaskRelock.Decision.WAIT_IDLE -> { notifyRelockFailed(); return@withLock }
            TaskRelock.Decision.LOCK -> Unit
        }
        val accepted = accessibility()?.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) == true
        if (accepted) repeat(RELOCK_POLL_TRIES) {
            if (systemLockConfirmed(keyguard)) {
                taskRelock.confirmed()
                clearUnlockGuardIfSafe()
                return@withLock
            }
            delay(RELOCK_POLL_MS)
        }
    }
    notifyRelockFailed()
}

/** Locked in the system sense: the lock screen is displayed; if there is a security lock, the device layer is also required to be locked. */
internal fun TaskService.systemLockConfirmed(keyguard: android.app.KeyguardManager): Boolean =
    keyguard.isKeyguardLocked && (!keyguard.isKeyguardSecure || keyguard.isDeviceLocked)

/**
 * A permanent reminder that hangs during unlocking: if a task is interrupted or the process is gone, it will remain in the notification bar to remind the user to check the lock screen.
 * When the notification cannot be sent (permissions and channels are closed), the lockback obligation cannot be established, and the caller will not unlock it accordingly.
 */
internal fun TaskService.startUnlockGuard(): Boolean {
    ensureChannels(this)
    val manager = getSystemService(NotificationManager::class.java)
    val channel = manager.getNotificationChannel(CHANNEL_ATTENTION) ?: return false
    if (!manager.areNotificationsEnabled() || channel.importance == NotificationManager.IMPORTANCE_NONE) return false
    return runCatching {
        manager.notify(ID_RELOCK, Notification.Builder(this, CHANNEL_ATTENTION).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr(R.string.relock_guard_title))
            .setContentText(tr(R.string.relock_guard_body))
            .setStyle(Notification.BigTextStyle().bigText(tr(R.string.relock_guard_body)))
            .setContentIntent(openApp()).setOngoing(true).build())
        true
    }.getOrDefault(false)
}

/** Remove the permanent reminder when there is no pending lockback task; the task cannot be removed if it is still pending (solved by other tasks). */
internal fun TaskService.clearUnlockGuardIfSafe() {
    if (!taskRelock.hasPending()) runCatching { getSystemService(NotificationManager::class.java).cancel(ID_RELOCK) }
}

/** The lockback failed to be confirmed: the resident warning with the same number has been replaced before the user saw it. */
internal fun TaskService.notifyRelockFailed() {
    ensureChannels(this)
    runCatching {
        getSystemService(NotificationManager::class.java).notify(ID_RELOCK,
            Notification.Builder(this, CHANNEL_ATTENTION).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(tr(R.string.relock_failed_title))
                .setContentText(tr(R.string.relock_failed_body))
                .setStyle(Notification.BigTextStyle().bigText(tr(R.string.relock_failed_body)))
                .setContentIntent(openApp()).setOngoing(true).build())
    }
}

/** After the unlocking fails, the user will wait for manual unlocking: send a reminder that can be clicked back to the conversation ([status] is a status code without credentials). */
internal fun TaskService.notifyUnlockRecoveryNeeded(conversationId: String, status: String) {
    ensureChannels(this)
    val safeStatus = status.takeIf { it.matches(Regex("[a-z_]{1,50}")) }.orEmpty()
    val message = tr(R.string.unlock_recovery_body) + if (safeStatus.isBlank()) "" else " ($safeStatus)"
    runCatching {
        getSystemService(NotificationManager::class.java).notify(nextResultId(),
            Notification.Builder(this, CHANNEL_ATTENTION).setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(tr(R.string.unlock_recovery_title)).setContentText(message)
                .setStyle(Notification.BigTextStyle().bigText(message))
                .setContentIntent(openApp(conversationId)).setAutoCancel(true).build())
    }
}
