package com.hmx.assistant.settings

import com.hmx.assistant.core.device.shell.BuiltinShellStatus
import com.hmx.assistant.task.PauseState
import com.hmx.assistant.task.ResumeStep
import com.hmx.assistant.task.planResumeSteps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "Pause MAX": The persistent mark is the only source of truth, and only successful disk writing counts; recovery steps are counted according to the true state.
 * Pause/resume itself requires reading the system (accessibility list, wireless debugging switch), and is not run in the JVM single test; the assistant's projection is done by core
 * BuiltinShellEnginePauseTest override.
 */
class MaxPauseTest {
    @Test
    fun setWritesToDiskBeforeTheValueChanges() {
        val disk = mutableListOf<Boolean>()
        val pause = MaxPause(false) { disk += it; true }
        assertTrue(pause.set(true))
        assertTrue(pause.paused())
        assertTrue(pause.state.value)
        assertEquals(listOf(true), disk)
        // The same value is no longer written to disk.
        assertTrue(pause.set(true))
        assertEquals(listOf(true), disk)
    }

    @Test
    fun failedWriteLeavesTheFlagUnchanged() {
        val pause = MaxPause(false) { false }
        assertFalse(pause.set(true))
        assertFalse(pause.paused())
        val paused = MaxPause(true) { false }
        assertFalse(paused.set(false))
        assertTrue(paused.paused())
    }

    @Test
    fun restartReadsThePersistedFlag() {
        var disk = false
        MaxPause(disk) { disk = it; true }.set(true)
        assertTrue(MaxPause(disk) { disk = it; true }.paused())
    }

    private fun state(
        accessibility: AccessibilityState = AccessibilityState.On,
        wirelessDebugging: Boolean = true,
        helper: BuiltinShellStatus = BuiltinShellStatus.Running,
        helperPaired: Boolean = true,
    ) = PauseState(
        paused = false,
        accessibility = accessibility,
        wirelessDebugging = wirelessDebugging,
        helper = helper,
        helperPaired = helperPaired,
    )

    @Test
    fun everythingBackOnNeedsNoManualStep() {
        assertTrue(planResumeSteps(state()).isEmpty())
    }

    @Test
    fun accessibilityOffNeedsTheSettingsStep() {
        assertEquals(listOf(ResumeStep.OpenAccessibilitySettings), planResumeSteps(state(accessibility = AccessibilityState.Off)))
        // The same is true if the service is in the list but not running: the user has to go to the system settings to turn it on manually.
        assertEquals(
            listOf(ResumeStep.OpenAccessibilitySettings),
            planResumeSteps(state(accessibility = AccessibilityState.EnabledNotRunning)),
        )
    }

    @Test
    fun wirelessOffNeedsTheDeveloperOptionsStepOnlyForAPairedHelper() {
        assertEquals(listOf(ResumeStep.OpenWirelessDebuggingPage), planResumeSteps(state(wirelessDebugging = false)))
        // Started Assistant via Shizuku or root, never paired Wireless Debugging: Not required to turn it on.
        assertTrue(planResumeSteps(state(wirelessDebugging = false, helperPaired = false)).isEmpty())
    }

    @Test
    fun lostPairingNeedsRePairing() {
        assertEquals(
            listOf(ResumeStep.RePairHelper),
            planResumeSteps(state(helper = BuiltinShellStatus.NotPaired, helperPaired = false)),
        )
    }

    @Test
    fun pausedHelperWithSavedPairingNeedsNoRePairing() {
        // Resume after pause: Assistant is still Paused, pairing is still there, no need to re-pair.
        assertTrue(planResumeSteps(state(helper = BuiltinShellStatus.Paused)).isEmpty())
    }
}
