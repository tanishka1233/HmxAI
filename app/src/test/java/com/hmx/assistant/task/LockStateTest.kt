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
        lock.refresh() // SCREEN_ON 或 USER_PRESENT:亮了,锁屏界面还在
        tick()
        assertFalse(passed)
        deviceLocked = false // 设备真正解锁(锁屏界面退下),没有广播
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
        val lock = lockState() // 熄屏、锁着
        val gate = TaskGate(lock.locked, MutableStateFlow(true)) { true }
        val reported = mutableListOf<TaskState?>()
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent()
        assertEquals(TaskState.Held(TaskGate.LOCKED), reported.last())

        val dark = reads
        repeat(5) { tick() } // 熄屏期间也在读:亮屏后没有广播可依赖
        assertTrue(reads > dark)
        assertFalse(passed)

        interactive = true // 亮屏,SCREEN_ON 没来
        tick()
        assertFalse(passed) // 设备还锁着,不放行
        deviceLocked = false // 解锁,USER_PRESENT 也没来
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

        keyguardLocked = false // 锁屏界面先退
        tick()
        assertFalse(passed) // 设备还锁着,不能放行
        deviceLocked = false // 设备真正解锁,没有广播
        tick()
        assertTrue(passed)
        assertEquals(null, reported.last())
    }

    // Re-read once at the beginning of the subscription: you don’t have to wait for another polling cycle for missed screen lights/unlocks
    @Test fun staleLockedHealsOnSubscribe() = runTest {
        val lock = lockState() // 建立时读到:熄屏、锁着
        interactive = true
        deviceLocked = false // 系统其实已亮屏解锁,但没有广播、之前没有订阅者在读

        val gate = TaskGate(lock.locked, MutableStateFlow(true)) { true }
        val reported = mutableListOf<TaskState?>()
        var passed = false
        launch { gate.pass { reported += it }; passed = true }
        runCurrent() // 订阅开始,立即重读,不用等第一个 500ms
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
