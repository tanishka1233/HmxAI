package com.hmx.assistant.cap.phone.a11y

import android.view.accessibility.AccessibilityEvent
import com.hmx.assistant.cap.phone.a11y.MainScreenSpill.InUse
import com.hmx.assistant.cap.phone.a11y.MainScreenSpill.PullBack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainScreenSpillTest {
    private val since = 10_000L
    private val window = 6_000L
    private val launchers = setOf("com.home")
    private val home = launchers + "com.hmx.assistant"

    private fun arrival(
        task: Int = 7, pkg: String? = "com.chat", at: Long = since + 500, from: Int = MainScreenSpill.NEW,
        sameTask: Boolean = false, standard: Boolean = true, now: Int = MainScreenSpill.MAIN, user: Int = 0,
    ) = MainScreenSpill.Arrival(task, pkg, user, at, from, sameTask, standard, now)

    private fun decide(
        vararg a: MainScreenSpill.Arrival,
        topBefore: Int = 3,
        taps: List<MainScreenSpill.Tap> = emptyList(),
        userActiveBefore: Boolean = false,
    ) = MainScreenSpill.decide(a.toList(), since, window, topBefore, home, taps, launchers, userActiveBefore)

    @Test fun newTaskOnTheMainScreenRightAfterTheActionIsPulledBack() {
        assertEquals(listOf(PullBack(arrival())), decide(arrival()))
    }

    @Test fun backgroundTaskOnTheMainScreenBroughtToFrontIsPulledBackToo() {
        // The system brings the App existing background task to the foreground and does not create a new task.
        val a = arrival(from = MainScreenSpill.MAIN)
        assertEquals(listOf(PullBack(a)), decide(a))
    }

    @Test fun outsideTheWindowIsNotThisAction() {
        assertTrue(decide(arrival(at = since - 1)).isEmpty())
        assertTrue(decide(arrival(at = since + window + 1)).isEmpty())
    }

    @Test fun launcherMikaAndNonStandardPagesAreNotSpills() {
        assertTrue(decide(arrival(pkg = "com.home")).isEmpty())
        assertTrue(decide(arrival(pkg = "com.hmx.assistant")).isEmpty())
        assertTrue(decide(arrival(standard = false)).isEmpty())
        assertTrue(decide(arrival(pkg = null)).isEmpty())
    }

    @Test fun taskMovedFromAnotherDisplayIsATakeoverNotASpill() {
        // Taking over (this task or other tasks) is to move the task from the MAX screen to the home screen
        assertTrue(decide(arrival(from = 5)).isEmpty())
    }

    @Test fun taskNoLongerOnTheMainScreenIsLeftAlone() {
        assertTrue(decide(arrival(now = 5)).isEmpty())
        assertTrue(decide(arrival(now = -1)).isEmpty())
    }

    @Test fun userTappingTheMainScreenMeansTheUserOpenedIt() {
        val other = MainScreenSpill.Tap(since + 400, "com.other")
        assertTrue(decide(arrival(at = since + 900), taps = listOf(other)).isEmpty())
    }

    @Test fun userActivityJustBeforeTheActionIsConservative() {
        // The user has just moved their hands on the home screen before the action starts (clicked between the two actions, only counts, no specific time): the attribution is unclear, no pull back, and the user is using it.
        val a = arrival(at = since + 900)
        assertEquals(listOf(InUse(a)), decide(a, userActiveBefore = true))
        // You haven’t moved your hands before the action: pull back as usual
        assertEquals(listOf(PullBack(a)), decide(a, userActiveBefore = false))
    }

    @Test fun systemTouchWithoutASemanticClickKeepsTheUsersAppOnTheMainScreen() {
        // If the system delivers a touch event, it is supplementary evidence in addition to the control click.
        assertTrue(MainScreenSpill.isUserTap(AccessibilityEvent.TYPE_TOUCH_INTERACTION_START))
        assertFalse(MainScreenSpill.isUserTap(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED))
        val touch = MainScreenSpill.Tap(since + 400, null)
        assertTrue(decide(arrival(at = since + 900), taps = listOf(touch)).isEmpty())
    }

    @Test fun returningHomeBeforeOpeningAnAppKeepsTheUsersAppOnTheMainScreen() {
        val desktop = arrival(task = 2, pkg = "com.home", at = since + 200, from = MainScreenSpill.MAIN)
        val opened = arrival(at = since + 900)
        // When the desktop and notification bar entrances do not send control clicks, the first home screen navigation back to the desktop is enough to prove that it is the user entrance.
        assertTrue(decide(desktop, opened).isEmpty())
        // MAX's own home screen page is not the desktop, and the real overflow of Agent cannot be regarded as user operation
        val mika = arrival(task = 2, pkg = "com.hmx.assistant", at = since + 200, from = MainScreenSpill.MAIN)
        assertEquals(listOf(PullBack(opened)), decide(mika, opened))
    }

    @Test fun switchingViaRecentsOrNonStandardNavKeepsTheUsersAppOnTheMainScreen() {
        // When the latest task is carried by an independent system component (not in homePackages), standard=false also proves that the user switches applications on the home screen
        val recents = arrival(task = 2, pkg = "com.android.systemui", at = since + 200, from = MainScreenSpill.MAIN, standard = false)
        val opened = arrival(at = since + 900)
        assertTrue(decide(recents, opened).isEmpty())
        // Non-standard pages moved from the virtual screen are not counted as user navigation on the home screen.
        val fromVirtual = arrival(task = 2, pkg = "com.android.systemui", at = since + 200, from = 5, standard = false)
        assertEquals(listOf(PullBack(opened)), decide(fromVirtual, opened))
    }

    @Test fun typingInTheArrivedAppKeepsItOnTheMainScreen() {
        assertTrue(MainScreenSpill.isUserTap(AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED))
        val a = arrival(pkg = "com.tencent.mm", at = since + 900)
        val typing = MainScreenSpill.Tap(since + 1_200, "com.tencent.mm")
        assertEquals(listOf(InUse(a)), decide(a, taps = listOf(typing)))
    }

    @Test fun userActiveDetectsMainScreenInteractionsAfterArming() {
        // No baseline (-1) and not active before the action: no misjudgment
        assertFalse(MainScreenSpill.userActive(userActiveBefore = false, baselineInteractions = -1L, currentInteractions = 5L))
        // Count unchanged: remains inactive
        assertFalse(MainScreenSpill.userActive(userActiveBefore = false, baselineInteractions = 5L, currentInteractions = 5L))
        // During the lateSpill period, the home screen interaction count increases: it will be processed conservatively according to user activity immediately, and the frozen false will no longer be used.
        assertTrue(MainScreenSpill.userActive(userActiveBefore = false, baselineInteractions = 5L, currentInteractions = 6L))
        // Always true when already active
        assertTrue(MainScreenSpill.userActive(userActiveBefore = true, baselineInteractions = 5L, currentInteractions = 5L))
    }

    @Test fun userTappingThePopupItselfLeavesItThere() {
        // After the pop-up window appears, the user clicks on it (clicks on the screen to confirm): the user is using it and does not move it.
        val a = arrival(at = since + 900)
        assertEquals(listOf(InUse(a)), decide(a, taps = listOf(MainScreenSpill.Tap(since + 1_500, "com.chat"))))
        // Clicked on another App window: I can’t tell, so move it back as usual
        assertEquals(1, decide(a, taps = listOf(MainScreenSpill.Tap(since + 1_500, "com.other"))).size)
    }

    @Test fun previousTopComingBackIsNotASpill() {
        // After removing the one that came out, the top one was exposed again
        assertTrue(decide(arrival(task = 3, from = MainScreenSpill.MAIN), topBefore = 3).isEmpty())
    }

    @Test fun newPageInTheAppTheUserIsUsingIsReportedNotMoved() {
        val a = arrival(task = 3, sameTask = true, from = MainScreenSpill.MAIN)
        assertEquals(listOf(InUse(a)), decide(a, topBefore = 3))
    }

    @Test fun systemQuestionIsLeftForTheUserAndNothingElseIs() {
        val leave = MainScreenSpill.Handling.LeaveForUser
        val move = MainScreenSpill.Handling.Move
        // The options in the system selector or the system package window are equivalent to the two installed App:, which are left for the user to choose and are never moved or reopened.
        assertEquals(leave, MainScreenSpill.handling(systemPackage = true, systemPicker = true, optionsMatch = false))
        assertEquals(leave, MainScreenSpill.handling(systemPackage = true, systemPicker = false, optionsMatch = true))
        // Common system pages such as system settings and common App: move back
        assertEquals(move, MainScreenSpill.handling(systemPackage = true, systemPicker = false, optionsMatch = false))
        assertEquals(move, MainScreenSpill.handling(systemPackage = false, systemPicker = false, optionsMatch = true))
    }

    @Test fun appPickedByTheUserIsWhatCameUpAfterTheQuestionClosed() {
        val gone = since + 20_000
        val chooser = arrival(task = 8, pkg = "android", at = since + 300)
        val picked = arrival(task = 9, at = gone - 200)
        val pick = { list: List<MainScreenSpill.Arrival> -> MainScreenSpill.picked(list, 8, gone, 1_000, 3_000, 3, home) }
        assertEquals(picked, pick(listOf(chooser, picked)))
        // It also counts if the user has just clicked on the option (then the selection is made)
        assertEquals(picked, MainScreenSpill.picked(listOf(picked), 8, gone, 1_000, 3_000, 3, home))
        // The original one exposed after closing the selection box does not count: the user closed the question.
        assertEquals(null, pick(listOf(chooser, arrival(task = 3, at = gone, from = MainScreenSpill.MAIN))))
        // The selection box that popped up a long time ago was not selected after it was closed.
        assertEquals(null, pick(listOf(arrival(task = 9, at = gone - 5_000))))
        // The App that was originally in the background of the home screen was pulled to the front: it was the selected one.
        val existing = arrival(task = 12, at = gone + 400, from = MainScreenSpill.MAIN, user = 128)
        assertEquals(existing, pick(listOf(chooser, existing)))
    }

    @Test fun pickedAppNeedsTheUserForAPasswordOrASecureUnreadablePage() {
        assertTrue(MainScreenSpill.needsUser(passwordField = true, readable = true, secureWindow = false))
        assertTrue(MainScreenSpill.needsUser(passwordField = false, readable = false, secureWindow = true))
        // The tree itself cannot read anything App. It does not require user processing, so it can be moved back as usual.
        assertEquals(false, MainScreenSpill.needsUser(passwordField = false, readable = false, secureWindow = false))
        assertEquals(false, MainScreenSpill.needsUser(passwordField = false, readable = true, secureWindow = false))
    }

    @Test fun accountServiceWithoutLauncherIsAUserStep() {
        val auth = setOf("com.example.accounts", "com.example.chat")
        // The system's account login service: the authenticator is registered, there is no desktop icon, the add account pops up on the home screen, the verification code page fills the whole screen, and there is no password box left for the user
        assertTrue(MainScreenSpill.authenticatorUi("com.example.accounts", auth, hasLauncher = false))
    }

    @Test fun authenticatorAppWithLauncherIsMovedBackAsBefore() {
        val auth = setOf("com.example.accounts", "com.example.chat")
        // Chat App has registered an authenticator for synchronized contacts, but it has a desktop icon: the conversation and sharing pages pop up on the home screen and are moved back as usual, without being left behind due to the authenticator
        assertFalse(MainScreenSpill.authenticatorUi("com.example.chat", auth, hasLauncher = true))
        // Packages that are not authenticators and do not have desktop icons are not counted.
        assertFalse(MainScreenSpill.authenticatorUi("com.example.helper", auth, hasLauncher = false))
    }

    @Test fun oneVerdictPerTaskInOrder() {
        val chooser = arrival(task = 8, pkg = "android", at = since + 300)
        val first = arrival(task = 7, at = since + 200)
        val again = arrival(task = 7, at = since + 600, sameTask = true, from = MainScreenSpill.MAIN)
        assertEquals(listOf(PullBack(chooser), PullBack(again)), decide(again, first, chooser))
    }
}
