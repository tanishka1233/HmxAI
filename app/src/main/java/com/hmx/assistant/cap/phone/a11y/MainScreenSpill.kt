package com.hmx.assistant.cap.phone.a11y

import android.view.accessibility.AccessibilityEvent

/**
 * Determine whether an action of Agent causes a App to open on the user's home screen. App Not from the page on the MAX screen, but from the background
 * (Services, notification jumps, system selectors, cross-user transfers) When opening another App, the system puts it on the home screen by default; no changes can be seen on the screen of MAX.
 * The model will think that it has not been clicked and click again and again. When you recognize it, move it back to the MAX screen (see AndroidScreen).
 *
 * Only look at the tasks that were changed to the top of the home screen within a short period of time after the action started (note by the built-in assistant, see MainScreenLog). Does not count:
 * Not during this period; pages such as desktop and recent tasks, MAX itself, desktop App([excluded]); moved from other screens (takeover, takeover of other tasks);
 * It is no longer on the home screen at the moment; during this time, the user clicked on something on the home screen, or first returned to the desktop and then opened it from the desktop/notification bar (as if it was opened by the user themselves);
 * The task that was at the top of the main screen before the action returned to the top (revealed after moving the one that was removed).
 * Before the action, the page was changed in the task at the top of the home screen: the one that the user was using App was opened, opened in front of the user, and did not touch it ([InUse]).
 * The user has already clicked on the task that popped up (the window clicked belongs to it): it is also being used by the user and will not be moved.
 * Pure logic.
 */
internal object MainScreenSpill {
    const val MAIN = 0
    const val NEW = -1

    /** The task that pops up to the top of the home screen; [from] Which screen it was on when it was last seen ([NEW] if it has not been seen before), [now] Which screen it is on now (it is -1 if it is no longer there). */
    data class Arrival(
        val taskId: Int,
        val packageName: String?,
        val userId: Int,
        val at: Long,
        val from: Int,
        val sameTask: Boolean,
        val standard: Boolean,
        val now: Int,
        val topActivity: String? = null,
    )

    /** The user clicked on the home screen: [at] time, [packageName] is the package where the click was located (cannot be read as null). */
    data class Tap(val at: Long, val packageName: String?)

    sealed interface Verdict { val arrival: Arrival }
    /** Action to open on the home screen: Move back to the MAX screen. */
    data class PullBack(override val arrival: Arrival) : Verdict
    /** Open the App that the user is using on the home screen: leave it alone and tell the model. */
    data class InUse(override val arrival: Arrival) : Verdict

    /** This event on the home screen can prove that the user is operating by hand; system touch and text input events do not require App to send separate control click events. */
    fun isUserTap(eventType: Int): Boolean = when (eventType) {
        AccessibilityEvent.TYPE_VIEW_CLICKED,
        AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
        AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
        AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
        -> true
        else -> false
    }

    /** The main screen interaction count changed before the action started or during the late overflow check (lateSpill): the ownership is unclear, and it is conservative and will not be pulled back. */
    fun userActive(userActiveBefore: Boolean, baselineInteractions: Long, currentInteractions: Long): Boolean =
        userActiveBefore || (baselineInteractions >= 0 && currentInteractions != baselineInteractions)

    /**
     * [since] The moment when the action starts, anything that pops up after [windowMs] is not counted as this action; [topBefore] The topmost task on the main screen when the action starts;
     * [userTaps] The time and package when the user clicked something on the home screen; [userActiveBefore] The user just touched the home screen before the action started (see the counting baseline of ScreenSpill),
     * Don’t pull back when the ownership is unclear. There is only one issue for the same task (take the last one), and they are arranged in order.
     */
    fun decide(
        arrivals: List<Arrival>,
        since: Long,
        windowMs: Long,
        topBefore: Int,
        excluded: Set<String>,
        userTaps: List<Tap>,
        homePackages: Set<String> = emptySet(),
        userActiveBefore: Boolean = false,
    ): List<Verdict> {
        val ordered = arrivals.sortedBy { it.at }
        val navReturns = ordered
            .filter { (it.packageName in homePackages || !it.standard) && (it.from == NEW || it.from == MAIN) }
            .map { it.at }
        val out = LinkedHashMap<Int, Verdict>()
        for (a in ordered) {
            val v = verdict(a, since, windowMs, topBefore, excluded, userTaps, navReturns, userActiveBefore) ?: continue
            out.remove(a.taskId)
            out[a.taskId] = v
        }
        return out.values.toList()
    }

