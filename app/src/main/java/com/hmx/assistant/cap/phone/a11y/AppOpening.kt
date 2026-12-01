package com.hmx.assistant.cap.phone.a11y

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import com.hmx.assistant.core.screen.uistate.ActionResult
import com.hmx.assistant.core.screen.uistate.AppWait
import com.hmx.assistant.core.screen.uistate.LaunchChooser
import com.hmx.assistant.cap.phone.shell.ShellService
import com.hmx.assistant.media.ShareableFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Open App / Share / Link: Start to the virtual screen, wait for it to come to the front, and the system will ask which selection box to open.
 * Fields and methods sharing [AndroidScreen] are accessed via [screen] backreferences.
 */
internal class AppOpening(private val screen: AndroidScreen) {

    suspend fun openApp(packageName: String, cold: Boolean): ActionResult = open(packageName, null, cold)

    /**
     * Open the copy installed in another user [userId] (the caller first pressed [appCopies] to check): Before starting the built-in assistant, check again according to the same rule whether the user can use it.
     * It cannot be used as copy_not_found; only this part is used for occupation and cold start. [userId] is equal to [openApp] when MAX is its own user.
     */
    suspend fun openAppCopy(packageName: String, userId: Int, cold: Boolean): ActionResult =
        open(packageName, userId.takeIf { it != AndroidScreen.myUser }, cold)

    /**
     * Wait for other tasks to be released [packageName](waited for when the model opens it): Release means that there is no longer it on other screens, and there are no other tasks occupying it in the occupation registration.
     * It only makes sense when running parallel tasks, otherwise there will be no other tasks competing with it.
     */
    suspend fun awaitAppFree(packageName: String, userId: Int?, timeoutMs: Long): AppWait {
        if (!screen.checkOtherTasks) return AppWait.Unsupported
        val user = userId?.takeIf { it != AndroidScreen.myUser }
        return screen.awaitApp(packageName, user, timeoutMs) {
            withContext(Dispatchers.IO) { !onOtherDisplay(packageName, user) && screen.appFree(packageName, user) }
        }
    }

    /** This package (the [user] copy) is currently open on another screen (in the hands of another task) of MAX. */
    internal fun onOtherDisplay(packageName: String, user: Int?): Boolean {
        val other = runCatching { if (user == null) screen.shell.displayOfPackage(packageName) else screen.shell.displayOfPackageInUser(packageName, user) }.getOrDefault(-1)
        return other >= 0 && other != screen.display.current?.displayId
    }

    /** The common part of [openApp] / [openAppCopy]; [user] is the original part if it is empty. */
    internal suspend fun open(packageName: String, user: Int?, cold: Boolean): ActionResult = withContext(Dispatchers.IO) {
        // The same App cannot be on two screens at the same time: the system will move the entire task over, which is equivalent to snatching it from another task. If it contains two portions, each of the two portions will be counted as its own.
        if (screen.checkOtherTasks) {
            if (onOtherDisplay(packageName, user)) return@withContext AndroidScreen.IN_USE_BY_OTHER
            if (!(if (user == null) screen.reserve(packageName) else screen.reserveCopy(packageName, user))) return@withContext AndroidScreen.IN_USE_BY_OTHER
        }
        // The top window before opening: the selection box that pops up later may be the selection box caused by this opening (it was not selected last time, but it is still the same selection box when it is opened again)
        val before = if (screen.hasDisplay) screen.topWindowPackage().takeIf { it != screen.chooserPackage } else null
        val id = screen.display.get().displayId
        // The screen freshness is calculated starting from this startup: subsequent screenshots and character recognition only recognize frames after this (see FrameFreshness)
        val startedAt = System.nanoTime()
        screen.beforeOpen(packageName, user)
        fun launch() = when {
            user != null -> screen.shell.startAppInUser(id, packageName, user, cold)
            cold -> screen.shell.restartApp(id, packageName)
            else -> screen.shell.startApp(id, packageName)
        }
        var code = launch()
        val retryUntil = SystemClock.uptimeMillis() + AndroidScreen.IN_USE_RETRY_MS
        while (code == ShellService.START_IN_USE_ON_MAIN && SystemClock.uptimeMillis() < retryUntil) {
            delay(AndroidScreen.IN_USE_POLL_MS)
            code = launch()
        }
        if (code != ShellService.START_OK && code != ShellService.START_OK_COLD_IGNORED) screen.notOpened(packageName, user)
        when (code) {
            ShellService.START_OK, ShellService.START_OK_COLD_IGNORED -> Unit
            ShellService.START_IN_USE_ON_MAIN -> return@withContext ActionResult.Failed("app_in_use_by_user")
            ShellService.START_IN_USE_BY_OTHER -> return@withContext AndroidScreen.IN_USE_BY_OTHER
            ShellService.START_NOT_FOUND -> return@withContext ActionResult.Failed("app_not_found")
            ShellService.START_USER_NOT_ALLOWED -> return@withContext ActionResult.Failed(AndroidScreen.COPY_NOT_FOUND)
            else -> return@withContext ActionResult.Failed("launch_failed")
        }
        // The same App may not come with a new frame when returning to an existing static page, and the old frame is still the current screen; cold start, another user or changing App must wait for a new frame.
        val needsNewFrame = cold || user != null || before != packageName
        awaitOpened(packageName, before, hint = if (code == ShellService.START_OK_COLD_IGNORED) AndroidScreen.HINT_COLD_IGNORED else null, user = user,
            launchedAt = if (needsNewFrame) startedAt else 0L)
    }

