package com.hmx.assistant.cap.phone.shell

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import com.hmx.assistant.cap.phone.shell.ShellService.Companion.TAG
import com.hmx.assistant.cap.phone.shell.ShellService.Companion.TASK_INFO
import com.hmx.assistant.cap.phone.shell.ShellService.Companion.FLAG_OWN_DISPLAY_GROUP
import com.hmx.assistant.cap.phone.shell.ShellService.Companion.displayFlags
import com.hmx.assistant.cap.phone.shell.ShellService.Companion.IME_POLICY

// Assistant services: virtual screen creation, bright screen keep-alive, orientation synchronization and window mode
internal fun ShellService.createVirtualDisplay(surface: Surface, width: Int, height: Int, dpi: Int, trusted: Boolean): Int {
    val flags = displayFlags(Build.VERSION.SDK_INT, trusted)
    val vd = displayManager.createVirtualDisplay("mika-agent", width, height, dpi, surface, flags)
    val id = vd.display.displayId
    synchronized(displays) { displays[id] = vd }
    setFullscreenWindowingMode(id)
    ensureOrientationWatch()
    setImePolicy(id)
    if (DisplayAwake.needed(flags, FLAG_OWN_DISPLAY_GROUP, displayGroup(id))) awake.start(id)
    return id
}

internal fun ShellService.pokeDisplay(displayId: Int): Boolean {
    val (power, method) = userActivity ?: return false
    return try {
        method.invoke(power, displayId, SystemClock.uptimeMillis(), DisplayAwake.EVENT_TOUCH, 0)
        true
    } catch (t: Throwable) {
        Log.w(TAG, "userActivity failed, display keep-awake off", t)
        false
    }
}

/** The display group where this screen is located (DisplayInfo.displayGroupId, hidden field); cannot be read as null. */
@SuppressLint("PrivateApi")
internal fun ShellService.displayGroup(displayId: Int): Int? = runCatching {
    val global = Class.forName("android.hardware.display.DisplayManagerGlobal").getMethod("getInstance").invoke(null)!!
    val info = global.javaClass.getMethod("getDisplayInfo", Int::class.java).invoke(global, displayId)!!
    info.javaClass.getField("displayGroupId").getInt(info)
}.getOrNull()

/** It will only be started on the virtual screen created by the service itself, and the caller will not disturb the user if it passes the wrong screen number (such as the home screen). */
internal fun ShellService.ownDisplay(displayId: Int): Boolean = synchronized(displays) { displayId in displays }

/**
 * STEAL_TOP_FOCUS_DISABLED retains the focus of the main screen, but some systems no longer accept the screen rotation request from the background Activity.
 * When there is a MAX screen, turn on one direction monitoring, only correct the direction of your own screen, and retain the original focus isolation.
 * Monitoring is built outside the lock (to register, go to binder); when two screens are created at the same time, only one will be left, and the extra ones will be turned off.
 */
internal fun ShellService.ensureOrientationWatch() {
    if (Build.VERSION.SDK_INT < 34 || synchronized(displays) { orientationWatch != null }) return
    val watch = runCatching {
        DisplayOrientationWatch(
            taskManager,
            active = { synchronized(displays) { displays.isNotEmpty() } },
            onRequestedOrientation = { taskId, orientation -> requestedOrientations[taskId] = orientation },
            onTaskRemoved = { taskId -> requestedOrientations.remove(taskId) },
            sync = ::syncDisplayOrientations,
        )
    }.onFailure { Log.w(TAG, "display orientation watcher unavailable", it) }.getOrNull() ?: return
    val spare = synchronized(displays) {
        if (orientationWatch == null && displays.isNotEmpty()) { orientationWatch = watch; null } else watch
    }
    spare?.close()
}

/**
 * Correct the screen orientation according to the application window ratio of the top task on each screen. Only take a snapshot of the screen in the lock;
 * Query tasks, read fields, freezeDisplayRotation and returned `wm` commands are all outside the lock, and do not block screen creation, screen display and startup.
 */
@SuppressLint("PrivateApi")
internal fun ShellService.syncDisplayOrientations() {
    val ours = synchronized(displays) { displays.toMap() }
    if (ours.isEmpty()) return
    val top = allTasks().groupBy { TASK_INFO.getField("displayId").getInt(it) }
    for ((id, vd) in ours) runCatching {
        val task = top[id]?.firstOrNull() ?: return@runCatching
        val taskId = TASK_INFO.getField("taskId").getInt(task)
        val compat = runCatching { TASK_INFO.getField("appCompatTaskInfo").get(task) }.getOrNull() ?: task
        val cls = compat.javaClass
        // Starting from Android 15, there is also a clear letterbox flag; the width and height of Android 14 are only filled in some letterbox modes.
        if (runCatching { cls.getField("topActivityBoundsLetterboxed").getBoolean(compat) }.getOrDefault(true).not()) return@runCatching
        val width = runCatching { cls.getField("topActivityLetterboxWidth").getInt(compat) }.getOrDefault(0)
        val height = runCatching { cls.getField("topActivityLetterboxHeight").getInt(compat) }.getOrDefault(0)
        val display = vd.display
        val mode = display.mode
        val rotation = DisplayOrientation.rotation(
            mode.physicalWidth, mode.physicalHeight, display.rotation, width, height,
            requestedOrientations[taskId] ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
        ) ?: return@runCatching
        // The screen may have been removed after taking the snapshot.
        if (!ownDisplay(id)) return@runCatching
        val ok = runCatching {
            val wm = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)!!
            val method = wm.javaClass.methods.first { it.name == "freezeDisplayRotation" }
            if (method.parameterTypes.size == 3) method.invoke(wm, id, rotation, "mika") else method.invoke(wm, id, rotation)
        }.isSuccess
        if (!ok) exec("wm", "user-rotation", "-d", "$id", "lock", "$rotation")
    }.onFailure { Log.w(TAG, "orientation sync failed on display $id", it) }
}

/**
 * Only set the newly created MAX screen and do not change the main screen. Some systems will set the newly created external/virtual screen to freeform by default,
 * App Therefore, when reduced to a small window, the accessibility coordinates will also be affected by the window scaling. Explicitly use full-screen mode after creating the screen and before launching any page.
 * Subsequent App tasks such as startup, page jump, and moving back from the home screen all follow the strategy of this screen.
 */
@SuppressLint("PrivateApi")
internal fun ShellService.setFullscreenWindowingMode(displayId: Int) {
    runCatching {
        val wm = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)!!
        // WindowConfiguration.WINDOWING_MODE_FULLSCREEN = 1 (hidden constant)
        wm.javaClass.getMethod("setWindowingMode", Int::class.java, Int::class.java).invoke(wm, displayId, 1)
    }.onFailure {
        Log.w(TAG, "setWindowingMode failed, falling back to wm", it)
        if (exec("wm", "set-display-windowing-mode", "-d", "$displayId", "1") != 0) {
            Log.w(TAG, "could not set fullscreen windowing mode on display $displayId")
        }
    }
}

/** IWindowManager.setDisplayImePolicy:The input method does not pop up on the user's home screen. See IME_POLICY for which strategy to choose. */
@SuppressLint("PrivateApi")
internal fun ShellService.setImePolicy(displayId: Int) {
    runCatching {
        val wm = Class.forName("android.view.WindowManagerGlobal").getMethod("getWindowManagerService").invoke(null)!!
        wm.javaClass.getMethod("setDisplayImePolicy", Int::class.java, Int::class.java).invoke(wm, displayId, IME_POLICY)
    }.onFailure { Log.w(TAG, "setDisplayImePolicy failed", it) }
}
