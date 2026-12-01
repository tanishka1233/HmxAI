package com.hmx.assistant.task

import com.hmx.assistant.i18n.tr
import com.hmx.assistant.i18n.trPlural
import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import com.hmx.assistant.R
import com.hmx.assistant.task.ConfirmationNotifier
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.run.ChannelPeer
import com.hmx.assistant.core.run.Delivery
import com.hmx.assistant.core.run.DeliveryState
import com.hmx.assistant.takeover.Takeover
import com.hmx.assistant.takeover.TakeoverActivity
import com.hmx.assistant.chat.ui.ScreenCopy
import com.hmx.assistant.settings.ui.StatusCopy
import kotlinx.coroutines.cancel
import com.hmx.assistant.task.TaskService.Companion.openApp
import com.hmx.assistant.task.TaskService.Companion.INPUT_TIMEOUT_MINUTES
import com.hmx.assistant.task.TaskService.Companion.ACTION_CANCEL
import com.hmx.assistant.task.TaskService.Companion.ACTION_RESUME
import com.hmx.assistant.task.TaskService.Companion.ACTION_TAKE_OVER
import com.hmx.assistant.task.TaskService.Companion.ACTION_HAND_BACK
import com.hmx.assistant.task.TaskService.Companion.ACTION_FINISHED_MYSELF
import com.hmx.assistant.task.TaskService.Companion.ACTION_SKIP
import com.hmx.assistant.task.TaskService.Companion.EXTRA_WAIT_KEY
import com.hmx.assistant.task.TaskService.Companion.ACTION_ANSWER
import com.hmx.assistant.task.TaskService.Companion.ACTION_APPROVE
import com.hmx.assistant.task.TaskService.Companion.ACTION_DECLINE
import com.hmx.assistant.task.TaskService.Companion.FAILURE_STREAK_NOTICE
import com.hmx.assistant.task.TaskService.Companion.EXTRA_ANSWER
import com.hmx.assistant.task.TaskService.Companion.EXTRA_RUN
import com.hmx.assistant.task.TaskService.Companion.KEY_REPLY
import com.hmx.assistant.task.TaskService.Companion.CHANNEL_ATTENTION
import com.hmx.assistant.task.TaskService.Companion.CHANNEL_PROGRESS
import com.hmx.assistant.task.TaskService.Companion.ID_PROGRESS
import com.hmx.assistant.task.TaskService.Companion.SLOT_STRIDE
import com.hmx.assistant.task.TaskService.Companion.TAKEOVER_QUEUED
import com.hmx.assistant.task.TaskService.Companion.TAG
import com.hmx.assistant.task.TaskService.Companion.PREPARING
import com.hmx.assistant.task.TaskService.Companion.cancel
import com.hmx.assistant.task.TaskService.Companion.send
import com.hmx.assistant.task.TaskService.Companion.resultDelivery
import com.hmx.assistant.task.TaskService.Companion.describe

// Task service: progress, required processing and result notification
/** The short section that has been handed back and the loop has not yet gone down: the takeover button is no longer displayed. */
internal fun TaskService.awaitingUser(run: TaskRun, state: TaskState) =
    state !is TaskState.WaitingTakeover || run.takeoverStage.value != Takeover.Stage.None

/** The main screen only delivers one App: takeover at a time and does not give a takeover button when it is queued behind other tasks. */
internal fun TaskService.takeoverFirst(run: TaskRun) = run.takeover?.let(takeoverQueue::isFirst) ?: true

/** Use the progress notification number of [run] to enter the front desk; when there is no task object, use the first slot. */
internal fun TaskService.startInForeground(run: TaskRun?, n: Notification) {
    val nid = run?.let { id(ID_PROGRESS, it) } ?: ID_PROGRESS
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        startForeground(nid, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
    } else {
        startForeground(nid, n)
    }
}

