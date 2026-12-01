package com.hmx.assistant.task

import com.hmx.assistant.i18n.tr
import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import com.hmx.assistant.core.action.ConfirmChoice
import com.hmx.assistant.R
import com.hmx.assistant.chat.ConversationStore
import com.hmx.assistant.task.ConfirmationCopy
import com.hmx.assistant.task.ConfirmationNotifier
import com.hmx.assistant.core.agent.AgentLoop
import com.hmx.assistant.core.agent.FailKind
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.run.ChannelPeer
import com.hmx.assistant.core.run.Channel
import com.hmx.assistant.core.run.Delivery
import com.hmx.assistant.core.run.RunId
import com.hmx.assistant.core.run.SendOutcome
import com.hmx.assistant.core.run.ChannelInteraction
import com.hmx.assistant.core.run.RunProvenance
import com.hmx.assistant.core.run.RunOrigin
import com.hmx.assistant.core.run.Attendance
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.settings.MaxPause
import com.hmx.assistant.takeover.Takeover
import com.hmx.assistant.ui.MainActivity
import com.hmx.assistant.settings.ui.StatusCopy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import java.time.LocalTime
import com.hmx.assistant.core.cap.web.KeptPageClose

/**
 * This notification is sent and shines in the notification bar as usual, but does not sound, vibrate, or pop up the banner: Use the system's group reminder rules (only the group summary reminder is allowed, this is an ordinary notification in the group,
 * There is no summary in the group), which is the same as the system's own "silent notification"; no channel change, no new channel. It is available from Android 8 onwards, and can be used on all systems supported by MAX.
 */
internal fun Notification.Builder.alertQuietly(): Notification.Builder =
    setGroup(QUIET_GROUP).setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)

internal fun Notification.Builder.applyScheduledQuietHours(context: Context): Notification.Builder =
    if (FeatureFlags.get(context).scheduledQuietHours().isQuietAt(LocalTime.now())) alertQuietly() else this

private const val QUIET_GROUP = "com.hmx.assistant.quiet"

/**
 * Foreground service: Run tasks on the Agent virtual screen, the status and execution of a single task are in [TaskRun], and running tasks are registered in [TaskRegistry].
 * Tasks from different dialogues can be run at the same time. The upper limit of the total number is shown in [TaskCapacity]. Exceeding tasks will be queued (no matter where they are submitted from, they will not be lost);
 * The number of tasks that can be operated simultaneously on the mobile phone is limited by the mobile phone seats ([TaskCenter.seats], see [ParallelCapability] for the number of seats, each occupying one virtual screen.
 * Each task has a set of notifications (the number and button request code are separated by [TaskRun.slot], and the button carries the conversation number),
 * The foreground resident notification is a progress notification for one of the tasks. When there are several tasks at the same time, it indicates "n tasks are in progress".
 * The screen is always on when the task is running ([KeepAwake], system settings and brightness are not changed); the target App is muted during the task (the original mode is persistent and will be restored at the next startup after abnormal exit),
 * AgentLoop's gate is implemented by [TaskGate]: turning off the screen/locking the screen and waiting to be unlocked. When App is moved to the home screen or the mobile operation assistant is disconnected, it will be paused until the user clicks "Continue".
 * Agent Send an eye-catching notice when requesting takeover or asking questions. For the takeover process, see [Takeover].
 *
 * The front-end service type used specialUse:dataSync has a daily upper limit of 6 hours in Android 15 and the semantics are inconsistent;
 * specialUse No runtime restrictions, just specify the subtype in the manifest.
 */
class TaskService : Service() {
    internal val taskState: TaskCenterState get() = (application as com.hmx.assistant.MaxApp).taskState
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /** Low-memory devices: The total number of tasks and mobile phone seats are placed more tightly; it is only checked once, and the number of seats is no longer touched by system services when reading in the lock. */
    internal val lowRam by lazy { getSystemService(ActivityManager::class.java).isLowRamDevice }
    internal val center by lazy {
        val app = application as com.hmx.assistant.MaxApp
        val wsOf: (String) -> String = { id -> com.hmx.assistant.chat.WorkspaceResolver.resolveFor(app, id).wire }
        TaskCenter<TaskRun>(
            ::limit, { it.conversationId }, { it.key }, app.runStore,
            app.resources, app.followUpQueue,
            workspaceOf = { wsOf(it.conversationId) },
            resolveWorkspace = wsOf,
            seatCount = { seatLimit().max },
        ) { c, g ->
            TaskRun(c, g, this, scope, freeSlot())
        }
    }
    internal val outbox get() = (application as com.hmx.assistant.MaxApp).outbox
    internal val localChannel by lazy { localDeliveryChannel(scheduled = false) }
    internal val scheduledLocalChannel by lazy { localDeliveryChannel(scheduled = true) }

    /** The permanent notification at the front desk belongs to which task; keep it after the end until it is changed to another task. */
    @Volatile internal var foreground: TaskRun? = null
    internal val notifyLock = Any()
    internal val workflowStarts = AtomicInteger()
    @Volatile internal var lastStartId = 0

    internal val clipLock get() = center.clipLock
    internal val takeoverQueue get() = center.takeoverQueue
    internal fun rememberRecord(run: TaskRun, recordId: String) = center.markRecord(run, recordId)
    /** Always-on screen lock shared by several tasks. */
    internal val wakeLock by lazy { SharedWakeLock(ScreenWakeLock(this)) }
    /** CPU lock shared by several tasks (and workflow steps in dispatch): turn off the screen and continue running in Doze; each holds a copy, see [KeepAwake]. */
    internal val cpuWake by lazy { SharedWakeLock(CpuWakeLock(this, "MAX:run")) }