    /**
     * Share the text to [packageName]: Just like [openApp], the screen is created when it is used for the first time. The user does not open it when using it on the home screen. After opening it, it also waits for it to come to the foreground.
     * The recognition system asks which one to open. This App does not accept text and is shared as cannot_share. Only the sharing page is opened, and the model clicked on that page is not posted.
     */
    suspend fun shareText(packageName: String, text: String): ActionResult = withContext(Dispatchers.IO) {
        if (screen.checkOtherTasks) {
            val other = runCatching { screen.shell.displayOfPackage(packageName) }.getOrDefault(-1)
            if (other >= 0 && other != screen.display.current?.displayId) return@withContext AndroidScreen.IN_USE_BY_OTHER
            if (!screen.reserve(packageName)) return@withContext AndroidScreen.IN_USE_BY_OTHER
        }
        val before = if (screen.hasDisplay) screen.topWindowPackage().takeIf { it != screen.chooserPackage } else null
        val id = screen.display.get().displayId
        val startedAt = System.nanoTime()
        screen.beforeOpen(packageName, null)
        val code = runCatching { screen.shell.startShare(id, packageName, text) }.getOrDefault(ShellService.START_ERROR)
        if (code != ShellService.START_OK) screen.notOpened(packageName, null)
        when (code) {
            ShellService.START_OK -> Unit
            ShellService.START_IN_USE_ON_MAIN -> return@withContext ActionResult.Failed("app_in_use_by_user")
            ShellService.START_IN_USE_BY_OTHER -> return@withContext AndroidScreen.IN_USE_BY_OTHER
            ShellService.START_UNRESOLVED -> return@withContext ActionResult.Failed("cannot_share")
            else -> return@withContext ActionResult.Failed("launch_failed")
        }
        awaitOpened(packageName, before, hint = null, sharing = true, launchedAt = startedAt)
    }

    val canShareAudio: Boolean get() = screen.shareAudioFile != null
    val canShareImage: Boolean get() = screen.shareImageFile != null
    val canShareVideo: Boolean get() = screen.shareVideoFile != null

    /** Deliver the audio to the target App, see [shareFile] for the process; the audio first changes from [AndroidScreen.shareAudioFile] to content URI. */
    suspend fun shareAudio(packageName: String, path: String, text: String?): ActionResult =
        shareFile(screen.shareAudioFile, packageName, path, text)

    /** Same as [shareAudio], except that the image is given to the target App. */
    suspend fun shareImage(packageName: String, path: String, text: String?): ActionResult =
        shareFile(screen.shareImageFile, packageName, path, text)

    /** Same as [shareAudio], except that the video is given to the target App. */
    suspend fun shareVideo(packageName: String, path: String, text: String?): ActionResult =
        shareFile(screen.shareVideoFile, packageName, path, text)

