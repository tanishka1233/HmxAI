package com.hmx.assistant.voicecall

import com.hmx.assistant.voicecall.RouteDevice.Bluetooth
import com.hmx.assistant.voicecall.RouteDevice.Earpiece
import com.hmx.assistant.voicecall.RouteDevice.Speaker
import com.hmx.assistant.voicecall.RouteDevice.Wired
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * chooseRoute Full set: set of available devices × Whether to request hands-free × SDK 30/31.
 * The decision-making strategy has nothing to do with SDK (SDK only determines the landing method: 31+ setCommunicationDevice, the following speakerphone),
 * So every set must give the same answer on both SDK.
 */
class VoiceCallAudioRouteTest {

    private val sdks = listOf(30, 31)

    /** When the answers on each SDK are consistent, two SDK are asserted at a time. */
    private fun assertRoute(
        expected: RouteDevice,
        available: List<RouteDevice>,
        speakerRequested: Boolean?,
    ) {
        for (sdk in sdks) {
            assertEquals(
                "available=$available speakerRequested=$speakerRequested sdk=$sdk",
                expected,
                chooseRoute(available, sdk, speakerRequested),
            )
        }
    }

    // ---- Speaker only ----

    @Test
    fun speakerOnly_withoutRequest_staysSpeaker() {
        assertRoute(Speaker, listOf(Speaker), speakerRequested = false)
    }

    @Test
    fun speakerOnly_withRequest_staysSpeaker() {
        assertRoute(Speaker, listOf(Speaker), speakerRequested = true)
    }

    // ---- Handset present ----

    @Test
    fun earpiece_withoutRequest_picksEarpiece() {
        assertRoute(Earpiece, listOf(Speaker, Earpiece), speakerRequested = false)
    }

    @Test
    fun earpiece_withRequest_picksSpeaker() {
        assertRoute(Speaker, listOf(Speaker, Earpiece), speakerRequested = true)
    }

    // ---- Wired presence (priority over handset)----

    @Test
    fun wired_withoutRequest_picksWired() {
        assertRoute(Wired, listOf(Speaker, Earpiece, Wired), speakerRequested = false)
    }

    @Test
    fun wired_withRequest_picksSpeaker() {
        assertRoute(Speaker, listOf(Speaker, Earpiece, Wired), speakerRequested = true)
    }

    // ---- Bluetooth present (priority over earpiece)----

    @Test
    fun bluetooth_withoutRequest_picksBluetooth() {
        assertRoute(Bluetooth, listOf(Speaker, Earpiece, Bluetooth), speakerRequested = false)
    }

    @Test
    fun bluetooth_withRequest_picksSpeaker() {
        assertRoute(Speaker, listOf(Speaker, Earpiece, Bluetooth), speakerRequested = true)
    }

    // ---- Full presence: Wired takes precedence over Bluetooth, and Bluetooth takes precedence over the handset ----

    @Test
    fun allPresent_withoutRequest_picksWired() {
        assertRoute(Wired, listOf(Speaker, Earpiece, Wired, Bluetooth), speakerRequested = false)
    }

    @Test
    fun allPresent_withRequest_picksSpeaker() {
        assertRoute(Speaker, listOf(Speaker, Earpiece, Wired, Bluetooth), speakerRequested = true)
    }

    // ----No private device but speaker (tablet form: no earpiece, only speaker)----

    @Test
    fun noPrivateDevice_withoutRequest_staysSpeaker() {
        assertRoute(Speaker, listOf(Speaker), speakerRequested = false)
    }

    @Test
    fun noEarpiece_wiredAndBluetooth_picksWired() {
        assertRoute(Wired, listOf(Speaker, Wired, Bluetooth), speakerRequested = false)
    }

    // ---- Boundary ----

    @Test
    fun emptyAvailable_fallsBackToSpeaker() {
        assertRoute(Speaker, emptyList(), speakerRequested = false)
        assertRoute(Speaker, emptyList(), speakerRequested = true)
    }

    @Test
    fun speakerRequested_butSpeakerUnavailable_fallsBackToPrivate() {
        assertRoute(Earpiece, listOf(Earpiece), speakerRequested = true)
        assertRoute(Wired, listOf(Earpiece, Wired), speakerRequested = true)
    }

    @Test
    fun orderOfAvailableListDoesNotMatter() {
        assertRoute(Wired, listOf(Bluetooth, Wired, Earpiece, Speaker), speakerRequested = false)
        assertRoute(Bluetooth, listOf(Earpiece, Bluetooth, Speaker), speakerRequested = false)
    }

    // ---- Automatic (the user has not expressed his opinion yet): The headset takes over, no one is listening to the assistant, and the earpiece is skipped ----

    @Test
    fun auto_withWired_picksWiredOverEverything() {
        assertRoute(Wired, listOf(Speaker, Earpiece, Wired, Bluetooth), speakerRequested = null)
    }

    @Test
    fun auto_withBluetooth_picksBluetooth() {
        assertRoute(Bluetooth, listOf(Speaker, Earpiece, Bluetooth), speakerRequested = null)
    }

    @Test
    fun auto_withEarpieceOnly_staysSpeaker() {
        assertRoute(Speaker, listOf(Speaker, Earpiece), speakerRequested = null)
    }

    @Test
    fun auto_withoutSpeaker_fallsBackToEarpiece() {
        assertRoute(Earpiece, listOf(Earpiece), speakerRequested = null)
    }

    @Test
    fun auto_speakerOnly_staysSpeaker() {
        assertRoute(Speaker, listOf(Speaker), speakerRequested = null)
        assertRoute(Speaker, emptyList(), speakerRequested = null)
    }
}
