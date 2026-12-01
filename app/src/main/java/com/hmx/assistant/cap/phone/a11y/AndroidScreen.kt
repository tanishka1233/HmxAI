package com.hmx.assistant.cap.phone.a11y

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.hmx.assistant.core.cap.phone.GesturePacing
import com.hmx.assistant.core.cap.phone.TypingPacing
import com.hmx.assistant.core.screen.uistate.ActionResult
import com.hmx.assistant.media.ShareableFile
import com.hmx.assistant.core.screen.uistate.APP_IN_USE_BY_OTHER_TASK
import com.hmx.assistant.core.screen.uistate.AppWait
import com.hmx.assistant.core.screen.uistate.AppCopy
import com.hmx.assistant.core.screen.uistate.AppProfiles
import com.hmx.assistant.core.screen.uistate.LaunchChoice
import com.hmx.assistant.core.screen.uistate.LaunchChooser
import com.hmx.assistant.core.screen.uistate.OpenedElsewhere
import com.hmx.assistant.core.screen.uistate.ScreenCheck
import com.hmx.assistant.core.screen.uistate.ScreenPort
import com.hmx.assistant.core.screen.uistate.ScreenEvent
import com.hmx.assistant.core.screen.uistate.ScreenSnapshot
import com.hmx.assistant.core.screen.uistate.VisibleTextLine
import com.hmx.assistant.core.screen.uistate.SystemCommandResult
import com.hmx.assistant.core.screen.uistate.SystemAction
import com.hmx.assistant.core.screen.uistate.SystemActionResult
import com.hmx.assistant.core.screen.uistate.WheelOutcome
import com.hmx.assistant.core.screen.visual.FrameGrid
import com.hmx.assistant.core.screen.uistate.Verification
import com.hmx.assistant.cap.phone.display.FrameMath
import com.hmx.assistant.cap.phone.display.LazyAgentDisplay
import com.hmx.assistant.shell.IMikaShell
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.Lock
import java.util.concurrent.locks.ReentrantLock
import kotlin.math.min

/**
 * Android implementation of [ScreenPort]: read the accessibility window of Agent virtual screen and operate on this screen.
 * After each action, wait for the interface to quiet down, use the control tree fingerprint (supplemented by the screen) to verify whether it has taken effect, and check whether the front desk has been cut away by other App.
 * The virtual screen is only built when it is used (the first time launch_app, or system command or event tool): before it is built, the screen reading is an empty screen, and other actions fail [NO_APP_OPEN], and these actions will not build the screen by themselves.
 * Just because the screen is created does not mean that the App: task, which only runs system commands, has been opened, the screen will be empty.
 */
