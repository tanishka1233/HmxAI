package com.hmx.assistant

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import com.hmx.assistant.MaxApp
import com.hmx.assistant.calls.CallStandbyRecoveryJob
import com.hmx.assistant.cap.sandbox.RuntimePreparer
import com.hmx.assistant.mcp.McpService
import com.hmx.assistant.sandbox.SandboxService
import com.hmx.assistant.settings.ChatGptSignInService
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.task.TaskService
import com.hmx.assistant.task.TriggerRuntime
import com.hmx.assistant.wechat.WechatService

/**
 * Complete exit MAX: When the user slides off the interface, or the process is recycled by the system, the accessibility service is still open, and the floating capsule and background tasks will always be there.
 * Here, the user explicitly clicks "Exit" to make a real exit:
 * Note the exit mark ([FeatureFlags.quitRequested]), close the overlay, stop tasks, computer connections and several foreground services, close notifications, and finally end the process.
 * The accessibility service itself is not turned off (it is the user's own system setting, and it will be used next time when MAX is opened); when the system reconnects it, the process waits quietly according to the exit mark.
 * No capsules are drawn, the computer connection is not restored, and the user is not restored until the user opens MAX([resume]).
 */
object MaxQuit {
    private val handler = Handler(Looper.getMainLooper())
    private var exit: Runnable? = null

    /**
     * Exit from here. When the interface is in the foreground, Activity is passed (turn off this screen by the way); when there is no interface, such as floating capsules, the application context is passed.
     * First put away the capsule and stop the service immediately. After [EXIT_DELAY_MS], clear the notification again and end the process. Leave some time for the aftermath of the service stop to be completed.
     * (When the task service is destroyed, it will be marked as interrupted and the page left in the background will be closed).
     */
    fun quit(context: Context) {
        val app = context.applicationContext as MaxApp
        FeatureFlags.get(app).setQuitRequested(true)
        // The floating layer is hung on the accessibility service and may still be alive before the end of the process: remove it on the spot first, don't wait for the process
        runCatching { app.capsule.stopNow() }
        // First remove the system alarm clock and long tasks in the process, and then stop the foreground service; when the service is resubmitted by the system to start the request, it will also reject the work according to the exit mark.
        runCatching { TriggerRuntime.suspendAlarms(app) }
        // The cycle check of incoming call standby is also removed; when reopening MAX, it will be re-arranged according to the original authorization.
        CallStandbyRecoveryJob.reconcile(app, authorized = false)
        runCatching { RuntimePreparer.stop(app) }
        runCatching { app.wechat.stop() }
        // No more notifications will be read when the active capability is on: Please unbind the monitor from the system to prevent the system from pulling up the process again for it.
        runCatching { if (FeatureFlags.get(app).proactive()) app.proactive.pause() }
        runCatching { app.mcp.stopServer() }
        runCatching { app.chatGptSignIn.cancel() }
        runCatching { app.stopService(Intent(app, TaskService::class.java)) }
        runCatching { app.stopService(Intent(app, McpService::class.java)) }
        runCatching { app.stopService(Intent(app, WechatService::class.java)) }
        runCatching { app.stopService(Intent(app, SandboxService::class.java)) }
        runCatching { app.stopService(Intent(app, ChatGptSignInService::class.java)) }
        runCatching { app.stopService(Intent(app, com.hmx.assistant.voice.wake.WakeListenService::class.java)) }
        (context as? Activity)?.finishAndRemoveTask()
        runCatching { app.getSystemService(NotificationManager::class.java)?.cancelAll() }
        scheduleExit(app)
    }

    /**
     * The user opened MAX: again to undo the unexecuted exit, clear the exit mark, and let the capsule and things skipped at startup (the aftermath of the unfinished operation,
     * Operating environment preparation) as usual. The process has been terminated and the system will go here when it is restarted.
     */
    fun resume(context: Context) {
        exit?.let(handler::removeCallbacks)
        exit = null
        val app = context.applicationContext as MaxApp
        val flags = FeatureFlags.get(app)
        if (!flags.quitRequested()) return
        flags.setQuitRequested(false)
        app.capsule.resume()
        app.resumeAfterQuit()
    }

    private fun scheduleExit(app: MaxApp) {
        exit?.let(handler::removeCallbacks)
        val r = Runnable {
            exit = null
            // When the service stops, another message "Task has been interrupted" may be sent; clean it up before leaving.
            app.getSystemService(NotificationManager::class.java)?.cancelAll()
            Process.killProcess(Process.myPid())
        }
        exit = r
        handler.postDelayed(r, EXIT_DELAY_MS)
    }

    /** Leave some time for stopping the service and writing the dialogue; the user seems to click and then exit without any obvious pause. */
    private const val EXIT_DELAY_MS = 800L
}
