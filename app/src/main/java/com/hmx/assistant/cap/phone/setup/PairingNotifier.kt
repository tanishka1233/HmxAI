package com.hmx.assistant.cap.phone.setup

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.hmx.assistant.R
import com.hmx.assistant.core.device.shell.BuiltinShellFix
import com.hmx.assistant.core.device.shell.BuiltinShellStatus
import com.hmx.assistant.core.device.shell.PairingChannelHealth
import com.hmx.assistant.core.device.shell.PairingDiscovery
import com.hmx.assistant.core.device.shell.PhoneSetupFlow
import com.hmx.assistant.ui.MainActivity
import com.hmx.assistant.settings.ui.PhoneSetupCopy
import com.hmx.assistant.setup.PairingCodeReceiver

/** What should be displayed in the pairing notification at this time. */
sealed interface PairingNotice {
    /**
     * "Enter pairing code" with input box; [error] is the reason why it failed last time and what to do. The input box remains as it is.
     * When [quiet] is true, it will only be placed in the notification bar and will not sound or play: prepare the pairing window before it is found (see [of]).
     */
    data class EnterCode(val port: Int?, val error: String? = null, val quiet: Boolean = false) : PairingNotice
    data object Working : PairingNotice
    data object Done : PairingNotice
    /** Failed to connect after pairing: Go back to MAX to see what to do. */
    data class Problem(val title: String) : PairingNotice

    companion object {
        /**
         * Only used during the time the user is pairing ([PairingCoordinator] is on). The input box pops up only when the pairing window is found;
         * While you're still looking, quietly put one in the notification bar (without the port, and then look for it when pairing): The system may freeze MAX in the background after switching to system settings,
         * Once the window is found, the message cannot be sent. The user needs to pull down the notification bar to find it;
         * Failures in the pairing stage (code incorrect, expired, window closed) will be left in the notification and refilled; failures in re-pairing (pairing failure) will also be given an input box after finding the pairing window.
         * It is the same as the barrier-free code reading (PairingScreen.attempt). If you are still looking for it, prepare it quietly first. If otherwise, please return MAX.
         */
        fun of(status: BuiltinShellStatus, discovery: PairingDiscovery): PairingNotice? {
            val port = (discovery as? PairingDiscovery.Found)?.port
            return when (status) {
                BuiltinShellStatus.Running -> Done
                BuiltinShellStatus.Connecting -> Working
                // The user paused MAX: from playing the pairing code notification.
                BuiltinShellStatus.Paused -> null
                is BuiltinShellStatus.Failed -> when {
                    status.reason.duringPairing -> EnterCode(port, PhoneSetupCopy.notifyRetry(status.reason))
                    status.fix == BuiltinShellFix.RePair && port != null -> EnterCode(port)
                    status.fix == BuiltinShellFix.RePair && discovery == PairingDiscovery.Searching -> EnterCode(null, quiet = true)
                    else -> Problem(PhoneSetupCopy.failure(status.reason).title)
                }
                BuiltinShellStatus.NotPaired, BuiltinShellStatus.WirelessDebuggingOff -> when (discovery) {
                    is PairingDiscovery.Found -> EnterCode(discovery.port)
                    PairingDiscovery.Searching -> EnterCode(null, quiet = true)
                    PairingDiscovery.Idle -> null
                }
            }
        }

        /** When reading the pairing code without any obstacles, the code-filling notification will appear after so long. It has probably already been matched, so don't bother me. */
        const val AUTO_READ_GRACE_MS = 5_000L
        /** If no one fills in the code-filling notification after it pops up, it will pop up again after such a long time; it can be up to [MAX_REALERTS] times without refreshing the screen. */
        val REALERT_MS = listOf(8_000L, 20_000L, 40_000L)
        val MAX_REALERTS = REALERT_MS.size

        /** How long to wait before issuing [notice]. When accessibility is not turned on, the pairing window will pop up when it is found, and it will not wait; the one that has been quietly prepared will not wait (it must be done before the process is frozen). */
        fun delayBefore(notice: PairingNotice, autoRead: Boolean): Long =
            if (notice is EnterCode && autoRead && !notice.quiet) AUTO_READ_GRACE_MS else 0L

        /** Already reminded [sent] times, how long will it be before next time? null means no more reminders. */
        fun realertAfter(notice: PairingNotice, sent: Int): Long? = if (notice is EnterCode && !notice.quiet) REALERT_MS.getOrNull(sent) else null

        /**
         * [PairingCoordinator] A calculation when following the status update notification: which one should be displayed at this time, and whether to stop following it after it is displayed.
         * When the code is filled in and pairing has not started ([submitted]), it will always be "pairing", and it will not end at this time (the same is true if the assistant is running originally, and the status will change after pairing starts);
         * When "re-pairing", the old running state is not considered to be properly paired ([PhoneSetupFlow.effectiveStatus]). The assistant is running but not re-pairing until it ends.
         */
        fun follow(
            status: BuiltinShellStatus,
            discovery: PairingDiscovery,
            repairing: Boolean,
            submitted: Boolean,
            paused: Boolean = false,
        ): Pair<PairingNotice?, Boolean> =
            if (paused) null to true
            else if (submitted) Working to false
            else of(PhoneSetupFlow.effectiveStatus(status, repairing), discovery) to (status == BuiltinShellStatus.Running && !repairing)
    }
}

