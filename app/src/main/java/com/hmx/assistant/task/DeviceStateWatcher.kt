package com.hmx.assistant.task

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import android.view.Display
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Device status: whether the main screen is inoperable (screen off or locked), and whether Agent's App tasks have been moved to the home screen by the user.
 * The system will discard the injected touches after the screen is turned off, so the screen is also treated as "lock screen" when the screen is turned off.
 */
class DeviceStateWatcher(
    context: Context,
    private val topTaskId: (displayId: Int) -> Int,
) {
    private val appContext = context.applicationContext
    private val power = appContext.getSystemService(PowerManager::class.java)
    private val keyguard = appContext.getSystemService(KeyguardManager::class.java)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = LockState({ LockState.Reading(power.isInteractive, keyguard.isKeyguardLocked, keyguard.isDeviceLocked) }, scope)
    val locked: StateFlow<Boolean> = lock.locked

    // Only use broadcast as a signal "it's time to take another look". The status itself is read from the system every time, without relying on broadcast order inference.
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            lock.refresh()
        }
    }

    init {
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            appContext.registerReceiver(receiver, filter)
        }
        lock.refresh() // changes between before and after registration
    }

    /**
     * Poll the top task of the two screens: [taskId] If it is not on top of the virtual screen but on the top of the main screen, it means it has been moved by the user.
     * Each "move" is only sent once, and it will be sent again after it is moved back. This round is skipped when the query fails (shell is disconnected).
     */
    fun taskMovedAway(displayId: Int, taskId: Int): Flow<Unit> = flow {
        var away = false
        while (true) {
            val now = runCatching {
                isMovedAway(topTaskId(displayId), topTaskId(Display.DEFAULT_DISPLAY), taskId)
            }.getOrNull()
            if (now != null) {
                if (now && !away) emit(Unit)
                away = now
            }
            delay(POLL_MS)
        }
    }

    /** This process will reread immediately after waking up/unlocking, without waiting for the next system broadcast. */
    fun refresh() = lock.refresh()

    fun close() {
        runCatching { appContext.unregisterReceiver(receiver) }
        scope.cancel()
    }

    companion object {
        const val POLL_MS = 500L

        internal fun isMovedAway(agentTop: Int, mainTop: Int, taskId: Int) =
            taskId >= 0 && agentTop != taskId && mainTop == taskId
    }
}

/**
 * Whether the home screen is inoperable (screen off or locked). The broadcast comes and is read again; but when unlocked, the system sends USER_PRESENT first,
 * [android.app.KeyguardManager.isKeyguardLocked] You have to wait for the lock screen interface to really go away before it changes. At this moment, what you read is still "locked".
 * There will be no more broadcasts after that. So as long as someone is looking at this status, and the last read was "locked" (turning off the screen is also a type of locked),
 * Just reread every [DeviceStateWatcher.POLL_MS] until it is unlocked. Also reread when the screen is off: SCREEN_ON / USER_PRESENT
 * The task will be missed on some ROM. If you just wait for the broadcast, no event will trigger rereading after the screen is turned on and unlocked, and the task will always stop at "Waiting for you to unlock the phone" (#638).
 * The polling criterion uses [Reading.locked](= screen off or deviceLocked) instead of the keyguardLocked: part ROM on the lock screen.
 * Exit before the device is unlocked (keyguardLocked has changed to false, deviceLocked is still true), if you only look at keyguardLocked, polling will stop early.
 * The task is stuck at "Waiting for you to unlock the phone" (#590 / #627).
 */
internal class LockState(private val read: () -> Reading, scope: CoroutineScope) {
    data class Reading(val interactive: Boolean, val keyguardLocked: Boolean, val deviceLocked: Boolean) {
        /**
         * Lock screen determination uses [android.app.KeyguardManager.isDeviceLocked](whether the device is really locked by PIN/pattern/password),
         * instead of [android.app.KeyguardManager.isKeyguardLocked]. The latter will still report true after some ROM (such as HyperOS) are unlocked,
         * As a result, the task has been stuck at "Waiting for you to unlock the phone" (#590). Sliding to unlock (without credentials) does not count as "locking", and the task can slide open by itself.
         * [keyguardLocked] is still reserved and is only used to determine whether the lock screen interface is still exiting (whether to continue polling and rereading).
         */
        val locked get() = !interactive || deviceLocked
    }

    @Volatile private var last = read()
    private val _locked = MutableStateFlow(last.locked)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    fun refresh() {
        last = read()
        _locked.value = last.locked
    }

    init {
        scope.launch {
            _locked.subscriptionCount.map { it > 0 }.distinctUntilChanged().collectLatest { watched ->
                if (watched) {
                    refresh() // reread once right when the subscription starts, so a stale value (a missed screen-on/unlock) does not survive an extra polling cycle
                    while (watched) {
                        delay(DeviceStateWatcher.POLL_MS)
                        if (last.locked) refresh()
                    }
                }
            }
        }
    }
}
