package com.hmx.assistant.calls.ui

import com.hmx.assistant.R
import com.hmx.assistant.calls.CallConfig
import com.hmx.assistant.calls.CallNotifications
import com.hmx.assistant.calls.CallRuntimeState
import com.hmx.assistant.calls.CallStandbyService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallDeviceReadinessTest {
    @Test fun standbyNotificationRepairTargetsItsOwnChannelWithoutBlockingManualCalls() {
        val device = CallDeviceReadiness(emptyList(), CallNotificationBlock.StandbyChannel, CallBatteryPolicy.Managed)
        assertTrue(device.callNotificationsAllowed)
        assertFalse(device.standbyNotificationsAllowed)
        assertEquals(CallStandbyService.CHANNEL, notificationSettingsChannel(device.notificationBlock))

        val callsBlocked = device.copy(notificationBlock = CallNotificationBlock.CallChannel)
        assertFalse(callsBlocked.callNotificationsAllowed)
        assertFalse(callsBlocked.standbyNotificationsAllowed)
        assertEquals(CallNotifications.CHANNEL, notificationSettingsChannel(callsBlocked.notificationBlock))
        assertNull(notificationSettingsChannel(CallNotificationBlock.Permission))
    }

    @Test fun backgroundStandbyStatusRequiresAServiceIndependentOfAudioVerification() {
        val config = CallConfig(enabled = true, autoAnswer = true, audioVerified = true)
        val state = CallRuntimeState(prepared = true, audioReady = true)
        assertEquals(R.string.calls_background_not_running, backgroundStandbyStatus(config, state))
        assertEquals(R.string.calls_background_starting, backgroundStandbyStatus(config, state.copy(backgroundStandbyStarting = true)))

        val service = state.copy(audioReady = false, backgroundStandbyRunning = true)
        assertEquals(R.string.calls_background_running, backgroundStandbyStatus(config.copy(audioVerified = false), service))
        assertEquals(R.string.calls_background_auto_off, backgroundStandbyStatus(config.copy(autoAnswer = false), service))
    }
}
