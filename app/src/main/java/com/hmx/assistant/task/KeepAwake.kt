package com.hmx.assistant.task

import android.content.Context
import android.os.PowerManager
import com.hmx.assistant.core.agent.TaskState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

interface WakeLockPort {
    fun acquire()
    fun release()
}

/**
 * The screen does not turn off when the task is running: hold the screen wake lock without changing any system settings or brightness.
 * After the screen is turned off, the system will discard the injected touches and then lock it, so Agent cannot let the screen turn off automatically while working;
 * However, the screen does not have to be fully bright when the user is not operating. It will dim as usual when the system times out (see [ScreenWakeLock]).
 *
 * It is only held when Running (including waiting for another task to finish a certain App) and waiting for the virtual screen behind other tasks. The screen does not need to be Agent on when waiting for takeover/answer/continue/unlock,
 * Release it after holding [GRACE_MS](the user is most likely about to handle it, so don't let the screen go dark in front of them), and re-hold it when the task continues to run.
 * End, failure, and cancellation are released immediately. The lock follows the process: MAX The system automatically takes back the lock when exiting abnormally, and no persistent recovery is required.
 * The user can still turn off the screen by pressing the power button (without ACQUIRE_CAUSES_WAKEUP). At this time, gate will make the task wait for unlocking.
 *
 * The CPU lock ([CpuWakeLock) of the task uses the same set of rules, but keepThroughEnd: holds it from the start to the end of the task (the results are delivered and the ledger is recorded).
 * When you handle it, let it go after the grace period has passed. Don't let a task waiting for an answer be kept up all night CPU.
 */
class KeepAwake(
    private val lock: WakeLockPort,
    private val scope: CoroutineScope,
    /** When it reaches the final state (and Idle before starting the run), it will continue to be held until [close]:CPU. The lock must be held until the result is delivered and the timer is recorded; the screen lock is not used. */
    private val keepThroughEnd: Boolean = false,
) {
    private var held = false
    private var pendingRelease: Job? = null
    private var closed = false

    @Synchronized
    fun onState(state: TaskState) {
        if (closed) return
        when (state) {
            is TaskState.Running -> hold()
            // Wait for the virtual screen behind other tasks: still working, no need for you to deal with it, still holding it;
            // If you release it after a grace period, once the task is over and you release it, the screen may turn off on the spot, and you will have to wait until it is unlocked when you start building the screen.
            // Waiting for a mobile phone seat does not count: you may wait for how long (the person occupying the seat may be waiting for your reply), and do not hold the screen for other tasks; turn off the screen after getting the seat and proceed with normal unlocking
            is TaskState.Held -> if (state.reason.queued) hold() else releaseLater()
            TaskState.Idle, is TaskState.Succeeded, is TaskState.Failed, TaskState.Cancelled -> if (keepThroughEnd) hold() else release()
            else -> releaseLater()
        }
    }

    private fun hold() {
        pendingRelease?.cancel()
        pendingRelease = null
        if (!held) {
            lock.acquire()
            held = true
        }
    }

    private fun releaseLater() {
        if (held && pendingRelease == null) {
            pendingRelease = scope.launch {
                delay(GRACE_MS)
                synchronized(this@KeepAwake) {
                    pendingRelease = null
                    release()
                }
            }
        }
    }

    @Synchronized
    fun release() {
        pendingRelease?.cancel()
        pendingRelease = null
        if (held) {
            lock.release()
            held = false
        }
    }

    /** Task ends: Release and ignore any state reached afterward (late release in the bypass coroutine cannot retake the lock). */
    @Synchronized
    fun close() {
        closed = true
        release()
    }

    companion object {
        const val GRACE_MS = 30_000L
    }
}

/**
 * Several tasks share a screen lock: each task gets a copy of [lease], which is acquired when the first one is held and released when the last one is released.
 * Remember whether you took each copy. Repeated acquisition or release will not be counted.
 */
class SharedWakeLock(private val lock: WakeLockPort) {
    private var count = 0

    fun lease(): WakeLockPort = object : WakeLockPort {
        private var held = false

        override fun acquire() {
            synchronized(this@SharedWakeLock) {
                if (held) return
                held = true
                if (count++ == 0) lock.acquire()
            }
        }

        override fun release() {
            synchronized(this@SharedWakeLock) {
                if (!held) return
                held = false
                if (--count == 0) lock.release()
            }
        }
    }
}

/**
 * The screen lock uses SCREEN_DIM_WAKE_LOCK: to keep the screen on, and the system will dim it as usual when the user does not touch the phone for a period of time.
 * Once the user touches it, it returns to the original brightness. The system brightness is not changed or brightened. When dimming, the screen is still open and interactive.
 * The injected touch is still delivered; Agent is operating another virtual display screen, and the input there is not affected by the brightness of the main screen.
 * This type of lock has been marked as deprecated (recommended window FLAG_KEEP_SCREEN_ON), but MAX does not have its own window when running tasks in the background.
 * Such locks held by the front-end service are still valid.
 */
class ScreenWakeLock(context: Context) : WakeLockPort {
    private val lock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(LEVEL, "MAX:task")
        .apply { setReferenceCounted(false) }

    override fun acquire() = lock.acquire(MAX_HOLD_MS)
    override fun release() { if (lock.isHeld) lock.release() }

    companion object {
        /** Keep the screen on but allow the system to dim by timeout. */
        @Suppress("DEPRECATION")
        const val LEVEL = PowerManager.SCREEN_DIM_WAKE_LOCK

        /** The upper limit is set to prevent any path from missing the release; it is normally released by the task status. */
        private const val MAX_HOLD_MS = 6 * 60 * 60 * 1000L
    }
}

/**
 * CPU Wake lock (PARTIAL_WAKE_LOCK): Turn off the screen, Doze also allows the network and inference of the task to continue without lighting up the screen.
 * Like the screen lock, it is divided into [SharedWakeLock] by [SharedWakeLock], each task holds one copy and is placed according to the task status (see [KeepAwake]'s keepThroughEnd);
 * [MAX_HOLD_MS] Just missed the secret when releasing.
 */
class CpuWakeLock(context: Context, tag: String) : WakeLockPort {
    private val lock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)
        .apply { setReferenceCounted(false) }

    override fun acquire() = lock.acquire(MAX_HOLD_MS)
    override fun release() { if (lock.isHeld) lock.release() }

    companion object {
        private const val MAX_HOLD_MS = 6 * 60 * 60 * 1000L
    }
}

/**
 * Scheduled dispatch to CPU wake-up between task service takeovers. After the alarm clock broadcast ends, the system will no longer support CPU for App,
 * The front-end service's onStartCommand and the task's own CPU lock are all after this: the dispatcher ([TaskService.startTrigger]) takes it first,
 * The service will be released after processing this startup (starting, queuing, or unable to start due to pause/exit); it will be automatically released when the service does not start up at [HANDOFF_MS].
 * There is only one distribution window to support, so the whole process is not counted: if it comes twice in a row, the deadline will be pushed back.
 */
internal object TriggerHandoffWake {
    private var lock: PowerManager.WakeLock? = null

    @Synchronized fun hold(context: Context) {
        val l = lock ?: context.applicationContext.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MAX:trigger-handoff")
            .apply { setReferenceCounted(false) }.also { lock = it }
        l.acquire(HANDOFF_MS)
    }

    @Synchronized fun release() { lock?.takeIf { it.isHeld }?.release() }

    const val HANDOFF_MS = 60_000L
}