    /** The same open/occupy/wait process as [shareText]; the file first changes from [resolve] to content URI (without this capability it is null). Only open the sharing page and do not send it. */
    private suspend fun shareFile(
        resolve: (suspend (path: String) -> ShareableFile?)?,
        packageName: String,
        path: String,
        text: String?,
    ): ActionResult = withContext(Dispatchers.IO) {
        val share = resolve?.invoke(path) ?: return@withContext ActionResult.Failed("unsupported")
        if (screen.checkOtherTasks) {
            val other = runCatching { screen.shell.displayOfPackage(packageName) }.getOrDefault(-1)
            if (other >= 0 && other != screen.display.current?.displayId) return@withContext AndroidScreen.IN_USE_BY_OTHER
            if (!screen.reserve(packageName)) return@withContext AndroidScreen.IN_USE_BY_OTHER
        }
        val before = if (screen.hasDisplay) screen.topWindowPackage().takeIf { it != screen.chooserPackage } else null
        val id = screen.display.get().displayId
        val startedAt = System.nanoTime()
        screen.beforeOpen(packageName, null)
        val code = runCatching { screen.shell.startShareFile(id, packageName, share.uri.toString(), share.mime, text.orEmpty()) }
            .getOrDefault(ShellService.START_ERROR)
        if (code != ShellService.START_OK) screen.notOpened(packageName, null)
        when (code) {
            ShellService.START_OK -> Unit
            ShellService.START_IN_USE_ON_MAIN -> return@withContext ActionResult.Failed("app_in_use_by_user")
            ShellService.START_IN_USE_BY_OTHER -> return@withContext AndroidScreen.IN_USE_BY_OTHER
            ShellService.START_UNRESOLVED -> return@withContext ActionResult.Failed("cannot_share")
            else -> return@withContext ActionResult.Failed("launch_failed")
        }
        awaitOpened(packageName, before, hint = null, sharing = true, launchedAt = startedAt)
    }

    /**
     * Open the compatibility self-test page of MAX on the MAX screen ([intent] specifies the component; for compatibility self-test only). That page is only open to callers at the shell level.
     * Let the built-in assistant boot directly to this screen as shell (the assistant only recognizes this component); shell startup is not restricted by the background startup page, and MAX is the same whether it is in the foreground or not.
     * Then wait for it to reach the top of the screen like [openApp] like [openApp]; build the screen when you use it for the first time.
     */
    suspend fun openOwnPage(intent: Intent): ActionResult = withContext(Dispatchers.IO) {
        val before = if (screen.hasDisplay) screen.topWindowPackage().takeIf { it != screen.chooserPackage } else null
        val id = screen.display.get().displayId
        val startedAt = System.nanoTime()
        when (runCatching { screen.shell.startSystemAction(id, intent, null) }.getOrDefault(ShellService.START_ERROR)) {
            ShellService.START_OK -> Unit
            ShellService.START_INVALID_LINK -> return@withContext ActionResult.Failed("own_page_not_allowed")
            else -> return@withContext ActionResult.Failed("launch_failed")
        }
        awaitOpened(screen.a11y.packageName, before, hint = null, launchedAt = if (before != screen.a11y.packageName) startedAt else 0L)
    }

