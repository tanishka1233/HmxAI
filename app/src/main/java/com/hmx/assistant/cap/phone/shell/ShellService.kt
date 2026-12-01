package com.hmx.assistant.cap.phone.shell

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.UserHandle
import android.util.Log
import android.view.Display
import android.view.KeyCharacterMap
import android.view.Surface
import com.hmx.assistant.core.device.shell.DevtoolsSocket
import com.hmx.assistant.core.screen.uistate.AppCopies
import java.io.File
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess
import com.hmx.assistant.shell.IMikaShell

/**
 * Resident as shell (uid 2000), holds the virtual screen of Agent, and runs in the built-in assistant process ([HelperMain]).
 * When the process ends, the virtual screen and App on it are destroyed together, so it must be permanent rather than a one-time command.
 *
 * Hidden interfaces will always be called by reflection. When reflection fails, it will fall back to the shell command with the same effect.
 */
class ShellService(
    /** Only calls to uid(MAX) are accepted. */
    internal val allowedUid: Int,
    /** The directory where the mute records are placed; shell The location where the identity can write. */
    stateDir: File = File("/data/local/tmp"),
) : IMikaShell.Stub() {
    internal val context: Context = ShellContext.create()
    internal val displays = HashMap<Int, VirtualDisplay>()
    internal var orientationWatch: DisplayOrientationWatch? = null
    internal val requestedOrientations = ConcurrentHashMap<Int, Int>()
    /** The muted packet → the PLAY_AUDIO mode before muting ("default" means it was not set originally), falls in [stateDir], the process will be killed and then resumed at the next startup. */
    internal val muted = AudioMuteLedger(File(stateDir, "mika_audio_mute_$allowedUid"))
    internal val callAudio = ShellCallAudio(context)
    // Bundle Copies the nested PFD to reply without turning off the server-side original. Close after writing reply,
    // Otherwise, when the client closes the pipe, the audio thread will never receive EOF.
    internal val returnedCallPipes = ThreadLocal<List<ParcelFileDescriptor>>()
    internal data class FilePolicyState(val session: String, val revision: Long, val roots: List<String>, val recursive: List<Boolean>, val policy: DeviceFilePolicy)
    internal val filePolicyLock = Any()
    @Volatile internal var filePolicy: FilePolicyState? = null
    /** The user where MAX is located: the original copy App is installed here; other users have another copy (clone, work information). */
    internal val myUser = allowedUid / PER_USER_RANGE

    // You cannot get it using getSystemService:. DisplayManager is tied to the system context, and the package name does not match shell uid.
    @SuppressLint("PrivateApi")
    internal val displayManager: DisplayManager =
        DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }.newInstance(context)

    // The clipboard must be accessed with the shell package name (the system only recognizes the "Do not pop the copied floating layer" mark for the clipboard from shell); read the Settings query that bypasses the shell process in ClipboardManager that cannot be accessed.
    internal val clipboard = ShellClipboard(context)
    internal val clipLock = Any()
    /** The start of another task cannot be inserted between the occupation check and the start: when two tasks start the same App at the same time, only one can succeed. */
    internal val launchLock = Any()
    /** setClipText The previous user's clipboard (null means that it was indeed empty originally, and what cannot be read will not be swapped out); [clipSaved] means false means there is nothing to be restored. */
    internal var savedClip: ClipData? = null
    internal var clipSaved = false
    /** MAX The text that was last put in; before restoring, use this to determine whether the clipboard is still MAX (the user will not move if he copies something else in the middle). */
    internal var ourText: String? = null

    internal val taskManager: Any by lazy {
        Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
    }

    /** The 12-parameter version of IActivityTaskManager.startActivityAsUser; check it once and keep it (there are hundreds of methods in the Binder class). If it cannot be found, it will be thrown every time it is used, and the caller will fall back to another way. */
    internal val startActivityAsUser: Method by lazy {
        taskManager.javaClass.methods.first { it.name == "startActivityAsUser" && it.parameterTypes.size == 12 }
    }

    override fun createDisplay(surface: Surface, width: Int, height: Int, dpi: Int): Int = try {
        createVirtualDisplay(surface, width, height, dpi, trusted = true)
    } catch (t: Throwable) {
        if (!retryWithoutTrust(t)) {
            Log.e(TAG, "createDisplay failed", t)
            -1
        } else {
            // shell When there is no ADD_TRUSTED_DISPLAY (some systems do not provide it): remove several items that are only available for trusted screens and build again.
            // After returning, this screen does not have its own focus. When reading its mark on the self-test page, it will report "own focus no" and give a prompt that the focus of the main screen may be affected (Advice.FocusShared).
            Log.w(TAG, "createDisplay without trusted display flags, retrying", t)
            try {
                createVirtualDisplay(surface, width, height, dpi, trusted = false)
            } catch (t: Throwable) {
                Log.e(TAG, "createDisplay failed", t)
                -1
            }
        }
    }

    override fun resizeDisplay(displayId: Int, surface: Surface, width: Int, height: Int, dpi: Int): Boolean = synchronized(displays) {
        val vd = displays[displayId] ?: return@synchronized false
        if (width !in 1..4096 || height !in 1..4096 || dpi !in 72..1000 || !surface.isValid) return@synchronized false
        val old = android.util.DisplayMetrics().also { vd.display.getRealMetrics(it) }
        val oldMode = vd.display.mode
        val oldSurface = vd.surface
        try {
            vd.resize(width, height, dpi)
            vd.surface = surface
            oldSurface?.release()
            true
        } catch (e: Exception) {
            runCatching { vd.resize(oldMode.physicalWidth, oldMode.physicalHeight, old.densityDpi); vd.surface = oldSurface }
            Log.w(TAG, "resizeDisplay failed", e)
            false
        }
    }

    /** A group of self-contained virtual screens never sleep, see [DisplayAwake]. */
    internal val awake by lazy {
        val timer = Executors.newSingleThreadScheduledExecutor { Thread(it, "mika-display-awake").apply { isDaemon = true } }
        DisplayAwake(::pokeDisplay) { r ->
            val f = timer.scheduleWithFixedDelay(r, 0, DisplayAwake.PERIOD_MS, TimeUnit.MILLISECONDS)
            return@DisplayAwake { f.cancel(false) }
        }
    }

    /** IPowerManager and its method of reporting the user's operation according to the screen; if it cannot be obtained, it is null (only remembered once, the screen is commonly used, but no one will continue to light it). */
    @get:SuppressLint("PrivateApi")
    internal val userActivity: Pair<Any, Method>? by lazy {
        runCatching {
            val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "power")
            val power = Class.forName("android.os.IPowerManager\$Stub").getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)!!
            power to (DisplayAwake.userActivityMethod(power.javaClass) ?: error("no per-display userActivity"))
        }.onFailure { Log.w(TAG, "display keep-awake unavailable: ${it.message}") }.getOrNull()
    }

    override fun releaseDisplay(displayId: Int) {
        awake.stop(displayId)
        // Just take it off inside the lock, turn off monitoring (binder) and put the screen on outside the lock.
        val (vd, watch) = synchronized(displays) {
            displays.remove(displayId) to (if (displays.isEmpty()) orientationWatch.also { orientationWatch = null } else null)
        }
        watch?.close()
        if (watch != null) requestedOrientations.clear()
        vd?.release()
    }

    /**
     * First confirm that the user is not using this on the home screen App: If it has visible tasks on the home screen, it will not be started (return to [START_IN_USE_ON_MAIN]),
     * Otherwise, the system will move or interrupt the interface the user is looking at. Background tasks can be pulled onto the virtual screen.
     * Then parse the startup entry (some Activity in the package are springboards. Direct startup will jump away immediately, leaving only empty tasks on the virtual screen),
     * Call IActivityTaskManager.startActivityAsUser with shell package name, with ActivityOptions.setLaunchDisplayId.
     * Only view the original share (the one in the user where MAX is located): When the user uses the share installed in another user on the home screen, this share will not be blocked.
     */
    override fun startApp(displayId: Int, packageName: String): Int = start(displayId, packageName, myUser)

    /** ILauncherApps (the system service behind LauncherApps); cannot be obtained as null. */
    internal val launcherApps: Any? by lazy {
        runCatching {
            val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, "launcherapps")
            Class.forName("android.content.pm.ILauncherApps\$Stub").getMethod("asInterface", android.os.IBinder::class.java).invoke(null, binder)
        }.onFailure { Log.w(TAG, "launcherapps service unavailable", it) }.getOrNull()
    }

    /**
     * Only when all the tasks of this App are on the screen of MAX, the process will be ended and restarted (return to the initial page).
     * It will never end if there are tasks (user status) on other screens. Instead, it will start normally and return [START_OK_COLD_IGNORED];
     * It does not start when the user is using it on the home screen.
     */
    override fun restartApp(displayId: Int, packageName: String): Int = restart(displayId, packageName, myUser)

    /** Open in another user: Only those copies deemed usable by [appCopyUsers] will be recognized (private spaces and other users will not be touched), see [AppCopies] for the rules. */
    override fun startAppInUser(displayId: Int, packageName: String, userId: Int, cold: Boolean): Int {
        if (userId == myUser) return if (cold) restartApp(displayId, packageName) else startApp(displayId, packageName)
        if (!ownDisplay(displayId)) return START_ERROR
        val usable = try {
            users()?.let { AppCopies.usable(myUser, it) }
        } catch (t: Throwable) {
            Log.e(TAG, "cannot read users", t)
            null
        } ?: return START_ERROR
        if (userId !in usable) {
            Log.w(TAG, "refused to start $packageName in user $userId")
            return START_USER_NOT_ALLOWED
        }
        return if (cold) restart(displayId, packageName, userId) else start(displayId, packageName, userId)
    }

    override fun appCopyUsers(): Bundle? = try {
        users()?.let { users ->
            Bundle().apply {
                putIntArray(KEY_COPY_USERS, AppCopies.usable(myUser, users).toIntArray())
                putString(KEY_COPY_SUMMARY, AppCopies.summary(myUser, users))
            }
        }
    } catch (t: Throwable) {
        Log.e(TAG, "appCopyUsers failed", t)
        null
    }

    /**
     * Open a link or settings page. Press [ShellLinks] again on the shell side to check the link; if it cannot be parsed, [START_UNRESOLVED] will be returned.
     * App that can open it will not start if there is a task on the home screen: a link with NEW_TASK may fall into that task and appear in front of the user.
     * There is only one App that can be directly assigned to that page when it is opened, avoiding the need for the system to select another page.
     */
    override fun startView(displayId: Int, action: String?, uri: String?, packageName: String?): Int =
        launchView(displayId, action, uri, packageName)

    /**
     * Share text to [packageName]:ACTION_SEND text/plain with EXTRA_TEXT, only give it to this package. It does not receive text sharing pages and returns [START_UNRESOLVED];
     * Like [startApp], it is not enabled when the user is using it on the home screen. When there is only one shared page, you can specify it directly. When there are several pages, the system will ask which one to use.
     */
    override fun startShare(displayId: Int, packageName: String, text: String): Int = launchShare(displayId, packageName, text)

    /**
     * Share a workspace file to [packageName]:ACTION_SEND + EXTRA_STREAM,content URI. Allow the other party to read it and only give it to this package.
     * It does not collect such shared pages and returns [START_UNRESOLVED]; it does not start when the user uses it on the home screen. Only the sharing page is opened, and the model clicked on that page is not posted.
     */
    override fun startShareFile(displayId: Int, packageName: String, uri: String, mime: String, text: String): Int =
        launchShareFile(displayId, packageName, uri, mime, text)

    /**
     * System action (see [SystemIntents]): Only release those types intent. If there is no page then return [START_UNRESOLVED]; same as [startView],
     * The App that took over will not start if there are tasks on the home screen. First start as shell; if it fails (the page to be taken over requires permissions that shell does not have, such as setting an alarm clock), MAX will be issued.
     * [asMax]: Start as MAX (click MAX to check the permissions), check the screen and background startup by the side from which it was issued (shell), and still fall on this screen.
     */
    override fun startSystemAction(displayId: Int, intent: Intent, asMax: android.app.PendingIntent?): Int =
        launchSystemAction(displayId, intent, asMax)

    override fun displayOfTask(taskId: Int): Int = try {
        task(taskId)?.let { TASK_INFO.getField("displayId").getInt(it) } ?: -1
    } catch (t: Throwable) {
        Log.e(TAG, "displayOfTask failed", t)
        -1
    }

    override fun displayOfPackage(packageName: String): Int = try {
        val ours = synchronized(displays) { displays.keys.toSet() }
        val displayField = TASK_INFO.getField("displayId")
        allTasks().filter { packageName in packagesOf(it) }.map { displayField.getInt(it) }.firstOrNull { it in ours } ?: -1
    } catch (t: Throwable) {
        Log.e(TAG, "displayOfPackage failed", t)
        -1
    }

    override fun displayOfPackageInUser(packageName: String, userId: Int): Int = try {
        val ours = synchronized(displays) { displays.keys.toSet() }
        val displayField = TASK_INFO.getField("displayId")
        allTasks().filter { isCopy(it, packageName, userId) }.map { displayField.getInt(it) }.firstOrNull { it in ours } ?: -1
    } catch (t: Throwable) {
        Log.e(TAG, "displayOfPackageInUser failed", t)
        -1
    }

    override fun packageOfTask(taskId: Int): String? = try {
        task(taskId)?.let { t ->
            listOf("topActivity", "baseActivity").firstNotNullOfOrNull { (TASK_INFO.getField(it).get(t) as? ComponentName)?.packageName }
        }
    } catch (t: Throwable) {
        Log.e(TAG, "packageOfTask failed", t)
        null
    }

    override fun findTaskForPackage(packageName: String, userId: Int, displayId: Int): IntArray? = try {
        val user = TASK_INFO.getField("userId")
        val display = TASK_INFO.getField("displayId")
        val appUser = userId.takeIf { it >= 0 } ?: myUser
        val current = allTasks().asSequence()
            .filter { user.getInt(it) == appUser && packageName in packagesOf(it) }
            .minByOrNull {
                when (display.getInt(it)) {
                    displayId -> 0
                    Display.DEFAULT_DISPLAY -> 1
                    else -> 2
                }
            }
        if (current == null) intArrayOf()
        else intArrayOf(TASK_INFO.getField("taskId").getInt(current), display.getInt(current))
    } catch (e: Exception) {
        Log.w(TAG, "findTaskForPackage failed", e)
        null
    }

    override fun topTaskId(displayId: Int): Int = try {
        tasksOn(displayId).firstOrNull()?.let { TASK_INFO.getField("taskId").getInt(it) } ?: -1
    } catch (t: Throwable) {
        Log.e(TAG, "topTaskId failed", t)
        -1
    }

    override fun topActivity(displayId: Int): String? = try {
        if (!ownDisplay(displayId)) null else tasksOn(displayId).firstOrNull()?.let {
            (TASK_INFO.getField("topActivity").get(it) as? ComponentName)?.className
        }
    } catch (t: Throwable) {
        Log.e(TAG, "topActivity failed", t)
        null
    }

    /**
     * IActivityTaskManager.moveRootTaskToDisplay(taskId, displayId), that is, the call behind `am display move-stack`.
     * Manual verification on a real machine (Android 14): Tasks can be moved in both directions between the virtual screen and the main screen. MAX The tasks started are all root tasks.
     */
    override fun moveTask(taskId: Int, displayId: Int): Boolean = try {
        taskManager.javaClass.getMethod("moveRootTaskToDisplay", Int::class.java, Int::class.java)
            .invoke(taskManager, taskId, displayId)
        true
    } catch (t: Throwable) {
        Log.w(TAG, "moveRootTaskToDisplay unavailable, falling back to am", t)
        exec("am", "display", "move-stack", "$taskId", "$displayId") == 0
    }

    /**
     * Tasks left behind the main screen when the task ends: Task number → key ([AppsAfterTask.keyOf]). Move it back the next time MAX opens the same App ([resumeKept]).
     * Only in memory: The assistant does not recognize it after restarting, and will still go to the startup entrance when opening it (the system will probably pull this background task over as well).
     */
    internal val kept = HashMap<Int, String>()

    /**
     * End of the task: Press [AppsAfterTask] to decide whether to keep each task on this screen, and move the remaining tasks to the back of the main screen, and then release this screen (the screen has
     * FLAG_DESTROY_CONTENT_ON_REMOVAL, the ones that have not been moved are closed with the screen). Sequence: decide whether to stay or leave → move the ones that remain → take another look at the ones that made a sound → wait until they recede out of sight ([SettleBehind])
     * → Move the screen back while still visible → Release. Mute is restored by MAX after this, and the remaining App will not suddenly make a sound when restoring.
     *
     * The method of moving to the end (all are original Android interfaces): first use WindowContainerTransaction.setHidden to hide the task,
     * Then moveRootTaskToDisplay move it to the home screen (the system always puts it at the top, and will not display it, take focus, or pause the page the user is using),
     * Then in the same transaction reorder go to the end and unhide. If it fails to hide or move itself, it will still be closed with the screen.
     *
     * Moving and finishing are done in [launchLock]; transitions in the middle (up to [SettleBehind.TIMEOUT_MS]) do not occupy the lock, and other tasks can open App as usual.
     * During this period, any tasks that have been put on the screen by other tasks will no longer be taken care of; the remaining tasks will not be recorded until the end of [kept], and [resumeKept] will not take them while waiting.
     */
    override fun finishDisplay(displayId: Int, keep: Array<String>?, close: Array<String>?): Bundle? {
        val sorting = synchronized(launchLock) {
            if (!ownDisplay(displayId)) return null
            sortAndMove(displayId, keep, close)
        }
        val settled = settleBehind(sorting.moved.mapTo(LinkedHashSet()) { it.task.id })
        return synchronized(launchLock) { closeOut(displayId, sorting, settled) }
    }

    /** The first paragraph of [finishDisplay]: The remaining part ([moved]) has been moved to the home screen; [hidden] was unhidden after moving it. */
    internal class Sorting(
        val moved: MutableList<AppsAfterTask.Fate>,
        val closed: MutableList<String>,
        val notes: MutableSet<String>,
        val hidden: Set<Int>,
    )

    /** OK: has been moved to the back of the home screen; HIDDEN: has been moved, but the unhide has not been completed and is still hidden; UNSUPPORTED: cannot be moved on this system. */
    internal enum class Behind { OK, HIDDEN, UNSUPPORTED }

    internal val ownPackages: Set<String> by lazy {
        runCatching { context.packageManager.getPackagesForUid(allowedUid)?.toSet() }.getOrNull().orEmpty()
    }

    /** Record of main screen task: Agent Start staring before action, see [MainScreenWatch]. Only built (thread, task stack monitoring) when used for the first time. */
    internal val mainWatch by lazy { MainScreenWatch({ taskManager }, ::taskRows) }

    override fun watchMainScreen(windowMs: Int): Int = try {
        mainWatch.watch(windowMs)
    } catch (t: Throwable) {
        Log.e(TAG, "watchMainScreen failed", t)
        -1
    }

    override fun mainArrivals(sinceUptimeMs: Long): Bundle? = try {
        mainWatch.arrivals(sinceUptimeMs)
    } catch (t: Throwable) {
        Log.e(TAG, "mainArrivals failed", t)
        null
    }

    override fun userOfTask(taskId: Int): Int = try {
        task(taskId)?.let { TASK_INFO.getField("userId").getInt(it) } ?: -1
    } catch (t: Throwable) {
        Log.e(TAG, "userOfTask failed", t)
        -1
    }

    // For button, text, and touch injection, see ShellInputOps.kt
    override fun injectKey(displayId: Int, keyCode: Int): Boolean = sendKey(displayId, keyCode)

    /** Ctrl+A / Ctrl+V on the own virtual screen, the modifier key is pressed and lifted at the same time; failure to release the modifier key will not judge the sent text as unsent. */
    override fun injectCtrlKey(displayId: Int, keyCode: Int): Int = sendCtrlKey(displayId, keyCode)

    override fun injectAsciiText(displayId: Int, taskId: Int, packageName: String, text: String): Int = sendAsciiText(displayId, taskId, packageName, text)

    override fun injectTap(displayId: Int, x: Int, y: Int): Boolean = sendTap(displayId, x, y)

    /**
     * A stroke of one finger: press, press [times], move point by point, lift at the last point; each event is injected at its moment (the event time is that moment),
     * The speed App sees is the speed arranged by MAX. Only send to MAX own screen. If the press fails to inject successfully, it returns false (the caller takes another route);
     * After pressing it, even if the injection is not successful at any point in the middle, continue to go down. Finally, it must be lifted up again, so as not to keep pressing with your finger.
     */
    override fun injectStroke(displayId: Int, xs: IntArray, ys: IntArray, times: LongArray): Boolean = sendStroke(displayId, xs, ys, times)

    override fun listUsers(): String? = sh("pm", "list", "users").takeIf { it.first == 0 }?.second

    override fun listPackages(userId: Int): String? =
        sh("pm", "list", "packages", "--user", "$userId").takeIf { it.first == 0 }?.second

    override fun isSystemPackage(packageName: String): Boolean = try {
        val flags = context.packageManager.getApplicationInfo(packageName, 0).flags
        flags and (android.content.pm.ApplicationInfo.FLAG_SYSTEM or android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /**
     * `appops set <pkg> PLAY_AUDIO deny`; Record the original mode (drop the file at the same time) when muting for the first time, and restore it when canceling muting.
     * Using deny instead of ignore:`ignore` just suppresses the sound. App is still "playing" and still holds the audio focus, which will take away the sound of App that is playing in the foreground (#483/#228);
     * `deny` If its audio cannot be played, it will not occupy the focus. If it has not been set before, it will be restored to allow, without writing default (see [AudioMuteLedger.restoreMode]).
     * If the command fails, it will return false, and the original mode will not be recorded (if the original value cannot be read, it will not be changed). Acts on the user where MAX is located (original share).
     */
    override fun setAudioMuted(packageName: String, muted: Boolean): Boolean = audioMuted(packageName, null, muted)

    /** Same as [setAudioMuted], it affects the user's share (available, work information) of [userId]; records are recorded separately according to [AppAudioKey]. */
    override fun setAudioMutedInUser(packageName: String, userId: Int, muted: Boolean): Boolean {
        if (userId == myUser) return audioMuted(packageName, null, muted)
        return audioMuted(packageName, otherUser(userId) ?: return false, muted)
    }

    /** When starting, restore the packages that were not restored last time (only the ones in the record are moved). */
    fun recoverMuted() {
        synchronized(muted) { muted.restoreAll(::writeRecorded) }
    }

    override fun getAudioMode(packageName: String): String? = audioMode(packageName, null)

    override fun getAudioModeInUser(packageName: String, userId: Int): String? {
        if (userId == myUser) return audioMode(packageName, null)
        return audioMode(packageName, otherUser(userId) ?: return null)
    }

    /** "default" (never set) press allow to write, the reason is the same as [AudioMuteLedger.restoreMode]. */
    override fun setAudioMode(packageName: String, mode: String): Boolean = audioMode(packageName, null, mode)

    override fun setAudioModeInUser(packageName: String, userId: Int, mode: String): Boolean {
        if (userId == myUser) return audioMode(packageName, null, mode)
        return audioMode(packageName, otherUser(userId) ?: return false, mode)
    }

    /**
     * This package (in the [userId] share of the user) has a visible task on the home screen: the user is using it on the home screen. The mute function works according to the package. At this time, there is no sound on the user's hands.
     * MAX Accordingly, do not silence it. When you can't see the home screen clearly, press "Active". It would be better not to mute the screen than to mute what the user is using.
     */
    override fun visibleOnMainScreen(packageName: String, userId: Int): Boolean =
        try {
            inUseOnMainScreen(packageName, userId)
        } catch (t: Throwable) {
            Log.e(TAG, "cannot inspect main-screen tasks", t)
            true
        }

    /**
     * Only touch the user's original clipboard if you can read it: if you can't read it, you can't tell the difference between "it was empty" and "it has content but can't see it".
     * Once overwritten, it cannot be restored. In this case, [CLIP_UNREADABLE] is returned, and the clipboard remains as it is.
     */
    override fun setClipText(text: String): Int = putClipText(text)

    override fun restoreClip(): Boolean = restoreSavedClip()

    override fun savedClipText(): String? = savedClipTextNow()

    override fun restoreClipText(original: String, ours: String): Boolean = restoreClipTextTo(original, ours)

    public override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        // The process of the built-in assistant does not end with MAX, and Binder may also be obtained by others: only MAX can call interface methods
        if (code in FIRST_CALL_TRANSACTION..LAST_CALL_TRANSACTION &&
            Binder.getCallingUid() != allowedUid
        ) {
            throw SecurityException("caller ${Binder.getCallingUid()} is not allowed")
        }
        try {
            return super.onTransact(code, data, reply, flags)
        } finally {
            returnedCallPipes.get()?.let { pipes ->
                returnedCallPipes.remove()
                pipes.forEach { runCatching { it.close() } }
            }
        }
    }

    override fun setDeviceFilePolicy(protocol: Int, session: String?, revision: Long, roots: Array<out String>?, recursive: BooleanArray?): Bundle = asCallAudioShell {
        synchronized(filePolicyLock) {
            fun reply(status: String) = Bundle().apply { putString("status", status); putInt("protocol", 1); putString("session", session); putLong("revision", revision) }
            if (protocol != 1 || session.isNullOrBlank() || session.length > 64 || revision < 0 || roots == null || recursive == null) return@synchronized reply("invalid")
            val previous = filePolicy?.takeIf { it.session == session }
            val paths = roots.toList()
            val flags = recursive.toList()
            if (previous != null && (revision < previous.revision || (revision == previous.revision && (paths != previous.roots || flags != previous.recursive)))) {
                return@synchronized reply("stale_policy")
            }
            if (previous != null && revision == previous.revision) return@synchronized reply("ok")
            val policy = try { DeviceFilePolicy.create(roots, recursive, myUser) } catch (_: Exception) { return@synchronized reply("invalid") }
            filePolicy = FilePolicyState(session, revision, paths, flags, policy)
            reply("ok")
        }
    }

    override fun listFiles(path: String?, afterName: String?, limit: Int): Bundle =
        deviceFileCall { ShellFiles.list(path, afterName, limit, myUser, it) }

    override fun searchFiles(path: String?, name: String?, extension: String?, modifiedAfter: Long, modifiedBefore: Long, maxDepth: Int, maxEntries: Int, timeoutMs: Int): Bundle =
        deviceFileCall { ShellFiles.search(path, name, extension, modifiedAfter, modifiedBefore, maxDepth, maxEntries, timeoutMs, myUser, it) }

    override fun openFile(path: String?): Bundle = deviceFileCall { ShellFiles.open(path, myUser, it) }

    override fun probeCallAudio(mode: Int): Bundle = asCallAudioShell { callAudio.probe(mode) }

    override fun openCallAudio(mode: Int, owner: IBinder): Bundle = asCallAudioShell {
        callAudio.open(mode, owner).also { result ->
            if (result.getBoolean("ready")) {
                val down = result.getParcelable<ParcelFileDescriptor>("downlink")
                val up = result.getParcelable<ParcelFileDescriptor>("uplink")
                returnedCallPipes.set(listOfNotNull(down, up))
            }
        }
    }

    override fun stopCallAudio(owner: IBinder) = asCallAudioShell { callAudio.stop(owner) }

    override fun flushCallAudio(owner: IBinder): Boolean = asCallAudioShell { callAudio.flush(owner) }

    override fun callAudioStats(owner: IBinder): Bundle = asCallAudioShell { callAudio.stats(owner) }

    override fun identity(): IntArray = intArrayOf(Process.myUid(), Process.myPid())

    override fun runSystemCommand(displayId: Int, command: String): Bundle {
        if (!ownDisplay(displayId)) return commandResult(-1, "No task display is active.")
        return exec(command, displayId)
    }

    override fun runCommand(command: String): Bundle = exec(command, null)

    /** The assistant process looks at the wishes handed in by MAX (see [setRestoreWish]); after MAX dies, it decides whether to pull it up or not. */
    @Volatile var onRestoreWish: ((Int) -> Unit)? = null

    override fun setRestoreWish(flags: Int) {
        onRestoreWish?.invoke(flags)
    }

    internal val deviceUnlock by lazy { DeviceUnlockInput(context,
        inject = { inject(it, Display.DEFAULT_DISPLAY, waitForFinish = true) },
        injectTo = { event, uid -> injectTo(event, Display.DEFAULT_DISPLAY, uid) },
        command = { exec(*it.toTypedArray()) == 0 }) }

    override fun wakeDevice(): Boolean = deviceUnlock.wake()
    override fun dismissDeviceKeyguard(): Boolean = deviceUnlock.dismiss()
    override fun revealDeviceCredential(): Boolean = deviceUnlock.reveal()
    override fun revealDeviceCredentialTap(x: Int, y: Int): Boolean = deviceUnlock.tap(x, y)
    override fun enterDeviceCredential(kind: Int, credential: ByteArray, clear: Int): Boolean = deviceUnlock.enter(kind, credential, clear)

    override fun openDevtoolsSocket(name: String): ParcelFileDescriptor? {
        val pid = DevtoolsSocket.pidOf(name) ?: return null
        // Only connect MAX to the debug socket of its own process: other App web pages do not go through this
        val uid = runCatching { DevtoolsSocket.procUid(File("/proc/$pid/status").readText()) }.getOrNull()
        if (uid != allowedUid) {
            Log.w(TAG, "devtools socket refused: pid $pid is not MAX's (uid $uid)")
            return null
        }
        val socket = LocalSocket()
        return try {
            socket.connect(LocalSocketAddress(name, LocalSocketAddress.Namespace.ABSTRACT))
            ParcelFileDescriptor.dup(socket.fileDescriptor)
        } catch (e: Exception) {
            Log.w(TAG, "devtools socket $name: ${e.message}")
            null
        } finally {
            // What was handed over was a copy of fd, this copy is closed.
            runCatching { socket.close() }
        }
    }

    override fun releaseAll() {
        synchronized(filePolicyLock) { filePolicy = null }
        asCallAudioShell { callAudio.stopAll() }
        restoreClip()
        synchronized(muted) { muted.packages() }.forEach { key ->
            AppAudioKey.parse(key)?.let { (pkg, user) -> audioMuted(pkg, user, false) } ?: synchronized(muted) { muted.remove(key) }
        }
        awake.stopAll()
        val (all, watch) = synchronized(displays) {
            displays.values.toList().also { displays.clear() } to orientationWatch.also { orientationWatch = null }
        }
        watch?.close()
        all.forEach { it.release() }
    }

    override fun destroy() {
        releaseAll()
        exitProcess(0)
    }

    companion object {
        internal const val TAG = "MaxShell"
        internal const val MAX_TASKS = 100
        internal const val TAP_MS = 50L
        // injectStroke The upper limit of a stroke: points, milliseconds from pressing to lifting
        internal const val STROKE_MAX_POINTS = 1_024
        internal const val STROKE_MAX_MS = 10_000L
        internal const val CMD_TIMEOUT_S = 10L
        internal const val COMMAND_OUTPUT_MAX = 64 * 1024
        internal const val READER_JOIN_MS = 1_000L
        internal val MODE_RE = Regex("[a-z_]+")
        internal const val PER_USER_RANGE = 100_000

        const val START_OK = 0
        const val START_IN_USE_ON_MAIN = 1
        const val START_NOT_FOUND = 2
        const val START_ERROR = 3
        /** Cold boot was changed to normal boot: App There are tasks outside the MAX screen. */
        const val START_OK_COLD_IGNORED = 4
        /** startView:No App can open this link. */
        const val START_UNRESOLVED = 5
        /** The startView: link is not allowed to be opened (see [ShellLinks]). */
        const val START_INVALID_LINK = 6
        /** This App is being used for other tasks on another screen of MAX. */
        const val START_IN_USE_BY_OTHER = 7
        /** startAppInUser:That user is not available (see [AppCopies]). */
        const val START_USER_NOT_ALLOWED = 8

        // appCopyUsers of Bundle
        const val KEY_COPY_USERS = "users"
        const val KEY_COPY_SUMMARY = "summary"
        // UserProperties.PROFILE_API_VISIBILITY_HIDDEN
        internal const val PROFILE_API_VISIBILITY_HIDDEN = 1

        // setClipText results
        const val CLIP_SET = 0
        const val CLIP_UNREADABLE = 1
        const val CLIP_FAILED = 2
        internal const val CLIP_LABEL = "MAX"
        // The name is hidden in AppOpsManager
        internal const val OPSTR_READ_CLIPBOARD = "android:read_clipboard"
        internal const val READ_CLIPBOARD_IN_BACKGROUND = "android.permission.READ_CLIPBOARD_IN_BACKGROUND"

        internal val TASK_INFO: Class<*> by lazy { Class.forName("android.app.TaskInfo") }
        internal val WCT: Class<*> by lazy { Class.forName("android.window.WindowContainerTransaction") }
        internal const val INJECT_MODE_ASYNC = 0 // InputManager.INJECT_INPUT_EVENT_MODE_ASYNC
        internal const val INJECT_MODE_WAIT_FOR_RESULT = 1 // InputManager.INJECT_INPUT_EVENT_MODE_WAIT_FOR_RESULT
        internal const val INJECT_MODE_WAIT_FOR_FINISH = 2 // InputManager.INJECT_INPUT_EVENT_MODE_WAIT_FOR_FINISH
        internal const val VIRTUAL_KEYBOARD = -1 // KeyCharacterMap.VIRTUAL_KEYBOARD
        internal const val USER_CURRENT = -2 // UserHandle.USER_CURRENT
        // WindowConfiguration.ACTIVITY_TYPE_*: Desktop, recent tasks, assistant, etc. are other categories
        internal const val ACTIVITY_TYPE_UNDEFINED = 0
        internal const val ACTIVITY_TYPE_STANDARD = 1

        // DisplayManager.VIRTUAL_DISPLAY_FLAG_*(some are hidden constants)
        internal const val FLAG_PUBLIC = 1 shl 0
        internal const val FLAG_OWN_CONTENT_ONLY = 1 shl 3
        internal const val FLAG_SUPPORTS_TOUCH = 1 shl 6
        internal const val FLAG_ROTATES_WITH_CONTENT = 1 shl 7
        internal const val FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 shl 8
        internal const val FLAG_TRUSTED = 1 shl 10
        internal const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11
        internal const val FLAG_ALWAYS_UNLOCKED = 1 shl 12
        internal const val FLAG_TOUCH_FEEDBACK_DISABLED = 1 shl 13
        internal const val FLAG_OWN_FOCUS = 1 shl 14
        internal const val FLAG_STEAL_TOP_FOCUS_DISABLED = 1 shl 16

        /**
         * Flag used to create a virtual screen. When [trusted] is false, remove the items that depend on the trusted screen: In some systems, shell does not
         * ADD_TRUSTED_DISPLAY, bringing TRUSTED will be rejected by the system as SecurityException; OWN_DISPLAY_GROUP, ALWAYS_UNLOCKED
         * Same as OWN_FOCUS/STEAL_TOP_FOCUS_DISABLED only available for trusted screens. The remaining items have nothing to do with whether they are trustworthy or not, just as usual.
         */
        internal fun displayFlags(sdk: Int, trusted: Boolean): Int {
            var flags = FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH or
                FLAG_ROTATES_WITH_CONTENT or FLAG_DESTROY_CONTENT_ON_REMOVAL
            if (sdk >= Build.VERSION_CODES.TIRAMISU) {
                flags = flags or FLAG_TOUCH_FEEDBACK_DISABLED
                if (trusted) flags = flags or FLAG_TRUSTED or FLAG_OWN_DISPLAY_GROUP or FLAG_ALWAYS_UNLOCKED
            }
            // When there is only OWN_FOCUS, launching App or App on the virtual screen and opening a new page will make it the "top focus screen".
            // The focus window of the main screen is then cleared; STEAL_TOP_FOCUS_DISABLED (need to have OWN_FOCUS and TRUSTED at the same time) so that it does not grab the focus of the main screen
            if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && trusted) {
                flags = flags or FLAG_OWN_FOCUS or FLAG_STEAL_TOP_FOCUS_DISABLED
            }
            return flags
        }

        /**
         * Injection method. The key waits until the system decides who to vote to (WAIT_FOR_RESULT): When there is no window on the screen that can receive the key, the injection fails, and the caller will return the shell command.
         * Or the reporting action fails, no longer "send it and it's done"; it just waits for dispatch, not until App is processed, or at most until the system's own injection times out.
         * The touch is still uneven (ASYNC): A stroke must be sent one by one according to time, and waiting for distribution will disrupt the speed. [waitForFinish] of (home screen unlock input) etc. App is processed.
         */
        internal fun injectMode(key: Boolean, waitForFinish: Boolean): Int = when {
            waitForFinish -> INJECT_MODE_WAIT_FOR_FINISH
            key -> INJECT_MODE_WAIT_FOR_RESULT
            else -> INJECT_MODE_ASYNC
        }

        /**
         * A pair of press/lift: go out only if the injection is not successful when pressing [fallback](shell command); return after the press has been delivered will cause an extra complete click/key press.
         * At this time, only reissue is raised (retry once if failed).
         */
        internal inline fun sendPair(down: () -> Boolean, up: () -> Boolean, fallback: () -> Boolean): Boolean {
            if (!down()) return fallback()
            return up() || up()
        }

        /**
         * Is there a target that can be injected uid. Directed injection overloading (`injectInputEvent(event, mode, targetUid)`) is only available since Android 13,
         * Earlier, only non-directional injection was possible; missing package names or uid parsed as negative (not installed) are also considered non-directional.
         */
        internal fun resolveTargetUid(sdkInt: Int, packageName: String?, userId: Int, uidLookup: (String, Int) -> Int): Int? =
            if (sdkInt < 33 || packageName == null) null else uidLookup(packageName, userId).takeIf { it >= 0 }

        /** Only lack of permissions (SecurityException, such as shell without ADD_TRUSTED_DISPLAY) is worth removing the trust mark and trying again; other failures will still report an error. */
        internal fun retryWithoutTrust(t: Throwable): Boolean = t is SecurityException

        // WindowManager.DISPLAY_IME_POLICY_LOCAL = 0, _FALLBACK_DISPLAY = 1, _HIDE = 2。
        // Actual measurement on a real machine (Android 14) LOCAL: After focusing on the input box on the virtual screen, the input method window appears on the virtual screen, and the main screen focus remains unchanged, without HIDE.
        internal const val IME_POLICY = 0

        // SystemUI's convention: when the clipboard from shell is brought to it, the "Copied" overlay will not be displayed (otherwise it will pop up on the user's home screen)
        internal const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE" // ClipDescription.EXTRA_IS_SENSITIVE(API 33)
        internal const val EXTRA_SUPPRESS_CLIPBOARD_OVERLAY = "com.android.systemui.SUPPRESS_CLIPBOARD_OVERLAY"

        /**
         * A task (the package where the page is located [taskPackages], the user it belongs to [taskUser], cannot be read as null) is [packageName] the share of the user [userId].
         * When [userId] is empty, it does not matter which share it is; when the user of the task cannot read it, it counts (it would rather be regarded as occupied than risk disturbing the user).
         */
        internal fun sameCopy(taskPackages: Collection<String>, taskUser: Int?, packageName: String, userId: Int?): Boolean =
            packageName in taskPackages && (userId == null || taskUser == null || taskUser == userId)

        /** Parse `appops get <pkg> PLAY_AUDIO`: "PLAY_AUDIO: ignore; time=..." → "ignore"; Not set → "default". */
        internal fun parsePlayAudioMode(output: String): String = AudioMuteLedger.parseSetMode(output) ?: "default"
    }
}