internal fun TaskService.progressNotification(run: TaskRun, state: TaskState): Notification {
    val stage = run.chipStages.current
    val chip = if (Build.VERSION.SDK_INT >= 36) taskChip(run.provenance.origin, state, stage) else null
    val text = if (chip != null && state is TaskState.Running) chipDetail(state, stage)
        else describe(state) { ConfirmationNotifier.appLabel(this, it) }.second
    val warning = run.muteFailedFor?.let { "\n" + tr(R.string.task_may_make_sound) }.orEmpty() +
        (if (state is TaskState.WaitingTakeover && !takeoverFirst(run)) "\n$TAKEOVER_QUEUED" else "")
    val b = Notification.Builder(this, CHANNEL_PROGRESS)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(tr(R.string.task_notif_title, ScreenCopy.plain(run.triggerCondition ?: run.goal)))
        .setContentText(text + warning)
        .setStyle(Notification.BigTextStyle().bigText(text + warning))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        // When waiting for the phone to be seated, click the notification to go to the conversation occupying the phone; when the status changes, the notification will be rebuilt, and you can return to your own conversation after getting the seat. The button is still active for this task
        .setContentIntent(openApp(state.jumpTarget(run.conversationId)))
    if (Build.VERSION.SDK_INT >= 36 && chip != null) {
        b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        b.setShortCriticalText(chip)
        // The public EXTRA_REQUEST_PROMOTED_ONGOING constant is exposed by SDK 36.1.
        b.extras.putBoolean("android.requestPromotedOngoing", true)
    }
    val active = center.running().size
    if (active >= 2) b.setSubText(trPlural(R.plurals.task_active, active))
    when (state) {
        is TaskState.WaitingTakeover ->
            if (awaitingUser(run, state) && takeoverFirst(run)) takeoverActions(run).forEach(b::addAction)
            else b.addAction(action(run, tr(R.string.chat_stop), ACTION_CANCEL, 2))
        is TaskState.WaitingInput -> {
            b.addAction(replyAction(run, state.options))
            b.addAction(action(run, tr(R.string.chat_stop), ACTION_CANCEL, 2))
        }
        else -> {
            if (state is TaskState.Held && state.reason.resumable) b.addAction(action(run, tr(R.string.chat_continue), ACTION_RESUME, 1))
            b.addAction(action(run, tr(R.string.chat_stop), ACTION_CANCEL, 2))
        }
    }
    return b.build()
}

/** When you are busy but there is no task target yet (the finishing is interrupted, etc.), you have to go to the front desk immediately. */
internal fun TaskService.preparingNotification(): Notification = Notification.Builder(this, CHANNEL_PROGRESS)
    .setSmallIcon(R.drawable.ic_notification)
    .setContentTitle("MAX")
    .setContentText(PREPARING)
    .setOngoing(true)
    .setOnlyAlertOnce(true)
    .setContentIntent(openApp())
    .build()

internal fun TaskService.answerTooLate() = Handler(Looper.getMainLooper()).post {
    Toast.makeText(this, getString(R.string.input_too_late, INPUT_TIMEOUT_MINUTES), Toast.LENGTH_LONG).show()
}

/**
 * Another eye-catching notification is sent when waiting for takeover or answer; there is no other status.
 * The floating capsule still pops up when it is displayed on the bright screen, but enters the notification bar quietly (the capsule has turned orange, see [alertQuietly]); it still pops up when the screen is locked, the capsule is closed, or the drawing cannot be drawn.
 */