    /**
     * After the startup is issued: wait until [packageName] reaches the top of the MAX screen, or the system asks which one to open first ([before] is the package where the top window is before startup).
     * [sharing]: This time it is sharing (App When there are several pages for sharing, the system asks which one to use, and the App name may not be included in the options): The window with the system package at the top is also counted as asking.
     */
    internal suspend fun awaitOpened(
        packageName: String, before: String?, hint: String?, sharing: Boolean = false, user: Int? = null, launchedAt: Long = 0L,
    ): ActionResult {
        val beforeTree = screen.treeHash()
        screen.targetPackage = packageName
        screen.chooserPackage = null
        screen.requestedUser = user
        // All return paths (including system selectors) are protected from the top of the waiting window, not only the last successful path blocks old frames.
        // Same as App, the static page does not need to wait for a new frame, but it cannot clear the protection that has not been released by the new frame the last time.
        if (launchedAt > 0) screen.frameGuardSince = launchedAt
        // Only if you are still on the original page, you can continue to use the original static frame after failure; you still have to wait for a new frame when you have switched away or changed pages.
        fun clearGuardIfUnchanged() {
            val now = screen.foregroundTaskPackage() ?: ScreenReader.topPackage(screen.windows())
            if (now == before && screen.treeHash() == beforeTree) screen.frameGuardSince = null
        }
        // Opened: MAX This is the top task on the screen (if you cannot ask for the task, return to the top window for accessibility); when you specify which task it is, it must be the user's task.
        fun launched(): Boolean = (screen.foregroundTaskPackage()?.let { it == packageName } ?: (ScreenReader.topPackage(screen.windows()) == packageName)) &&
            (user == null || screen.userOf(runCatching { screen.shell.topTaskId(screen.displayId) }.getOrDefault(-1)).let { it < 0 || it == user })
        fun picker(): String? = if (sharing) screen.systemPickerOf(packageName, before) else null
        val deadline = SystemClock.uptimeMillis() + AndroidScreen.LAUNCH_WAIT_MS
        // When the system first asks which one to open, App will not go to the front desk by itself: it will stop waiting when it sees the selection box.
        while (!launched() && screen.chooserOf(packageName, before) == null && picker() == null && SystemClock.uptimeMillis() < deadline) delay(AndroidScreen.POLL_MS)
        screen.waitStable(AndroidScreen.SETTLE_CAP_MS)
        val onTop = launched()
        val task = if (onTop) screen.shell.topTaskId(screen.displayId) else -1
        screen._target.value = AndroidScreen.TargetApp(packageName, task, if (task >= 0) screen.userOf(task) else user ?: -1)
        if (!onTop && user != null) {
            // What I want is another copy, but the system first asks which one to open: I click on the options one by one and identify which copy is opened, without leaving it to the model to guess.
            if (chooserTargets(packageName, before) != null) return resolveCopyChooser(packageName, user, before, hint)
                .also { if (it is ActionResult.Failed) clearGuardIfUnchanged() }
            // What is directly opened is the other share of this App: it fails as it is and is not the requested share.
            if (screen.foregroundTaskPackage() == packageName) return copyNotOpened(user, screen.userOf(runCatching { screen.shell.topTaskId(screen.displayId) }.getOrDefault(-1)))
                .also { clearGuardIfUnchanged() }
        }
        // The system is asking which one to open (App has installed two copies, etc.): it is open and waits for the model to be selected; after selecting App, it comes to the front desk, and subsequent actions recognize it as the target as usual.
        // The system window (permission box) covered when App is already at the top is not counted.
        if (!onTop) screen.chooserOf(packageName, before)?.let { first ->
            // The first time I saw it, I asked how many copies were packed so I could mark which one was the other.
            if (screen.profiles == null) screen.otherProfiles()
            val choice = screen.chooserOf(packageName, before) ?: first
            screen.chooserPackage = choice.packageName
            return screen.ok().copy(chooser = choice, appSwitched = null, switchedByTarget = false)
        }
        // When sharing, the system asks which sharing page to use this App: it is also considered open, wait for the model to be selected
        if (!onTop) picker()?.let { pkg ->
            screen.chooserPackage = pkg
            return screen.ok(hint = AndroidScreen.HINT_SHARE_PICKER).copy(appSwitched = null, switchedByTarget = false)
        }
        // If you haven’t opened it, tell the truth and tell the truth about what is on top at the moment. If you don’t open it, you will not be reported as successful.
        if (!onTop) {
            clearGuardIfUnchanged()
            val now = screen.foregroundTaskPackage() ?: ScreenReader.topPackage(screen.windows())
            // What I want is another portion, but the other portion of this App is on top.
            val copy = if (user != null && now == packageName) " (a different copy of the app)" else ""
            return ActionResult.Failed("app_not_in_front", hint = now?.let { "In the foreground now: $it$copy." } ?: "Nothing came to the foreground.")
        }
        // The tree is stable only when the window reaches the top, and the picture may not be synthesized yet: wait for the first frame after this startup; if it cannot wait, continue to block the old frame.
        // Do not give the afterimage left in the buffer of the previous screen as the screen opened this time to the model (issue #253)
        if (launchedAt > 0) screen.awaitFrameAfter(launchedAt)
        // It's open, but another package's window is covering it (permission pop-up window, account selector): tell the truth who it is, it's still open
        val cover = ScreenReader.topPackage(screen.windows())?.takeIf { it != packageName }
        return screen.ok(hint = hint).let { if (cover != null) it.copy(coveredBy = cover, appSwitched = null, switchedByTarget = false) else it }
    }

