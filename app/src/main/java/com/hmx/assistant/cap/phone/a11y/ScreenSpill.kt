package com.hmx.assistant.cap.phone.a11y

import android.accounts.AccountManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import com.hmx.assistant.core.screen.uistate.LaunchChoice
import com.hmx.assistant.core.screen.uistate.LaunchChooser
import com.hmx.assistant.core.screen.uistate.OpenedElsewhere
import com.hmx.assistant.cap.phone.shell.MainScreenWatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The whole process of "App being opened on the user's home screen": tracking the tasks that appear on the home screen before and after the action, and moving the App opened on the home screen back to the MAX screen.
 * Or wait for the user to finish selecting/handling it on the home screen. Fields and methods sharing [AndroidScreen] are accessed via [screen] backreferences.
 */
internal class ScreenSpill(private val screen: AndroidScreen) {

    /** Tracking of an action: [since] The starting time, [topBefore] The top task on the main screen at that time, [agentTopBefore] The top task on the screen at that time, MAX
     * [userActiveBefore] The user just moved their hands on the home screen before the action started. */
    internal class Watch(val since: Long, val topBefore: Int, val agentTopBefore: Int, val userActiveBefore: Boolean)

    /** Moved back App and recognized options (when the system asks which one to open). */
    internal class Spill(val opened: OpenedElsewhere, val chooser: LaunchChoice?)

    /** Tracking of the latest action; cleared after [AndroidScreen.SPILL_WINDOW_MS]. */
    @Volatile internal var watch: Watch? = null

    /** To what time will the judgment be recorded? The same sentence will not be judged twice. */
    @Volatile internal var consumed = 0L

    /** Move the tasks on the MAX screen back from the user's home screen, and open them from them: they are counted as the target App at the top, and those opened are not counted as being cut away. */
    internal val adopted: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    internal val _userPick = MutableStateFlow<AndroidScreen.UserPick?>(null)
    /** It is waiting for the user to select it on the home screen; the task is stopped accordingly, and the user is asked to select it on the capsule. */
    internal val userPick: StateFlow<AndroidScreen.UserPick?> = _userPick.asStateFlow()

    /** After the user completes the tasks, the model must be informed, and the next time the user reads the screen or performs an action, it will be reported. */
    @Volatile internal var pendingReport: Spill? = null

    /** The time and context when the user clicked something on the home screen (only recorded in the short period before and after the action). */
    internal val userTaps = java.util.concurrent.ConcurrentLinkedDeque<MainScreenSpill.Tap>()

    /** The home screen interaction count was at the beginning of the last action; the count changed between the two actions, indicating that the user has moved his hand on the home screen (the time point cannot be obtained by clicking before the action). */
    @Volatile internal var lastInteractions = -1L
    internal val spillScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile internal var tapWatch: Job? = null
    @Volatile internal var tapWatchUntil = 0L

    /** Navigation evidence for the user to return to the home screen desktop; the desktop App is parsed by HOME and is not hard-coded. */
    internal val homeApps: Set<String> by lazy {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        runCatching { screen.a11y.packageManager.queryIntentActivities(home, 0).map { it.activityInfo.packageName } }.getOrDefault(emptyList()).toSet()
    }

    /** Not counting those opened on the home screen: MAX myself, desktop App. */
    internal val notSpills: Set<String> by lazy { homeApps + screen.a11y.packageName }

    /** Before taking action: Please use the built-in assistant to stare at the home screen and write down the task on the top of the two screens at the moment; when there is no screen, taking over, or the assistant does not support it, it is null (not staring). */
    internal fun armSpillWatch(): Watch? {
        if (!screen.hasDisplay || screen.handedOver()) return null
        val count = ScreenAccessibility.mainInteractionCount()
        val userActiveBefore = MainScreenSpill.userActive(false, lastInteractions, count)
        lastInteractions = count
        val since = SystemClock.uptimeMillis()
        watchUserTaps(since + AndroidScreen.SPILL_WINDOW_MS)
        val top = runCatching { screen.shell.watchMainScreen(AndroidScreen.SPILL_WINDOW_MS.toInt()) }.getOrNull() ?: return null
        val agentTop = runCatching { screen.shell.topTaskId(screen.displayId) }.getOrDefault(-1)
        return Watch(since, top, agentTop, userActiveBefore).also { watch = it }
    }

