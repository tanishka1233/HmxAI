package com.hmx.assistant.voice

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.hmx.assistant.i18n.AppLanguage
import kotlinx.coroutines.flow.Flow
import java.util.Locale

/** An identification service registered on a mobile phone, see [SystemSpeech.services]. [component] is the shorthand for "package name/class name". */
data class RecognizerService(val component: String, val open: Boolean, val permission: String?)

/** The mobile phone comes with identification: ability detection, how to classify error codes, and the language used for identification. */
object SystemSpeech {
    /**
     * Starting from Android 11, the query RecognitionService must be declared in the manifest, otherwise it will never be available.
     * [silent] is a sign that the service has not responded after trying it before (see [SpeechSettings.systemSilent]): the system can only tell whether it is available, and you will not know until you try it.
     */
    fun capability(context: Context, silent: Boolean = false): SystemCapability {
        val onDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        val online = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)
        return SystemCapability(available = online || onDevice, onDevice = onDevice, responsive = !silent)
    }

    /**
     * Identifies what kind of failure the error code of the service belongs to; null means "no words were heard in this paragraph" (no matching, no opening). Restart when pressed, and the result will be the same as before when released.
     * Codes outside the list (server errors, language not supported, codes customized by each company, etc.) will be handled as service problems.
     * These errors are reported after the service has been registered and recognition started. It cannot be said that "this phone does not have built-in recognition":
     * That is the conclusion of the capability test ([capability]). The settings page will display available at the same time, and the two sides do not match (#795).
     */
    fun failureOf(code: Int): SpeechFailure? = when (code) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> null
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY, ERROR_TOO_MANY_REQUESTS -> SpeechFailure.Busy
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        SpeechRecognizer.ERROR_SERVER, ERROR_SERVER_DISCONNECTED -> SpeechFailure.Network
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> SpeechFailure.NoPermission
        SpeechRecognizer.ERROR_AUDIO -> SpeechFailure.AudioError
        SpeechRecognizer.ERROR_CLIENT -> SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemFailed)
        else -> SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemFailed)
    }

    /**
     * When the local identification reports this code and nothing is heard, should you change the network identification and try again: If there is an error in the service itself, change (the local model is not ready,
     * Do not recognize this request, etc.); even if the network, busy, permissions, microphone and other services are changed, they will not be changed. If you do not hear the words, they will be reopened as usual.
     */
    fun onDeviceFallsBack(code: Int): Boolean = failureOf(code) is SpeechFailure.Unavailable

    /** What to do after an error code arrives: Restart, press the end you heard, report failure. */
    sealed interface Outcome {
        data object Retry : Outcome
        /** The current entrance cannot be used. Try the next identification service for this session instead. */
        data object NextService : Outcome
        data object Finish : Outcome
        data class Fail(val why: SpeechFailure) : Outcome
    }

    /**
     * [holding] means the hand is still pressed, [heard] means the word has been heard. Don’t lose the words you’ve heard: after releasing the word, or if you make a mistake while pressing, just finish with the word you heard.
     * Some services report ERROR_CLIENT after stopListening after loosening. If you don't hear anything, it means you didn't hear clearly. It's not that the microphone is broken.
     */
    fun afterError(code: Int, holding: Boolean, heard: Boolean, canTryNext: Boolean = false): Outcome {
        val failure = failureOf(code)
        return when {
            failure == null && holding -> Outcome.Retry
            failure == null || heard -> Outcome.Finish
            !holding && code == SpeechRecognizer.ERROR_CLIENT -> Outcome.Finish
            code == SpeechRecognizer.ERROR_CLIENT && canTryNext -> Outcome.NextService
            else -> Outcome.Fail(failure)
        }
    }

    /**
     * What to do if the recognition service does not give a callback within [SystemSpeechSession.NO_RESPONSE_MS] after starting to listen.
     * [answered] This recognizer has replied before (indicating that the service is good, but this section is stuck): press the end of what has been heard, if you don’t hear anything, you just didn’t hear it clearly.
     * I never heard back because the identification service of this mobile phone ignored the request of the third party App, and there will be no words if I wait any longer, reporting [SpeechEngineSpec.Why.SystemNoResponse].
     */
    fun afterSilence(answered: Boolean): Outcome =
        if (answered) Outcome.Finish else Outcome.Fail(SpeechFailure.Unavailable(SpeechEngineSpec.Why.SystemNoResponse))

    /**
     * How to close when there is still no final result after releasing and waiting [SystemSpeechSession.FINAL_WAIT_MS].
     * It’s the same as [afterSilence]: If you reply, you will end it as you heard. If you never reply, you will not respond.
     * You can't do nothing just because you haven't replied, otherwise the suspension capsule will stop at "Transfer text...".
     */
    fun afterReleaseWait(answered: Boolean): Outcome = afterSilence(answered)

    /**
     * The identification service registered on the mobile phone (component with RecognitionService declared). [RecognizerService.open] is that it is open to other App (exported);
     * [RecognizerService.permission] is the permission to bind it. Used for diagnostic information and [attempts].
     */
    fun services(context: Context): List<RecognizerService> = runCatching {
        context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0).map { r ->
            val s = r.serviceInfo
            RecognizerService(ComponentName(s.packageName, s.name).flattenToShortString(), s.exported, s.permission)
        }
    }.getOrDefault(emptyList())

    /**
     * The identification services that are tried one after another in a session, null is the system default one (not named, selected by the system).
     * Those who have tried calling by name before and responded ([remembered] (still on the phone) will be ranked first; when none of the default callbacks are given, then call by name and try the rest, and try the other App open first.
     * In compatibility mode, even if only one service is registered, the named candidates are still reserved: registering a service does not mean that the system has selected the default one.
     * Other devices maintain the original candidate rules; try at most [MAX_ATTEMPTS] to avoid waiting for the person pressing.
     */
    fun attempts(services: List<RecognizerService>, remembered: String?, compatibility: Boolean = false): List<String?> {
        val known = remembered?.takeIf { r -> services.any { it.component == r } }
        val others = if (services.size < 2 && !compatibility) emptyList() else
            services.filter { it.component != known }.sortedBy { !it.open }.map { it.component }
        return (listOfNotNull(known) + listOf(null) + others).take(MAX_ATTEMPTS)
    }

    /**
     * Only enable identification service compatibility paths for verified device series, and do not whitelist based on individual models.
     * Use the public manufacturer and incremental build number for identification, and do not read or modify the system's default identification settings; other devices still follow the original calling method.
     */
    fun serviceCompatibility(
        manufacturer: String = Build.MANUFACTURER,
        incremental: String = Build.VERSION.INCREMENTAL,
        sdk: Int = Build.VERSION.SDK_INT,
    ): Boolean = sdk >= 34 && manufacturer.trim().lowercase(Locale.ROOT) in setOf("xiaomi", "redmi", "poco") &&
        Regex("""^OS[0-9]+\..*""").matches(incremental.trim())

    /** A maximum of several identification services (including the default ones) can be tried in one session. */
    const val MAX_ATTEMPTS = 3

    /** Local recognition says that this language cannot be used (no language pack installed, etc.): Switch to network recognition and try again. */
    internal fun languageMissing(code: Int) = code == ERROR_LANGUAGE_NOT_SUPPORTED || code == ERROR_LANGUAGE_UNAVAILABLE

    /** App The recognition language corresponding to the language (BCP-47); use the system language when following the system. When the selected language is the same as the system language (except Chinese), the system region will be used. */
    fun speechTag(language: AppLanguage, system: Locale = Locale.getDefault()): String = when {
        language == AppLanguage.System -> languageRegion(system)
        // For Chinese, select Simplified and Traditional to determine the region, which does not follow the system.
        language.language == "zh" -> language.speechTag!!
        // The system is also the region where the system is used in this language (British English, Mexican Spanish...), otherwise it is the most common region in which this language is used.
        // After selecting the language in App, the default language of the process is it, without region (en): At this time, there is no region to use, only en is sent. The recognition service is not recognized.
        AppLanguage.modernCode(system.language) == language.language && system.country.isNotEmpty() -> languageRegion(system)
        else -> language.speechTag!!
    }

    /**
     * Only "language-region" is left: system languages often have text subtags (zh-Hans-CN), and recognition services generally only recognize zh-CN.
     * More than one paragraph may be regarded as an unsupported language. Extensions and variants are also removed.
     */
    private fun languageRegion(locale: Locale): String =
        Locale.Builder().setLanguage(locale.language).setRegion(locale.country).build().toLanguageTag()

    /**
     * This machine recognizes the installed language ([installed], from checkRecognitionSupport), which is the same language and the same region as [tag]; if not, it is null.
     * Each company has different writing methods for registration: Pixel's local recognition registers Taiwanese Chinese as zh-Hant-TW and cmn-Hant-TW, and if zh-TW is sent, it will press "Not installed" and report an error.
     * When comparing, do not look at the text subtags, cmn (Mandarin) is treated as zh; [tag] without region, the same language will be counted. [tag] Use it if you have it installed.
     */
    fun installedTag(tag: String, installed: List<String>): String? {
        if (tag in installed) return tag
        val (language, region) = languageAndRegion(tag)
        return installed.firstOrNull { languageAndRegion(it) == language to region }
            ?: installed.firstOrNull { region.isEmpty() && languageAndRegion(it).first == language }
    }

    private fun languageAndRegion(tag: String): Pair<String, String> {
        val locale = Locale.forLanguageTag(tag)
        val language = AppLanguage.modernCode(locale.language)
        return (if (language == "cmn") "zh" else language) to locale.country
    }

    /** The ISO-639-1 language code required by the transliteration interface. */
    fun isoCode(tag: String): String = Locale.forLanguageTag(tag).language

    // The error code is only available since Android 12; it is written as a numerical value. It will not be affected if lower versions cannot receive it.
    private const val ERROR_TOO_MANY_REQUESTS = 10
    private const val ERROR_SERVER_DISCONNECTED = 11
    private const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
    private const val ERROR_LANGUAGE_UNAVAILABLE = 13
}

