package com.hmx.assistant.voice

import android.Manifest
import android.content.pm.PackageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** When the identification service says it has no authority, who lacks authority: Only when all three are confirmed can it be called an identification service. */
class SpeechServiceMicTest {
    private val mic = Manifest.permission.RECORD_AUDIO
    private val granted = PackageInfo.REQUESTED_PERMISSION_GRANTED

    // I applied but didn’t get it, I applied but got it, I didn’t apply, I didn’t read everything: I can tell the difference.
    @Test fun readsTheRecordPermissionOfAnotherApp() {
        assertEquals(ServiceMic.Missing, SpeechServiceMic.of(arrayOf("a.b.OTHER", mic), intArrayOf(granted, 0)))
        assertEquals(ServiceMic.Granted, SpeechServiceMic.of(arrayOf("a.b.OTHER", mic), intArrayOf(0, granted)))
        // There are other bits in the mark (such as "never ask"), just look at the bit "given or not"
        assertEquals(ServiceMic.Granted, SpeechServiceMic.of(arrayOf(mic), intArrayOf(granted or 1)))
        assertEquals(ServiceMic.Missing, SpeechServiceMic.of(arrayOf(mic), intArrayOf(1)))
        assertEquals(ServiceMic.NotRequested, SpeechServiceMic.of(arrayOf("a.b.OTHER"), intArrayOf(granted)))
        assertEquals(ServiceMic.NotRequested, SpeechServiceMic.of(null, null))
        assertEquals(ServiceMic.NotRequested, SpeechServiceMic.of(emptyArray(), intArrayOf()))
        // I applied, but the mark cannot be read or does not match: No conclusion can be drawn
        assertEquals(ServiceMic.Unknown, SpeechServiceMic.of(arrayOf(mic), null))
        assertEquals(ServiceMic.Unknown, SpeechServiceMic.of(arrayOf("a.b.OTHER", mic), intArrayOf(granted)))
    }

    // Which service is used this time: it is the one that is named; if it is not named, see the system default; it cannot be recognized by local recognition. Don’t use “the first one registered” to guess
    @Test fun theServiceInUseIsTheNamedOneOrTheSystemDefaultNeverAGuess() {
        assertEquals("a.named", SpeechServiceMic.used("a.named", onDevice = false) { "a.default" })
        assertEquals("a.default", SpeechServiceMic.used(null, onDevice = false) { "a.default" })
        assertNull(SpeechServiceMic.used(null, onDevice = false) { null })
        assertNull(SpeechServiceMic.used(null, onDevice = true) { "a.default" })
        assertNull(SpeechServiceMic.used("a.named", onDevice = true) { "a.default" })
    }

    // Only when all three are confirmed, it is determined that the identification service lacks permissions; if there is one thing that is not certain, don’t say it.
    @Test fun onlyAConfirmedMissingPermissionNamesTheService() {
        val asked = mutableListOf<String>()
        fun missing(self: Boolean, pkg: String?, state: ServiceMic) =
            SpeechServiceMic.missing(self, pkg, { asked += it; state }, { "名字 of $it" })
        assertEquals(SpeechServiceTarget("a.svc", "名字 of a.svc"), missing(true, "a.svc", ServiceMic.Missing))
        // It has permission, has not applied for it, and cannot be found: according to the original statement
        assertNull(missing(true, "a.svc", ServiceMic.Granted))
        assertNull(missing(true, "a.svc", ServiceMic.NotRequested))
        assertNull(missing(true, "a.svc", ServiceMic.Unknown))
        // Can’t recognize which service it is: don’t check, don’t tell
        asked.clear()
        assertNull(missing(true, null, ServiceMic.Missing))
        assertNull(missing(true, " ", ServiceMic.Missing))
        // MAX I don’t have the permission to record myself: solve my own problems first and don’t talk about others.
        assertNull(missing(false, "a.svc", ServiceMic.Missing))
        assertEquals(emptyList<String>(), asked)
    }

    // The name was chosen by another application: only one line, truncated
    @Test fun theLabelIsFlattenedAndCapped() {
        assertEquals("系统 语音 引擎", SpeechServiceMic.clean("  系统\n语音\t 引擎 "))
        assertEquals(40, SpeechServiceMic.clean("长".repeat(200)).length)
        assertEquals("", SpeechServiceMic.clean(" \n "))
    }
}