    /** During the tracking period, record the user's clicks on the home screen (MAX's own floating layer does not count); it will stop when it expires. */
    internal fun watchUserTaps(until: Long) {
        tapWatchUntil = maxOf(tapWatchUntil, until)
        if (tapWatch?.isActive == true) return
        tapWatch = spillScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val collecting = launch(start = CoroutineStart.UNDISPATCHED) {
                screen.a11y.eventsFor(Display.DEFAULT_DISPLAY).collect { e ->
                    val systemTouch = e.eventType == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START
                    if (MainScreenSpill.isUserTap(e.eventType) &&
                        // MAX The click on the floating layer's own control is not opened by the user App; the system touch event does not have this kind of package name ambiguity
                        (systemTouch || e.packageName?.toString() != screen.a11y.packageName)
                    ) {
                        // System touch events have real time of occurrence; entry points that do not send control click events such as the notification bar and desktop cannot be missed.
                        val at = if (systemTouch) e.eventTime else SystemClock.uptimeMillis()
                        userTaps.addLast(MainScreenSpill.Tap(at, e.packageName?.toString()))
                        while (userTaps.size > AndroidScreen.MAX_USER_TAPS) userTaps.pollFirst()
                    }
                }
            }
            while (true) {
                val left = tapWatchUntil - SystemClock.uptimeMillis()
                if (left <= 0) break
                delay(left)
            }
            collecting.cancel()
        }
    }

    /**
     * After the action: Ask the built-in assistant about the task that will pop up on the home screen after the action starts. Press [MainScreenSpill] to judge; open the screen on the home screen and move back to MAX.
     * If it is opened in App that the user is using, it will only report nothing. None for null.
     */
    internal suspend fun takeSpill(w: Watch?, userActiveBefore: Boolean = w?.userActiveBefore == true): Spill? {
        if (w == null || screen.handedOver()) return null
        val b = runCatching { screen.shell.mainArrivals(maxOf(w.since, consumed + 1)) }.getOrNull() ?: return null
        val arrivals = parseArrivals(b)
        arrivals.maxOfOrNull { it.at }?.let { consumed = maxOf(consumed, it) }
        var last: Spill? = null
        for (v in MainScreenSpill.decide(arrivals, w.since, AndroidScreen.SPILL_WINDOW_MS, w.topBefore, notSpills, userTaps.toList(), homeApps, userActiveBefore)) {
            val a = v.arrival
            val pkg = a.packageName ?: continue
            // Open to the part of the user's home screen that is not visible within the application access boundary: disabled items cannot be moved or read.
            screen.appAccess.current().denial(pkg)?.let { throw it }
            last = when (v) {
                // If the system asks which one to open, press the selection box first; pop-up windows that require the user to handle manually (such as login verification and account confirmation) remain on the home screen and will not be moved to the MAX screen.
                is MainScreenSpill.PullBack -> leaveForUser(a, pkg, w) ?: leavePopup(a, pkg) ?: pullBack(a, pkg) ?: last
                is MainScreenSpill.InUse -> Spill(OpenedElsewhere(pkg, screen.appLabel(pkg), pulledBack = false, inProfile = inProfileOf(pkg, a.userId)), null)
            }
        }
        if (last != null) Log.i(AndroidScreen.TAG, "opened on the main screen after an action: ${last.opened}")
        return last
    }

    /**
     * Ask again when the tracking of the last action has not expired (that action was launched after a while); clear it when it expires.
     * What the user wants to say after selecting and processing on the home screen, let’s talk about this first.
     */
    internal suspend fun lateSpill(): Spill? {
        pendingReport?.let { pendingReport = null; return it }
        val w = watch ?: return null
        // When the user moves the home screen again between the end of the action and the next screen reading/action, the userActiveBefore=false that was frozen before the action cannot be used to pull away the App that the user just opened;
        // We do not advance lastInteractions here, so as not to eat up the judgment of the next action immediately following armSpillWatch.
        val userActive = MainScreenSpill.userActive(w.userActiveBefore, lastInteractions, ScreenAccessibility.mainInteractionCount())
        val spill = takeSpill(w, userActive)
        if (SystemClock.uptimeMillis() > w.since + AndroidScreen.SPILL_WINDOW_MS) watch = null
        return spill
    }

    /**
     * What appears on the home screen are pop-up windows that require users to handle by themselves (login verification, account confirmation, payment confirmation, etc.): do not move them and stay on the user's screen.
     * Criteria: On the page of the system account login service (a package with an account authenticator registered and no desktop icon), the top window is not the entire screen (dialog box, bottom pop-up layer), there is a password box in the window, or the page itself does not enter recent tasks (excludeFromRecents).
     * This type of window disappears from the user's eyes when it is moved to the MAX screen, and the user cannot click OK on the home screen. Not for null.
     * noHistory does not count: many App opening pages carry it, and ordinary App are treated as pop-up windows when included.
     */
    internal suspend fun leavePopup(a: MainScreenSpill.Arrival, pkg: String): Spill? =
        if (needsUserWindow(a, pkg)) popup(a, pkg) else null

    /** Is the top-level window for this task on the home screen a pop-up window that requires the user to handle manually (see [leavePopup]). Wait up to two more times [AndroidScreen.POPUP_SETTLE_MS]. */
    internal suspend fun needsUserWindow(a: MainScreenSpill.Arrival, pkg: String): Boolean {
        if (isAuthenticatorUi(pkg)) return true
        val activity = a.topActivity?.let {
            runCatching { screen.a11y.packageManager.getActivityInfo(ComponentName(pkg, it), 0) }.getOrNull()
        }
        if (activity != null && activity.flags and ActivityInfo.FLAG_EXCLUDE_FROM_RECENTS != 0) return true
        val metrics = screen.a11y.resources.displayMetrics
        // The window that just popped up may still be in the opening animation (drawn smaller than the entire screen). Wait until it stops and look at it again to avoid taking the ordinary App as a pop-up window.
        var window = topWindowOf(pkg)
        if (window == null) {
            delay(AndroidScreen.POPUP_SETTLE_MS)
            window = topWindowOf(pkg) ?: return false
        }
        if (isNarrow(window, metrics)) {
            delay(AndroidScreen.POPUP_SETTLE_MS)
            val settled = topWindowOf(pkg) ?: return false
            if (isNarrow(settled, metrics)) return true
            window = settled
        }
        return ScreenReader.read(listOf(window), metrics.widthPixels, metrics.heightPixels).passwordField
    }

    internal fun topWindowOf(pkg: String): AccessibilityWindowInfo? =
        ScreenReader.contentWindows(screen.a11y.windowsOn(Display.DEFAULT_DISPLAY)).firstOrNull { it.root?.packageName?.toString() == pkg }

    /**
     * Is this package the system’s account login service? I registered the account authenticator (AccountManager.authenticatorTypes, platform data), but I don’t have a desktop icon.
     * (There is no LAUNCHER entry). This kind of package does not have its own homepage. The only pages that appear on the home screen are pages such as adding an account, logging in, verifying, and verifying codes. These are the user's business.
     * The entire screen, without a password box, cannot be moved to the MAX screen. Authenticator packages with desktop icons (synchronized chat App, mailbox App, etc.) do not count,
     * Their conversation, sharing, and writing pages have been moved back as usual. The authenticator table reads every time: The newly installed authenticator can also be recognized. This step is only taken when a page pops up on the home screen.
     */
    internal fun isAuthenticatorUi(pkg: String): Boolean {
        val authenticators = runCatching { AccountManager.get(screen.a11y).authenticatorTypes.mapNotNull { it.packageName }.toSet() }
            .getOrDefault(emptySet())
        if (pkg !in authenticators) return false
        // Packages with desktop icons must be visible to MAX (check LAUNCHER in the list); if they cannot be found, they are not there.
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        val hasLauncher = runCatching { screen.a11y.packageManager.queryIntentActivities(launcher, 0).isNotEmpty() }.getOrDefault(true)
        return MainScreenSpill.authenticatorUi(pkg, authenticators, hasLauncher)
    }

    /** The window does not cover the entire screen: dialog boxes, bottom pop-ups, floating windows, etc. */
    internal fun isNarrow(window: AccessibilityWindowInfo, metrics: android.util.DisplayMetrics): Boolean {
        val bounds = Rect()
        window.getBoundsInScreen(bounds)
        return bounds.width() < metrics.widthPixels * AndroidScreen.FULL_SCREEN_SHARE || bounds.height() < metrics.heightPixels * AndroidScreen.FULL_SCREEN_SHARE
    }

    internal suspend fun popup(a: MainScreenSpill.Arrival, pkg: String): Spill =
        Spill(OpenedElsewhere(pkg, screen.appLabel(pkg), pulledBack = false, inProfile = inProfileOf(pkg, a.userId), needsUser = true), null)

    /**
     * What opens on the home screen is a window where the system asks "Which one to open with?" (the options in the system selector or system package window are equivalent to the two installed App;
     * The selection box of each system is not necessarily the original one): Do not move it, leave it to the user to select on their own screen, write it down and wait for the task. Not for null.
     */
    internal suspend fun leaveForUser(a: MainScreenSpill.Arrival, pkg: String, w: Watch): Spill? {
        val system = screen.isSystemPackage(pkg)
        val choice = if (system) mainChooser(pkg) else null
        if (MainScreenSpill.handling(system, pkg in screen.systemPickers, choice != null) != MainScreenSpill.Handling.LeaveForUser) return null
        val app = choice?.options?.firstOrNull()?.label ?: screen.appLabel(pkg)
        _userPick.value = AndroidScreen.UserPick(a.taskId, pkg, app, w.topBefore, w.agentTopBefore, a.at)
        return Spill(OpenedElsewhere(pkg, app, pulledBack = false, picker = true), choice)
    }

    /** Move the task opened on the home screen to the MAX screen (only move it, do not reopen it), wait until it reaches the top; if it cannot be moved, it will be null. */
    internal suspend fun pullBack(a: MainScreenSpill.Arrival, pkg: String, byUser: Boolean = false): Spill? {
        if (!runCatching { screen.shell.moveTask(a.taskId, screen.displayId) }.getOrDefault(false)) {
            Log.w(AndroidScreen.TAG, "could not move task ${a.taskId} ($pkg) from the main screen")
            return null
        }
        adopted += a.taskId
        // I don’t know in advance which one will be issued App: and then move it back and then occupy it; if you can’t occupy it, you won’t withdraw it.
        if (screen.checkOtherTasks) screen.reserve(pkg)
        val deadline = SystemClock.uptimeMillis() + AndroidScreen.LAUNCH_WAIT_MS
        while (runCatching { screen.shell.topTaskId(screen.displayId) }.getOrDefault(-1) != a.taskId && SystemClock.uptimeMillis() < deadline) delay(AndroidScreen.POLL_MS)
        screen.waitStable(AndroidScreen.SETTLE_CAP_MS)
        val profile = if (screen.isSystemPackage(pkg)) null else inProfileOf(pkg, a.userId)
        return Spill(OpenedElsewhere(pkg, screen.appLabel(pkg), pulledBack = true, inProfile = profile, byUser = byUser), null)
    }

    /**
     * Is the system package window on the home screen asking which one to open: I don’t know in advance which App it is asking for, so I used the name of the two installed App to check the options in the window.
     * (This is exactly what happens when the same App is installed twice.); Reading only this system window does not match null.
     */
    internal suspend fun mainChooser(pkg: String): LaunchChoice? {
        val w = ScreenReader.contentWindows(screen.a11y.windowsOn(Display.DEFAULT_DISPLAY)).firstOrNull { it.root?.packageName?.toString() == pkg } ?: return null
        val elements = ScreenReader.read(listOf(w), screen.display.width, screen.display.height).entries.map { it.element }
        for ((app, names) in screen.otherProfiles()) {
            val label = screen.appLabel(app) ?: continue
            LaunchChooser.options(label, elements, names)?.let { return LaunchChoice(pkg, it) }
        }
        return null
    }

    /**
     * The task is adjusted before the next action of changing the screen: wait for the user to finish selecting on the home screen (keep staring at the home screen before selecting). After selecting, open the normal page on the home screen and move back to the MAX screen
     * (Only move, the one that opens it is still the original one App); The things that need to be handled by the user personally (requiring a password, the window cannot be read, such as payment, fingerprint) stay on the home screen and return to [AndroidScreen.PickResult.NeedsUser];
     * Those opened on the MAX screen are included; if the user turns off the question, they tell the truth. When not waiting, it is null.
     */
    suspend fun awaitUserPick(): AndroidScreen.PickResult? = withContext(Dispatchers.IO) {
        val p = _userPick.value ?: return@withContext null
        try {
            while (runCatching { screen.shell.displayOfTask(p.taskId) }.getOrDefault(-1) == Display.DEFAULT_DISPLAY) {
                runCatching { screen.shell.watchMainScreen(AndroidScreen.SPILL_WINDOW_MS.toInt()) }
                delay(AndroidScreen.PICK_POLL_MS)
            }
            val gone = SystemClock.uptimeMillis()
            runCatching { screen.shell.watchMainScreen(AndroidScreen.SPILL_WINDOW_MS.toInt()) }
            val deadline = gone + AndroidScreen.PICK_WAIT_MS
            while (true) {
                val arrivals = runCatching { screen.shell.mainArrivals(p.since) }.getOrNull()?.let(::parseArrivals).orEmpty()
                val opened = MainScreenSpill.picked(arrivals, p.taskId, gone, AndroidScreen.PICK_SLACK_MS, AndroidScreen.PICK_WAIT_MS, p.topBefore, notSpills, homeApps)
                arrivals.maxOfOrNull { it.at }?.let { consumed = maxOf(consumed, it) }
                if (opened != null) {
                    val pkg = opened.packageName!!
                    if (needsUser(pkg) || needsUserWindow(opened, pkg)) {
                        return@withContext AndroidScreen.PickResult.NeedsUser(opened.taskId, pkg, screen.appLabel(pkg) ?: p.app, opened.userId)
                    }
                    pendingReport = pullBack(opened, pkg)
                    return@withContext AndroidScreen.PickResult.Settled
                }
                // The selected App is opened on the MAX screen (opened from there)
                val top = runCatching { screen.shell.topTaskId(screen.displayId) }.getOrDefault(-1)
                if (top >= 0 && top != p.agentTop && top !in adopted) {
                    adopted += top
                    screen.waitStable(AndroidScreen.SETTLE_CAP_MS)
                    val pkg = runCatching { screen.shell.packageOfTask(top) }.getOrNull() ?: p.packageName
                    val profile = inProfileOf(pkg, runCatching { screen.shell.userOfTask(top) }.getOrDefault(-1))
                    pendingReport = Spill(OpenedElsewhere(pkg, screen.appLabel(pkg), pulledBack = true, inProfile = profile), null)
                    return@withContext AndroidScreen.PickResult.Settled
                }
                if (SystemClock.uptimeMillis() >= deadline) break
                delay(AndroidScreen.POLL_MS)
            }
            pendingReport = Spill(OpenedElsewhere(p.packageName, p.app, pulledBack = false, picker = true, closed = true), null)
            AndroidScreen.PickResult.Settled
        } finally {
            _userPick.value = null
        }
    }

    /** The user clicks continue after processing ([AndroidScreen.PickResult.NeedsUser): if it is still on the home screen, move it back to the MAX screen and continue. If it is closed, just tell the truth. */
    suspend fun afterUserStep(r: AndroidScreen.PickResult.NeedsUser) = withContext(Dispatchers.IO) {
        val still = runCatching { screen.shell.displayOfTask(r.taskId) }.getOrDefault(-1) == Display.DEFAULT_DISPLAY
        val moved = if (still) pullBack(MainScreenSpill.Arrival(r.taskId, r.packageName, r.userId, 0, Display.DEFAULT_DISPLAY, false, true, Display.DEFAULT_DISPLAY), r.packageName, byUser = true) else null
        pendingReport = moved ?: Spill(OpenedElsewhere(r.packageName, r.app, pulledBack = false, byUser = true), null)
    }

    /**
     * This App window on the home screen requires the user to handle it manually: there is a password box, or when you take a screenshot of the home screen because you cannot read anything in the tree, the system will report a screenshot preventing window (the captured screen will not be retained and will be discarded immediately).
     * Just look to see if it is there, not what is written in it.
     */
    internal suspend fun needsUser(pkg: String): Boolean {
        // What is read is the window on the user's home screen, and the application access boundary is not visible: disabled ones are not read.
        screen.appAccess.current().denial(pkg)?.let { throw it }
        // It will take a while to read the window that just came up: draw a conclusion when you can read the content (or see the password box). If you still can't read it by the time limit, check whether it is anti-screenshot.
        val deadline = SystemClock.uptimeMillis() + AndroidScreen.PICK_READ_MS
        while (true) {
            val mine = ScreenReader.contentWindows(screen.a11y.windowsOn(Display.DEFAULT_DISPLAY)).filter { it.root?.packageName?.toString() == pkg }
            val r = mine.takeIf { it.isNotEmpty() }?.let { ScreenReader.read(it, screen.display.width, screen.display.height) }
            val readable = r?.entries?.any { it.element.meaningful } == true
            if (r?.passwordField == true || readable) return MainScreenSpill.needsUser(r?.passwordField == true, readable, secureWindow = false)
            if (SystemClock.uptimeMillis() >= deadline) {
                val shot = runCatching { screen.a11y.takeMainScreenshot() }.getOrNull()
                (shot as? ScreenAccessibility.MainShot.Ok)?.bitmap?.recycle()
                return MainScreenSpill.needsUser(passwordField = false, readable = false, secureWindow = shot is ScreenAccessibility.MainShot.Secure)
            }
            delay(AndroidScreen.POLL_MS * 2)
        }
    }

    /**
     * Before the action MAX, the topmost task on the screen is the task that was moved back (or opened from it), and after the action, the topmost task is replaced by another task:
     * This is also opened on that road and is included in the calculation. App contains two copies, which one is quoted.
     */
    internal suspend fun adoptFromAdopted(w: Watch?): String? {
        if (w == null || w.agentTopBefore !in adopted) return null
        val top = runCatching { screen.shell.topTaskId(screen.displayId) }.getOrDefault(-1)
        if (top < 0 || top == w.agentTopBefore || top in adopted || top == screen._target.value?.taskId) return null
        adopted += top
        val pkg = runCatching { screen.shell.packageOfTask(top) }.getOrNull() ?: return null
        return inProfileOf(pkg, runCatching { screen.shell.userOfTask(top) }.getOrDefault(-1))
    }

    /** Which copy is opened by App that has two copies installed: the original copy by the same user as MAX; only one copy is installed or it cannot be seen as null. */
    internal suspend fun inProfileOf(pkg: String, userId: Int): String? {
        if (userId < 0 || pkg !in screen.otherProfiles()) return null
        return if (userId == AndroidScreen.myUser) OpenedElsewhere.MAIN_PROFILE else OpenedElsewhere.OTHER_PROFILE
    }

    internal fun parseArrivals(b: Bundle): List<MainScreenSpill.Arrival> {
        val tasks = b.getIntArray(MainScreenWatch.KEY_TASK) ?: return emptyList()
        val packages = b.getStringArray(MainScreenWatch.KEY_PACKAGE)
        val users = b.getIntArray(MainScreenWatch.KEY_USER)
        val at = b.getLongArray(MainScreenWatch.KEY_AT)
        val from = b.getIntArray(MainScreenWatch.KEY_FROM)
        val same = b.getBooleanArray(MainScreenWatch.KEY_SAME_TASK)
        val standard = b.getBooleanArray(MainScreenWatch.KEY_STANDARD)
        val activity = b.getStringArray(MainScreenWatch.KEY_ACTIVITY)
        val now = b.getIntArray(MainScreenWatch.KEY_NOW)
        if (packages == null || users == null || at == null || from == null || same == null || standard == null || now == null) return emptyList()
        return tasks.indices.map { i ->
            MainScreenSpill.Arrival(tasks[i], packages[i], users[i], at[i], from[i], same[i], standard[i], now[i], activity?.getOrNull(i))
        }
    }

    internal fun hintLateSpill(o: OpenedElsewhere): String {
        val name = "${o.app ?: o.packageName} (${o.packageName})"
        val copy = when (o.inProfile) {
            OpenedElsewhere.OTHER_PROFILE -> " It is the other copy of the app (clone or other profile): if the user did not ask for that copy, go back and pick the other option."
            OpenedElsewhere.MAIN_PROFILE -> " It is the main copy of the app."
            else -> ""
        }
        return when {
            o.closed -> "The user closed the system's question on their screen without picking, so nothing was opened. Decide what to do next; do not simply repeat the action."
            o.byUser && !o.pulledBack -> "$name needed the user; they handled it on their own screen and tapped continue, and it has closed. Observe before acting."
            o.byUser -> "$name needed the user; they handled it on their own screen and tapped continue. It is now in front on MAX's screen. Observe before acting."
            o.needsUser && o.onUserScreen -> "It was $name: a popup on the user's screen that needs them (a sign-in, verification or confirmation step). " +
                "It was left there on purpose; do not repeat the action. Call hand_to_user so they can finish it, then observe before acting."
            o.pulledBack -> "It was $name, now in front on MAX's screen.$copy Observe before acting."
            else -> "It was $name, which the user is using on their own screen, so it was left there. " +
                "Do not repeat the previous action: call hand_to_user with reason other so the user can do that step there, or wait and try again later."
        }
    }
}