    internal fun reservePackage(pkg: String, runKey: String, stillUsed: () -> Boolean) = center.reserve(pkg, runKey, stillUsed)
    internal fun packageFree(pkg: String, runKey: String, stillUsed: () -> Boolean) = center.appFree(pkg, runKey, stillUsed)
    internal suspend fun awaitPackage(pkg: String, runKey: String, timeoutMs: Long, free: suspend () -> Boolean) =
        center.awaitApp(pkg, runKey, timeoutMs, free)

    internal fun interaction(threadId: String, source: ChannelPeer? = null): ChannelInteraction {
        val peer = source ?: ChannelPeer(LocalChannel.ID, "phone-owner", threadId)
        return ChannelInteraction(outbox, channelFor(peer), peer)
    }

    /** The page left in the background after the task is completed (see [com.hmx.assistant.cap.web.PageKeeper]): When left, the service will not return, and the foreground notification will be replaced by it. */
    internal val keeper get() = (application as com.hmx.assistant.MaxApp).pageKeeper

    internal fun otherRunHasDisplay(run: TaskRun) = center.running().any { it !== run && it.displayId.value >= 0 }
    internal fun hasActiveRuns() = center.running().isNotEmpty()
    internal fun hasQueuedRuns() = center.queued().isNotEmpty()

    // ---------- Automatically lock back the phone after unlocking the task ----------

    /** Lock return obligation: Leave it until the last running or queued task ends; it will hang until the system confirms that it is locked. */
    internal val taskRelock = TaskRelock()
    internal val relockMutex = Mutex()

    internal val pocketGuard by lazy { com.hmx.assistant.pocket.PocketGuardManager(this) }

    internal fun publishRuns() {
        val r = center.runs()
        pocketGuard.setTasksActive(center.running().isNotEmpty())
        taskState._runs.value = r
        taskState._activeConversations.value = r.map { it.conversationId }
    }