internal fun TaskService.attentionNotification(run: TaskRun, state: TaskState): Notification? {
    if (!awaitingUser(run, state)) return null
    val quiet = (application as com.hmx.assistant.MaxApp).capsule.showing.value
    if (state is TaskState.WaitingConfirmation) {
        return ConfirmationNotifier.build(
            this, CHANNEL_ATTENTION, state, TaskService::class.java, ACTION_APPROVE, ACTION_DECLINE, openApp(run.conversationId),
            codeOffset = SLOT_STRIDE * run.slot, runExtra = EXTRA_RUN to run.key, quiet = quiet,
        )
    }
    if (state is TaskState.WaitingTakeover && !takeoverFirst(run)) return null
    val (title, text) = when (state) {
        is TaskState.WaitingTakeover -> {
            val extra = when (run.takeover?.problem?.value) {
                Takeover.Problem.MoveToMainFailed -> getString(R.string.takeover_move_to_main_failed)
                Takeover.Problem.WebBusy -> getString(R.string.takeover_web_busy)
                Takeover.Problem.MoveBackFailed -> getString(R.string.takeover_move_back_failed)
                null -> if (run.takeoverStage.value == Takeover.Stage.HandedOver) getString(R.string.takeover_handed_over_hint) else null
            }
            val payment = StatusCopy.paymentLines(state.item, state.amount, state.address)
            val behind = run.takeover?.let(takeoverQueue::behind) ?: 0
            val waiting = if (behind > 0) trPlural(R.plurals.task_behind, behind) else null
            takeoverTitle(state.reason) to listOfNotNull(state.message, payment, extra, waiting).joinToString("\n")
        }
        is TaskState.WaitingInput -> getString(R.string.input_title) to
            "${state.prompt}\n${getString(R.string.no_answer_note, INPUT_TIMEOUT_MINUTES)}"
        else -> return null
    }
    val b = Notification.Builder(this, CHANNEL_ATTENTION)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(title)
        .setContentText(text)
        .setStyle(Notification.BigTextStyle().bigText(text))
        .setCategory(Notification.CATEGORY_REMINDER)
        .setOnlyAlertOnce(true) // changing buttons during the same wait does not ring again; removed when leaving the wait, so the next wait alerts again
        .setContentIntent(openApp(run.conversationId))
    if (quiet) b.alertQuietly()
    when (state) {
        is TaskState.WaitingTakeover -> takeoverActions(run).forEach(b::addAction)
        is TaskState.WaitingInput -> {
            b.addAction(replyAction(run, state.options))
            // Android notifications can display up to 3 buttons, so it’s “Reply” + the first two options;
            // All options are put into the shortcut options of reply (RemoteInput choices), and the extra options can be selected there.
            state.options.orEmpty().take(2).forEachIndexed { i, o -> b.addAction(answerAction(run, o, i)) }
        }
        else -> Unit
    }
    return b.build()
}

internal fun TaskService.takeoverTitle(reason: String): String {
    val label = when (reason) {
        "captcha" -> R.string.takeover_reason_captcha
        "login" -> R.string.takeover_reason_login
        "access_blocked" -> R.string.takeover_reason_access_blocked
        "payment" -> R.string.takeover_reason_payment
        "decision" -> R.string.takeover_reason_decision
        else -> return getString(R.string.takeover_title)
    }
    return getString(R.string.takeover_title_reason, getString(label))
}

internal fun TaskService.takeoverActions(run: TaskRun): List<Notification.Action> {
    val cancel = action(run, getString(R.string.action_cancel_task), ACTION_CANCEL, 2)
    return if (run.takeoverStage.value == Takeover.Stage.HandedOver) listOf(
        takeoverAction(run, getString(R.string.action_hand_back), ACTION_HAND_BACK, 4),
        takeoverAction(run, getString(R.string.action_finished_myself), ACTION_FINISHED_MYSELF, 5),
        cancel,
    ) else listOf(
        takeoverAction(run, getString(R.string.action_take_over), ACTION_TAKE_OVER, 3),
        takeoverAction(run, getString(R.string.action_skip), ACTION_SKIP, 7),
        cancel,
    )
}