    enum class Handling {
        /** Move back the MAX screen (only the task is moved, the original one App that opens it is still there). */
        Move,
        /** The system is asking the user which one to open: do not move it, leaving it to the user to choose on their own screen while the task waits. */
        LeaveForUser,
    }

    /**
     * What should I do if I open the system package window on the home screen, and it is the system selector, or the options in the window match the two installed App([optionsMatch]),
     * It is asking which one to open and leave it to the user; move the others back. MAX never reopens it for another App.
     */
    fun handling(systemPackage: Boolean, systemPicker: Boolean, optionsMatch: Boolean): Handling =
        if (systemPackage && (systemPicker || optionsMatch)) Handling.LeaveForUser else Handling.Move

    /**
     * The one that appears after the user has made a selection in the selection box on the home screen (the selection box is no longer there when [gone]: the selection box that pops up on the home screen after the selection box (not counting the selection box itself [chooserTask]
     * And [topBefore]) at the top of the home screen before it appears; the user has just clicked on the option, and does not exclude it by clicking "User Clicked". Check whether the selection box is closed or not is done every once in a while.
     * Those that appear within [slackMs] before closing are also counted. None for null.
     */
    fun picked(
        arrivals: List<Arrival>,
        chooserTask: Int,
        gone: Long,
        slackMs: Long,
        waitMs: Long,
        topBefore: Int,
        excluded: Set<String>,
        homePackages: Set<String> = emptySet(),
    ): Arrival? =
        decide(arrivals.filter { it.taskId != chooserTask }, gone - slackMs, waitMs + slackMs, topBefore, excluded, emptyList(), homePackages)
            .filterIsInstance<PullBack>().lastOrNull()?.arrival

    /**
     * The selected App requires the user to deal with it personally: there is a password box in the window, or the main screen cannot be read and a screenshot of the main screen is reported to prevent the screenshot window (this is often the case on pages such as payment and password input).
     * Just that the trees cannot be read (there are very few App trees) does not count.
     */
    fun needsUser(passwordField: Boolean, readable: Boolean, secureWindow: Boolean): Boolean = passwordField || (!readable && secureWindow)

    /**
     * Is this package the system's account login service? In the authenticator [authenticators], there is no desktop icon ([hasLauncher] is false).
     * This kind of package will only appear on the home screen for pages such as adding an account, logging in, and verifying. The user has to do it manually. The entire screen cannot be moved to the MAX screen without a password box.
     * The authenticator package with desktop icons (synchronized contact chat App, email App) only registers the account incidentally, and its page follows other criteria as usual. Pure logic.
     */
    fun authenticatorUi(pkg: String, authenticators: Set<String>, hasLauncher: Boolean): Boolean =
        pkg in authenticators && !hasLauncher

    private fun verdict(
        a: Arrival,
        since: Long,
        windowMs: Long,
        topBefore: Int,
        excluded: Set<String>,
        userTaps: List<Tap>,
        homeReturns: List<Long>,
        userActiveBefore: Boolean,
    ): Verdict? {
        if (a.at < since || a.at > since + windowMs) return null
        val pkg = a.packageName ?: return null
        if (!a.standard || pkg in excluded) return null
        if (a.from != NEW && a.from != MAIN) return null
        if (a.now != MAIN) return null
        // The user first returns to the home screen desktop or opens a non-standard system navigation screen such as recent tasks App: This navigation chain does not depend on whether the control sends another click event.
        if (homeReturns.any { it in since..a.at }) return null
        if (userTaps.any { it.at in since..a.at }) return null
        // The user has just moved his hand on the home screen before the action starts (between the two actions, there is only a count, no specific moment): It is unclear who opened this pop-up.
        // For the sake of conservatism, do not pull back, report it as the user is using it, so as not to take away what the user is using App(#798/#651)
        if (userActiveBefore) return InUse(a)
        // The user is already clicking on it (click on this App window after it appears): Leave it to the user and do not move it
        if (userTaps.any { it.at >= a.at && it.packageName == pkg }) return InUse(a)
        if (a.taskId == topBefore) return if (a.sameTask) InUse(a) else null
        return PullBack(a)
    }
}