/**
 * A session that the phone comes with recognition. [SpeechRecognizer] can only be created and reconciled in the main thread, so all operations on it here are cast to the main thread.
 * Press the period identification service to end a section by itself (the final result or "didn't hear") and then restart immediately. Each section is put together by [Segments];
 * After releasing stopListening, wait at most [FINAL_WAIT_MS] to get the final result. If not, use the last intermediate result.
 * Every time after startListening, there is no callback for the service in [NO_RESPONSE_MS]: the hand is still pressed and there are still untried services in [attempts], so just change to the next one to listen;
 * I have tried pressing [SystemSpeech.afterSilence] to end. Call [onNoResponse] when you have never answered a call, call [onAnswered] once when you have answered a call, and bring the callback service
 * (null is the system default): Set the number of times the system does not respond according to this number, and only record it after enough. Also remember the one who was named to try.
 * When the local machine recognizes that this language cannot be used, first ask what languages it has installed: there is the same language, but the writing method is different (see [SystemSpeech.installedTag])
 * Just change the writing method and use local recognition. If not, then change to network recognition.
 */
class SystemSpeechSession(
    context: Context,
    private val onDevice: Boolean,
    private val languageTag: String,
    private val onNoResponse: () -> Unit = {},
    private val onAnswered: (String?) -> Unit = {},
    /** Try the identification service in sequence, see [SystemSpeech.attempts]; null is the system default. */
    private val attempts: List<String?> = listOf(null),
    /** Off by default: only enabled by the portal for devices that have been confirmed to be compatible. */
    private val compatibility: Boolean = false,
    /**
     * When the recognition service says it has no permission, ask: Is it that the service you are using this time does not have the permission to record? What is given is the package name of the service named this time (not named null),
     * Is the local recognition used? Return it only after making sure it lacks permissions (see [SpeechServiceMic.missing]), in other cases null.
     */
    private val serviceWithoutMic: (String?, Boolean) -> SpeechServiceTarget? = { _, _ -> null },
) : SpeechSession {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val out = SessionEvents()
    private val segments = Segments()
    override val events: Flow<SpeechEvent> = out.flow
    override val live = true

    // The following are only read and written in the main thread
    private var recognizer: SpeechRecognizer? = null
    private var serviceLease: SpeechServiceLease? = null
    private var bindingPending = false
    /** Callback when changing the recognizer or discarding the old connection when finished. */
    private var generation = 0L
    private var usingOnDevice = false
    /** The language sent to the recognition service this time; change it to that when the local recognition device is installed with another writing method, see [retag]. */
    private var tag = languageTag
    /** This session has already asked you what languages ​​are installed on this machine; ask only once. */
    private var retagged = false
    /** Waiting for the machine to identify which languages ​​are installed. */
    private var asking = false
    /** Trying the number in [attempts]. */
    private var attempt = 0
    private var holding = true
    private val restarts = Restarts()
    private var restartPending = false
    /** The current recognizer has not responded (determines the ending method); the error will not be recorded as the priority service next time. */
    private var answered = false
    /** The current recognizer has already reported [onAnswered]; each recognizer only reports once, and remembers it after switching to avoid having to write settings for each volume callback. */
    private var reported = false
    /** This session has already been demerited once for non-response. The waiting and silent timing after release may occur one after another and cannot be recorded twice. */
    private var notedSilent = false
    // Release and wait [FINAL_WAIT_MS]. After replying, end as you heard; it must end even if there is no callback, and you cannot stop at "convert to text..."
    private val timeout = Runnable { concludeRelease() }
    private val silence = Runnable {
        if (done()) return@Runnable
        if (!answered && holding && attempt + 1 < attempts.size) {
            // This service didn't give a single callback: I still kept my hand pressed, so I changed to the next service and continued listening.
            attempt++
            open(preferOnDevice = false)
            return@Runnable
        }
        concludeSilence()
    }

    /** Additional bindings must also have a waiting limit, and cancellation/release cannot leave sessions waiting for connections. */
    private val bindingTimeout = Runnable {
        if (!bindingPending || done()) return@Runnable
        bindingPending = false
        if (holding && attempt + 1 < attempts.size) {
            attempt++
            open(preferOnDevice = false)
        } else concludeSilence()
    }

    /** Be silent to the point, and will not switch to the next service: end with whether there is a reply. Not responding to the same session is only recorded once. */
    private fun concludeSilence() {
        if (done()) return
        when (val o = SystemSpeech.afterSilence(answered)) {
            is SystemSpeech.Outcome.Fail -> {
                noteSilent()
                finish(SpeechEvent.Failed(o.why))
            }
            else -> finish(SpeechEvent.Final(segments.full()))
        }
    }
    // I asked what languages ​​are installed on this machine for recognition, but there was no answer: No more waiting, change to network recognition.
    private val askTimeout = Runnable {
        if (!asking || done()) return@Runnable
        asking = false
        toOnline()
    }
    private val restart = Runnable {
        restartPending = false
        if (done()) return@Runnable
        if (holding) listen() else concludeRelease()
    }

    /** If you wait too long after releasing it, or if you find that your finger has left when you reopen it, you must end this session. */
    private fun concludeRelease() {
        if (done()) return
        when (val o = SystemSpeech.afterReleaseWait(answered)) {
            is SystemSpeech.Outcome.Fail -> {
                noteSilent()
                finish(SpeechEvent.Failed(o.why))
            }
            else -> finish(SpeechEvent.Final(segments.full()))
        }
    }

    private fun noteSilent() {
        if (notedSilent) return
        notedSilent = true
        onNoResponse()
    }

    override fun release() = onMain {
        if (!holding || done()) return@onMain
        holding = false
        if (bindingPending) {
            // If you haven't connected yet, you haven't started listening yet: no longer suddenly turn on the recording after releasing it.
            finish(SpeechEvent.Final(segments.full()))
            return@onMain
        }
        if (restartPending) {
            // The previous segment has ended and has not been restarted yet: If you are not listening, just press the ending button you have heard.
            finish(SpeechEvent.Final(segments.full()))
            return@onMain
        }
        try {
            // You are not listening when you are asking the machine to identify which languages are installed; after asking, listen again and then stop, see [afterSwitch]
            if (!asking) recognizer?.stopListening()
        } catch (_: RuntimeException) {
            handleError(SpeechRecognizer.ERROR_CLIENT)
        } finally {
            // The synchronization callback in stopListening may have ended the session, or may have removed the wait; if it is not over, it must be queued again.
            if (!done()) main.postDelayed(timeout, FINAL_WAIT_MS)
        }
    }

    override fun cancel() {
        // First close the event exit (any thread takes effect immediately), and then the main thread cleans up the recognizer
        if (!out.cancel()) return
        onMain {
            try { recognizer?.cancel() } catch (_: RuntimeException) {
                // Failure to cancel must also release additional bindings.
            } finally { teardown() }
        }
    }

    private fun done() = out.finished || out.cancelled

    private fun open(preferOnDevice: Boolean) {
        if (done()) return
        teardown()
        answered = false
        reported = false
        val thisGeneration = generation
        val local = if (preferOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrNull()
        } else null
        usingOnDevice = local != null
        if (local != null) {
            startRecognizer(local)
            return
        }
        val named = attempts.getOrNull(attempt)?.let(ComponentName::unflattenFromString)
        fun begin() {
            if (done() || generation != thisGeneration) return
            val rec = runCatching { SpeechRecognizer.createSpeechRecognizer(context, named) }.getOrNull()
            if (rec == null) handleError(SpeechRecognizer.ERROR_CLIENT) else startRecognizer(rec)
        }
        // The default entry is still bound by the system. Public services that are compatible with route roll call will bring the caller's existing front-end capabilities during this voice session;
        // Wait until the connection is established before starting to listen. The default service will not be changed, the user will not be granted permissions, and teardown will unbind it at the end.
        val lease = if (compatibility && named != null) SpeechServiceLease.forService(context, named,
            onReady = {
                if (generation == thisGeneration && !done() && bindingPending) {
                    bindingPending = false
                    main.removeCallbacks(bindingTimeout)
                    begin()
                }
            },
            onUnavailable = {
                if (generation == thisGeneration && !done()) {
                    bindingPending = false
                    main.removeCallbacks(bindingTimeout)
                    handleError(SpeechRecognizer.ERROR_CLIENT)
                }
            },
        ) else null
        if (lease != null) {
            serviceLease = lease
            bindingPending = true
            main.postDelayed(bindingTimeout, NO_RESPONSE_MS)
            if (lease.start() || done() || generation != thisGeneration) return
            serviceLease = null
            bindingPending = false
            main.removeCallbacks(bindingTimeout)
            lease.close()
        }
        begin()
    }

    private fun startRecognizer(rec: SpeechRecognizer) {
        recognizer = rec
        try {
            rec.setRecognitionListener(listenerFor(rec))
            listen()
        } catch (_: RuntimeException) {
            handleError(SpeechRecognizer.ERROR_CLIENT)
        }
    }

    /** If the initialization fails, you can change the entry in the compatibility mode; the words that have been heard and the ending after releasing are given priority and will never be re-recorded. */
    private fun handleError(error: Int) {
        if (done()) return
        if (usingOnDevice && SystemSpeech.languageMissing(error) && segments.full().isEmpty()) {
            heard(remember = false)
            if (!retag()) toOnline()
            return
        }
        if (usingOnDevice && holding && segments.full().isEmpty() && SystemSpeech.onDeviceFallsBack(error)) {
            android.util.Log.i(TAG, "on-device recognition failed with code $error; trying online recognition")
            heard(remember = false)
            toOnline()
            return
        }
        val outcome = SystemSpeech.afterError(error, holding, heard = segments.full().isNotEmpty(),
            canTryNext = compatibility && attempt + 1 < attempts.size)
        if (outcome == SystemSpeech.Outcome.NextService) {
            attempt++
            open(preferOnDevice = false)
            return
        }
        // Only error callbacks cannot prove that the service is available, and the component cannot be recorded as a priority service next time.
        heard(remember = SystemSpeech.failureOf(error) == null)
        when (outcome) {
            SystemSpeech.Outcome.Retry -> emptySegment()
            SystemSpeech.Outcome.Finish -> finish(SpeechEvent.Final(segments.full()))
            is SystemSpeech.Outcome.Fail -> finish(SpeechEvent.Failed(explained(outcome.why)))
            SystemSpeech.Outcome.NextService -> Unit
        }
    }

    /**
     * The recognition service says it has no permission: MAX's recording permission was checked before opening the session, so it's probably because the recognition service itself didn't give it. If you find out, tell the truth that it is it.
     * If it cannot be found out, the original statement will be used. Before packing the identifier, ask: Which entrance is used this time? Only then will you know.
     */
    private fun explained(why: SpeechFailure): SpeechFailure {
        if (why != SpeechFailure.NoPermission) return why
        val named = attempts.getOrNull(attempt)?.let(ComponentName::unflattenFromString)?.packageName
        return serviceWithoutMic(named, usingOnDevice)?.let { SpeechFailure.ServiceNoPermission(it) } ?: why
    }

    private fun request(): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            // When identifying on the Internet: If your mobile phone has native identification capabilities, please ask the service to identify it offline as much as possible.
            if (!usingOnDevice && onDevice) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        }

    private fun listen() {
        val intent = request()
        main.removeCallbacks(silence)
        main.postDelayed(silence, NO_RESPONSE_MS)
        try {
            recognizer?.startListening(intent)
        } catch (_: RuntimeException) {
            handleError(SpeechRecognizer.ERROR_CLIENT)
        }
    }

    /**
     * The local machine recognition reports that this language cannot be used: ask it which languages ​​are installed (from Android 13). If there is the same language but different writing methods, change the writing method and listen again.
     * If false is returned, the question cannot be asked (the system is too old, the question has been asked in this session, and the call failed). It is up to the caller to change the network identification.
     */
    private fun retag(): Boolean {
        val rec = recognizer ?: return false
        if (retagged || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        retagged = true
        val callback = object : RecognitionSupportCallback {
            override fun onSupportResult(support: RecognitionSupport) = answer(support.installedOnDeviceLanguages)
            override fun onError(error: Int) = answer(emptyList())

            private fun answer(installed: List<String>) {
                if (!asking || recognizer !== rec || done()) return
                asking = false
                main.removeCallbacks(askTimeout)
                val other = SystemSpeech.installedTag(tag, installed)
                if (other == null || other == tag) {
                    toOnline()
                    return
                }
                tag = other
                listen()
                afterSwitch()
            }
        }
        asking = runCatching { rec.checkRecognitionSupport(request(), context.mainExecutor, callback) }.isSuccess
        if (asking) main.postDelayed(askTimeout, NO_RESPONSE_MS)
        return asking
    }

    /** This language cannot be used for local recognition: change to network recognition, and the language will be sent in the original way. */
    private fun toOnline() {
        tag = languageTag
        open(preferOnDevice = false)
        afterSwitch()
    }

    /** After changing the recognizer or the language writing method and listening again: if you have already loosened it, just finish it and wait for the upper limit to be recalculated. */
    private fun afterSwitch() {
        if (holding || done()) return
        recognizer?.stopListening()
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, FINAL_WAIT_MS)
    }

    private fun finish(e: SpeechEvent) {
        main.removeCallbacks(timeout)
        out.finish(e)
        teardown()
    }

    /** This section is empty when pressed: press [Restarts] to decide how long it will take to reopen, or not to reopen again, and press the ending you have heard. Restarting is always done in the main thread and is not started directly in the callback. */
    private fun emptySegment() {
        when (val d = restarts.onEmpty(android.os.SystemClock.elapsedRealtime())) {
            Restarts.Decision.GiveUp -> finish(SpeechEvent.Final(segments.full()))
            is Restarts.Decision.Restart -> {
                restartPending = true
                main.postDelayed(restart, d.delayMs)
            }
        }
    }

    /** The service replied: This period is not considered unresponsive. */
    private fun heard(remember: Boolean = true) {
        answered = true
        main.removeCallbacks(silence)
        if (remember && !reported) {
            reported = true
            onAnswered(if (usingOnDevice) null else attempts.getOrNull(attempt))
        }
    }

    private fun teardown() {
        generation++
        bindingPending = false
        main.removeCallbacks(bindingTimeout)
        main.removeCallbacks(timeout)
        main.removeCallbacks(silence)
        main.removeCallbacks(restart)
        main.removeCallbacks(askTimeout)
        asking = false
        restartPending = false
        val rec = recognizer
        recognizer = null
        // Remove it first and then synchronize the callback onError in destroy:destroy. At this time, you cannot change the engine, otherwise it will be nested and restarted in the failure processing.
        usingOnDevice = false
        rec?.let { runCatching { it.destroy() } }
        val lease = serviceLease
        serviceLease = null
        lease?.close()
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private fun firstText(results: Bundle?): String =
        results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    private fun listenerFor(rec: SpeechRecognizer) = object : RecognitionListener {
        // A default entry may return two client errors in a row; the old callback after the switch cannot end or pollute the new recognizer.
        private fun current() = recognizer === rec && !done()
        override fun onReadyForSpeech(params: Bundle?) { if (current()) heard() }
        override fun onBeginningOfSpeech() { if (current()) heard() }
        override fun onBufferReceived(buffer: ByteArray?) { if (current()) heard() }
        override fun onEndOfSpeech() { if (current()) heard() }
        override fun onEvent(eventType: Int, params: Bundle?) { if (current()) heard() }

        override fun onRmsChanged(rmsdB: Float) {
            if (!current()) return
            heard()
            // The recognition service gives roughly -2..10 dB, press it to 0..1 to draw the waveform
            out.send(SpeechEvent.Level(((rmsdB + 2f) / 12f).coerceIn(0f, 1f)))
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (!current()) return
            heard()
            val text = firstText(partialResults)
            if (text.isBlank()) return
            restarts.onSpeech()
            out.send(Segments.split(segments.partial(text)))
        }

        override fun onResults(results: Bundle?) {
            if (!current()) return
            heard()
            val text = firstText(results)
            segments.segmentDone(text)
            if (holding) {
                // The recognition service feels that the sentence has been finished, but the hand is still pressed: continue to listen to the next paragraph
                if (text.isBlank()) {
                    emptySegment()
                } else {
                    restarts.onSpeech()
                    out.send(Segments.split(segments.full()))
                    restartPending = true
                    main.post(restart)
                }
            } else {
                finish(SpeechEvent.Final(segments.full()))
            }
        }

        override fun onError(error: Int) {
            if (!current()) return
            handleError(error)
        }
    }

    // Placed after all attributes: onMain is executed on the spot on the main thread, and the timers and other attributes used by open have been initialized at this time.
    init {
        onMain { open(onDevice && attempts.firstOrNull() == null) }
    }

    companion object {
        private const val TAG = "MaxSystemSpeech"

        /** Wait for the upper limit of the final result after releasing. */
        const val FINAL_WAIT_MS = 2_000L

        /**
         * After starting to listen, wait for the upper limit of the first callback of the recognition service (usually onReadyForSpeech, which normally reaches within a few hundred milliseconds).
         * Set aside time to identify the cold start of the service process; if it exceeds this period, it will be treated as unresponsive.
         */
        const val NO_RESPONSE_MS = 3_000L
    }
}