/** There is already a matching channel in the system; [userSet] is the importance of the user changing it himself. */
data class ChannelSnapshot(val id: String, val importance: Int, val userSet: Boolean)

/** How to deal with paired channels: [Create] Create new [id](high priority); [Use] Use existing [id], [health] is what it looks like now. */
sealed interface ChannelPlan {
    val id: String
    val health: PairingChannelHealth

    data class Create(override val id: String) : ChannelPlan {
        override val health: PairingChannelHealth get() = PairingChannelHealth.Ready
    }

    data class Use(override val id: String, override val health: PairingChannelHealth) : ChannelPlan
}

/**
 * Selection of paired channels (pure function, easy for testing). After the channel importance is established App cannot be changed:
 * If the old version is not built high enough and the user has not touched it, just replace it with a new one id and rebuild it; if the user has lowered or turned it off by himself, he will not change it back and will be prompted by the boot page.
 */
object PairingChannel {
    /** Used channels id, the later the channel is, the newer it is; for newly installed channels, just use the last one. */
    val IDS = listOf("pairing_code", "pairing_alert")
    /** For earlier versions of channels, delete them as soon as you see them to avoid adding another item in the settings. */
    const val LEGACY = "pairing"

    fun plan(existing: List<ChannelSnapshot>): ChannelPlan {
        val current = existing.filter { it.id in IDS }.maxByOrNull { IDS.indexOf(it.id) }
            ?: return ChannelPlan.Create(IDS.last())
        val newer = IDS.getOrNull(IDS.indexOf(current.id) + 1)
        return when {
            current.importance == NotificationManager.IMPORTANCE_NONE -> ChannelPlan.Use(current.id, PairingChannelHealth.Off)
            current.importance >= NotificationManager.IMPORTANCE_HIGH -> ChannelPlan.Use(current.id, PairingChannelHealth.Ready)
            current.userSet -> ChannelPlan.Use(current.id, PairingChannelHealth.Lowered)
            newer != null -> ChannelPlan.Create(newer)
            else -> ChannelPlan.Use(current.id, PairingChannelHealth.Lowered)
        }
    }
}

/**
 * Pairing notification: high priority, with sound and vibration (listen to the system during Do Not Disturb), pops up above the pairing window in the system settings;
 * Use RemoteInput for the input box, so the user does not need to leave the pairing window. The entered code is given to [PairingCodeInput].
 */
object PairingNotifier {
    const val KEY_CODE = "pairing_code"
    const val EXTRA_PORT = "pairing_port"
    private const val ID = 4401
    private const val DONE_TIMEOUT_MS = 8_000L
    /** The code-filling notification can stay up to this long (the same length as the matching window), and App will not stay hanging even if it is killed. */
    private const val INPUT_TIMEOUT_MS = 10 * 60_000L
    private const val TAG = "MaxPairing"
    /**
     * Put the quietly prepared code-filling notices into a group, and only let the group summary sound: if there is no summary in the group, it will not sound or play (minSdk The mute method on 29,
     * Same as AndroidX's setSilent on older systems). Do not create another low-priority channel: Some systems fold low-priority notifications into "unimportant notifications", which is difficult to find.
     */
    private const val QUIET_GROUP = "pairing_quiet"

