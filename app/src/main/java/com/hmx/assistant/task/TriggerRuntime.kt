package com.hmx.assistant.task

import com.hmx.assistant.i18n.tr
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.hmx.assistant.MaxApp
import com.hmx.assistant.R
import com.hmx.assistant.chat.ConversationStore
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.ui.MainActivity
import com.hmx.assistant.core.trigger.Scheduled
import com.hmx.assistant.core.trigger.TriggerDefinition
import com.hmx.assistant.core.trigger.TriggerEngine
import com.hmx.assistant.core.trigger.ConditionOutcome
import com.hmx.assistant.core.trigger.TriggerSnapshot
import com.hmx.assistant.core.trigger.TriggerWindowState
import com.hmx.assistant.core.trigger.rescheduledTo
import com.hmx.assistant.core.trigger.EditedSchedule
import com.hmx.assistant.core.trigger.afterCheck
import com.hmx.assistant.core.trigger.conditionCheckGoal
import com.hmx.assistant.core.trigger.revertFire
import com.hmx.assistant.core.run.PauseFlag
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.settings.MaxPause
import java.io.File
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** A thin shell for the Android alarm clock; time and deduplication are determined by persistence TriggerStore, and the alarm clock broadcast can be repeated. */
object TriggerRuntime {
    private var recovered = false
    /** Save and set the alarm; when the system does not allow the alarm to be on time (the alarm may not be on time or cannot be woken up), the user will be directed to turn it on once, and the results will tell the truth whether there is any prompt. */
    @Synchronized fun schedule(context: Context, definition: TriggerDefinition, replaceExisting: Boolean = false): Scheduled {
        val store = store(context)
        if (replaceExisting) check(store.edit(definition)) { tr(R.string.trigger_deleted) }
        else store.upsert(definition)
        engine(context, store).rearm(System.currentTimeMillis())
        val granted = canScheduleExactly(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // Only when the notification is actually sent is it considered a reminder; if it is not sent, try again next time.
        val notified = ExactAlarmGuide.shouldPrompt(granted, prefs.getBoolean(PROMPTED, false)) && promptExactAlarm(context)
        if (notified) prefs.edit().putBoolean(PROMPTED, true).apply()
        return Scheduled(granted, notified)
    }

    /** Model editing is still limited to this conversation; it is saved after review in the same lock, and plans that have been deleted or changed ownership cannot be written back. */
    @Synchronized fun edit(context: Context, threadId: String, id: String,
        change: (TriggerDefinition) -> TriggerDefinition): EditedSchedule? {
        val current = store(context).get(id)?.takeIf { it.threadId == threadId } ?: return null
        val plan = change(current)
        if (plan.id != id || plan.threadId != threadId) return null
        return EditedSchedule(plan, schedule(context, plan, replaceExisting = true))
    }

    /** The system's "Alarm Clock and Reminder" authorization page (from Android 12). */
    fun exactAlarmSettings(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** The first time I created a scheduled task without permission: send a notification and click to open the authorization page (the task runs in the background and does not jump directly to the page). Return notification has been sent. */
    private fun promptExactAlarm(context: Context): Boolean {
        val notifications = context.getSystemService(NotificationManager::class.java)
        if (!notifications.areNotificationsEnabled()) return false
        TaskService.ensureChannels(context)
        val open = PendingIntent.getActivity(context, PROMPTED.hashCode(), exactAlarmSettings(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return runCatching { notifications.notify(PROMPTED.hashCode(), Notification.Builder(context, TaskService.CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(ExactAlarmGuide.TITLE)
            .setContentText(ExactAlarmGuide.BODY).setStyle(Notification.BigTextStyle().bigText(ExactAlarmGuide.BODY))
            .setContentIntent(open).setAutoCancel(true).build()) }
            .onFailure { Log.w("MaxTrigger", "exact alarm prompt failed", it) }.isSuccess
    }

    @Synchronized fun rearm(context: Context) {
        if (FeatureFlags.get(context).quitRequested()) arm(context, null)
        else engine(context, store(context)).rearm(System.currentTimeMillis())
    }

    /** When exiting completely, only the system alarm clock will be cancelled, and the plan and pending ledger will not be changed; next time you open App, [rearm] will continue to schedule. */
    @Synchronized fun suspendAlarms(context: Context) = arm(context, null)

    @Synchronized fun fire(context: Context) {
        // The broadcast that has been sent may arrive later than the exit: do not claim the time period, and do not send reminders. You can still restore it according to the original ledger after reopening.
        if (FeatureFlags.get(context).quitRequested()) {
            arm(context, null)
            return
        }
        engine(context, store(context)).fire(System.currentTimeMillis())
    }

    /** After the device time zone changes, the local time plan following the old device time zone is recalculated to the new time zone; other time zones are explicitly pinned. Without a baseline (first time use) just note the current time zone. */
    @Synchronized fun syncTimeZone(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val current = ZoneId.systemDefault().id
        val previous = prefs.getString(KEY_DEVICE_ZONE, null)
        prefs.edit().putString(KEY_DEVICE_ZONE, current).apply()
        if (previous == null || previous == current) return
        engine(context, store(context)).rezone(System.currentTimeMillis(), previous, ZoneId.of(current))
    }

    @Synchronized fun delivered(context: Context, key: String) {
        val store = store(context)
        store.mark(key, TriggerWindowState.Delivered)
        store.retireDeliveredOneShots()
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun actionFailed(context: Context, key: String, reason: String) {
        val store = store(context)
        if (store.windows().none { it.key == key }) return
        store.mark(key, TriggerWindowState.Failed, reason.take(160))
        engine(context, store).rearm(System.currentTimeMillis())
    }

    /** During the pause period, when the task service door is reached (the user paused after distribution and before running): it will be recorded as "skipped due to pause", and there will be no make-up run after resumption. */
    @Synchronized fun skippedPaused(context: Context, key: String) {
        val store = store(context)
        if (store.windows().none { it.key == key }) return
        store.mark(key, TriggerWindowState.Skipped, PauseFlag.REASON)
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun interrupted(context: Context, key: String, reason: String) {
        val store = store(context)
        if (!store.mark(key, TriggerWindowState.Unknown, reason)) return
        store.windows().firstOrNull { it.key == key }?.let { window ->
            store.get(window.triggerId)?.let { trigger ->
                if (!hasSavedResult(context, key)) runCatching { reportUncertain(context, trigger, key) }
                    .onFailure { Log.w("MaxTrigger", "could not report interrupted task", it) }
            }
        }
        engine(context, store).rearm(System.currentTimeMillis())
    }

    /** The service can stop after a result is persisted while outcome judging still runs in the app scope. */
    @Synchronized fun recoverAfterServiceStop(context: Context) {
        val store = store(context)
        recoverActive(context, store, "task service stopped before result confirmation")
        rearm(context)
    }

    @Synchronized fun checked(context: Context, key: String, goal: String, threadId: String, outcome: ConditionOutcome) {
        val store = store(context)
        val window = store.windows().firstOrNull { it.key == key && it.state == TriggerWindowState.Dispatched } ?: return
        if (outcome is ConditionOutcome.Error) {
            store.mark(window.key, TriggerWindowState.Failed, outcome.reason)
            return
        }
        outcome as ConditionOutcome.Checked
        // The user has paused when the inspection is completed: no action is performed, and the conclusion of this inspection is not recorded (the next inspection after recovery will be compared as usual)
        if (MaxPause.get(context).paused()) {
            store.mark(window.key, TriggerWindowState.Skipped, PauseFlag.REASON)
            return
        }
        val trigger = store.get(window.triggerId) ?: return
        val decision = trigger.afterCheck(outcome, System.currentTimeMillis(), slotMs = window.dueAtMs)
        store.upsert(decision.next)
        if (!decision.fire) {
            store.mark(window.key, TriggerWindowState.Skipped, decision.reason)
            return
        }
        store.mark(window.key, TriggerWindowState.ActionDispatched)
        try { TaskService.startTrigger(context, goal, threadId, key, null, null, trigger.preauthorizedCallNumber) }
        catch (e: Exception) { reportStartFailure(context, store, trigger, window.key, e, before = trigger) }
    }

    @Synchronized fun list(context: Context): List<TriggerDefinition> = store(context).all()

    /** The plan failed several times before this one at [key], see [com.hmx.assistant.core.trigger.failureStreakBefore]. */
    @Synchronized fun failureStreakBefore(context: Context, key: String): Int = com.hmx.assistant.core.trigger.failureStreakBefore(store(context).windows(), key)

    fun canScheduleExactly(context: Context): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    @Synchronized fun snapshot(context: Context): TriggerSnapshot = store(context).let {
        TriggerSnapshot(it.all(), it.windows())
    }

    /** Pause or resume; return false when it cannot be changed (there is no such plan, resume the one-time plan that was run), see [TriggerEngine.setEnabled]. */
    @Synchronized fun setEnabled(context: Context, id: String, enabled: Boolean): Boolean =
        store(context).let { engine(context, it).setEnabled(id, enabled, System.currentTimeMillis()) }

    @Synchronized fun remove(context: Context, id: String) {
        val store = store(context)
        store.remove(id)
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun reschedule(context: Context, id: String, nextAtMs: Long) {
        val store = store(context)
        store.get(id)?.let { trigger ->
            store.upsert(trigger.rescheduledTo(nextAtMs))
        }
        engine(context, store).rearm(System.currentTimeMillis())
    }

    @Synchronized fun runNow(context: Context, id: String) {
        val store = store(context)
        val trigger = store.get(id) ?: error(tr(R.string.trigger_deleted))
        if (MaxPause.get(context).paused()) error(tr(R.string.pause_blocked_plan))
        val window = store.claimNow(id, System.currentTimeMillis()) ?: error(tr(R.string.trigger_busy))
        try {
            if (trigger.reminderText != null) deliverReminder(context, store, trigger, window.key)
            else TaskService.startTrigger(context, trigger.goal, trigger.threadId, window.key,
                trigger.conditionCheckGoal(ZoneId.systemDefault()), trigger.conditionGoal, trigger.preauthorizedCallNumber)
            store.mark(window.key, TriggerWindowState.Dispatched)
        } catch (e: Exception) {
            reportStartFailure(context, store, trigger, window.key, e)
            throw e
        } finally {
            engine(context, store).rearm(System.currentTimeMillis())
        }
    }

    private fun store(context: Context): FileTriggerStore {
        val store = FileTriggerStore(File(context.filesDir, "triggers-v3.json"))
        if (!recovered) {
            recoverActive(context, store, "process restarted before result was confirmed")
            recovered = true
        }
        return store
    }

    private fun recoverActive(context: Context, store: FileTriggerStore, reason: String) {
        store.windows().filter { it.state in setOf(
            TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched,
        ) }.forEach {
            val trigger = store.get(it.triggerId)
            if (trigger?.reminderText != null) {
                runCatching { deliverReminder(context, store, trigger, it.key) }
                    .onFailure { error -> store.mark(it.key, TriggerWindowState.Unknown, error::class.simpleName) }
            } else {
                store.mark(it.key, TriggerWindowState.Unknown, reason)
                if (trigger != null && !hasSavedResult(context, it.key))
                    runCatching { reportUncertain(context, trigger, it.key) }
                        .onFailure { error -> Log.w("MaxTrigger", "could not report recovered task", error) }
            }
        }
    }

    private fun engine(context: Context, store: FileTriggerStore) = TriggerEngine(store,
        { at -> arm(context, at) }, isIdle = { !((context.applicationContext as MaxApp).taskState.busy.value) },
        paused = MaxPause.get(context)) { trigger, window ->
            if (trigger.reminderText != null) deliverReminder(context, store, trigger, window.key)
            else try { TaskService.startTrigger(context, trigger.goal, trigger.threadId, window.key,
                    trigger.conditionCheckGoal(ZoneId.systemDefault()), trigger.conditionGoal, trigger.preauthorizedCallNumber) }
                catch (e: Exception) { reportStartFailure(context, store, trigger, window.key, e); throw e }
        }

    private fun deliverReminder(context: Context, store: FileTriggerStore, trigger: TriggerDefinition, key: String) {
        val text = trigger.reminderText ?: return
        val conversations = ConversationStore.shared(context)
        val runId = "reminder:$key"
        if (conversations.turns(trigger.threadId).none { it.runId == runId }) {
            conversations.append(trigger.threadId, Turn(trigger.goal, text, "succeeded", runId = runId))
        }
        notifyLocal(context, trigger.threadId, key, tr(R.string.trigger_reminder), text)
        store.mark(key, TriggerWindowState.Delivered)
        store.retireDeliveredOneShots()
    }

    private fun reportStartFailure(context: Context, store: FileTriggerStore, trigger: TriggerDefinition,
        key: String, error: Exception, before: TriggerDefinition? = null) {
        val message = tr(R.string.trigger_not_started_body)
        Log.w("MaxTrigger", "scheduled task could not start", error)
        store.mark(key, TriggerWindowState.Failed, tr(R.string.trigger_start_failed))
        if (before != null) store.get(trigger.id)?.let { store.upsert(it.revertFire(before)) }
        val conversations = ConversationStore.shared(context)
        val runId = "schedule-failed:$key"
        if (conversations.turns(trigger.threadId).none { it.runId == runId }) {
            conversations.append(trigger.threadId, Turn(trigger.goal, message, "failed", runId = runId))
        }
        notifyLocal(context, trigger.threadId, key, tr(R.string.trigger_not_started), message)
    }

    private fun hasSavedResult(context: Context, key: String): Boolean =
        (context.applicationContext as MaxApp).runStore.all().any {
            it.triggerWindowKey == key && it.reply != null
        }

    private fun reportUncertain(context: Context, trigger: TriggerDefinition, key: String) {
        val message = tr(R.string.trigger_interrupted_body)
        val conversations = ConversationStore.shared(context)
        val runId = "schedule-uncertain:$key"
        if (conversations.turns(trigger.threadId).none { it.runId == runId }) {
            conversations.append(trigger.threadId, Turn(trigger.goal, message, "unverified", runId = runId))
        }
        notifyLocal(context, trigger.threadId, key, tr(R.string.trigger_unconfirmed), message)
    }

    private fun notifyLocal(context: Context, threadId: String, key: String, title: String, text: String) {
        val notifications = context.getSystemService(NotificationManager::class.java)
        TaskService.ensureChannels(context)
        val open = PendingIntent.getActivity(context, key.hashCode(),
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_CONVERSATION, threadId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (notifications.areNotificationsEnabled()) {
            runCatching { notifications.notify(key.hashCode(), Notification.Builder(context, TaskService.CHANNEL_RESULT)
                .setSmallIcon(R.drawable.ic_notification).setContentTitle(title)
                .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open).setAutoCancel(true).applyScheduledQuietHours(context).build()) }
                .onFailure { Log.w("MaxTrigger", "reminder notification failed", it) }
        }
    }

    private fun arm(context: Context, atMs: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val intent = Intent(context, TriggerAlarmReceiver::class.java).setAction(ACTION)
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        alarms.cancel(pending)
        val at = atMs?.takeUnless { FeatureFlags.get(context).quitRequested() }
        if (at != null) {
            if (canScheduleExactly(context)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }

    private const val ACTION = "com.hmx.assistant.task.TRIGGER_ALARM"
    private const val PREFS = "triggers"
    private const val PROMPTED = "exact_alarm_prompted"
    private const val KEY_DEVICE_ZONE = "device_timezone"
}

/** Guidance on punctual alarm clock permissions: It will only remind you once when it is not turned on, and then it will always be written on the scheduled task page. */
object ExactAlarmGuide {
    val TITLE: String get() = tr(R.string.trigger_alarm_title)
    val BODY: String get() = tr(R.string.trigger_alarm_body)

    fun shouldPrompt(granted: Boolean, prompted: Boolean): Boolean = !granted && !prompted
}

/** During the goAsync period of the alarm clock broadcast, the system supports CPU for App; the period dispatched to the task service is supported by [TriggerHandoffWake]. */
class TriggerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.hmx.assistant.task.TRIGGER_ALARM") return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { TriggerRuntime.fire(context.applicationContext) }
            catch (e: Exception) { Log.e("MaxTrigger", "alarm dispatch failed", e) }
            finally { pending.finish() }
        }
    }
}