    /**
     * What I want is the copy from another user [user], but the system asks which one to open on the MAX screen (the options may have exactly the same names, so it’s hard to tell which one is which):
     * Click on the options one by one, wait for it to open, and read the user to whom the top task belongs; just open the one you want. Isn't it just to press return once to make it go to the background (that may be the task at hand of the user,
     * without ending it), open it again and click Next. If you have tried it all and it still doesn't work, tell the truth about the failure copy_not_opened and tell which one was issued; don't regard the wrong one as a success.
     */
    internal suspend fun resolveCopyChooser(packageName: String, user: Int, before: String?, hint: String?): ActionResult {
        fun topTask() = runCatching { screen.shell.topTaskId(screen.displayId) }.getOrDefault(-1)
        suspend fun opened(): ActionResult? {
            if (screen.foregroundTaskPackage() != packageName) return null
            val task = topTask()
            if (screen.userOf(task) != user) return null
            screen._target.value = AndroidScreen.TargetApp(packageName, task, user)
            return screen.ok(hint = hint)
        }
        var tried = 0
        var shown: Int? = null
        while (true) {
            val targets = chooserTargets(packageName, before) ?: break
            if (tried >= targets.size) break
            val (x, y) = targets[tried++]
            if (!runCatching { screen.shell.injectTap(screen.displayId, x, y) }.getOrDefault(false)) break
            val deadline = SystemClock.uptimeMillis() + AndroidScreen.LAUNCH_WAIT_MS
            while (screen.foregroundTaskPackage() != packageName && SystemClock.uptimeMillis() < deadline) delay(AndroidScreen.POLL_MS)
            screen.waitStable(AndroidScreen.SETTLE_CAP_MS)
            if (screen.foregroundTaskPackage() != packageName) break
            opened()?.let { return it }
            shown = screen.userOf(topTask())
            Log.i(AndroidScreen.TAG, "chooser option $tried opened user $shown, not the requested $user")
            runCatching { screen.shell.injectKey(screen.displayId, KeyEvent.KEYCODE_BACK) }
            screen.waitStable(AndroidScreen.SETTLE_CAP_MS)
            if (tried >= targets.size) break
            if (runCatching { screen.shell.startAppInUser(screen.displayId, packageName, user, false) }.getOrDefault(ShellService.START_ERROR) != ShellService.START_OK) break
            val until = SystemClock.uptimeMillis() + AndroidScreen.LAUNCH_WAIT_MS
            while (chooserTargets(packageName, before) == null && SystemClock.uptimeMillis() < until) {
                // This time I directly issued the requested portion.
                opened()?.let { return it }
                delay(AndroidScreen.POLL_MS)
            }
        }
        return copyNotOpened(user, shown)
    }

    /** The requested copy [user] is not opened; [shown] is the user to whom the opened copy belongs (it is null / negative number if it is not opened or cannot be read). */
    internal fun copyNotOpened(user: Int, shown: Int?): ActionResult.Failed {
        val what = when {
            shown == null || shown < 0 -> "Nothing from the app came to the front."
            shown == AndroidScreen.myUser -> "The main app opened instead (user $shown)."
            else -> "The copy in user $shown opened instead."
        }
        return ActionResult.Failed(AndroidScreen.COPY_NOT_OPENED, "$what Requested: the copy in user $user.")
    }

    /** When the system asks which one to open on the MAX screen, the center point of those options (pixels on the screen, the same options one after another); it is not asking for null. The recognition method is the same as [chooserOf]. */
    internal fun chooserTargets(packageName: String, before: String?): List<Pair<Int, Int>>? {
        val w = ScreenReader.contentWindows(screen.windows()).firstOrNull { it.root != null } ?: return null
        val pkg = w.root?.packageName?.toString() ?: return null
        if (pkg == packageName || pkg == before || !screen.isSystemPackage(pkg)) return null
        val label = screen.appLabel(packageName) ?: return null
        val entries = ScreenReader.read(listOf(w), screen.screenWidth, screen.screenHeight).entries
        val picked = LaunchChooser.optionIndices(label, entries.map { it.element }) ?: return null
        return picked.map { i -> android.graphics.Rect().also(entries[i].node::getBoundsInScreen).let { it.centerX() to it.centerY() } }
    }
}
