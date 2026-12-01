package com.hmx.assistant.proactive

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.text.format.DateUtils
import android.util.Log
import com.hmx.assistant.R
import com.hmx.assistant.core.proactive.CatchUp
import com.hmx.assistant.core.proactive.GrantResult
import com.hmx.assistant.core.proactive.ListenerGrant
import com.hmx.assistant.core.proactive.LiveUpdates
import com.hmx.assistant.core.proactive.NoticeDedup
import com.hmx.assistant.core.proactive.NoticeFilter
import com.hmx.assistant.core.proactive.NoticeHints
import com.hmx.assistant.core.proactive.NoticeInbox
import com.hmx.assistant.core.proactive.LearnLevel
import com.hmx.assistant.core.proactive.SourceTier
import com.hmx.assistant.core.proactive.NoticeRecord
import com.hmx.assistant.core.proactive.NoticeShapes
import com.hmx.assistant.core.proactive.NoticeView
import com.hmx.assistant.core.proactive.NoticeSource
import com.hmx.assistant.core.proactive.NoticeTalk
import com.hmx.assistant.core.proactive.TriageConsent
import com.hmx.assistant.core.proactive.TriageTarget
import com.hmx.assistant.core.device.shell.ShellCommandRunner
import com.hmx.assistant.i18n.AppLanguage
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.settings.KeystoreKeyCipher
import com.hmx.assistant.settings.ui.classifierLanguage
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Active ability (entrance is on the settings home page, turned off by default): Read the notifications of App selected by the user, filter them, remove duplicates, and put them into the inbox in the memory.
 * After the user confirms which service provider and which model the notification text is sent to (lightweight, no main model is used): [TriageRunner] Press App to select Ignore, Note or
 * It is worth reminding that the results are only in memory; [LearnRunner] summarizes topics, contacts and messages at all levels, and encrypts them locally. Not confirmed or actually used
 * If the service provider and model are different from those confirmed, nothing will be sent.
 *
 * Do not read when the screen is off or locked: when you see it is locked, write down the time and ask the system to unbind the monitor; after unlocking, please rebind the system, and when connected, add the message sent after the screen is locked and still in the notification bar.
 * When you request rebinding but fail to connect (the system itself is not bound to the monitor, the request is invalid for it), let the system register again, see [ListenerReconnect].
 * The lock screen status is viewed by [ProactiveLockWatch]: the broadcast is only when "it's time to take another look", the status is read from the system every time; when the screen is turned off, nothing is done regularly to prevent the phone from waking up for this function.
 * All processing is done on a serial coroutine, and the system callback just throws things over.
 */