    /** Make sure there is a paired channel, and go back to the one you want to use (the boot page prompts to open its settings page). */
    fun ensureChannel(context: Context): ChannelPlan {
        val nm = context.getSystemService(NotificationManager::class.java)
        val existing = PairingChannel.IDS.mapNotNull { id ->
            nm.getNotificationChannel(id)?.let { ChannelSnapshot(id, it.importance, it.hasUserSetImportance()) }
        }
        val plan = PairingChannel.plan(existing)
        if (plan is ChannelPlan.Create) {
            nm.createNotificationChannel(
                NotificationChannel(plan.id, PhoneSetupCopy.CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
                    enableVibration(true)
                    setShowBadge(false)
                },
            )
        }
        (PairingChannel.IDS + PairingChannel.LEGACY).filter { it != plan.id }.forEach { id ->
            if (nm.getNotificationChannel(id) != null) nm.deleteNotificationChannel(id)
        }
        return plan
    }

    fun show(context: Context, notice: PairingNotice) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val channel = ensureChannel(context).id
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(open)
        when (notice) {
            is PairingNotice.EnterCode -> {
                val input = RemoteInput.Builder(KEY_CODE).setLabel(PhoneSetupCopy.NOTIFY_INPUT_LABEL).setAllowFreeFormInput(true).build()
                // RemoteInput To fill in the result in Intent, it must be variable
                val reply = PendingIntent.getBroadcast(
                    context, 1,
                    Intent(context, PairingCodeReceiver::class.java).apply { notice.port?.let { putExtra(EXTRA_PORT, it) } },
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                val action = Notification.Action.Builder(null, PhoneSetupCopy.NOTIFY_ACTION, reply)
                    .addRemoteInput(input)
                    .setAllowGeneratedReplies(false)
                    .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY)
                // The screen can be filled in directly without being asked to unlock it first.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) action.setAuthenticationRequired(false)
                val text = notice.error ?: PhoneSetupCopy.NOTIFY_ENTER_TEXT
                b.setContentTitle(PhoneSetupCopy.NOTIFY_ENTER_TITLE)
                    .setContentText(text)
                    .setStyle(Notification.BigTextStyle().bigText(text))
                    .setOngoing(true)
                    // It will ring and pop up every time, including reminders when no one fills in and prompts after incorrect entries.
                    .setOnlyAlertOnce(false)
                    .setTimeoutAfter(INPUT_TIMEOUT_MS)
                    .addAction(action.build())
                if (notice.port != null) b.setSubText(PhoneSetupCopy.NOTIFY_WINDOW_FOUND)
            }
            PairingNotice.Working -> b.setContentTitle(PhoneSetupCopy.NOTIFY_WORKING).setOngoing(true).setOnlyAlertOnce(true)
                .setProgress(0, 0, true)
            PairingNotice.Done -> b.setContentTitle(PhoneSetupCopy.NOTIFY_DONE_TITLE).setContentText(PhoneSetupCopy.NOTIFY_DONE_TEXT)
                .setAutoCancel(true).setOnlyAlertOnce(true).setTimeoutAfter(DONE_TIMEOUT_MS)
            is PairingNotice.Problem -> b.setContentTitle(notice.title).setContentText(PhoneSetupCopy.NOTIFY_PROBLEM_TEXT).setAutoCancel(true)
        }
        // The one that has been prepared quietly: put it in the notification bar, and it will not sound or play (the same is true for high-priority channels, minSdk 29 No setSilent)
        if (notice is PairingNotice.EnterCode && notice.quiet) b.setOnlyAlertOnce(true).setGroup(QUIET_GROUP).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
        // The system will discard the notification if it is not allowed; the guide page asks the user for permission before the pairing step.
        runCatching { nm.notify(ID, b.build()) }.onFailure { Log.w(TAG, "pairing notification not posted", it) }
        // It may or may not play after it is sent: remember the main switch and the importance of the channel (the manufacturer's other "suspended notification" switch cannot be read)
        if (!nm.areNotificationsEnabled()) Log.w(TAG, "notifications are off for MAX; the pairing notice is dropped")
        else nm.getNotificationChannel(channel)?.let { if (it.importance < NotificationManager.IMPORTANCE_HIGH) Log.i(TAG, "pairing channel importance ${it.importance}; it won't pop up") }
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(ID)
    }
}