/** The notification bar will be closed only when Activity is launched from the notification without displaying the interface Activity:. */
internal fun TaskService.takeoverAction(run: TaskRun, title: String, action: String, code: Int): Notification.Action {
    val pi = PendingIntent.getActivity(
        this, code + SLOT_STRIDE * run.slot, Intent(this, TakeoverActivity::class.java).setAction(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_RUN, run.key)
            .apply { run.takeover?.let { putExtra(EXTRA_WAIT_KEY, it.waitKey) } },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return Notification.Action.Builder(null, title, pi).build()
}

internal fun TaskService.replyAction(run: TaskRun, options: List<String>?): Notification.Action {
    val input = RemoteInput.Builder(KEY_REPLY).setLabel(getString(R.string.reply_hint))
        .apply { if (!options.isNullOrEmpty()) setChoices(options.toTypedArray()) }
        .build()
    // The reply content must be filled in by the system Intent, and only variable PendingIntent can be used (Intent is explicit)
    val pi = PendingIntent.getService(
        this, 6 + SLOT_STRIDE * run.slot, Intent(this, TaskService::class.java).setAction(ACTION_ANSWER).putExtra(EXTRA_RUN, run.key),
        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return Notification.Action.Builder(null, getString(R.string.action_reply), pi).addRemoteInput(input).build()
}

internal fun TaskService.answerAction(run: TaskRun, option: String, index: Int): Notification.Action {
    val pi = PendingIntent.getService(
        this, 10 + index + SLOT_STRIDE * run.slot,
        Intent(this, TaskService::class.java).setAction(ACTION_ANSWER).putExtra(EXTRA_ANSWER, option).putExtra(EXTRA_RUN, run.key),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return Notification.Action.Builder(null, option, pi).build()
}

internal suspend fun TaskService.prepareResult(run: TaskRun, end: TaskState, deliveryId: String): Delivery.Result {
    val result = resultDelivery(deliveryId, run.conversationId, end, failureStreak(run, end))
    val peer = run.channelPeer ?: ChannelPeer(LocalChannel.ID, "phone-owner", run.conversationId)
    ResultDelivery.prepare(outbox, channelFor(peer, run.triggerWindowKey != null), peer, result, run.sharedFiles.value)
    return result
}

internal suspend fun TaskService.notifyResult(run: TaskRun, result: Delivery.Result): DeliveryState {
    val peer = run.channelPeer ?: ChannelPeer(LocalChannel.ID, "phone-owner", run.conversationId)
    val started = SystemClock.elapsedRealtime()
    val delivered = ResultDelivery.send(outbox, channelFor(peer, run.triggerWindowKey != null), peer, result)
    val finished = SystemClock.elapsedRealtime()
    val sinceReady = if (run.resultReadyAtMs > 0) finished - run.resultReadyAtMs else -1
    Log.i(TAG, "result $delivered: delivery ${finished - started} ms, since ready $sinceReady ms")
    return delivered
}

/**
 * The scheduled task failed again this time. The number of consecutive failed connections reached [FAILURE_STREAK_NOTICE] times or more. This is the total number of times (including this time):
 * The notification title indicates the number of consecutive failures and reminds you to pause or modify, so as not to only see an ordinary failure every time. When no records can be found, it will be counted as if there are no consecutive failures.
 */
internal fun TaskService.failureStreak(run: TaskRun, end: TaskState): Int? {
    val key = run.triggerWindowKey ?: return null
    if (end is TaskState.Succeeded || end == TaskState.Cancelled) return null
    val streak = runCatching { TriggerRuntime.failureStreakBefore(this, key) }.getOrDefault(0) + 1
    return streak.takeIf { it >= FAILURE_STREAK_NOTICE }
}

internal fun TaskService.action(run: TaskRun, title: String, action: String, code: Int): Notification.Action {
    val pi = PendingIntent.getService(
        this, code + SLOT_STRIDE * run.slot, Intent(this, TaskService::class.java).setAction(action).putExtra(EXTRA_RUN, run.key),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return Notification.Action.Builder(null, title, pi).build()
}

internal fun TaskService.openApp(threadId: String? = null) = openApp(this, threadId)