    internal fun id(base: Int, run: TaskRun) = base + SLOT_STRIDE * run.slot

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannels(this)
        // The remaining page has changed: the notification has changed; when it is turned off and there are no tasks, it exits the foreground and stops the service.
        // Only follow "keep → change/turn off": the "no" at the beginning does not count, so as not to rush to stop the service with the task that is starting
        scope.launch {
            var had = false
            keeper.page.collect { p ->
                if (p == null && !had) return@collect
                had = p != null
                onKeptPage(p)
            }
        }
        // Unfinished runs are processed when App is started; only one step is added here (only done once in the process), and the run currently running is excluded.
        if (!FeatureFlags.get(this).quitRequested()) {
            (application as com.hmx.assistant.MaxApp).runRecovery.recover(center.runs().map { RunId(it.key) }.toSet())
        }
    }

    internal fun waitKeyOf(intent: Intent) = intent.getIntExtra(EXTRA_WAIT_KEY, -1).takeIf { it >= 0 }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        // The system resubmits old startup requests, notification buttons, or external portals may end up here after a complete exit: no actions are processed, and no services are allowed to persist.
        if (FeatureFlags.get(this).quitRequested()) {
            if (intent?.action == ACTION_START_TRIGGER) TriggerHandoffWake.release()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        // The notification button carries the task number and only acts on that task (it will not take effect after it has ended); the button in the application acts on the displayed task
        val run = if (intent?.hasExtra(EXTRA_RUN) == true) intent.getStringExtra(EXTRA_RUN)?.let(center::byKey) else taskState.shownRun
        when (intent?.action) {
            ACTION_START -> begin(intent.getStringExtra(EXTRA_GOAL).orEmpty(), intent.getStringExtra(EXTRA_CONVERSATION),
                messageId = intent.getStringExtra(EXTRA_MESSAGE_ID), brief = intent.getStringExtra(EXTRA_BRIEF))
            ACTION_ENQUEUE_FOLLOWUP -> {
                val thread = intent.getStringExtra(EXTRA_CONVERSATION)
                val text = intent.getStringExtra(EXTRA_GOAL).orEmpty()
                val id = intent.getStringExtra(EXTRA_MESSAGE_ID) ?: java.util.UUID.randomUUID().toString()
                val source = QueuedSource.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_SOURCE) }
                    ?: QueuedSource.Explicit
                if (thread != null && text.isNotBlank()) queueFollowUp(thread, text, id, source)
            }
            ACTION_DRAIN_FOLLOWUPS -> drainReady(intent.getStringExtra(EXTRA_CONVERSATION))
            // The tasks that start running should take their own CPU lock ([launch]) on the spot; those who queue up and cannot start due to suspension will stop here: you can let go of the ones you held up when dispatching
            ACTION_START_TRIGGER -> try {
                begin(intent.getStringExtra(EXTRA_GOAL).orEmpty(), intent.getStringExtra(EXTRA_CONVERSATION),
                    provenance = RunProvenance(RunOrigin.Trigger, Attendance.Unattended),
                    triggerKey = intent.getStringExtra(EXTRA_TRIGGER_KEY),
                    triggerActionGoal = intent.getStringExtra(EXTRA_TRIGGER_ACTION),
                    triggerThreadId = intent.getStringExtra(EXTRA_TRIGGER_THREAD),
                    triggerCondition = intent.getStringExtra(EXTRA_TRIGGER_CONDITION),
                    preauthorizedCallNumber = intent.getStringExtra(EXTRA_PREAUTHORIZED_CALL_NUMBER))
            } finally { TriggerHandoffWake.release() }
            ACTION_START_WORKFLOW -> {
                workflowStarts.incrementAndGet()
                keepForeground()
                // You can turn off the screen and not fall asleep between claiming the step and handing over the task; after the step starts, the task will continue to support you.
                val cpu = cpuWake.lease().also { it.acquire() }
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    val workflows = (application as com.hmx.assistant.MaxApp).workflows
                    val attemptId = intent.getStringExtra(EXTRA_WORKFLOW_ATTEMPT).orEmpty()
                    try {
                        val dispatch = withContext(Dispatchers.IO) {
                            workflows.store.claim(attemptId)?.also {
                                ConversationStore.shared(this@TaskService).setTitle(it.conversationId, it.step.title)
                            }
                        }
                        if (dispatch != null) {
                            if (teachingBlocks()) withContext(Dispatchers.IO) { workflows.complete(attemptId, false, "", "start_failed") }
                            else withContext(Dispatchers.Main) {
                                begin(getString(R.string.workflow_step_prompt, dispatch.step.instruction, dispatch.input, dispatch.previous),
                                    dispatch.conversationId, workflowAttemptId = dispatch.attemptId)
                            }
                        }
                    } catch (e: CancellationException) {
                        (application as com.hmx.assistant.MaxApp).workflowInterrupted(attemptId)
                        throw e
                    } catch (e: Exception) {
                        withContext(Dispatchers.IO) { workflows.complete(attemptId, false, "", "start_failed") }
                    } finally {
                        cpu.release()
                        if (workflowStarts.decrementAndGet() == 0 && !taskState._busy.value && keeper.page.value == null) stopSelf(lastStartId)
                    }
                }
                return START_NOT_STICKY
            }
            ACTION_START_MCP -> intent.getStringExtra(EXTRA_MCP_ID)?.let { id ->
                if ((application as com.hmx.assistant.MaxApp).remoteTasks.claimStart(id)) {
                    begin(intent.getStringExtra(EXTRA_GOAL).orEmpty(), intent.getStringExtra(EXTRA_CONVERSATION),
                        provenance = RunProvenance(RunOrigin.Mcp,
                            Attendance.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_ATTENDANCE) } ?: Attendance.Unattended),
                        mcpExternalId = id)
                }
            }
            ACTION_START_CHANNEL -> {
                val peer = ChannelPeer(intent.getStringExtra(EXTRA_CHANNEL_ID).orEmpty(),
                    intent.getStringExtra(EXTRA_PEER_ID).orEmpty(), intent.getStringExtra(EXTRA_CONVERSATION).orEmpty())
                begin(intent.getStringExtra(EXTRA_GOAL).orEmpty(), peer.threadId,
                    provenance = RunProvenance(RunOrigin.Channel, Attendance.Reachable),
                    channelPeer = peer, channelMessageId = intent.getStringExtra(EXTRA_CHANNEL_MESSAGE_ID))
            }
            ACTION_CANCEL_MCP -> intent.getStringExtra(EXTRA_MCP_ID)?.let { id -> center.runs().firstOrNull { it.mcpExternalId == id } }
                ?.let { r -> if (center.cancelIfQueued(r)) cancelQueued(r) else r.cancel() }
            ACTION_CANCEL -> if (run != null && center.cancelIfQueued(run)) cancelQueued(run) else run?.cancel()
            ACTION_PAUSE_ALL -> stopForPause()
            ACTION_STOP_CHANNEL_THREAD -> stopChannelThread(intent.getStringExtra(EXTRA_CHANNEL_ID).orEmpty(),
                intent.getStringExtra(EXTRA_CONVERSATION).orEmpty())
            ACTION_RESUME -> run?.resume()
            ACTION_TAKE_OVER -> run?.takeOver(waitKeyOf(intent))
            ACTION_HAND_BACK -> run?.handBack(waitKeyOf(intent))
            ACTION_FINISHED_MYSELF -> run?.finishedMyself(waitKeyOf(intent))
            ACTION_SKIP -> run?.skip(waitKeyOf(intent))
            ACTION_PUT_ASIDE -> run?.putAside(waitKeyOf(intent))
            ACTION_ANSWER -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REPLY)?.toString()
                    ?: intent.getStringExtra(EXTRA_ANSWER)
                if (!text.isNullOrBlank()) run?.answer(text.trim(), ::answerTooLate)
            }
            ACTION_CLOSE_KEPT_PAGE -> keeper.close(KeptPageClose.User)
            ACTION_APPROVE, ACTION_DECLINE -> {
                val key = if (intent.hasExtra(ConfirmationNotifier.EXTRA_REQUEST)) intent.getIntExtra(ConfirmationNotifier.EXTRA_REQUEST, 0) else null
                run?.confirm(if (intent.action == ACTION_APPROVE) ConfirmChoice.Once else ConfirmChoice.Deny, key)
            }
        }
        if (workflowStarts.get() == 0 && !taskState._busy.value && keeper.page.value == null) stopSelf(startId)
        return START_NOT_STICKY
    }

    /**
     * Redraw the notification as it currently stands. Multiple coroutines will be called, serially and get the latest status in the lock:
     * Otherwise, the party holding the old state may send it out again after the new state has removed the notification.
     */
    internal fun refreshNotifications(run: TaskRun) {
        synchronized(notifyLock) {
            val shown = run.shownState() ?: return
            if (!shown.isActive() || center.isQueued(run)) return
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(id(ID_PROGRESS, run), progressNotification(run, shown))
            val attention = attentionNotification(run, shown)
            if (attention != null) nm.notify(id(ID_ATTENTION, run), attention) else nm.cancel(id(ID_ATTENTION, run))
        }
    }

    override fun onDestroy() {
        pocketGuard.close()
        TriggerHandoffWake.release()
        scope.cancel()
        // If the service is gone, the process cannot be sustained: close the remaining page and note it down in the conversation.
        keeper.close(KeptPageClose.AppExit)
        getSystemService(NotificationManager::class.java).cancel(ID_KEPT)
        if (center.runs().isNotEmpty()) {
            // After the interruption, take care of the aftermath on the spot (timing window, supplementary delivery, notification, writing into the dialogue): the process is still there and will not wait for the next startup; use App level scope, and the service will be completed even if the service is gone.
            center.store.interruptUnfinished()
            val app = application as com.hmx.assistant.MaxApp
            center.runs().forEach { r -> r.workflowAttemptId?.let(app::workflowInterrupted) }
            center.runs().forEach { r -> r.mcpExternalId?.let { app.remoteTasks.ended(it, TaskState.Failed(tr(R.string.task_interrupted), FailKind.Interrupted), r.steers.value, r.runId.value, r.sharedFiles.value) } }
            (application as com.hmx.assistant.MaxApp).runRecovery.settleInterrupted()
            taskState._state.value = TaskState.Failed(tr(R.string.task_interrupted), FailKind.Interrupted)
            taskState._runs.value = emptyList()
            taskState._activeConversations.value = emptyList()
            taskState.shownRun = null
        }
        taskState._busy.value = false // must not keep blocking new tasks even if cleanup is cancelled
        runCatching { TriggerRuntime.recoverAfterServiceStop(this) }
            .onFailure { Log.w(TAG, "could not recover trigger windows after service stop", it) }
        super.onDestroy()
    }

    companion object {
        /** Create a notification channel; repeated creation has no side effects. App is also used for recovery at startup, so it does not depend on the service instance. */
        internal fun ensureChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            val names = mapOf(CHANNEL_PROGRESS to tr(R.string.channel_progress), CHANNEL_RESULT to tr(R.string.channel_result), CHANNEL_ATTENTION to tr(R.string.channel_attention))
            // The old result channel has been built at a lower level, App cannot be adjusted higher; replace it with the new one id, and delete the old one to avoid adding another item in the settings.
            nm.deleteNotificationChannel(OLD_CHANNEL_RESULT)
            CHANNEL_IMPORTANCE.forEach { (id, importance) -> nm.createNotificationChannel(NotificationChannel(id, names.getValue(id), importance)) }
        }

        internal fun openApp(context: Context, threadId: String? = null): PendingIntent = PendingIntent.getActivity(
            context, threadId?.hashCode() ?: 0, openAppIntent(context, threadId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** Open MAX; go directly to that conversation when giving [threadId]. Notifications and suspension capsules are shared. */
        internal fun openAppIntent(context: Context, threadId: String? = null): Intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply { if (threadId != null) setIdentifier(threadId).putExtra(MainActivity.EXTRA_OPEN_CONVERSATION, threadId) }

        /** The next number of the result notification (used in a loop). */
        internal fun nextResultId() = ID_RESULT_FIRST + resultCount.getAndIncrement() % RESULT_IDS

        /**
         * The results and prompts are sent as notifications (the ones in the service are shared with App for recovery at startup); [resultId] is the number of the result notification.
         * When [ownResult] is false, the result will not be notified: the front desk is following this run and will be reported by it (see [ownResultNotice]).
         */
        internal fun notifyDelivery(context: Context, delivery: Delivery, resultId: Int, scheduled: Boolean = false, ownResult: Boolean = true): SendOutcome {
            val nm = context.getSystemService(NotificationManager::class.java)
            when (delivery) {
                // When MAX is in the foreground (the user is looking at the chat page), the task completion notification will not pop up, and the results will only be displayed within the application; the notification will be retained when switching to other App (#731).
                is Delivery.Result -> if (!MainActivity.foreground && ownResult) nm.notify(resultId, Notification.Builder(context, CHANNEL_RESULT)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(delivery.title)
                    .setContentText(delivery.text)
                    .setStyle(Notification.BigTextStyle().bigText(delivery.text))
                    .setContentIntent(openApp(context, delivery.threadId))
                    .setAutoCancel(true)
                    .apply { if (scheduled) applyScheduledQuietHours(context) }
                    .build())
                is Delivery.Notice -> nm.notify(nextResultId(), Notification.Builder(context, CHANNEL_RESULT)
                    .setSmallIcon(R.drawable.ic_notification).setContentTitle("MAX")
                    .setContentText(delivery.text).setContentIntent(openApp(context, delivery.threadId)).setAutoCancel(true)
                    .apply { if (scheduled) applyScheduledQuietHours(context) }
                    .build())
                is Delivery.Ask, is Delivery.Progress, is Delivery.Image -> {}
            }
            return SendOutcome.Delivered
        }

        /** The time limit for follow-up questions and answers: handed over to AgentLoop, the number of minutes written on the notice and card also comes from here. */
        const val INPUT_TIMEOUT_MS = AgentLoop.DEFAULT_INPUT_TIMEOUT_MS
        const val INPUT_TIMEOUT_MINUTES = INPUT_TIMEOUT_MS / 60_000
        const val ACTION_START = "com.hmx.assistant.task.START"
        const val ACTION_ENQUEUE_FOLLOWUP = "com.hmx.assistant.task.ENQUEUE_FOLLOWUP"
        const val ACTION_DRAIN_FOLLOWUPS = "com.hmx.assistant.task.DRAIN_FOLLOWUPS"
        const val ACTION_START_TRIGGER = "com.hmx.assistant.task.START_TRIGGER"
        internal const val ACTION_START_WORKFLOW = "com.hmx.assistant.task.START_WORKFLOW"
        internal const val EXTRA_WORKFLOW_ATTEMPT = "workflow_attempt"
        const val ACTION_START_MCP = "com.hmx.assistant.task.START_MCP"
        const val ACTION_START_CHANNEL = "com.hmx.assistant.task.START_CHANNEL"
        const val ACTION_CANCEL_MCP = "com.hmx.assistant.task.CANCEL_MCP"
        const val ACTION_CANCEL = "com.hmx.assistant.task.CANCEL"
        internal const val ACTION_PAUSE_ALL = "com.hmx.assistant.task.PAUSE_ALL"
        internal const val ACTION_STOP_CHANNEL_THREAD = "com.hmx.assistant.task.STOP_CHANNEL_THREAD"
        const val ACTION_RESUME = "com.hmx.assistant.task.RESUME"
        const val ACTION_TAKE_OVER = "com.hmx.assistant.task.TAKE_OVER"
        const val ACTION_HAND_BACK = "com.hmx.assistant.task.HAND_BACK"
        const val ACTION_FINISHED_MYSELF = "com.hmx.assistant.task.FINISHED_MYSELF"
        const val ACTION_SKIP = "com.hmx.assistant.task.SKIP"
        /** Press the system return key on the web page takeover interface: leave it alone for now and return to wait for takeover. */
        const val ACTION_PUT_ASIDE = "com.hmx.assistant.task.PUT_ASIDE"
        /** To take over the "number of times to wait" with the notification button, see [Takeover.waitKey]. */
        const val EXTRA_WAIT_KEY = "com.hmx.assistant.task.WAIT_KEY"
        const val ACTION_ANSWER = "com.hmx.assistant.task.ANSWER"
        const val ACTION_APPROVE = "com.hmx.assistant.task.APPROVE"
        /** Close the page (button on the notification) that remains in the background after the task is completed. */
        const val ACTION_CLOSE_KEPT_PAGE = "com.hmx.assistant.task.CLOSE_KEPT_PAGE"
        const val ACTION_DECLINE = "com.hmx.assistant.task.DECLINE"
        /** If the scheduled task fails so many times in a row (including this time), the result notification will indicate the continuous failure. */
        internal const val FAILURE_STREAK_NOTICE = 3
        internal const val EXTRA_GOAL = "goal"
        internal const val EXTRA_MESSAGE_ID = "message_id"
        internal const val EXTRA_BRIEF = "brief"
        internal const val EXTRA_SOURCE = "source"
        internal const val EXTRA_CONVERSATION = "conversation"
        internal const val EXTRA_TRIGGER_KEY = "trigger_key"
        internal const val EXTRA_TRIGGER_ACTION = "trigger_action"
        internal const val EXTRA_TRIGGER_THREAD = "trigger_thread"
        internal const val EXTRA_TRIGGER_CONDITION = "trigger_condition"
        internal const val EXTRA_PREAUTHORIZED_CALL_NUMBER = "preauthorized_call_number"
        internal const val EXTRA_MCP_ID = "mcp_id"
        internal const val EXTRA_ATTENDANCE = "attendance"
        internal const val EXTRA_CHANNEL_ID = "channel_id"
        internal const val EXTRA_PEER_ID = "peer_id"
        internal const val EXTRA_CHANNEL_MESSAGE_ID = "channel_message_id"
        internal const val EXTRA_ANSWER = "answer"
        /** The number of the task to which the notification button belongs ([TaskRun.key]). */
        const val EXTRA_RUN = "com.hmx.assistant.task.RUN"
        /** Wait for up to this long for the user to answer and confirm, and then press Disagree (the task will not always be pending when not next to the phone, and it will never automatically agree). */
        const val CONFIRM_TIMEOUT_MS = 15 * 60_000L
        internal const val KEY_REPLY = "reply"
        const val CHANNEL_ATTENTION = "task_attention"
        const val CHANNEL_PROGRESS = "task_progress"
        const val CHANNEL_RESULT = "task_result_v2"
        internal const val OLD_CHANNEL_RESULT = "task_result"
        /** The level of each notification channel when it is established; "need you" (takeover, question, confirmation) and results should pop up, and the progress should be kept quiet. If the user lowers the value later, App cannot be changed back. */
        internal val CHANNEL_IMPORTANCE = mapOf(
            CHANNEL_PROGRESS to NotificationManager.IMPORTANCE_LOW,
            CHANNEL_RESULT to NotificationManager.IMPORTANCE_HIGH,
            CHANNEL_ATTENTION to NotificationManager.IMPORTANCE_HIGH,
        )
        internal const val ID_PROGRESS = 1
        internal const val ID_ATTENTION = 3
        /** The resident notification of the page left in the background (there is only one page globally, regardless of slot). */
        internal const val ID_KEPT = 4
        /** The number shared by the unlocking guard and the lockback failure warning (one globally, the warning replaces the guard). */
        internal const val ID_RELOCK = 5
        /** The grace period for waiting for the home screen to be idle before locking back: When the user has moved the home screen during the waiting period, it will be locked only if there is no further movement during this period. */
        internal const val RELOCK_IDLE_GRACE_MS = 5_000L
        /** The number of times and interval to wait for system confirmation after the lockback action is issued. */
        internal const val RELOCK_POLL_TRIES = 20
        internal const val RELOCK_POLL_MS = 100L
        internal const val REQUEST_CLOSE_KEPT = 99
        /** The task notification number and request code of the n slot are increased by n × it; the first slot is the same as when only one task is run. */
        internal const val SLOT_STRIDE = 100
        /** The number segment of the result notification in parallel is outside the slot number; it is used cyclically, and up to this many pieces can be left at the same time. */
        internal const val ID_RESULT_FIRST = 10_000
        internal const val RESULT_IDS = 1_000
        internal val resultCount = AtomicInteger()
        internal val TAKEOVER_QUEUED: String get() = tr(R.string.task_takeover_queued)
        internal const val TAG = "MaxTask"
        val TOO_OLD: String get() = tr(R.string.task_too_old)
        internal val PREPARING: String get() = tr(R.string.runtime_preparing)
        val SHELL_DIED: String get() = tr(R.string.task_shell_died)

        /** Which of the loop's states can be written out by publishing. */
        internal fun loopMayPublish(state: TaskState) = state.isActive()

        /** Starts only the persisted, claimable workflow attempt named by this ID. */
        fun startWorkflow(context: Context, attemptId: String) {
            check(!FeatureFlags.get(context).quitRequested())
            context.startForegroundService(Intent(context, TaskService::class.java).setAction(ACTION_START_WORKFLOW)
                .putExtra(EXTRA_WORKFLOW_ATTEMPT, attemptId))
        }

        /**
         * Start a task; queue when other conversations are busy. messageId is treated as interrupt if it is not empty.
         * [goal] is the user's original words; [brief] is the supplementary explanation attached when the front desk dispatches the task. The description of MAX is entered into the task context and should not be used as the user's original words.
         */
        fun start(context: Context, goal: String, conversationId: String? = null, messageId: String? = null, brief: String? = null) {
            if (FeatureFlags.get(context).quitRequested()) return
            context.startForegroundService(
                Intent(context, TaskService::class.java).setAction(ACTION_START)
                    .apply { startExtras(goal, conversationId, messageId, brief).forEach { (k, v) -> putExtra(k, v) } },
            )
        }

        /** [start] Several items are included in the request sent; none are included. */
        internal fun startExtras(goal: String, conversationId: String?, messageId: String?, brief: String?): List<Pair<String, String>> =
            listOfNotNull(EXTRA_GOAL to goal, conversationId?.let { EXTRA_CONVERSATION to it },
                messageId?.let { EXTRA_MESSAGE_ID to it }, brief?.let { EXTRA_BRIEF to it })

        /**
         * The user explicitly selected "queuing": first write the original message into the persistent ledger on the caller, and then let the service claim it.
         * When the background service is blocked by the system, the queue items have been safely saved and can be run again next time the conversation is opened.
         * [startIfIdle] Just place the order for fake: The original task is still waiting for the completion of the previous unrelated task and cannot be started before it.
         */
        fun enqueueFollowUp(context: Context, conversationId: String, messageId: String, text: String,
            source: QueuedSource = QueuedSource.Explicit, startIfIdle: Boolean = true): Boolean {
            if (text.isBlank() || FeatureFlags.get(context).quitRequested() || MaxPause.get(context).paused()) return false
            val app = context.applicationContext as? com.hmx.assistant.MaxApp ?: return false
            val item = QueuedFollowUp(messageId, conversationId, text, System.currentTimeMillis(), source)
            if (!app.followUpQueue.add(item)) return false
            if (startIfIdle) runCatching {
                context.startService(
                    Intent(context, TaskService::class.java).setAction(ACTION_ENQUEUE_FOLLOWUP)
                        .putExtra(EXTRA_GOAL, text).putExtra(EXTRA_CONVERSATION, conversationId)
                        .putExtra(EXTRA_MESSAGE_ID, messageId).putExtra(EXTRA_SOURCE, source.name),
                )
            }
            return true
        }

        /** When opening a conversation: This conversation still has the next item in the queue and there are no tasks running, so let the service pick up the next item and start it. */
        fun drainFollowUps(context: Context, conversationId: String) {
            if (FeatureFlags.get(context).quitRequested() || MaxPause.get(context).paused()) return
            val app = context.applicationContext as? com.hmx.assistant.MaxApp ?: return
            if (!app.followUpQueue.contains(conversationId)) return
            runCatching {
                context.startService(
                    Intent(context, TaskService::class.java).setAction(ACTION_DRAIN_FOLLOWUPS)
                        .putExtra(EXTRA_CONVERSATION, conversationId),
                )
            }
        }

        /** [checkGoal] is the read-only check target, [condition] is the original user condition text for human viewing; the action still uses [goal]. */
        fun startTrigger(context: Context, goal: String, threadId: String, windowKey: String,
            checkGoal: String? = null, condition: String? = null, preauthorizedCallNumber: String? = null) {
            if (FeatureFlags.get(context).quitRequested()) return
            val checking = checkGoal != null
            // As soon as the alarm clock broadcast ends, the system will no longer support CPU: until the service has processed the startup (see [TriggerHandoffWake])
            TriggerHandoffWake.hold(context)
            try {
                context.startForegroundService(Intent(context, TaskService::class.java).setAction(ACTION_START_TRIGGER)
                    .putExtra(EXTRA_GOAL, checkGoal ?: goal).putExtra(EXTRA_CONVERSATION, threadId)
                    .putExtra(EXTRA_TRIGGER_KEY, windowKey).putExtra(EXTRA_TRIGGER_THREAD, threadId)
                    .apply {
                        if (checking) putExtra(EXTRA_TRIGGER_ACTION, goal).putExtra(EXTRA_TRIGGER_CONDITION, condition)
                        if (!preauthorizedCallNumber.isNullOrBlank()) {
                            putExtra(EXTRA_PREAUTHORIZED_CALL_NUMBER, preauthorizedCallNumber)
                        }
                    })
            } catch (e: Exception) {
                TriggerHandoffWake.release()
                throw e
            }
        }

        /** Tasks handed over from the channel retain the reply address; the message number is persisted and deduplicated by the registry. */
        fun startChannel(context: Context, peer: ChannelPeer, messageId: String, goal: String) {
            if (FeatureFlags.get(context).quitRequested()) return
            context.startForegroundService(Intent(context, TaskService::class.java).setAction(ACTION_START_CHANNEL)
                .putExtra(EXTRA_GOAL, goal).putExtra(EXTRA_CONVERSATION, peer.threadId)
                .putExtra(EXTRA_CHANNEL_ID, peer.channelId).putExtra(EXTRA_PEER_ID, peer.peerId)
                .putExtra(EXTRA_CHANNEL_MESSAGE_ID, messageId))
        }

        /** The task handed over by the computer ([RemoteTaskHub]): recorded in the dialogue [conversation], the source is recorded as MCP. */
        fun startMcp(context: Context, goal: String, conversation: String, externalId: String, attendance: Attendance) {
            if (FeatureFlags.get(context).quitRequested()) return
            context.startForegroundService(Intent(context, TaskService::class.java).setAction(ACTION_START_MCP)
                .putExtra(EXTRA_GOAL, goal).putExtra(EXTRA_CONVERSATION, conversation)
                .putExtra(EXTRA_MCP_ID, externalId).putExtra(EXTRA_ATTENDANCE, attendance.name))
        }

        fun cancelMcp(context: Context, externalId: String) {
            val state = (context.applicationContext as com.hmx.assistant.MaxApp).taskState
            if (state.runs.value.none { it.mcpExternalId == externalId }) return
            context.startService(Intent(context, TaskService::class.java).setAction(ACTION_CANCEL_MCP)
                .putExtra(EXTRA_MCP_ID, externalId))
        }

        /**
         * The user has just paused MAX (the mark has been written): the persistent queue is cleared; if there are still tasks (running or queued) in the service, stop them all.
         * After that, the [pausedBlocks] at the service door blocked all new starts.
         */
        fun pauseAll(context: Context) {
            val app = context.applicationContext as? com.hmx.assistant.MaxApp ?: return
            app.followUpQueue.clear()
            if (app.taskState.runs.value.isEmpty()) return
            runCatching { context.startService(Intent(context, TaskService::class.java).setAction(ACTION_PAUSE_ALL)) }
        }

        /**
         * The channel owner issued a stop command: stop the running and queued tasks in the channel conversation, the queued messages that have not yet started, and return to stop a few items (counted at this moment).
         * There is no service without a mission.
         */
        fun stopChannelThread(context: Context, peer: ChannelPeer): Int {
            val app = context.applicationContext as? com.hmx.assistant.MaxApp ?: return 0
            val count = app.taskState.runs.value.count { it.channelPeer.sameThread(peer) } +
                app.followUpQueue.pendingFor(peer.threadId).count { it.channelPeer.sameThread(peer) }
            if (count == 0) return 0
            runCatching {
                context.startService(Intent(context, TaskService::class.java).setAction(ACTION_STOP_CHANNEL_THREAD)
                    .putExtra(EXTRA_CHANNEL_ID, peer.channelId).putExtra(EXTRA_CONVERSATION, peer.threadId))
            }.onFailure { return 0 }
            return count
        }

        /** [runKey] See [send]; The button in the application carries the task number of the dialogue on the screen and will not fall to other tasks. */
        fun cancel(context: Context, runKey: String? = null) = send(context, ACTION_CANCEL, runKey = runKey)

        /** The user clicks "Continue": the moved App will be moved back to the MAX screen. */
        fun resume(context: Context, runKey: String? = null) = send(context, ACTION_RESUME, runKey = runKey)

        /** "I'll handle it": Move App to the home screen and restore its sound. */
        fun takeOver(context: Context, waitKey: Int? = null, runKey: String? = null) = send(context, ACTION_TAKE_OVER, waitKey, runKey)

        /** "Handed": Move back to the virtual screen, mute the sound again, Agent Read the screen to verify before continuing. */
        fun handBack(context: Context, waitKey: Int? = null, runKey: String? = null) = send(context, ACTION_HAND_BACK, waitKey, runKey)

        /** "I finished it myself": Move back to the virtual screen, Agent only verify the results and end. */
        fun finishedMyself(context: Context, waitKey: Int? = null, runKey: String? = null) =
            send(context, ACTION_FINISHED_MYSELF, waitKey, runKey)

        /** "Skip": Do not handle this step. Agent After receiving "Return did not occur", change the method yourself or report it truthfully. */
        fun skip(context: Context, waitKey: Int? = null, runKey: String? = null) = send(context, ACTION_SKIP, waitKey, runKey)

        fun putAside(context: Context, waitKey: Int? = null, runKey: String? = null) = send(context, ACTION_PUT_ASIDE, waitKey, runKey)

        /** Answer Agent's question (ask_user). */
        fun answer(context: Context, text: String, runKey: String? = null) {
            if (!stateFor(context, runKey).isActive()) return
            context.startService(
                Intent(context, TaskService::class.java).setAction(ACTION_ANSWER).putExtra(EXTRA_ANSWER, text)
                    .apply { if (runKey != null) putExtra(EXTRA_RUN, runKey) },
            )
        }

        /** The declaration with approval number [key] ([ConfirmationNotifier.requestKey]) will not count if it has been replaced by another declaration. */
        fun approve(context: Context, key: Int, runKey: String? = null) = confirm(context, ACTION_APPROVE, key, runKey)

        /** Disagree: Agent Don’t try this operation again, report the current situation and end it. */
        fun decline(context: Context, key: Int, runKey: String? = null) = confirm(context, ACTION_DECLINE, key, runKey)

        internal fun confirm(context: Context, action: String, key: Int, runKey: String?) {
            if (!stateFor(context, runKey).isActive()) return
            context.startService(
                Intent(context, TaskService::class.java).setAction(action).putExtra(ConfirmationNotifier.EXTRA_REQUEST, key)
                    .apply { if (runKey != null) putExtra(EXTRA_RUN, runKey) },
            )
        }

        /** The status of the task at this moment; when the task is no longer available, it is Idle (the action is invalid). [runKey] When empty, it is the task being displayed. */
        internal fun stateFor(context: Context, runKey: String?): TaskState {
            val state = (context.applicationContext as com.hmx.assistant.MaxApp).taskState
            return if (runKey == null) state.state.value else state.runs.value.firstOrNull { it.key == runKey }?.state?.value ?: TaskState.Idle
        }

        /** When [runKey] is empty, it acts on the displayed task, otherwise it only acts on the task. */
        internal fun send(context: Context, action: String, waitKey: Int? = null, runKey: String? = null) {
            if (!stateFor(context, runKey).isActive()) return
            context.startService(
                Intent(context, TaskService::class.java).setAction(action).apply {
                    if (waitKey != null) putExtra(EXTRA_WAIT_KEY, waitKey)
                    if (runKey != null) putExtra(EXTRA_RUN, runKey)
                },
            )
        }

        internal fun TaskState.isActive() = when (this) {
            TaskState.Idle, is TaskState.Succeeded, is TaskState.Failed, TaskState.Cancelled -> false
            else -> true
        }

        internal fun resultDelivery(deliveryId: String, threadId: String, end: TaskState, failureStreak: Int?): Delivery.Result {
            val (title, text) = describe(end)
            return if (failureStreak == null) Delivery.Result(deliveryId, threadId, text, title = title)
            else Delivery.Result(deliveryId, threadId, "$text\n${tr(R.string.trigger_failed_streak_hint)}",
                title = tr(R.string.trigger_failed_streak, failureStreak))
        }

        /** The title and body of the notification; [appLabel] replace the package name with App. */
        internal fun describe(state: TaskState, appLabel: (String) -> String = { it }): Pair<String, String> = when (state) {
            TaskState.Idle -> "MAX" to ""
            is TaskState.Running -> tr(R.string.task_running) to (state.progress?.let(StatusCopy::progress) ?: when {
                state.step == 0 -> state.note
                else -> tr(R.string.task_step_note, state.step, state.note).trimEnd(':', ' ')
            })
            is TaskState.Held -> when {
                state.reason == TaskGate.LOCKED -> tr(R.string.task_wait_unlock) to tr(R.string.task_wait_unlock_body)
                state.reason.queued -> tr(R.string.chat_queued) to state.reason.why
                state.reason.waitingSeat -> tr(R.string.task_running) to state.reason.why
                state.reason.resumable -> tr(R.string.chat_paused) to state.reason.why
                else -> tr(R.string.chat_waiting_for_you) to state.reason.why
            }
            is TaskState.WaitingTakeover -> tr(R.string.takeover_title) to state.message
            is TaskState.WaitingInput -> tr(R.string.input_title) to state.prompt
            is TaskState.WaitingConfirmation -> ConfirmationCopy.title(state.request) to ConfirmationCopy.body(state.request, appLabel(state.request.app))
            is TaskState.Succeeded ->
                if (!state.doubtful) tr(R.string.task_done) to state.answer
                else tr(R.string.chat_unverified) to (state.note?.let { tr(R.string.task_reason, it) + "\n" }.orEmpty() + state.answer)
            is TaskState.Failed -> tr(R.string.task_not_done) to state.reason
            TaskState.Cancelled -> tr(R.string.task_stopped) to tr(R.string.task_stopped_body)
        }
    }
}