class ProactiveRuntime(
    context: Context,
    private val flags: FeatureFlags,
    val allowed: NoticeAllowStore,
    /** What "Application Access" looks like at the moment; when it cannot be read out, the active ability is completely stopped (see [AppGate]). */
    private val access: () -> AppGate,
    /** If the "Application Access" changes, send it once (give it to the current one first when collecting): after disabling it, remove all the ones that have been collected; read it again if you can't read it out and can read it again. */
    private val accessChanges: Flow<AppGate>,
    /** shell command channel used by "Authorized by MAX Assistant"; it is only accessed when the user clicks the button, and does not touch the phone's capabilities when the function is turned off. */
    private val shellRunner: () -> ShellCommandRunner,
    /** Determine the model to be used, the dosage and "there is a task running"; do not touch it when it is turned off. */
    private val triageHooks: TriageHooks,
) {
    private val app = context.applicationContext
    private val prefs = ProactivePrefs(app.getSharedPreferences(ProactivePrefs.FILE, Context.MODE_PRIVATE))
    // App: If you selected "Don't read" last time and the list file was not written, please do it first before doing anything else (there is no step below to read the list before this)
    init { AllowEdits.replay(allowed, prefs) }
    private val power = app.getSystemService(PowerManager::class.java)
    private val keyguard = app.getSystemService(KeyguardManager::class.java)
    private val component = ComponentName(app, NoticeListenerService::class.java)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val lock = ProactiveLockWatch({ ProactiveLockWatch.Reading(power.isInteractive, keyguard.isKeyguardLocked) }, scope)

    val inbox = NoticeInbox()
    private val dedup: NoticeDedup = NoticeDedup.decode(prefs.dedup)
    /** Status displays (navigation announcements, etc.) that are repeatedly sent by App will not be accepted after being recognized; they are only stored in the memory. */
    private val live = LiveUpdates()
    private val policy = ProactiveLockPolicy(prefs.lastLockedAtMs)

    private val _enabled = MutableStateFlow(false)
    /** Master switch (available and on in this version). Judgment and induction only look at it and [consent]. */
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()
    private val _consent = MutableStateFlow(prefs.consent)
    /** The service provider and model (determination, summary sharing) to which the user agrees to send the notification text; nothing is sent without it. */
    val consent: StateFlow<TriageConsent?> = _consent.asStateFlow()
    private val _triageLimit = MutableStateFlow(flags.proactiveDailyTokenBudget())
    /** Token daily limit for active abilities. */
    val triageLimit: StateFlow<Long> = _triageLimit.asStateFlow()
    /** Determination and summary sharing: only one background request for active capabilities is sent at a time. */
    private val requests = RequestSlot()
    private val triage = TriageRunner(
        inbox, triageHooks,
        on = { _enabled.value },
        consent = { _consent.value },
        budgetLimit = flags::proactiveDailyTokenBudget,
        language = ::triageLanguage,
        log = { Log.i(TAG, it) },
        surfaceCap = { _learnLevel.value.surfaceCap },
        suspended = { !access().known },
        slot = requests,
    )
    val triageState = triage.state

    private val _learnOptOut = MutableStateFlow(prefs.learnOptOut)
    /** The source level is "low" App: reads its notifications, but does not generalize from it. */
    val learnOptOut: StateFlow<Set<String>> = _learnOptOut.asStateFlow()
    private val _learnSensitive = MutableStateFlow(prefs.learnSensitive)
    /** "Sensitive class inference" switch; off by default. */
    val learnSensitive: StateFlow<Boolean> = _learnSensitive.asStateFlow()
    private val _learnLevel = MutableStateFlow(LearnLevel.ofWire(prefs.learnLevel))
    /** Aggressiveness (default is the most conservative level). */
    val learnLevel: StateFlow<LearnLevel> = _learnLevel.asStateFlow()
    private val _learnHigh = MutableStateFlow(prefs.learnHigh)
    /** The source level is set to "High" App. */
    val learnHigh: StateFlow<Set<String>> = _learnHigh.asStateFlow()
    private val _learnDigest = MutableStateFlow(prefs.learnDigest)
    /** "Message summary of the day" switch (off by default): When turned on, it will notify the original text to be encrypted and stored on the machine for up to two days. */
    val learnDigest: StateFlow<Boolean> = _learnDigest.asStateFlow()
    private val learn = LearnRunner(
        triageHooks,
        on = { _enabled.value },
        consent = { _consent.value },
        budgetLimit = flags::proactiveDailyTokenBudget,
        language = ::triageLanguage,
        eligible = { pkg -> BlockedApps.learnEligible(pkg, allowed.current(), _learnOptOut.value, access().blocked) },
        suspended = { !access().known },
        slot = requests,
        sensitive = { _learnSensitive.value },
        store = TopicPoolFile(app.filesDir, KeystoreKeyCipher(TopicPoolFile.KEY_ALIAS)),
        digest = { _learnDigest.value },
        journalStore = NoticeJournalFile(app.filesDir, KeystoreKeyCipher(NoticeJournalFile.KEY_ALIAS)),
        digestStore = DigestFile(app.filesDir, KeystoreKeyCipher(DigestFile.KEY_ALIAS)),
        appLabel = { com.hmx.assistant.task.ConfirmationNotifier.appLabel(app, it) },
        contactStore = ContactPoolFile(app.filesDir, KeystoreKeyCipher(ContactPoolFile.KEY_ALIAS)),
        purges = prefs,
        log = { Log.i(TAG, it) },
    )
    val learnState = learn.state
    val learnTopics = learn.topics
    val learnTopicsBlocked = learn.topicsBlocked
    val learnDigestRemoved = learn.digestRemoved
    val learnDigestRemovedDays = learn.digestRemovedDays
    val learnContactsView = learn.contactsView
    /** Sentences saved by summarizing the news of the day (summarizing in sections). */
    val learnDigestNotes = learn.digestNotes
    /** A summary of each day, with the new ones first. */
    val learnDigestDays = learn.digestDays
    val learnDigestWeeks = learn.digestWeeks
    val learnDigestMonths = learn.digestMonths

    @Volatile private var service: NoticeListenerService? = null
    private val connected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = connected.asStateFlow()

    /** The "Application Access" setting can be read or not (the status card of the settings page is used; it is also accurate when not being watched). When it cannot be read out, the active ability is completely stopped. */
    val accessKnown: Flow<Boolean> = accessChanges.map { it.known }.distinctUntilChanged()
    fun accessKnownNow(): Boolean = access().known
    /** Guards available only when running (the function is on and not during "complete exit"): lock screen broadcast and status collection. */
    private var watching: Job? = null
    private var receiver: BroadcastReceiver? = null
    /** Please tie it again and wait to see if the missing bit is connected (see [reconnectLater]). */
    private var reconnecting: Job? = null

    /** Master switch: The entrance is on the settings homepage, and each version can be seen and turned off. */
    private fun wanted(): Boolean = flags.proactive()

    /**
     * Called once when the function is on, when the process starts, or when the user returns from "Complete Exit" (MaxApp is only called when the switch is on).
     * When [paused] is true (during complete exit), it only aligns the component status with the switch and does not start guarding.
     */
    fun start(paused: Boolean) {
        val on = wanted()
        _enabled.value = on
        if (on) enableComponent()
        if (on && !paused) scope.launch { begin() }
    }

    /**
     * "Complete exit" time adjustment: stop guarding and ask the system to unbind, the switch and whitelist will not move. Then the system pulls up the process for other services,
     * When the monitor is bound again, [onConnected] will unbind it after seeing that the monitor is no longer there; when the user reopens MAX, it will be restored by [start].
     */
    fun pause() {
        scope.launch {
            end()
            unbind()
        }
    }

    /**
     * The main switch of the settings page: the only entrance to change the switch. When opened, [target] is the model of the company shown to the user in the confirmation box. If you agree, mark it.
     * (When there is no model configured, null: is opened to receive without sending anything. After the model is configured, confirm it on the page). Agree to clear it when you turn it off: you need to confirm again when you turn it on again.
     * Turn off and do not delete things that have been summarized (topics, contacts, summarization at all levels): those are cleared by the user themselves; the original text of the notification and the unprocessed ones in the memory are cleared.
     */
    fun setEnabled(on: Boolean, target: TriageTarget? = null) {
        flags.setProactive(on)
        setConsent(TriageConsent.afterSwitch(on, target, _consent.value))
        _enabled.value = on
        scope.launch {
            if (on) {
                // Do not accept any of the backlog items that have been in the notification bar before opening.
                prefs.enabledAtMs = System.currentTimeMillis()
                enableComponent()
                begin()
            } else {
                // Turning it off only asks the system to unbind it, but does not deactivate the component: on the real machine (Android 16), as soon as the component is deactivated, the system will take back the right to use the notification.
                // Opening it again requires the user to reauthorize. The system will no longer send notifications after unbinding; when the process is restarted and the system rebinds it, unbind again in [onConnected].
                end()
                unbind()
                inbox.clear()
                triage.clear()
                learn.clear()
                dedup.clear()
                live.clear()
                prefs.clearDedup()
            }
        }
    }

    /**
     * Have you given MAX notification rights in the system settings? Ask the notification service itself, do not read the `enabled_notification_listeners` setting item:
     * After the usage rights on the real machine are revoked, the old value still remains in the setting item.
     */
    fun authorized(): Boolean = runCatching {
        app.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component)
    }.getOrDefault(false)

    private val granting = Mutex()

    /**
     * The user clicks "Authorized by MAX Assistant" on the active capability page and confirms the call: the built-in assistant (or paired connection) gives the monitoring permission to use notifications as shell as shell.
     * It is only triggered by user operations and is not automatically adjusted in the background; the run ends even when the user leaves the page (the authorization needs to be re-binded after it takes effect). It only runs once at the same time (for subsequent queues, if it is authorized when it is your turn, it will be directly counted as a success).
     * After it takes effect, follow the unlocking method and ask the system to rebind without leaving the page. Only the result category and truncated command output are recorded in the log, without notification content.
     */
    suspend fun grantViaHelper(): GrantResult = execScope.async { granting.withLock { grantLocked() } }.await()

    private suspend fun grantLocked(): GrantResult {
        val command = ListenerGrant.command(component.packageName, component.className)
        val r = ListenerGrant.run(
            command,
            // Calls in the command channel will block and not respond to cancellation: run it in a separate coroutine. When it times out, you just give up waiting, without waiting for it to return.
            exec = { cmd -> execScope.async { shellRunner().exec(cmd) }.await() },
            authorized = ::authorized,
            ensureEnabled = ::enableComponent,
            onGranted = { scope.launch { if (watching != null && !connected.value) run(listOf(ProactiveLockPolicy.Action.Rebind)) } },
        )
        when (r) {
            is GrantResult.Refused -> Log.i(TAG, "helper grant refused: ${r.output}")
            else -> Log.i(TAG, "helper grant: ${r.javaClass.simpleName}")
        }
        return r
    }

    private val execScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ---- Judgment ----

    /** Determine the service provider and model that will actually be used; the unmatched model is null. Can only be retrieved from this page when the active ability is on. */
    fun triageTarget(): TriageTarget? = triageHooks.target()

    /**
     * The user agreed in the confirmation box to send the notification to [target](the master switch is on but consent has not been given yet, or the provider/model has changed): mark it,
     * Judgment and induction then run.
     */
    fun confirmModel(target: TriageTarget) {
        setConsent(TriageConsent.of(target))
        scope.launch { triage.poke(); learn.poke() }
    }

    private fun setConsent(consent: TriageConsent?) {
        prefs.consent = consent
        _consent.value = consent
    }

    /**
     * This notification of App is read or not, and if so, which level: [tier] is null, which means it is not read (removed from the list, and the level is reset); otherwise, it is added to the list and set to this level.
     * When it is not read or turned to "low", the events it has collected, the original text it has saved, and the sentences based on it in the various levels of summarization are all removed - the same is done when the main switch is turned off.
     *
     * Return to list saved or not. When it is not saved (the storage is full, etc.): the items to be added to the list are not added, and the gears and saved items are not moved;
     * "Do not read" still takes effect, delete what should be deleted (this is what the user wants, do not check whether the file is written or not), and write it down to make it again after restarting. The page prompts you to try again.
     */
    fun setAppReading(packageName: String, tier: SourceTier?): Boolean {
        val saved = AllowEdits.set(allowed, prefs, packageName, tier != null)
        if (!saved && tier != null) return false
        storeTier(packageName, tier ?: SourceTier.Mid)
        scope.launch { if (tier == null || tier == SourceTier.Low) learn.forgetApps(setOf(packageName)) else learn.poke() }
        return saved
    }

    /** "Sensitive category inference" switch; when [deleteExisting] is true when it is turned off, the existing sensitive topics will be deleted (otherwise they will be retained but will not be added). */
    fun setLearnSensitive(on: Boolean, deleteExisting: Boolean = false) {
        prefs.learnSensitive = on
        _learnSensitive.value = on
        scope.launch { if (!on && deleteExisting) learn.deleteSensitive() }
    }

    /**
     * The "obtained from the notification" section to be included in this task (the one that is qualified for the day's summary and understanding of the user); the active ability or summary, the most conservative one,
     * null when nothing qualifies. What is being read is what has been saved, without adjusting the model; it is read on the serial coroutine.
     */
    suspend fun observedForTasks(): String? {
        if (!FeatureFlags.get(app).proactive()) return null
        // The start of the task cannot be delayed by the active serial coroutine: if it is busy (reading and writing files), wait for a while, and it will not be started until this time.
        return kotlinx.coroutines.withTimeoutOrNull(OBSERVED_WAIT_MS) { scope.async { learn.observed(_learnLevel.value, ::learnTier) }.await() }
    }

    /**
     * The source used by the task to read the notifications of the past two days (notices_read tool). One of the active abilities, summary, and "news summary of the day" is not enabled, or the degree of radicalness is the most conservative level: null,
     * The tool does not appear. When reading, filter again according to the switch and gear at that moment (the user may have changed the settings while the task is running).
     */
    fun noticeSource(): NoticeSource? {
        if (!tasksMayReadNotices(_enabled.value && FeatureFlags.get(app).proactive(), _learnDigest.value, _learnLevel.value)) return null
        return object : NoticeSource {
            override val zone: java.time.ZoneId get() = java.time.ZoneId.systemDefault()
            override fun appLabel(packageName: String) = com.hmx.assistant.task.ConfirmationNotifier.appLabel(app, packageName)
            // Waiting for too long, the saved copy cannot be read, the task is closed while running: null, the tool cannot be read (not "nothing received")
            override suspend fun read(fromMs: Long, toMs: Long): NoticeView? =
                kotlinx.coroutines.withTimeoutOrNull(NOTICES_WAIT_MS) {
                    scope.async { learn.notices(fromMs, toMs, _learnLevel.value, ::learnTier) }.await()
                }
            override suspend fun digests(level: com.hmx.assistant.core.proactive.DigestLevel): com.hmx.assistant.core.proactive.DigestsView? =
                kotlinx.coroutines.withTimeoutOrNull(NOTICES_WAIT_MS) {
                    scope.async { learn.digests(level, _learnLevel.value, ::learnTier) }.await()
                }
        }
    }

    /** Radical level: Just change a set of thresholds, and the things you have already saved will remain unchanged. */
    fun setLearnLevel(level: LearnLevel) {
        prefs.learnLevel = level.wire
        _learnLevel.value = level
    }

    /** The source level of this App: the ones in "not generalizing from it" are low, the ones that have been raised are high, and the rest are medium. */
    fun learnTier(packageName: String): SourceTier = when (packageName) {
        in _learnOptOut.value -> SourceTier.Low
        in _learnHigh.value -> SourceTier.High
        else -> SourceTier.Mid
    }

    /** Make a note of the gear (the status stream is changed first, and the serial coroutine is done afterwards: they read the changed value). */
    private fun storeTier(packageName: String, tier: SourceTier) {
        val high = if (tier == SourceTier.High) _learnHigh.value + packageName else _learnHigh.value - packageName
        prefs.learnHigh = high
        _learnHigh.value = high
        val low = if (tier == SourceTier.Low) _learnOptOut.value + packageName else _learnOptOut.value - packageName
        prefs.learnOptOut = low
        _learnOptOut.value = low
    }

    /** "News summary of the day" switch; delete the original text of the notification saved when it is turned off (the sentences that have been summarized and the summarization at all levels remain); do it on the serial coroutine. */
    fun setLearnDigest(on: Boolean) {
        prefs.learnDigest = on
        _learnDigest.value = on
        scope.launch { learn.poke() }
    }

    /** The operations on the summary page (reading the topic pool, deleting topics, etc.) are thrown into the serial coroutine. */
    internal fun onLearn(block: LearnRunner.() -> Unit) {
        scope.launch { learn.block() }
    }

    /** The page uses: One sentence summarizes which notices are written according to it. Waiting too long (the serial coroutine is busy reading and writing files) cannot be read. */
    internal suspend fun learnRaw(note: com.hmx.assistant.core.proactive.DigestNote): RawNotices =
        kotlinx.coroutines.withTimeoutOrNull(NOTICES_WAIT_MS) { scope.async { learn.rawFor(note) }.await() } ?: RawNotices.Unavailable

    fun retryTriage() {
        scope.launch { triage.retryFailed() }
    }

    fun setTriageBudget(limit: Long) {
        flags.setProactiveDailyTokenBudget(limit)
        _triageLimit.value = flags.proactiveDailyTokenBudget()
        scope.launch { triage.budgetChanged(); learn.budgetChanged() }
    }

    /** The number of Token and requested active capabilities used today. */
    fun triageUsage(): Pair<Long, Long> = triageHooks.tokensToday() to triageHooks.callsToday()

    fun usageVersion(): StateFlow<Long> = triageHooks.usageVersion()

    /** The reason is written in the language of the interface (the same term as application classification). */
    private fun triageLanguage(): String {
        val tag = runCatching { AppLanguage.current(app).tag }.getOrNull()
        val locale = tag?.let(java.util.Locale::forLanguageTag) ?: app.resources.configuration.locales[0]
        return classifierLanguage(locale)
    }

    // ---- Callback transferred from the service ----

    internal fun onConnected(s: NoticeListenerService) = scope.launch {
        service = s
        connected.value = true
        if (watching == null) {
            // The function is turned off, or is pulled up by the system during complete exit: Do not read, please unbind the system.
            unbind()
            return@launch
        }
        run(policy.connected(readLocked(), System.currentTimeMillis()))
    }

    internal fun onDisconnected(s: NoticeListenerService) = scope.launch {
        if (service === s) {
            service = null
            connected.value = false
        }
    }

    internal fun onPosted(sbn: StatusBarNotification) = scope.launch {
        if (watching == null) return@launch
        if (readLocked()) {
            run(policy.ignoredWhileLocked(sbn.postTime, connected.value))
            return@launch
        }
        ingest(sbn)
    }

    internal fun onSeen(key: String, reason: Int) = scope.launch {
        hintBoard.dismissed(key)
        inbox.remove(key)
        learn.removed(key, reason)
        // The user has processed this item: the next item with the same key is counted from the beginning, and if it is not followed, it will be counted as "the same item is being resent" (see [LiveUpdates.ended])
        live.ended(key)
    }

    // ---- Internal ----

    private fun begin() {
        if (watching != null) return
        val r = object : BroadcastReceiver() {
            // Broadcast on the main thread: thrown to the serial coroutine for reading, and polling, [readLocked] are not concurrent
            override fun onReceive(context: Context, intent: Intent) {
                scope.launch { lock.refresh() }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(r, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            app.registerReceiver(r, filter)
        }
        receiver = r
        lock.start()
        var handled = lock.locked.value
        run(policy.start(handled, connected.value))
        watching = scope.launch {
            // Only process values that are different from last time: changes after starting guarding and before collecting will not be missed
            launch { lock.locked.collect { locked ->
                if (locked == handled) return@collect
                handled = locked
                run(if (locked) policy.locked(System.currentTimeMillis(), connected.value) else policy.unlocked(connected.value))
            } }
            // Uncheck App, and its collected records will be removed as well.
            launch {
                allowed.state.collect { set ->
                    inbox.removePackages { it in set }
                    // Unchecking App will also cancel the batch of judgments being issued (same as disabling in "Application Access")
                    triage.dropApps { it in set }
                    learn.poke()
                }
            }
            // If App is disabled in "Application Access", its collected records, pending judgments, and pending summary will be removed, and the requests being sent will be cancelled.
            // When the settings cannot be read, nothing will be deleted (I don’t know which ones are disabled), and only the judgment and summary will be read again: they will stop the request being sent, stop, etc.
            launch { accessChanges.collect { gate -> BlockedApps.accessChanged(gate, inbox, triage, learn) } }
            // It is determined that it can only run during guarding; the lock screen state and guarding use the same copy.
            launch { triage.watch(lock.locked) { readLocked() } }
            launch { learn.watch(lock.locked) { readLocked() } }
        }
    }

    private fun end() {
        reconnecting?.cancel()
        reconnecting = null
        watching?.cancel()
        watching = null
        lock.stop()
        receiver?.let { runCatching { app.unregisterReceiver(it) } }
        receiver = null
    }

    private fun readLocked(): Boolean {
        lock.refresh()
        return lock.locked.value
    }

    private fun run(actions: List<ProactiveLockPolicy.Action>) {
        for (a in actions) when (a) {
            is ProactiveLockPolicy.Action.PersistLockedAt -> prefs.lastLockedAtMs = a.atMs
            ProactiveLockPolicy.Action.Unbind -> unbind()
            ProactiveLockPolicy.Action.Rebind -> {
                runCatching { NotificationListenerService.requestRebind(component) }
                    .onFailure { Log.i(TAG, "rebind refused: ${it.javaClass.simpleName}") }
                reconnectLater()
            }
            ProactiveLockPolicy.Action.CatchUp -> catchUp()
        }
    }

    /**
     * Please re-bind and check again after a while: it is still not connected. It is probably because the system itself has not connected (see [ListenerReconnect]), and the request is invalid for it.
     * Instead, first unbind by component name and then rebind. Please rebind only this time each time; if not, wait until the next time it is unlocked or opened MAX.
     */
    private fun reconnectLater() {
        reconnecting?.cancel()
        reconnecting = scope.launch {
            delay(ListenerReconnect.WAIT_MS)
            val step = ListenerReconnect.next(watching != null, readLocked(), connected.value, authorized(), Build.VERSION.SDK_INT)
            // The second condition is the same as [ListenerReconnect.next]. I write it again here just to make the version check visible during compilation.
            if (step != ListenerReconnect.Step.Reregister || Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return@launch
            runCatching {
                NotificationListenerService.requestUnbind(component)
                NotificationListenerService.requestRebind(component)
            }.onSuccess { Log.i(TAG, "listener not bound after rebind, asked the system to register it again") }
                .onFailure { Log.i(TAG, "re-register refused: ${it.javaClass.simpleName}") }
        }
    }

    /**
     * After the unbinding request is sent, the system will no longer send callbacks. The disconnection callback may arrive late: the request is considered disconnected when it is sent.
     * In order to prevent the unlocking during this period from being regarded as "still connected" and not rebinding.
     */
    private fun unbind() {
        val s = service ?: return
        if (s.unbindQuietly()) {
            service = null
            connected.value = false
        }
    }

    private fun catchUp() {
        // The monitoring is not connected and the notification bar cannot be read: I did not make up for it this time and still owe it (try again next time when you unlock, connect, and receive new notifications)
        val s = service ?: return
        val active = s.activeOrNull() ?: return Unit.also { Log.i(TAG, "catch-up read failed, still owed") }
        // The notification bar reads: Check the inbox first - the monitoring during the lock screen is unbound, and there is no callback for notifications that are processed, withdrawn, or timed out.
        // If they are not correct, they will remain in the inbox, on the reminder number, and when clicked on, they will be written as a reminder that has long since disappeared.
        // Match all the keys in the notification bar (not just the App ones we read); the ones removed in this way are not counted as "clicked" or "crossed out" by the user, and are not included in the summary
        try {
            val dropped = inbox.retainKeys(active.mapNotNullTo(HashSet()) { it.key })
            if (dropped > 0) Log.i(TAG, "catch-up dropped $dropped records no longer in the shade")
            val records = active.mapNotNull { sbn -> gatedRecord(sbn) }
            // Leave the lock screen time forward a few seconds: callbacks that have been queued before unbinding and lost by the system can be made up, and repeated ones can be blocked again.
            CatchUp.select(records, prefs.enabledAtMs, policy.lockedAtMs - CATCH_UP_SLACK_MS).forEach(::admit)
        } finally {
            // What I owe is "read the notification bar once": once you read it out, you will pay it back. Which one made an error when receiving it? Don’t let it remain outstanding (retry every time a notification comes, and get stuck on the same one every time)
            policy.caughtUp()
        }
    }

    /** [sbn] arrives when the screen is not locked (the caller has already seen the lock screen status). */
    private fun ingest(sbn: StatusBarNotification) {
        try {
            val r = gatedRecord(sbn) ?: return
            // Notifications that arrive in real time are also subject to "not received before opening" (the system occasionally resends old notifications)
            if (r.postedAtMs > prefs.enabledAtMs) admit(r)
        } finally {
            // The last supplementary collection was not read as it is still owed: take advantage of the notification coming now and the monitoring is connected, try again (receive the one just received first; delete the duplicates and block them again)
            if (policy.catchUpOwed) run(policy.retry(locked = false, connected = connected.value))
        }
    }

    /** The package name level is before reading the notification content: if it is not in the whitelist (or MAX itself, or is disabled by application access), even the content will not be read. */
    private fun gatedRecord(sbn: StatusBarNotification): NoticeRecord? {
        val pkg = sbn.packageName ?: return null
        if (!BlockedApps.readable(pkg, allowed.current(), access())) return null
        return NoticeMapper.read(sbn)?.copy(importance = service?.importanceOf(sbn.key))?.toRecord()
    }

    private fun admit(raw: NoticeRecord) {
        inbox.noteReceived()
        // After cleaning, use App to separate the conversation, speaker, and sentence (QQ, WeChat; see [NoticeShapes]), and use the separated ones later.
        val r = NoticeShapes.apply(NoticeFilter.sanitize(raw))
        if (!BlockedApps.admits(r, allowed.current(), access())) return
        // Status displays (navigation broadcasts and the like) that are resent over and over again by App are not accepted; when they are first recognized, the ones that were included in front of them are also removed (see [LiveUpdates])
        when (live.observe(r)) {
            LiveUpdates.Verdict.Normal -> {}
            LiveUpdates.Verdict.Live -> return
            LiveUpdates.Verdict.BecameLive -> {
                // Just remember which one it is App, no sound, don’t remember the content
                Log.i(TAG, "status display, not taken: ${r.packageName} silent=${r.silent}")
                hintBoard.withdraw(r.key)
                inbox.remove(r.key)
                learn.dropLive(r.key, r.packageName, r.postedAtMs - LiveUpdates.WINDOW_MS)
                return
            }
        }
        val admitted = dedup.admit(r) ?: return
        prefs.dedup = dedup.encode()
        inbox.add(r)
        // Summarize the messages I just saw this time (conversation-style notifications), not just the text of the notifications
        learn.capture(r, admitted.newMessages)
    }

    /**
     * The listening component in the list is disabled by default (for those who have never used this function, there is no MAX in the system's "Notification Rights" list); it is enabled when the function is turned on for the first time.
     * It will not be deactivated later (deactivation will cause the system to take back usage rights, see [setEnabled]).
     */
    private fun enableComponent() {
        val pm = app.packageManager
        runCatching {
            if (pm.getComponentEnabledSetting(component) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                pm.setComponentEnabledSetting(component, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            }
        }.onFailure { Log.w(TAG, "cannot enable the notification listener", it) }
    }

    // ---- Worth reminding (see [NoticeHints]): only in memory, only the number is given on the capsule; when clicked, it will be written as a message of MAX in the conversation (see [NoticeTalks]) ----

    private val hintBoard = NoticeHints()
    /** The number of items judged as worthy of reminder, still in the inbox, and the number of items that have not been read yet. */
    val hints: StateFlow<NoticeHints.State> = hintBoard.state

    private val talks = NoticeTalks(com.hmx.assistant.chat.ConversationStore.shared(app), prefs)

    /**
     * The user clicks on the reminder (the number on the floating window, or the line on the active ability page): put a message written as MAX that has not been read yet into today's reminder dialogue,
     * Set as the current conversation, these items are recorded as viewed (see [NoticeTalks.open]). Returns id for that conversation; if there is nothing to open or write in, it will be null. Do not tune the model.
     */
    suspend fun openHintTalk(): String? {
        val now = System.currentTimeMillis()
        return try {
            talks.open(hintBoard, now) { fresh ->
                NoticeTalk.compose(fresh.map { talkItem(it, now) }, talkCopy())?.let {
                    NoticeTalks.Draft(
                        it.text, tr(R.string.notice_talk_title, DateUtils.formatDateTime(app, now, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR)),
                        shown = it.shown,
                    )
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "could not open the notice talk: ${e.javaClass.simpleName}")
            null
        }
    }

    /** App The name is read from the system according to the package name (no words in the notification are used); the time is the day's time and only the time is written. */
    private fun talkItem(h: com.hmx.assistant.core.proactive.NoticeHint, now: Long) = NoticeTalk.Item(
        app = com.hmx.assistant.task.ConfirmationNotifier.appLabel(app, h.packageName),
        time = DateUtils.formatSameDayTime(h.postedAtMs, now, java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).toString(),
        title = h.title, text = h.text, reason = h.reason,
    )

    private fun talkCopy() = NoticeTalk.Copy(
        intro = { tr(R.string.notice_talk_intro, it) },
        reason = { tr(R.string.notice_hint_reason, it) },
        more = { tr(R.string.notice_talk_more, it) },
        outro = tr(R.string.notice_talk_outro),
    )

    init {
        // Only correct the inbox, judgment results, and main switch after changing; no timer
        scope.launch {
            combine(inbox.state, triage.state, _enabled) { box, t, on -> Triple(box.records, t.marks, on) }
                .collect { (records, marks, on) -> hintBoard.sync(records, marks, on) }
        }
    }

    companion object {
        /** How long should you wait at most for "getting it from the notification" when starting the task? */
        private const val OBSERVED_WAIT_MS = 2_000L
        /** How long should the task wait at most when reading notifications (reading files and decrypting are in the coroutine of the active capability). */
        private const val NOTICES_WAIT_MS = 5_000L

        /** Whether the task can have a tool for reading notifications: the active ability and "news summary of the day" are both turned on, and the degree of aggressiveness is not the most conservative. */
        internal fun tasksMayReadNotices(proactive: Boolean, digest: Boolean, level: LearnLevel): Boolean =
            proactive && digest && level.intoTasks.isNotEmpty()
        private const val TAG = "MaxProactive"
        private const val CATCH_UP_SLACK_MS = 5_000L

        fun create(
            context: Context, access: () -> AppGate, accessChanges: Flow<AppGate>, triage: TriageHooks,
            shellRunner: () -> ShellCommandRunner,
        ) = ProactiveRuntime(
            context, FeatureFlags.get(context),
            NoticeAllowStore(File(context.applicationContext.filesDir, "proactive-allow.json")), access, accessChanges, shellRunner, triage,
        )
    }
}
