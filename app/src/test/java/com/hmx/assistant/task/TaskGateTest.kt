package com.hmx.assistant.task

import org.junit.Rule
import com.hmx.assistant.R
import com.hmx.assistant.i18n.ChineseTexts
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.core.agent.TaskState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TaskGateTest {
    @get:Rule val texts = ChineseTexts()

    private val locked = MutableStateFlow(false)
    private val shellUp = MutableStateFlow(true)
    private var moveBackCalls = 0
    private var moveBackResult = true
    private val gate = TaskGate(locked, shellUp) { moveBackCalls++; moveBackResult }
    private val reported = mutableListOf<TaskState?>()

    @Test
    fun passesImmediatelyWhenNothingBlocks() = runTest {
        gate.pass { reported += it }
        assertEquals(listOf<TaskState?>(null), reported)
    }

    @Test
    fun nonInteractiveWaitsForUnlockThenResumesByItself() = runTest {
        locked.value = LockState.Reading(interactive = false, keyguardLocked = false, deviceLocked = false).locked
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        assertFalse(passed)
        assertEquals(TaskState.Held(TaskGate.LOCKED), reported.last())

        locked.value = LockState.Reading(interactive = true, keyguardLocked = true, deviceLocked = true).locked // Screen on but still on the keyguard
        runCurrent()
        assertFalse(passed)
        locked.value = LockState.Reading(interactive = true, keyguardLocked = false, deviceLocked = false).locked
        runCurrent()
        assertTrue(passed)
        assertEquals(null, reported.last())
    }

    @Test
    fun gateRefreshesSystemLockStateBeforeAllowingWrite() = runTest {
        var systemLocked = true
        var unlocks = 0
        val refreshed = TaskGate(locked, shellUp,
            refreshLocked = { locked.value = systemLocked }, // Screen-off has already happened, but the state flow for the broadcast has not updated yet
            unattendedUnlock = {
                unlocks++
                systemLocked = false
                locked.value = false
                "unlocked"
            }) { true }

        refreshed.pass { reported += it }

        assertEquals(1, unlocks)
        assertEquals(listOf<TaskState?>(TaskState.Held(TaskGate.LOCKED), null), reported)
    }

    @Test
    fun unattendedTaskUnlocksThenContinues() = runTest {
        locked.value = true
        var unlocks = 0
        val unattended = TaskGate(locked, shellUp, unattendedUnlock = {
            unlocks++
            locked.value = false
            "unlocked"
        }) { true }

        unattended.pass { reported += it }

        assertEquals(1, unlocks)
        assertEquals(listOf<TaskState?>(TaskState.Held(TaskGate.LOCKED), null), reported)
    }

    @Test
    fun unattendedTaskFailsWhenUnlockIsUnavailable() = runTest {
        locked.value = true
        val unattended = TaskGate(locked, shellUp, unattendedUnlock = { "unsupported_keyguard" }) { true }

        val result = withTimeoutOrNull(1_000) { runCatching { unattended.pass { reported += it } } }

        val error = result?.exceptionOrNull()
        assertTrue(error is UnattendedLockException)
        assertEquals("unsupported_keyguard", (error as UnattendedLockException).status)
        assertTrue(error.message.orEmpty().endsWith("[unsupported_keyguard]"))
        assertEquals(TaskState.Held(TaskGate.LOCKED), reported.last())
    }

    @Test
    fun channelUnlockFailureUsesItsOwnGuidanceAndDoesNotRetry() = runTest {
        locked.value = true
        var unlocks = 0
        val channel = TaskGate(locked, shellUp,
            unattendedUnlock = { unlocks++; "disabled" },
            unlockFailureMessage = { tr(R.string.wechat_unlock_failed) }) { true }

        val result = withTimeoutOrNull(1_000) { runCatching { channel.pass { reported += it } } }

        val error = result?.exceptionOrNull()
        assertTrue(error is UnattendedLockException)
        assertEquals("${tr(R.string.wechat_unlock_failed)} [disabled]", error?.message)
        assertEquals(1, unlocks)
        assertTrue(locked.value)
        assertEquals(listOf(TaskState.Held(TaskGate.LOCKED)), reported)
    }

    /** Unlocking of a started, locally authorized task failed: the task will no longer be killed, credentials will not be re-injected, and it will stop on the lock screen waiting for the user to manually unlock it. */
    @Test
    fun midRunFailedUnlockWaitsForManualUnlockWithoutRetryingCredential() = runTest {
        var attempts = 0
        var failure: String? = null
        val recovering = TaskGate(locked, shellUp,
            unattendedUnlock = { attempts++; "attempt_blocked" },
            recoverUnlockFailure = { true },
            onRecoveryFailure = { failure = it }) { true }
        assertFalse(recovering.pass { reported += it })
        locked.value = true
        var resumed = false
        var needsFreshScreen: Boolean? = null
        launch { needsFreshScreen = recovering.pass { reported += it }; resumed = true }
        runCurrent()
        assertEquals(1, attempts)
        assertEquals("attempt_blocked", failure)
        assertFalse(resumed)
        assertEquals(TaskState.Held(TaskGate.LOCKED), reported.last())
        locked.value = false
        runCurrent()
        assertTrue(resumed)
        assertEquals(true, needsFreshScreen)
        assertEquals(1, attempts)
    }

    /** Tasks that have been started and are locally authorized are automatically unlocked successfully: the level tells the caller that a lock screen cycle has occurred, and the prepared actions must be re-readed before performing the screen. */
    @Test
    fun midRunSuccessfulAutoUnlockAlsoRequiresFreshScreen() = runTest {
        val recovering = TaskGate(locked, shellUp,
            unattendedUnlock = { locked.value = false; "unlocked" },
            recoverUnlockFailure = { true }) { true }
        assertFalse(recovering.pass { reported += it })
        locked.value = true
        assertTrue(recovering.pass { reported += it })
        assertFalse(locked.value)
    }

    /** An error occurred during the unlocking assistant: handle it as an internal error, wait for the user to unlock, and do not throw out the error progress. */
    @Test
    fun midRunUnlockExceptionWaitsForUserInsteadOfLosingProgress() = runTest {
        var reportedStatus: String? = null
        val recovering = TaskGate(locked, shellUp,
            unattendedUnlock = { error("helper disconnected") }, recoverUnlockFailure = { true },
            onRecoveryFailure = { reportedStatus = it }) { true }
        assertFalse(recovering.pass { reported += it })
        locked.value = true
        var resumed = false
        launch { recovering.pass { reported += it }; resumed = true }
        runCurrent()
        assertEquals("internal_error", reportedStatus)
        assertFalse(resumed)
        locked.value = false
        runCurrent()
        assertTrue(resumed)
    }

    /** Tasks that have not yet been started will fail to unlock and end as usual: there is no progress to be guaranteed. */
    @Test
    fun initialFailureStillEndsUnattendedRun() = runTest {
        locked.value = true
        val recovering = TaskGate(locked, shellUp,
            unattendedUnlock = { "unsupported_keyguard" }, recoverUnlockFailure = { true }) { true }
        val outcome = runCatching { recovering.pass { reported += it } }
        assertTrue(outcome.exceptionOrNull() is UnattendedLockException)
    }

    /** An error occurred in the unlocking assistant for a task without unlocking authorization (the user is present): it still failed and ended without pretending to be able to recover. */
    @Test
    fun unauthorizedRunStillFailsWhenUnlockErrors() = runTest {
        locked.value = true
        val recovering = TaskGate(locked, shellUp,
            unattendedUnlock = { error("helper disconnected") }, recoverUnlockFailure = { false }) { true }
        val outcome = runCatching { recovering.pass { reported += it } }
        assertTrue(outcome.exceptionOrNull() is UnattendedLockException)
        assertEquals("internal_error", (outcome.exceptionOrNull() as UnattendedLockException).status)
    }

    /** The user locks the screen in the middle of the task and manually unlocks it again: the level also reports the lock screen cycle, and the screen is reread first for prepared actions. */
    @Test
    fun attendedRunResumedFromManualUnlockRequiresFreshScreen() = runTest {
        assertFalse(gate.pass { reported += it })
        locked.value = true
        var passed = false
        var needsFreshScreen: Boolean? = null
        launch { needsFreshScreen = gate.pass { reported += it }; passed = true }
        runCurrent()
        assertFalse(passed)
        assertEquals(TaskState.Held(TaskGate.LOCKED), reported.last())
        locked.value = false
        runCurrent()
        assertTrue(passed)
        assertEquals(true, needsFreshScreen)
    }

    @Test
    fun unattendedTaskTrustsRefreshedSystemStateOverAttemptOutcome() = runTest {
        locked.value = true
        // When the process returns due to permissions and other reasons, the user may have just unlocked it manually; the actual system status is the basis.
        val unattended = TaskGate(locked, shellUp, unattendedUnlock = {
            locked.value = false
            "disabled"
        }) { true }

        unattended.pass { reported += it }

        assertEquals(listOf<TaskState?>(TaskState.Held(TaskGate.LOCKED), null), reported)
    }

    @Test
    fun movedAwayPausesUntilUserContinuesThenMovesBack() = runTest {
        gate.resume() // A "continue" from before the pause does not count
        gate.onTaskMovedAway()
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        assertFalse(passed)
        assertEquals(TaskState.Held(TaskGate.paused(TaskGate.MOVED_AWAY)), reported.last())
        assertEquals(0, moveBackCalls)

        gate.resume()
        runCurrent()
        assertTrue(passed)
        assertEquals(1, moveBackCalls)

        // No longer pause after moving back
        reported.clear()
        gate.pass { reported += it }
        assertEquals(listOf<TaskState?>(null), reported)
    }

    /** The user takes action on the borrowed page: no matter what kind of screen, stop, click "Continue" to release on the spot; the previous "Continue" does not count, and nothing is moved. */
    @Test
    fun userOnPagePausesAnyStepUntilContinue() = runTest {
        gate.onUserOnPage()
        assertTrue(gate.userOnPagePending)
        var passed = false
        launch { gate.pass({ false }) { reported += it }; passed = true }
        runCurrent()
        assertFalse(passed)
        assertEquals(TaskState.Held(TaskGate.paused(TaskGate.USER_ON_PAGE)), reported.last())
        gate.resume()
        runCurrent()
        assertTrue(passed)
        assertFalse(gate.userOnPagePending)
        assertEquals(0, moveBackCalls)
        // Before reaching the level, I clicked Continue: No Stop.
        gate.onUserOnPage()
        gate.resume()
        reported.clear()
        gate.pass { reported += it }
        assertEquals(listOf<TaskState?>(null), reported)
    }

    @Test
    fun failedMoveBackStaysPaused() = runTest {
        moveBackResult = false
        gate.onTaskMovedAway()
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        gate.resume()
        runCurrent()
        assertFalse(passed)
        assertEquals(TaskState.Held(TaskGate.paused(TaskGate.MOVE_BACK_FAILED)), reported.last())

        moveBackResult = true
        gate.resume()
        runCurrent()
        assertTrue(passed)
    }

    @Test
    fun helperLossPausesUntilBackAndUserContinues() = runTest {
        shellUp.value = false
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        assertEquals(TaskState.Held(TaskGate.paused(TaskGate.SHELL_DOWN)), reported.last())

        gate.resume() // The assistant has not resumed yet: continue has no effect
        runCurrent()
        assertFalse(passed)

        shellUp.value = true
        runCurrent()
        assertFalse(passed) // Even after resuming, it must wait for the user to tap continue
        gate.resume()
        runCurrent()
        assertTrue(passed)
    }

    @Test
    fun movedAwayMeansOnMainAndNotOnAgentDisplay() {
        assertTrue(DeviceStateWatcher.isMovedAway(agentTop = 5, mainTop = 7, taskId = 7))
        assertFalse(DeviceStateWatcher.isMovedAway(agentTop = 7, mainTop = 3, taskId = 7))
        // Agent turned it off by himself. App: is not at the top of any screen and does not count as being taken away.
        assertFalse(DeviceStateWatcher.isMovedAway(agentTop = -1, mainTop = 3, taskId = 7))
        assertFalse(DeviceStateWatcher.isMovedAway(agentTop = -1, mainTop = -1, taskId = -1))
    }

    @Test
    fun continueTappedRightAsPauseIsShownIsNotLost() = runTest {
        gate.onTaskMovedAway()
        var passed = false
        // As soon as the notification says "Paused" the user clicks to continue: the click occurs during the setWaiting callback
        launch {
            gate.pass { reported += it; if (it is TaskState.Held && moveBackCalls == 0) gate.resume() }
            passed = true
        }
        runCurrent()
        assertTrue(passed)
        assertEquals(1, moveBackCalls)
    }

    @Test
    fun exposesPendingMoveForImmediateNotice() {
        assertFalse(gate.movedAwayPending)
        gate.onTaskMovedAway()
        assertTrue(gate.movedAwayPending)
    }

    @Test
    fun continueTappedAfterMoveDetectedButBeforeGateCounts() = runTest {
        // After discovering that it has been moved, the notification immediately displays pause; the user clicks Continue before Agent reaches gate
        gate.onTaskMovedAway()
        gate.resume()
        gate.pass { reported += it }
        assertEquals(1, moveBackCalls)
        assertEquals(null, reported.last())
    }

    /** Web/sandbox steps do not need the shell, virtual display move-back, or phone screen unlock. */
    @Test
    fun shellMovedAwayAndLockedOnlyCheckedForPhoneSteps() = runTest {
        shellUp.value = false
        gate.onTaskMovedAway()
        locked.value = true
        gate.pass({ false }) { reported += it }
        assertEquals(listOf<TaskState?>(null), reported)

        var passed = false
        launch { gate.pass({ true }) { reported += it }; passed = true }
        runCurrent()
        assertFalse(passed)
        assertEquals(TaskState.Held(TaskGate.paused(TaskGate.SHELL_DOWN)), reported.last())
        coroutineContext.cancelChildren()
    }

    /** When the screen is locked, the webpage and sandbox steps are carried out as usual without unlocking; when it is the mobile phone's turn, follow the unlocking strategy (try to unlock first if unattended, and fail if it cannot be unlocked, so do not operate blindly). */
    @Test
    fun lockedScreenBlocksOnlyPhoneStepsAndOnlyThoseTryToUnlock() = runTest {
        var unlocks = 0
        val unattended = TaskGate(locked, shellUp, unattendedUnlock = { unlocks++; "credential_required" }) { true }
        locked.value = true
        assertFalse(unattended.pass({ false }) { reported += it })
        assertEquals(0, unlocks)
        assertEquals(listOf<TaskState?>(null), reported)
        val failure = runCatching { unattended.pass({ true }) { reported += it } }.exceptionOrNull()
        assertEquals(1, unlocks)
        assertTrue(failure is UnattendedLockException)
        assertEquals("credential_required", (failure as UnattendedLockException).status)
    }
}
