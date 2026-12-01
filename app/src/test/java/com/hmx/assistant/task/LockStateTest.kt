package com.hmx.assistant.task

import com.hmx.assistant.core.agent.TaskState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LockStateTest {
    private var interactive = false
    private var keyguardLocked = true
    private var deviceLocked = true
    private var reads = 0

    private fun TestScope.lockState() = LockState({ reads++; LockState.Reading(interactive, keyguardLocked, deviceLocked) }, backgroundScope)

    private fun TestScope.tick() {
        advanceTimeBy(DeviceStateWatcher.POLL_MS)
        runCurrent()
    }

    // The unlocking broadcast comes earlier than the lock screen exits: it is still locked when read, and there is no broadcast after that, so you have to see the unlocking yourself.
    @Test fun unlockSeenWithoutAnotherBroadcast() = runTest {
        val lock = lockState()
        val gate = TaskGate(lock.locked, MutableStateFlow(true)) { true }
        val reported = mutableListOf<TaskState?>()
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        assertEquals(TaskState.Held(TaskGate.LOCKED), reported.last())

        interactive = true
        lock.refresh() // SCREEN_ON or USER_PRESENT: screen lit, keyguard still showing
        tick()
        assertFalse(passed)
        deviceLocked = false // Device truly unlocked (keyguard dismissed), no broadcast
        tick()
        assertTrue(passed)
        assertEquals(null, reported.last())

        // Read and no longer read after unlocking
        val unlocked = reads
        repeat(10) { tick() }
        assertEquals(unlocked, reads)
    }

    // #638: Polling does not stop when the screen is turned off; broadcasts for turning on the screen and unlocking do not come, and polling must continue automatically.
    // The old guard uses snapshots taken when the screen is turned off (interactive=false) to block re-reading, leaving out one SCREEN_ON and it will always stop at "Waiting for you to unlock the phone".
    @Test fun screenOnAndUnlockSeenWithoutAnyBroadcast() = runTest {
        val lock = lockState() // Screen off, locked
        val gate = TaskGate(lock.locked, MutableStateFlow(true)) { true }
        val reported = mutableListOf<TaskState?>()
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        assertEquals(TaskState.Held(TaskGate.LOCKED), reported.last())

        val dark = reads
        repeat(5) { tick() } // Still reading while the screen is off: after screen-on there is no broadcast to rely on
        assertTrue(reads > dark)
        assertFalse(passed)

        interactive = true // Screen on, SCREEN_ON did not arrive
        tick()
        assertFalse(passed) // Device is still locked, do not let through
        deviceLocked = false // Unlocked, USER_PRESENT did not arrive either
        tick()
        assertTrue(passed)
        assertEquals(null, reported.last())
    }

    // Part of ROM has exited the lock screen first (keyguardLocked has false), and the device is still unlocked (deviceLocked still true):
    // You cannot stop polling just because the lock screen interface is gone, otherwise deviceLocked will never be able to read false, and the task will be stuck at "Waiting for you to unlock the phone".
    @Test fun unlockSeenWhenKeyguardClearsBeforeDevice() = runTest {
        interactive = true
        keyguardLocked = true
        deviceLocked = true
        val lock = lockState()
        val gate = TaskGate(lock.locked, MutableStateFlow(true)) { true }
        val reported = mutableListOf<TaskState?>()
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        assertEquals(TaskState.Held(TaskGate.LOCKED), reported.last())

        keyguardLocked = false // Keyguard dismisses first
        tick()
        assertFalse(passed) // Device is still locked, must not let through
        deviceLocked = false // Device truly unlocked, no broadcast
        tick()
        assertTrue(passed)
        assertEquals(null, reported.last())
    }

    // Re-read once at the beginning of the subscription: you don’t have to wait for another polling cycle for missed screen lights/unlocks
    @Test fun staleLockedHealsOnSubscribe() = runTest {
        val lock = lockState() // Read at creation: screen off, locked
        interactive = true
        deviceLocked = false // The system has actually unlocked with the screen on, but there was no broadcast and no subscriber was reading before

        val gate = TaskGate(lock.locked, MutableStateFlow(true)) { true }
        val reported = mutableListOf<TaskState?>()
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent() // Subscription starts, re-read immediately without waiting for the first 500ms
        assertTrue(passed)
        assertEquals(null, reported.last())
    }

    // No one is reading this status
    @Test fun noReadsWithoutSubscribers() = runTest {
        interactive = true
        val lock = lockState()
        runCurrent()
        val start = reads
        repeat(10) { tick() }
        assertEquals(start, reads)
        assertTrue(lock.locked.value)
    }
}