class AndroidScreen(
    internal val a11y: ScreenAccessibility,
    internal val shell: IMikaShell,
    internal val display: LazyAgentDisplay,
    /** When the clipboard is temporarily changed to the text of MAX, it is true, and after restoration, it is false; the task service records this and starts the restoration next time after the process ends unexpectedly. */
    internal val clipHeld: (Boolean) -> Unit = {},
    /** The clipboard is global: when several tasks are running at the same time, they share the same lock. */
    internal val clipLock: Lock = ReentrantLock(),
    /** When opening App for parallel tasks, first check whether it is being used by other tasks on another screen of MAX before opening App. */
    internal val checkOtherTasks: Boolean = false,
    /** When a parallel task occurs, this package is occupied for this task; when other tasks already occupy it (and are still using it), false is returned. */
    internal val reserve: (String) -> Boolean = { true },
    /** Same as [reserve], it occupies the share installed in another user (user number): it is occupied separately from the original share, and two tasks can each use one share. */
    internal val reserveCopy: (String, Int) -> Boolean = { _, _ -> true },
    /** After successfully changing the clipboard, hand over the user's original text and the text put in by MAX for encryption and retention (restore accordingly after the process is killed). */
    internal val clipSaved: (original: String, ours: String) -> Unit = { _, _ -> },
    /** App Now in the hands of the user (under control): What is opened on the home screen at this time is the user's business and cannot be moved. */
    internal val handedOver: () -> Boolean = { false },
    /** The rhythm of the gesture: the pause before the finger is dropped, the holding time, the deviation of the landing point, the arc and speed of the sliding (see [GesturePacing]). */
    internal val pacing: GesturePacing = GesturePacing.human(),
    /** The rhythm of typing in App of this package name (see [TypingPacing]); the default is to write the entire text at once. */
    internal val typing: (String?) -> TypingPacing = { TypingPacing.Instant },
    /** Before issuing a start: What is to be opened is [packageName](installed in that [user]'s profile; null means the original one). Accordingly, the task service starts quietly and is silent at the beginning. */
    internal val beforeOpen: (packageName: String, user: Int?) -> Unit = { _, _ -> },
    /** Startup refused, not launched: withdraw [beforeOpen] done in advance. */
    internal val notOpened: (packageName: String, user: Int?) -> Unit = { _, _ -> },
    override val appAccess: com.hmx.assistant.core.device.access.AppAccessPolicy = com.hmx.assistant.core.device.access.AppAccessPolicy.ALLOW,
    /** Make the audio in the workspace shareable content URI; when empty, this screen does not support audio sharing. */
    internal val shareAudioFile: (suspend (path: String) -> ShareableFile?)? = null,
    /** Make the pictures in the workspace shareable content URI; when empty, this screen does not support picture sharing. */
    internal val shareImageFile: (suspend (path: String) -> ShareableFile?)? = null,
    /** Make the videos in the workspace shareable content URI; when empty, this screen does not support video sharing. */
    internal val shareVideoFile: (suspend (path: String) -> ShareableFile?)? = null,
    /** During parallel tasks: According to the occupation registration, whether this task can occupy this package at this moment ([user] is the share; null is the original share). Only checking but not accounting. */
    internal val appFree: (packageName: String, user: Int?) -> Boolean = { _, _ -> true },
    /**
     * During parallel tasks: wait for other tasks to release this package, up to that long; [free] is a complete judgment (it is not on other screens, and no one is occupying it in the registration).
     * The task service registers "who is waiting for whom" and recognizes each other. When waiting, the interface writes "Waiting for another task to finish certain App".
     */
    internal val awaitApp: suspend (packageName: String, user: Int?, timeoutMs: Long, free: suspend () -> Boolean) -> AppWait =
        { _, _, _, _ -> AppWait.Unsupported },
) : ScreenPort {
    /** -1 when the screen has not been built; only used after confirming that the screen has been built. */
    internal val displayId get() = display.current?.displayId ?: -1
    /** The screen has been created (does not mean it has been opened App). */
    internal val hasDisplay get() = display.current != null
    internal val screenWidth get() = display.current?.width ?: display.width
    internal val screenHeight get() = display.current?.height ?: display.height
    internal val ids = NodeIds()

    /** The most recent launch_app successfully opened package is used to determine whether it has been cut away. */
    @Volatile internal var targetPackage: String? = null

    /** When App was last opened, the system asked "Which one to open" in the window containing the package: it is not counted as being cut in the foreground. */
    @Volatile internal var chooserPackage: String? = null

    /**
     * Agent The App being used and its task number (-1 if it is not at the top when opened); the task service is muted accordingly and monitors whether it has been moved.
     * [userId] is the user to whom the task belongs (when two copies are installed, you can find out which copy it is); if it cannot be read, it is -1.
     */
    data class TargetApp(val packageName: String, val taskId: Int, val userId: Int = -1)

    internal val _target = MutableStateFlow<TargetApp?>(null)
    val target: StateFlow<TargetApp?> = _target.asStateFlow()

    internal val systemPickers: Set<String> by lazy { SystemPickers.resolve(a11y.packageManager) }

    /** The package where the system settings are located (analyzed by Settings.ACTION_SETTINGS): The settings page opened by the target App in its own task is not counted as being cut away. */
    internal val settingsPackage: String? by lazy { SystemPickers.settingsPackage(a11y.packageManager) }

    // ---------- Screen Reading/Screenshot/Event ----------

    /** Sub-objects of screen reading/screenshot/event, see [ScreenCapture]. */
    internal val capture = ScreenCapture(this)

    internal fun windows() = capture.windows()
    internal fun read() = capture.read()
    internal fun treeHash() = capture.treeHash()

    suspend fun accessPackages(): List<String?> = capture.accessPackages()
    suspend fun ensureDisplay() { capture.ensureDisplay() }

    override suspend fun snapshot(): ScreenSnapshot = capture.snapshot()
    override suspend fun peek(): ScreenSnapshot = capture.peek()
    internal suspend fun smsSnapshot(register: Boolean): ScreenSnapshot = capture.smsSnapshot(register)
    internal fun foregroundTaskPackage(): String? = capture.foregroundTaskPackage()
    fun foregroundApps(): Flow<TargetApp> = capture.foregroundApps()
    override suspend fun screenshotPng(): ByteArray? = capture.screenshotPng()
    internal fun frameServable(): Boolean = capture.frameServable()
    internal suspend fun awaitFrameAfter(startedAt: Long) = capture.awaitFrameAfter(startedAt)
    override suspend fun readVisibleText(): List<VisibleTextLine>? = capture.readVisibleText()
    override suspend fun frameGrid(): FrameGrid? = capture.frameGrid()
    private val splash = SplashScan(this)
    override suspend fun skipScan(thorough: Boolean, ids: List<String>): com.hmx.assistant.core.screen.uistate.SkipScan? = splash.scan(thorough, ids)
    override val splashMemory: com.hmx.assistant.core.screen.uistate.SplashMemory get() = SplashButtons.of(a11y)
    override suspend fun clickSkip(key: Int): Boolean = splash.click(key)
    override suspend fun pageContent(cap: Int): Int? = splash.content(cap)
    override suspend fun tapSkip(x: Int, y: Int): Boolean = withContext(Dispatchers.IO) { hasDisplay && tapAt(x, y) }
    override fun uiChanges(): Flow<Unit> = kotlinx.coroutines.flow.flow {
        if (hasDisplay) emitAll(a11y.eventsFor(displayId).filter { it.eventType and IGNORED_EVENTS == 0 }.map { })
    }
    override suspend fun checkScreen(): ScreenCheck = capture.checkScreen()
    override suspend fun waitStable(timeoutMs: Long): Boolean = capture.waitStable(timeoutMs)
    override suspend fun awaitChange(timeoutMs: Long): Boolean = capture.awaitChange(timeoutMs)
    override suspend fun waitFor(condition: String, value: String?, timeoutMs: Long): Boolean = capture.waitFor(condition, value, timeoutMs)
    internal fun containsText(node: com.hmx.assistant.core.screen.uistate.UiTreeNode, text: String): Boolean = capture.containsText(node, text)
    override suspend fun nextEvent(kind: String, packageName: String?, timeoutMs: Long): ScreenEvent? = capture.nextEvent(kind, packageName, timeoutMs)
    override suspend fun watchEvents(kind: String, packageName: String?, durationMs: Long, maxEvents: Int): List<ScreenEvent> = capture.watchEvents(kind, packageName, durationMs, maxEvents)


    /** The monotonic clock moment (in nanoseconds) at which the last boot started, compared to the frame timestamp of the virtual screen producer. */
    @Volatile internal var frameGuardSince: Long? = null


    // ---------- Action ----------

    /** Click/slide/roll/return and other actions, see [ScreenActions]. */
    internal val actions = ScreenActions(this)

    override suspend fun systemCommand(command: String): SystemCommandResult? = actions.systemCommand(command)
    override suspend fun tapRef(ref: String, snapshotId: String): ActionResult = actions.tapRef(ref, snapshotId)
    override suspend fun tapXY(x: Int, y: Int): ActionResult = actions.tapXY(x, y)
    override suspend fun doubleTapRef(ref: String, snapshotId: String): ActionResult = actions.doubleTapRef(ref, snapshotId)
    override suspend fun doubleTapXY(x: Int, y: Int): ActionResult = actions.doubleTapXY(x, y)
    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): ActionResult = actions.swipe(x1, y1, x2, y2, durationMs)
    override suspend fun gesture(paths: List<List<Pair<Int, Int>>>, durationMs: Long): ActionResult = actions.gesture(paths, durationMs)
    override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean): ActionResult = actions.scroll(ref, snapshotId, down)
    override suspend fun idleScroll(fraction: Double): Boolean = actions.idleScroll(fraction)
    override suspend fun back(): ActionResult = actions.back()
    override suspend fun pressKey(keyCode: Int): ActionResult = actions.pressKey(keyCode)


    /** Type/paste/clear, see [TextInput]. */
    internal val textInput = TextInput(this)

    override suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult = textInput.typeText(ref, snapshotId, text)

    override suspend fun clearText(ref: String?, snapshotId: String?): ActionResult = textInput.clearText(ref, snapshotId)

    override suspend fun typeAt(x: Int, y: Int, text: String): ActionResult = textInput.typeAt(x, y, text)

    override suspend fun clearAt(x: Int, y: Int): ActionResult = textInput.clearAt(x, y)

    fun keyboardUp(): Boolean = textInput.keyboardUp()


    /** SMS login, see [SmsLogin]. */
    internal val smsLogin = SmsLogin(this)

    suspend fun prepareSmsLogin(p: com.hmx.assistant.core.cap.phone.sms.SmsLoginProfile, authorize: (() -> Boolean) -> Boolean): Boolean = smsLogin.prepareSmsLogin(p, authorize)
    suspend fun submitSmsLogin(p: com.hmx.assistant.core.cap.phone.sms.SmsLoginProfile, code: CharArray, authorize: (() -> Boolean) -> Boolean): Boolean = smsLogin.submitSmsLogin(p, code, authorize)
    suspend fun smsLoginOutcome(p: com.hmx.assistant.core.cap.phone.sms.SmsLoginProfile, code: CharArray): com.hmx.assistant.core.cap.phone.sms.SmsLoginOutcome = smsLogin.smsLoginOutcome(p, code)
    suspend fun fillSmsLoginCode(p: com.hmx.assistant.core.cap.phone.sms.SmsLoginProfile, code: CharArray, authorize: (() -> Boolean) -> Boolean): Boolean = smsLogin.fillSmsLoginCode(p, code, authorize)
    suspend fun requestSmsLoginCode(p: com.hmx.assistant.core.cap.phone.sms.SmsLoginProfile, authorize: (() -> Boolean) -> Boolean): Boolean = smsLogin.requestSmsLoginCode(p, authorize)


    /**
     * Boot to the virtual screen; when [cold], end the process first and return to the initial page of App. When the user is using this App on the home screen, it does not start or end it.
     * Wait and try again. If it still doesn't work, leave it to Agent to pause or ask the user to take over. The virtual screen was built when it was first used here.
     */
    // ---------- Open/Share/Link ----------

    /** Open App / Share / Link, see [AppOpening]. */
    internal val opening = AppOpening(this)

    override suspend fun openApp(packageName: String, cold: Boolean): ActionResult = opening.openApp(packageName, cold)
    override suspend fun openAppCopy(packageName: String, userId: Int, cold: Boolean): ActionResult = opening.openAppCopy(packageName, userId, cold)
    override suspend fun awaitAppFree(packageName: String, userId: Int?, timeoutMs: Long): AppWait = opening.awaitAppFree(packageName, userId, timeoutMs)
    override suspend fun shareText(packageName: String, text: String): ActionResult = opening.shareText(packageName, text)
    override suspend fun shareAudio(packageName: String, path: String, text: String?): ActionResult = opening.shareAudio(packageName, path, text)
    override val canShareAudio: Boolean get() = opening.canShareAudio
    override suspend fun shareImage(packageName: String, path: String, text: String?): ActionResult = opening.shareImage(packageName, path, text)
    override val canShareImage: Boolean get() = opening.canShareImage
    override suspend fun shareVideo(packageName: String, path: String, text: String?): ActionResult = opening.shareVideo(packageName, path, text)
    override val canShareVideo: Boolean get() = opening.canShareVideo
    suspend fun openOwnPage(intent: Intent): ActionResult = opening.openOwnPage(intent)

    /** Open link/system action sub-object, see [LinkAndSystemActions]. */
    internal val links = LinkAndSystemActions(this)

    override suspend fun openLink(action: String?, uri: String?, packageName: String?): ActionResult = links.openLink(action, uri, packageName)

    /**
     * After a task is moved back to this screen, wait until its window appears in the accessible window list before letting Agent read the screen;
     * Otherwise, the following observe may read a blank screen. It will return if it cannot wait, and it is up to Agent to judge by reading the screen.
     */
    suspend fun awaitContent(): Boolean = withContext(Dispatchers.IO) {
        if (!hasDisplay) return@withContext false
        val deadline = SystemClock.uptimeMillis() + LAUNCH_WAIT_MS
        while (ScreenReader.topPackage(windows()) == null && SystemClock.uptimeMillis() < deadline) delay(POLL_MS)
        waitStable(SETTLE_CAP_MS)
        ScreenReader.topPackage(windows()) != null
    }

    override suspend fun listApps(): List<Pair<String, String>> = withContext(Dispatchers.IO) { launchableApps(a11y.packageManager, a11y.packageName) }

    override suspend fun systemAction(action: SystemAction): SystemActionResult = links.systemAction(action)

    override suspend fun bulkCalendarInsert(events: List<SystemAction.AddCalendarEvent>): SystemActionResult =
        withContext(Dispatchers.IO) { CalendarBulkWriter.insert(a11y, events) }

    // ---------- Roller ----------

    override suspend fun setWheel(ref: String, snapshotId: String, value: String): WheelOutcome = withContext(Dispatchers.IO) {
        if (!hasDisplay) return@withContext WheelOutcome(false, null, null, 0, "none", error = "no_app_open")
        val (node, _) = resolve(ref, snapshotId) ?: return@withContext WheelOutcome(false, null, null, 0, "none", error = "ref_expired")
        val driver = WheelDriver(
            screenWidth, screenHeight,
            quiet = { q, cap -> withEventClock { it.awaitQuiet(q, cap) } },
            // Slow dragging: When walking according to the rhythm, slow down to a stop at the end and let go, so as not to turn your head; when slow dragging cannot be moved, switch to a quick stroke.
            drag = { points, slow -> drag(points, if (slow) WHEEL_DRAG_MS else WHEEL_SWIPE_MS, bow = false) },
            ocr = { readVisibleText() },
            imeShown = { textInput.imeBox() != null },
            back = { runCatching { shell.injectKey(displayId, KeyEvent.KEYCODE_BACK) }.getOrDefault(false) },
        )
        driver.set(node, value)
    }

    // ---------- Which one to open ----------

    /** The package where the top readable window (regardless of type: some system selection boxes are application windows, some are system windows) is located. */
    internal fun topWindowPackage(): String? =
        ScreenReader.contentWindows(windows()).firstNotNullOfOrNull { it.root?.packageName?.toString() }

    /**
     * After opening [packageName], the system asks which one to open: the top window is replaced by another system package window ([before] was the top one before opening), and the options in the window mention the name of this App.
     * Not for null. Only system packages are recognized: the name mentioned in other App windows does not count.
     */
    internal fun chooserOf(packageName: String, before: String?): LaunchChoice? {
        val w = ScreenReader.contentWindows(windows()).firstOrNull { it.root != null } ?: return null
        val pkg = w.root?.packageName?.toString() ?: return null
        if (pkg == packageName || pkg == before || !isSystemPackage(pkg)) return null
        val label = appLabel(packageName) ?: return null
        val elements = ScreenReader.read(listOf(w), screenWidth, screenHeight).entries.map { it.element }
        val options = LaunchChooser.options(label, elements, profiles?.get(packageName).orEmpty()) ?: return null
        return LaunchChoice(pkg, options)
    }

    /** The top window that can be read is replaced by the system package (not [packageName], nor [before] before startup): that package; it is not null. */
    internal fun systemPickerOf(packageName: String, before: String?): String? {
        val pkg = topWindowPackage() ?: return null
        return pkg.takeIf { it != packageName && it != before && isSystemPackage(it) }
    }

    internal val systemPackages = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /** Packages that come with the system; MAX Ask the built-in assistant for packages that you cannot see (package visibility starting from Android 11). */
    internal fun isSystemPackage(pkg: String): Boolean = pkg in systemPickers || systemPackages.getOrPut(pkg) {
        val flags = runCatching { a11y.packageManager.getApplicationInfo(pkg, 0).flags }.getOrNull()
        if (flags != null) flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        else runCatching { shell.isSystemPackage(pkg) }.getOrDefault(false)
    }

    internal fun appLabel(pkg: String): String? = runCatching {
        val pm = a11y.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** App (package name → names of those users) that are also installed in other users; ask the built-in assistant for the first time, and use this one later. Don't remember when you can't ask, and ask again next time. */
    @Volatile internal var profiles: Map<String, List<String>>? = null

    override suspend fun otherProfiles(): Map<String, List<String>> = withContext(Dispatchers.IO) {
        profiles ?: readProfiles()?.also { profiles = it }.orEmpty()
    }

    internal fun readProfiles(): Map<String, List<String>>? {
        val me = myUser
        val users = AppProfiles.parseUsers(runCatching { shell.listUsers() }.getOrNull() ?: return null).filter { it.id != me && it.running }
        return AppProfiles.alsoIn(users.associateWith { u ->
            AppProfiles.parsePackages(runCatching { shell.listPackages(u.id) }.getOrNull() ?: return null)
        })
    }

    /** Another copy App that can be opened (for rules, see [AppCopies], the built-in assistant determines which copies can be used by the user); every time it is asked, if it is not asked, it is empty. */
    override suspend fun appCopies(): List<AppCopy> = withContext(Dispatchers.IO) {
        runCatching { AppCopyReader.read(shell, listApps()) }.getOrNull().orEmpty()
            .also { copies -> copiedPackages = copiedPackages + copies.map { it.packageName } }
    }

    /** Packages that have been listed in another copy: only ask them if they have been changed to another copy ([switchedTo]). */
    @Volatile internal var copiedPackages: Set<String> = emptySet()

    /** The user to whom the task belongs; -1 if the task does not exist or cannot be requested. */
    internal fun userOf(task: Int): Int = if (task < 0) -1 else runCatching { shell.userOfTask(task) }.getOrDefault(-1)

    // ---------- Verification ----------

    /**
     * Execute the action, wait for the interface to be quiet, and then compare the front and rear fingerprints; then check to see if the front desk has been cut away. Stare at the home screen before and after the action: The action causes App to open on the user's home screen and then move it back.
     * The result is reported as opened (see [takeSpill]). It took a while for the previous action to open the home screen. If you don't do this action, let's talk about the screen changing first.
     */
    internal suspend fun verified(
        relocatedTo: String? = null,
        fallback: (suspend (EventClock) -> Boolean)? = null,
        retryWhenUnchanged: Boolean = true,
        action: suspend () -> Boolean,
    ): ActionResult {
        spill.lateSpill()?.let { return ActionResult.Failed("opened_elsewhere", spill.hintLateSpill(it.opened)) }
        val beforeTree = treeHash()
        val beforeFrame = frameSignature()
        // Only actions that are possible to add points need to remember the foreground package name and input method boundary before the action. Other actions do not need to read the window twice in vain.
        val backup = fallback?.takeIf { retryWhenUnchanged }
        val beforePkg = backup?.let { ScreenReader.topPackage(windows()) }
        val beforeIme = if (backup != null) textInput.imeBounds() else null
        val w = spill.armSpillWatch()
        val changed = withEventClock { clock ->
            clock.mark()
            if (action()) {
                val retry: (suspend () -> Boolean)? = if (backup != null) {
                    {
                        if (!handedOver() && ScreenReader.topPackage(windows()) == beforePkg && textInput.imeBounds() == beforeIme) {
                            backup(clock)
                        } else false
                    }
                } else null
                awaitChange(clock, beforeTree, beforeFrame, retry)
            } else if (fallback != null) {
                if (fallback(clock)) awaitChange(clock, beforeTree, beforeFrame) else null
            } else {
                null
            }
        } ?: return ActionResult.Failed("action_failed")
        // Another one was opened from the task that was moved back, and they are included together.
        val profile = spill.adoptFromAdopted(w)
        val spilled = spill.takeSpill(w)
        return ok(changed = changed || spilled?.opened?.pulledBack == true, relocatedTo = relocatedTo, spill = spilled, inProfile = profile)
    }

    // ---------- Open to the user's home screen ----------

    /**
     * The system asks which one to open on the user's home screen and waits for the user to select it: [taskId] Ask about the task of that window, [packageName] Its package, [app] Ask about which App,
     * [topBefore] The top task on the main screen before it came out, [agentTop] The top task on the screen at that time, [since] The moment it came out.
     * The selection box is never moved: if the screen is moved, it will be rebuilt according to the new screen, and some will be closed when rebuilt; MAX will not reopen it for other App (the one that opens it must be the original one App).
     */
    class UserPick(val taskId: Int, val packageName: String, val app: String?, val topBefore: Int, val agentTop: Int, val since: Long)

    /** After the user has finished selecting: the selected App needs to be handled by the user personally ([NeedsUser], left on the home screen), and the rest has been done (the results will be reported in the next screen reading or action). */
    sealed interface PickResult {
        data object Settled : PickResult
        class NeedsUser(val taskId: Int, val packageName: String, val app: String?, val userId: Int) : PickResult
    }

    /** "App is opened on the user's home screen" sub-object: Move back / wait for user selection, see [ScreenSpill]. */
    internal val spill = ScreenSpill(this)

    /** It is waiting for the user to select it on the home screen; the task is stopped accordingly, and the user is asked to select it on the capsule. */
    val userPick: StateFlow<UserPick?> get() = spill.userPick

    /**
     * The task is adjusted before the next action of changing the screen: wait for the user to finish selecting on the home screen (keep staring at the home screen before selecting). After selecting, open the normal page on the home screen and move back to the MAX screen
     * (Only move, the one that opens it is still the original one App); The things that need to be handled by the user personally (requiring a password, the window cannot be read, such as payment, fingerprint) stay on the home screen and return to [PickResult.NeedsUser];
     * Those opened on the MAX screen are included; if the user turns off the question, they tell the truth. When not waiting, it is null.
     */
    suspend fun awaitUserPick(): PickResult? = spill.awaitUserPick()

    /** The user clicks continue after processing ([PickResult.NeedsUser): if it is still on the home screen, move it back to the MAX screen and continue. If it is closed, just tell the truth. */
    suspend fun afterUserStep(r: PickResult.NeedsUser) = spill.afterUserStep(r)

    /** Compare fingerprints after the interface is stable (for rules, see [ChangeWait]); return immediately to true after confirming the change. */
    internal suspend fun awaitChange(
        clock: EventClock,
        beforeTree: Long,
        beforeFrame: IntArray?,
        fallback: (suspend () -> Boolean)? = null,
    ): Boolean =
        ChangeWait.awaitStableChange(
            now = SystemClock::uptimeMillis,
            sleep = { delay(it) },
            frame = ::frameSignature,
            quietForMs = clock::quietForMs,
            treeChanged = { treeHash() != beforeTree },
            beforeFrame = beforeFrame,
            fallback = fallback,
        )

    /** When the foreground is not the target App, nor the system page or system selector it calls up, return the current foreground package name and whether it is opened by the target App. */
    internal fun switchedTo(): AppSwitch.Switch? {
        val target = _target.value
        return AppSwitch.switchedTo(
            targetPackage,
            ScreenReader.topPackage(windows()),
            // Things moved back from the user's home screen (and things opened from them) are also opened in the target App
            sameTask = {
                val top = runCatching { shell.topTaskId(displayId) }.getOrDefault(-1)
                top >= 0 && (target != null && target.taskId == top || top in spill.adopted)
            },
            partOfTask = chooserPackage?.let { systemPickers + it } ?: systemPickers,
            settingsPage = { it == settingsPackage },
            // The same App is installed in two copies: the top one is replaced by the one from another user (not the target task, nor the one moved back), which is also considered to be cut away.
            // Only ask the task if the target is another copy, or this App has listed another copy (App that only contains one copy will not ask more than twice for each action)
            otherCopy = {
                target != null && target.userId >= 0 && (target.userId != myUser || target.packageName in copiedPackages) && run {
                    val top = runCatching { shell.topTaskId(displayId) }.getOrDefault(-1)
                    top >= 0 && top != target.taskId && top !in spill.adopted && userOf(top).let { it >= 0 && it != target.userId }
                }
            },
        )
    }

    /**
     * When opening, the target App has not yet reached the foreground (the system first asks which one to open, and the startup is slow), and then it reaches the top: write down its task number,
     * The task service can be muted accordingly and check whether it has been moved.
     */
    internal suspend fun adoptTargetTask(): String? {
        val t = _target.value ?: return null
        if (t.taskId >= 0 || foregroundTaskPackage() != t.packageName) return null
        val task = runCatching { shell.topTaskId(displayId) }.getOrDefault(-1)
        if (task < 0) return null
        val user = userOf(task)
        _target.value = TargetApp(t.packageName, task, user)
        // The system asked which one to open (two copies were installed): which one was reported to be opened?
        return spill.inProfileOf(t.packageName, user)
    }

    /** Bring the action result of "whether it was cut away"; [spill] is the action that opens App on the user's home screen, [inProfile] see [ActionResult.Ok.inProfile]. */
    internal suspend fun ok(
        changed: Boolean? = null, relocatedTo: String? = null, verification: Verification? = null,
        hint: String? = null, secret: Boolean = false, spill: ScreenSpill.Spill? = null, inProfile: String? = null,
    ): ActionResult.Ok {
        val adopted = adoptTargetTask()
        val shown = shownCopy()
        val profile = adopted ?: inProfile ?: shown?.first
        val sw = switchedTo()
        return ActionResult.Ok(
            changed = changed, appSwitched = sw?.packageName, switchedByTarget = sw?.byTarget == true,
            relocated = relocatedTo != null, relocatedTo = relocatedTo, verification = verification, hint = hint, secret = secret,
            chooser = spill?.chooser, opened = spill?.opened, inProfile = profile,
            profileUser = shown?.second, requestedUser = requestedUser.takeIf { shown != null },
        )
    }

    /** The user wanted the copy (another copy) when opening App; the user wanted the original copy, or this time instead of opening App, it was null. */
    @Volatile internal var requestedUser: Int? = null

    /**
     * When the target App has installed two copies (the other copy is listed, the other copy is requested, or the other copy is opened), which copy is on the screen at MAX at this moment: (inProfile, the user it belongs to).
     * If only one copy is installed, it is not at the top or cannot be read as null; if only one copy is installed App, no further questions.
     */
    internal fun shownCopy(): Pair<String, Int>? {
        val t = _target.value ?: return null
        if (requestedUser == null && t.packageName !in copiedPackages && (t.userId < 0 || t.userId == myUser)) return null
        if (foregroundTaskPackage() != t.packageName) return null
        val user = userOf(runCatching { shell.topTaskId(displayId) }.getOrDefault(-1)).takeIf { it >= 0 } ?: return null
        return (if (user == myUser) OpenedElsewhere.MAIN_PROFILE else OpenedElsewhere.OTHER_PROFILE) to user
    }

    // ---------- Input box ----------
    // For number parsing and finding the input box, see FieldResolver.kt; for writing into the box, see ClipboardInput.kt; for clicks, gestures, and injection touch, see TouchInjector.kt

    internal sealed interface Field {
        /** [tapped]: The given element itself is not an input box. The real input box appears (or is focused) only after clicking it. */
        class Found(val node: AccessibilityNodeInfo, val tapped: Boolean = false, val relocatedTo: String? = null) : Field
        class Missing(val reason: String) : Field
    }

    /** Characteristics used to identify "the same input box": type, resource ID, position and size. */
    internal data class FieldShape(
        val pkg: String?, val windowId: Int, val cls: String?, val rid: String?, val rect: Rect,
    ) {
        companion object {
            fun of(n: AccessibilityNodeInfo) =
                FieldShape(n.packageName?.toString(), n.windowId, n.className?.toString(), n.viewIdResourceName,
                    Rect().also(n::getBoundsInScreen))
        }
    }

    /** [node] itself or the first one in the [MAX_ANCESTORS] layer that satisfies [test]. */
    internal fun ancestorOrSelf(node: AccessibilityNodeInfo, test: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? =
        node.selfAndAncestors(MAX_ANCESTORS).firstOrNull(test)

    /** [node] itself or the following (breadth first, at most [MAX_DESCENDANTS]) is the first one that satisfies [test]. */
    internal fun descendant(node: AccessibilityNodeInfo, test: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? =
        node.breadthFirst(MAX_DESCENDANTS).firstOrNull(test)

    // ---------- Screen ----------

    /** Coarse-grained brightness grid for preview frames; null when there is no frame. */
    internal fun frameSignature(): IntArray? {
        val bmp = display.current?.frames?.value ?: return null
        return runCatching { FrameMath.lumaGrid(bmp.width, bmp.height, bmp::getPixel) }.getOrNull()
    }

    /** Whether the screen is completely black; whether the security window and the virtual screen synthesis fail may produce this kind of frame, and you cannot rely on it alone to determine the cause. */
    internal fun frameBlack(): Boolean? {
        val bmp = display.current?.frames?.value ?: return null
        return runCatching { FrameMath.isBlack(bmp.width, bmp.height, bmp::getPixel) }.getOrNull()
    }

    // ---------- Event clock ----------

    /** Record the time of the latest interface event on this screen. */
    internal class EventClock {
        internal val last = AtomicLong(SystemClock.uptimeMillis())
        fun mark() = last.set(SystemClock.uptimeMillis())
        fun quietForMs() = SystemClock.uptimeMillis() - last.get()

        /** Wait until there are no interface events in consecutive [quietMs]; wait until true is returned within [capMs]. */
        suspend fun awaitQuiet(quietMs: Long, capMs: Long): Boolean {
            val deadline = SystemClock.uptimeMillis() + capMs.coerceAtLeast(0)
            while (true) {
                val now = SystemClock.uptimeMillis()
                val quietFor = now - last.get()
                if (quietFor >= quietMs) return true
                if (now >= deadline) return false
                delay(min(quietMs - quietFor, deadline - now).coerceIn(10, 100))
            }
        }
    }

    /** Execute [block] during the subscription to the screen accessibility event; the subscription is established before block and will not miss the first batch of events caused by the action. */
    internal suspend fun <T> withEventClock(block: suspend (EventClock) -> T): T = coroutineScope {
        val clock = EventClock()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            a11y.eventsFor(displayId).collect { if (it.eventType and IGNORED_EVENTS == 0) clock.mark() }
        }
        try {
            block(clock)
        } finally {
            job.cancel()
        }
    }

    internal companion object {
        const val TAG = "MaxScreen"
        /** The tasks that appear on the home screen within a certain period of time after the action starts are considered to be initiated by this action. */
        const val SPILL_WINDOW_MS = 6_000L
        /**
         * The width and height of the window must be at least as much as the main screen to be considered a full-screen page; smaller than this are dialog boxes and bottom pop-ups.
         * Keep it wider: the status bar, navigation bar, and hole-digging will make the entire screen App window smaller than the screen. The navigation bar will still be on the side when the screen is horizontal.
         */
        const val FULL_SCREEN_SHARE = 0.8f
        /** The window that just popped up may still be in the opening animation: wait this long and look at it again to confirm whether it is not the entire screen. */
        const val POPUP_SETTLE_MS = 300L
        const val MAX_USER_TAPS = 32
        /** After the user makes a selection in the selection box on the home screen, how long can it wait for the selected App to come up? How long should it wait for the user to make a selection. */
        const val PICK_WAIT_MS = 3_000L
        const val PICK_POLL_MS = 300L
        /** The items that pop up before the selection box is closed are also considered selected (you need to check whether the selection box is closed or not after a while). */
        const val PICK_SLACK_MS = 1_000L
        /** After the selected App comes up, you can wait at most so long to read its window to see if the user needs to handle it manually. */
        const val PICK_READ_MS = 2_000L
        val NO_APP_OPEN = ActionResult.Failed("no_app_open")
        const val NO_FOCUS = "no_focus"
        const val EDITOR_NOT_VISIBLE = "editor_not_visible"
        const val PER_USER_RANGE = 100_000
        /** The user where MAX is located: The original App is here. */
        val myUser: Int get() = AppCopyReader.myUser
        const val COPY_NOT_FOUND = "copy_not_found"
        const val COPY_NOT_OPENED = "copy_not_opened"
        const val PASTE_UNAVAILABLE = "paste_unavailable"
        const val INPUT_NOT_SENT = "input_not_sent"
        const val HINT_PASTE_BLOCKED = "The clipboard could not be used safely right now. " +
            "Call hand_to_user so the user can type in this field."
        val IN_USE_BY_OTHER = ActionResult.Failed(APP_IN_USE_BY_OTHER_TASK)

        const val QUIET_MS = 500L

        /** The piece of scrollable content gently scrolling in Stay takes up at least this much of the screen. */
        const val IDLE_MIN_AREA = 0.5

        /** Stay and roll it gently to get at least this many pixels (any less you won’t be able to see it). */
        const val IDLE_MIN_PX = 8

        /** The duration of rolling gently while staying: slow enough, drag slowly, stop and then raise your hand. */
        const val IDLE_SCROLL_MS = 900L
        const val CHECK_CAP_MS = 1_500L
        const val SECOND_LOOK_QUIET_MS = 300L
        const val SECOND_LOOK_CAP_MS = 800L
        const val SETTLE_CAP_MS = 2_000L
        const val READBACK_QUIET_MS = 200L
        const val READBACK_CAP_MS = 800L
        const val LAUNCH_WAIT_MS = 5_000L
        const val IN_USE_RETRY_MS = 3_000L
        const val IN_USE_POLL_MS = 500L
        const val POLL_MS = 100L
        /** After setting the alarm clock, wait for the next alarm clock of the system to change, and you can only watch it once in this long time. */
        const val ALARM_WAIT_MS = 3_000L
        const val ALARM_POLL_MS = 150L
        const val SYSTEM_ACTION_REQUEST = 0x5A
        /** The duration of dragging the roller: no shorter than the slow drag duration in the rhythm, and it has stopped when you let go. */
        const val WHEEL_DRAG_MS = 1_000L
        /** The duration of a quick swipe when slow dragging stops (like a human hand swiping a scroll wheel). */
        const val WHEEL_SWIPE_MS = 400L
        const val TYPE_ATTEMPTS = 2
        const val WEB_VIEW = "android.webkit.WebView"
        const val PASTE_WAIT_MS = 1_500L
        const val PASTE_MENU_MIN_HOLD_MS = 800L
        const val PASTE_MENU_WAIT_MS = 3_000L
        const val HINT_PASTE_UNAVAILABLE = "This field only receives real input (it needs a paste), but the clipboard could not be used safely, " +
            "so the text may only be displayed and the app may not have received it. Check that the app reacted (e.g. its save button became enabled) " +
            "before relying on it; if it did not, call hand_to_user so the user can type it."
        const val HINT_TAPPED_TO_FOCUS = "The element you gave is not a text field itself, so it was tapped first and the text went into the field that got focus after the tap (often a separate search page). Check which field holds your text before submitting."
        const val HINT_FIELD_REPLACED = "Tapping the field opened a new input in its place (often a separate search page), so the text went into the field that holds focus now. Check which field holds your text before submitting."
        const val HINT_FOCUS_UNCONFIRMED = "The field did not confirm input focus after both focus and tap, so the text was written directly. Trust the readback verification, not the focus state."
        const val FOCUS_WAIT_MS = 2_000L
        const val SAME_FIELD_SIZE = 0.03
        val SEARCH_WORDS = listOf("搜索", "搜一搜", "查找", "search")
        const val HINT_READBACK_FROZEN = "The field keeps reporting the same text, so what was typed could not be read back; " +
            "but new text containing it appeared on the screen after typing (e.g. suggestions), so the app seems to have received it. Observe to check before submitting."
        const val HINT_SHARE_PICKER = "The system is asking which of the app's share screens to use (the screen lists them). " +
            "Tap the one the task needs (for a message, the one that sends to a contact or chat); do not share again."
        const val HINT_COLD_IGNORED = "coldIgnored: app has a task outside MAX's screen, so it was not restarted (that would wipe the user's state there). It was opened as-is; navigate back to its start screen yourself if needed."
        const val MAX_ANCESTORS = 8
        const val MAX_DESCENDANTS = 500

        // Hover, touch exploration, gesture recognition, and accessibility focus are not changes in interface content.
        const val IGNORED_EVENTS = AccessibilityEvent.TYPE_VIEW_HOVER_ENTER or AccessibilityEvent.TYPE_VIEW_HOVER_EXIT or
            AccessibilityEvent.TYPE_TOUCH_EXPLORATION_GESTURE_START or AccessibilityEvent.TYPE_TOUCH_EXPLORATION_GESTURE_END or
            AccessibilityEvent.TYPE_GESTURE_DETECTION_START or AccessibilityEvent.TYPE_GESTURE_DETECTION_END or
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START or AccessibilityEvent.TYPE_TOUCH_INTERACTION_END or
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED or AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED
    }
}

/** The App (package name, display name) that can be opened on the desktop does not include MAX itself; only use the package manager, without built-in assistants and accessibility. */
fun launchableApps(pm: android.content.pm.PackageManager, ownPackage: String): List<Pair<String, String>> {
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0)
        .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        .filter { it.first != ownPackage }
        .distinctBy { it.first }
        .sortedBy { it.second }
}
