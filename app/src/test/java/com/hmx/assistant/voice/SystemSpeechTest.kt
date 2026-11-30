package com.hmx.assistant.voice

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SystemSpeechTest {
    @Test
    fun errorCodesMapToFailures() {
        assertNull(SystemSpeech.failureOf(SpeechRecognizer.ERROR_NO_MATCH))
        assertNull(SystemSpeech.failureOf(SpeechRecognizer.ERROR_SPEECH_TIMEOUT))
        assertEquals(SpeechFailure.Busy, SystemSpeech.failureOf(SpeechRecognizer.ERROR_RECOGNIZER_BUSY))
        assertEquals(SpeechFailure.Network, SystemSpeech.failureOf(SpeechRecognizer.ERROR_NETWORK))
        assertEquals(SpeechFailure.Network, SystemSpeech.failureOf(SpeechRecognizer.ERROR_NETWORK_TIMEOUT))
        assertEquals(SpeechFailure.NoPermission, SystemSpeech.failureOf(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
        assertEquals(SpeechFailure.AudioError, SystemSpeech.failureOf(SpeechRecognizer.ERROR_AUDIO))
        assertEquals(SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemFailed), SystemSpeech.failureOf(SpeechRecognizer.ERROR_CLIENT))
    }

    /** The error reported after the service has been registered and pressed, cannot be said to be "this phone does not have built-in recognition" (#795). */
    @Test
    fun runtimeServiceErrorsAreFailuresNotMissingRecognition() {
        val failed = SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemFailed)
        assertEquals(failed, SystemSpeech.failureOf(12))
        assertEquals(failed, SystemSpeech.failureOf(13))
        assertEquals(failed, SystemSpeech.failureOf(14))
        assertEquals(failed, SystemSpeech.failureOf(15))
        assertEquals(failed, SystemSpeech.failureOf(999))
    }

    /** An error occurs as soon as the local recognition is opened and nothing is heard: change the network recognition and try again; do not change the network, permissions, microphone, etc. if it is useless after changing. */
    @Test
    fun onDeviceServiceFailureFallsBackOnline() {
        assertEquals(true, SystemSpeech.onDeviceFallsBack(SpeechRecognizer.ERROR_CLIENT))
        assertEquals(true, SystemSpeech.onDeviceFallsBack(14))
        assertEquals(true, SystemSpeech.onDeviceFallsBack(999))
        assertEquals(false, SystemSpeech.onDeviceFallsBack(SpeechRecognizer.ERROR_NETWORK))
        assertEquals(false, SystemSpeech.onDeviceFallsBack(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS))
        assertEquals(false, SystemSpeech.onDeviceFallsBack(SpeechRecognizer.ERROR_AUDIO))
        assertEquals(false, SystemSpeech.onDeviceFallsBack(SpeechRecognizer.ERROR_NO_MATCH))
    }

    @Test
    fun silenceFromAServiceThatNeverAnsweredIsNoResponse() {
        assertEquals(
            SystemSpeech.Outcome.Fail(SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemNoResponse)),
            SystemSpeech.afterSilence(answered = false),
        )
        // The service that has been answered is only stuck in this section: press the end of what has been heard, and if it is not recorded, it will not respond.
        assertEquals(SystemSpeech.Outcome.Finish, SystemSpeech.afterSilence(answered = true))
    }

    @Test
    fun releaseWaitStillEndsWhenTheRecognizerNeverAnswered() {
        assertEquals(
            SystemSpeech.Outcome.Fail(SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemNoResponse)),
            SystemSpeech.afterReleaseWait(answered = false),
        )
        assertEquals(SystemSpeech.Outcome.Finish, SystemSpeech.afterReleaseWait(answered = true))
    }

    @Test
    fun languageTagsFollowAppLanguage() {
        assertEquals("zh-CN", SystemSpeech.speechTag(com.hmx.assistant.i18n.AppLanguage.SimplifiedChinese, java.util.Locale.US))
        assertEquals("zh-TW", SystemSpeech.speechTag(com.hmx.assistant.i18n.AppLanguage.TraditionalChinese, java.util.Locale.US))
        assertEquals("en-US", SystemSpeech.speechTag(com.hmx.assistant.i18n.AppLanguage.English, java.util.Locale.CHINA))
        assertEquals("ar-MA", SystemSpeech.speechTag(com.hmx.assistant.i18n.AppLanguage.Arabic, java.util.Locale.US))
        assertEquals("fr-FR", SystemSpeech.speechTag(com.hmx.assistant.i18n.AppLanguage.System, java.util.Locale.FRANCE))
        // If the selected language and system are different, the most common area will use this language; if the selected language and system are the same, the system will be used in the area.
        assertEquals("ja-JP", SystemSpeech.speechTag(com.hmx.assistant.i18n.AppLanguage.Japanese, java.util.Locale.US))
        assertEquals("pt-BR", SystemSpeech.speechTag(com.hmx.assistant.i18n.AppLanguage.Portuguese, java.util.Locale.US))
        assertEquals("pt-PT", SystemSpeech.speechTag(com.hmx.assistant.i18n.AppLanguage.Portuguese, java.util.Locale.forLanguageTag("pt-PT")))
        assertEquals("es-MX", SystemSpeech.speechTag(com.hmx.assistant.i18n.AppLanguage.Spanish, java.util.Locale.forLanguageTag("es-MX")))
        assertEquals("id-ID", SystemSpeech.speechTag(com.hmx.assistant.i18n.AppLanguage.Indonesian, java.util.Locale.forLanguageTag("in-ID")))
        // For Chinese, select Simplified and Traditional to determine the region, which does not follow the system.
        assertEquals("zh-CN", SystemSpeech.speechTag(com.hmx.assistant.i18n.AppLanguage.SimplifiedChinese, java.util.Locale.TAIWAN))
        assertEquals("zh", SystemSpeech.isoCode("zh-TW"))
        assertEquals("en", SystemSpeech.isoCode("en-US"))
    }

    @Test
    fun appLanguageWithoutRegionFallsBackToItsUsualRegion() {
        // After selecting English in App, the default language of the process is without region en: There is no region to inherit, so you cannot just send en
        assertEquals("en-US", SystemSpeech.speechTag(com.hmx.assistant.i18n.AppLanguage.English, java.util.Locale.forLanguageTag("en")))
        assertEquals("ja-JP", SystemSpeech.speechTag(com.hmx.assistant.i18n.AppLanguage.Japanese, java.util.Locale.forLanguageTag("ja")))
        assertEquals("en-GB", SystemSpeech.speechTag(com.hmx.assistant.i18n.AppLanguage.English, java.util.Locale.UK))
    }

    @Test
    fun installedTagMatchesTheSameLanguageWrittenDifferently() {
        // Pixel 10 Pro The actual report of local recognition: Taiwanese Chinese is installed, but the registered writing method has text sub-tags
        val pixel = listOf("en-US", "zh-Hant-TW", "cmn-Hant-TW")
        assertEquals("zh-Hant-TW", SystemSpeech.installedTag("zh-TW", pixel))
        assertEquals("en-US", SystemSpeech.installedTag("en-US", pixel))
        assertEquals("en-US", SystemSpeech.installedTag("en", pixel))
        assertEquals("cmn-Hans-CN", SystemSpeech.installedTag("zh-CN", listOf("en-US", "cmn-Hans-CN")))
        assertEquals("id-ID", SystemSpeech.installedTag("in-ID", listOf("id-ID")))
        // Different regions and different languages do not count
        assertNull(SystemSpeech.installedTag("zh-CN", pixel))
        assertNull(SystemSpeech.installedTag("en-GB", pixel))
        assertNull(SystemSpeech.installedTag("ja-JP", pixel))
        assertNull(SystemSpeech.installedTag("zh-TW", emptyList()))
    }

    @Test
    fun systemLanguageDropsScriptAndExtensions() {
        val system = com.hmx.assistant.i18n.AppLanguage.System
        assertEquals("zh-CN", SystemSpeech.speechTag(system, java.util.Locale.forLanguageTag("zh-Hans-CN")))
        assertEquals("zh-TW", SystemSpeech.speechTag(system, java.util.Locale.forLanguageTag("zh-Hant-TW")))
        assertEquals("sr-RS", SystemSpeech.speechTag(system, java.util.Locale.forLanguageTag("sr-Latn-RS")))
        assertEquals("de-DE", SystemSpeech.speechTag(system, java.util.Locale.forLanguageTag("de-DE-u-co-phonebk")))
        assertEquals("ja", SystemSpeech.speechTag(system, java.util.Locale.forLanguageTag("ja")))
        val english = com.hmx.assistant.i18n.AppLanguage.English
        assertEquals("en-GB", SystemSpeech.speechTag(english, java.util.Locale.forLanguageTag("en-Latn-GB")))
    }

    private fun svc(name: String, open: Boolean = true) = RecognizerService("a.b/.$name", open, null)

    /** When there is only one identification service, it is the default: just try the default one, and try again without naming it, and you will wait in vain. */
    @Test
    fun aSingleServiceIsOnlyTriedAsTheDefault() {
        assertEquals(listOf<String?>(null), SystemSpeech.attempts(listOf(svc("One")), remembered = null))
        assertEquals(listOf<String?>(null), SystemSpeech.attempts(emptyList(), remembered = null))
    }

    /** When the default is not to reply, the others will be called and those open to other App will be tried first; the total number has an upper limit. */
    @Test
    fun otherServicesFollowTheDefaultOpenOnesFirst() {
        val services = listOf(svc("Closed", open = false), svc("Open"), svc("Third"))
        assertEquals(listOf(null, "a.b/.Open", "a.b/.Third"), SystemSpeech.attempts(services, remembered = null))
        assertEquals(SystemSpeech.MAX_ATTEMPTS, SystemSpeech.attempts(services + svc("Fourth"), null).size)
    }

    /** The one that was previously called by name will be ranked first and will not be repeated; if it is no longer on the phone, just ignore it. */
    @Test
    fun theServiceThatAnsweredBeforeGoesFirst() {
        val services = listOf(svc("One"), svc("Two"))
        assertEquals(listOf("a.b/.Two", null, "a.b/.One"), SystemSpeech.attempts(services, remembered = "a.b/.Two"))
        assertEquals(listOf(null, "a.b/.One", "a.b/.Two"), SystemSpeech.attempts(services, remembered = "a.b/.Gone"))
    }

    @Test fun compatibilityIsLimitedToTheVerifiedBuildFamilyAndApi() {
        assertEquals(true, SystemSpeech.serviceCompatibility("Xiaomi", "OS3.0.1.0.TEST", 36))
        assertEquals(true, SystemSpeech.serviceCompatibility("POCO", "OS3.1.0.0.TEST", 36))
        assertEquals(true, SystemSpeech.serviceCompatibility(" Redmi ", " OS4.0.0.0.TEST ", 37))
        assertEquals(false, SystemSpeech.serviceCompatibility("Other", "OS3.0.1.0.TEST", 36))
        assertEquals(false, SystemSpeech.serviceCompatibility("Xiaomi", "AOSP.TEST", 36))
        assertEquals(false, SystemSpeech.serviceCompatibility("Xiaomi", "V14.0.1.0.TEST", 36))
        assertEquals(true, SystemSpeech.serviceCompatibility("Xiaomi", "OS1.0.1.0.TEST", 34))
        assertEquals(true, SystemSpeech.serviceCompatibility("Xiaomi", "OS2.0.1.0.TEST", 35))
        assertEquals(false, SystemSpeech.serviceCompatibility("Xiaomi", "OS1.0.1.0.TEST", 33))
        assertEquals(false, SystemSpeech.serviceCompatibility("Xiaomi", "OS-preview", 36))
    }

    @Test fun compatibleSingleServiceStillHasAnExplicitFallback() {
        val one = listOf(svc("Only"))
        assertEquals(listOf(null, "a.b/.Only"), SystemSpeech.attempts(one, null, compatibility = true))
        assertEquals(listOf("a.b/.Only", null), SystemSpeech.attempts(one, "a.b/.Only", compatibility = true))
        assertEquals(listOf<String?>(null), SystemSpeech.attempts(emptyList(), null, compatibility = true))
        assertEquals(SystemSpeech.MAX_ATTEMPTS,
            SystemSpeech.attempts(listOf(svc("One"), svc("Two"), svc("Three"), svc("Four")), null, compatibility = true).size)
    }

    @Test fun clientFallbackIsBoundedAndNeverReopensAfterReleaseOrLosesText() {
        val client = SpeechRecognizer.ERROR_CLIENT
        assertEquals(SystemSpeech.Outcome.NextService, SystemSpeech.afterError(client, true, false, canTryNext = true))
        assertEquals(SystemSpeech.Outcome.Fail(SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemFailed)),
            SystemSpeech.afterError(client, true, false, canTryNext = false))
        assertEquals(SystemSpeech.Outcome.Finish, SystemSpeech.afterError(client, false, false, canTryNext = true))
        assertEquals(SystemSpeech.Outcome.Finish, SystemSpeech.afterError(client, true, true, canTryNext = true))
        assertEquals(SystemSpeech.Outcome.Fail(SpeechFailure.NoPermission),
            SystemSpeech.afterError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS, true, false, canTryNext = true))
        assertEquals(SystemSpeech.Outcome.Fail(SpeechFailure.AudioError),
            SystemSpeech.afterError(SpeechRecognizer.ERROR_AUDIO, true, false, canTryNext = true))
        assertEquals(SystemSpeech.Outcome.Fail(SpeechFailure.Network),
            SystemSpeech.afterError(SpeechRecognizer.ERROR_NETWORK, true, false, canTryNext = true))
    }

}
