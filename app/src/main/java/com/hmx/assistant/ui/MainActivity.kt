package com.hmx.assistant.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.lifecycleScope
import com.hmx.assistant.BuildConfig
import com.hmx.assistant.MaxApp
import com.hmx.assistant.R
import com.hmx.assistant.about.Diagnostics
import com.hmx.assistant.about.DiagnosticsCollector
import com.hmx.assistant.about.MaxLinks
import com.hmx.assistant.about.QrImage
import com.hmx.assistant.about.ReleaseInfo
import com.hmx.assistant.browser.UserBrowser
import com.hmx.assistant.calls.CallStandbyRecoveryJob
import com.hmx.assistant.calls.activeVoiceProfile
import com.hmx.assistant.cap.phone.PhoneServices
import com.hmx.assistant.cap.sandbox.AttachmentFailure
import com.hmx.assistant.cap.phone.setup.DeveloperSettings
import com.hmx.assistant.cap.phone.setup.PairingNotifier
import com.hmx.assistant.cap.web.WebHandover
import com.hmx.assistant.cap.web.WebSites
import com.hmx.assistant.chat.ConversationStore
import com.hmx.assistant.chat.CurrentChat
import com.hmx.assistant.chat.SharedDraft
import com.hmx.assistant.chat.SharedDraftImporter
import com.hmx.assistant.task.ConfirmationNotifier
import com.hmx.assistant.core.learn.knowledge.GuideCatalog
import com.hmx.assistant.core.device.shell.BuiltinShellStatus
import com.hmx.assistant.i18n.AppLanguage
import com.hmx.assistant.memory.MemoryRuntime
import com.hmx.assistant.record.RunStore
import com.hmx.assistant.knowledge.FileRouteStore
import com.hmx.assistant.settings.ActivityRecentsSystem
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.settings.Prerequisites
import com.hmx.assistant.settings.RecentsExclusion
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.SystemStatusMonitor
import com.hmx.assistant.task.TaskService
import com.hmx.assistant.ui.components.KeyboardDismissArea
import com.hmx.assistant.ui.components.glassSource
import com.hmx.assistant.ui.components.rememberGlassBackdrop
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.animationsOff
import com.hmx.assistant.ui.theme.appearanceDark
import com.hmx.assistant.ui.theme.systemBarsFor
import com.hmx.assistant.voicecall.ui.VoiceCallDeps
import com.hmx.assistant.task.screenConversations
import com.hmx.assistant.voicecall.ui.VoiceCallBar
import com.hmx.assistant.voicecall.ui.VoiceCallHost
import com.hmx.assistant.voicecall.ui.VoiceCallScreen
import com.hmx.assistant.voicecall.ui.liveCall
import com.hmx.assistant.voicecall.ui.rememberVoiceCallController
import com.hmx.assistant.voicecall.VoiceCallService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.hmx.assistant.about.ui.AboutCopy
import com.hmx.assistant.about.ui.AboutScreen
import com.hmx.assistant.about.ui.LicensesScreen
import com.hmx.assistant.about.ui.UpdateMirrorsScreen
import com.hmx.assistant.about.ui.UpdateReadyCapsule
import com.hmx.assistant.about.ui.UpdateSheet
import com.hmx.assistant.browser.ui.BrowserScreen
import com.hmx.assistant.browser.ui.WebSitesState
import com.hmx.assistant.calls.ui.CallModeScreen
import com.hmx.assistant.calls.ui.CallSettingsScreen
import com.hmx.assistant.chat.ui.AttachFiles
import com.hmx.assistant.chat.ui.ChatScreen
import com.hmx.assistant.chat.ui.ChatWithDrawer
import com.hmx.assistant.chat.ui.ScreensScreen
import com.hmx.assistant.chat.ui.ShareContent
import com.hmx.assistant.chat.ui.SourceScreen
import com.hmx.assistant.chat.ui.SourceViewModel
import com.hmx.assistant.chat.ui.draft
import com.hmx.assistant.chat.ui.isShareIntent
import com.hmx.assistant.chat.ui.readShare
import com.hmx.assistant.chat.ui.shareCanRead
import com.hmx.assistant.files.ui.FileLibraryScreen
import com.hmx.assistant.memory.ui.MemoryDataScreen
import com.hmx.assistant.memory.ui.MemoryViewModel
import com.hmx.assistant.memory.ui.Segment
import com.hmx.assistant.personal.ui.PersonalAgentScreen
import com.hmx.assistant.settings.ui.Fix
import com.hmx.assistant.settings.ui.LanguagePromptDialog
import com.hmx.assistant.settings.ui.PersonaScreen
import com.hmx.assistant.settings.ui.PhoneSetupScreen
import com.hmx.assistant.settings.ui.SettingsModelRoute
import com.hmx.assistant.settings.ui.SettingsScreen
import com.hmx.assistant.settings.ui.UsageScreen
import com.hmx.assistant.settings.ui.models.ImageModelScreen
import com.hmx.assistant.settings.ui.models.VideoModelScreen
import com.hmx.assistant.settings.ui.models.ModelSetupScreen
import com.hmx.assistant.settings.ui.models.ModelsScreen
import com.hmx.assistant.settings.ui.models.refresh
import com.hmx.assistant.setup.ui.Onboarding
import com.hmx.assistant.setup.ui.OnboardingState
import com.hmx.assistant.setup.ui.OnboardingStep
import com.hmx.assistant.setup.ui.WelcomeScreen
import com.hmx.assistant.task.ui.PlansScreen
import com.hmx.assistant.task.ui.RunTimelineScreen
import com.hmx.assistant.task.ui.RunTimelineViewModel
import com.hmx.assistant.task.ui.TaskPlaybackScreen
import com.hmx.assistant.task.ui.TaskReportScreen
import com.hmx.assistant.task.ui.TaskReportViewModel
import com.hmx.assistant.teach.ui.TeachScreen
import com.hmx.assistant.voice.ui.RealtimeVoiceScreen
import com.hmx.assistant.voice.ui.SpeechModelScreen
import com.hmx.assistant.voice.ui.VoiceCatalogScreen
import com.hmx.assistant.voice.ui.VoiceModelScreen
import com.hmx.assistant.voice.ui.VoiceServicesScreen

class MainActivity : ComponentActivity() {
    private lateinit var monitor: SystemStatusMonitor
    internal lateinit var recentsExclusion: RecentsExclusion
        private set
    private var requestedConversation by mutableStateOf<String?>(null)
    private var requestedCalls by mutableStateOf(false)
    private var requestedCallHistoryId by mutableStateOf<String?>(null)
    private var voiceCallSignal by mutableIntStateOf(0)
    private var requestedCallStandby by mutableStateOf(false)
    private var openTeach by mutableStateOf(false)
    private var requestedSharedDraft by mutableStateOf<SharedDraftRequest?>(null)
    private var shareJob: Job? = null
    private var shareSerial = 0L
    private var shareInCurrent = false
    private var shareHandled = false
    private var verifiedShareUris: List<String> = emptyList()

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // When the user selects "Don't ask again", the system will no longer pop up the window and can only be opened in the settings.
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) openNotificationSettings()
        monitor.refresh()
    }

    // For Android 12 and before, the language selected in App is set; from 13 onwards, the system sets it by itself
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        recentsExclusion = RecentsExclusion(FeatureFlags.get(this), ActivityRecentsSystem(this))
        recentsExclusion.reapply()
        if (savedInstanceState == null) {
            (application as MaxApp).chat.cancelPendingSharedDraft()
        }
        requestedConversation = intent.getStringExtra(EXTRA_OPEN_CONVERSATION)
        requestedCalls = intent.getBooleanExtra(EXTRA_OPEN_CALLS, false)
        requestedCallHistoryId = intent.getStringExtra(EXTRA_CALL_HISTORY_ID)
        takeVoiceCall(intent)
        takeCallStandby(intent)
        takeTeach(intent)
        shareInCurrent = savedInstanceState?.getBoolean(STATE_SHARE_IN_CURRENT, false) ?: false
        shareHandled = savedInstanceState?.getBoolean(STATE_SHARE_HANDLED, false) ?: false
        verifiedShareUris = savedInstanceState?.getStringArrayList(STATE_VERIFIED_SHARE_URIS).orEmpty()
        // Processed shares will not be triggered repeatedly during rotation/reconstruction; real cold start shares or unfinished background shares will continue to be accepted.
        if (!shareHandled && (savedInstanceState == null || isShareIntent(intent))) {
            receiveShare(intent, inCurrentConversation = shareInCurrent)
        }
        monitor = SystemStatusMonitor(this, PhoneServices.of(this).shellControl)
        val store = ProviderStore.get(this)
        setContent {
            // The appearance is set according to the settings. If you change it, change it on the spot; the depth of the system bar icon will follow the interface.
            val dark = appearanceDark()
            LaunchedEffect(dark) { systemBarsFor(dark) }
            MaxTheme(dark = dark, reduceMotion = animationsOff(this)) {
                // Click or drag outside the input box to close the keyboard, all App unified
                KeyboardDismissArea(Modifier.fillMaxSize()) {
                    MaxRoot(
                        store, monitor, ::perform, requestedConversation, { requestedConversation = null },
                        requestedCalls, requestedCallHistoryId, { requestedCalls = false; requestedCallHistoryId = null },
                        voiceCallSignal,
                        requestedSharedDraft,
                        onSharedDraftOpened = { accepted, draft ->
                            requestedSharedDraft = null
                            shareHandled = true
                            // After processing, replace intent to prevent subsequent screen rotations from treating this share as a new share or repeating the failure prompt.
                            setIntent(Intent(this@MainActivity, MainActivity::class.java))
                            if (!accepted) {
                                (application as MaxApp).sharedDrafts.discard(draft.attachments)
                                Toast.makeText(this@MainActivity, R.string.share_draft_failed, Toast.LENGTH_SHORT).show()
                            }
                        },
                        openTeach = openTeach,
                        onTeachOpened = { openTeach = false },
                        requestedCallStandby = requestedCallStandby,
                        onCallStandbyOpened = { requestedCallStandby = false },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (Build.VERSION.SDK_INT >= 35) {
            setIntent(intent, runCatching { currentCaller }.getOrNull())
        } else {
            setIntent(intent)
        }
        val app = application as MaxApp
        shareJob?.cancel()
        requestedConversation = intent.getStringExtra(EXTRA_OPEN_CONVERSATION)
        requestedCalls = intent.getBooleanExtra(EXTRA_OPEN_CALLS, false)
        requestedCallHistoryId = intent.getStringExtra(EXTRA_CALL_HISTORY_ID)
        if (requestedConversation != null || intent.getBooleanExtra(EXTRA_OPEN_TEACH, false)) {
            app.chat.cancelPendingSharedDraft()
        }
        takeVoiceCall(intent)
        takeCallStandby(intent)
        takeTeach(intent)
        requestedSharedDraft?.let { app.sharedDrafts.discard(it.draft.attachments) }
        requestedSharedDraft = null
        // Sharing received when the interface is already alive in the background: Put the currently open session instead of creating a new session.
        shareInCurrent = true
        shareHandled = false
        verifiedShareUris = emptyList()
        receiveShare(intent, inCurrentConversation = true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SHARE_IN_CURRENT, shareInCurrent)
        outState.putBoolean(STATE_SHARE_HANDLED, shareHandled)
        if (!shareHandled && verifiedShareUris.isNotEmpty()) {
            outState.putStringArrayList(STATE_VERIFIED_SHARE_URIS, ArrayList(verifiedShareUris))
        }
    }

    private fun rejectShare() {
        shareHandled = true
        setIntent(Intent(this, MainActivity::class.java))
        Toast.makeText(this, R.string.share_draft_failed, Toast.LENGTH_SHORT).show()
    }

    private fun receiveShare(intent: Intent, inCurrentConversation: Boolean) {
        val content = readShare(intent) ?: return
        shareJob?.cancel()
        when (content) {
            ShareContent.Rejected -> rejectShare()
            is ShareContent.Text -> requestedSharedDraft = SharedDraftRequest(SharedDraft("", content.text), ++shareSerial, inCurrentConversation)
            is ShareContent.Files -> {
                val uriStrings = content.uris.map { it.toString() }
                if (verifiedShareUris != uriStrings && content.uris.any { !shareCanRead(intent, it, content.clipUris) }) {
                    return rejectShare()
                }
                verifiedShareUris = uriStrings
                shareJob = lifecycleScope.launch {
                    val prepared = SharedDraftImporter(this@MainActivity, (application as MaxApp).sharedDrafts)
                        .attachments(content.text, content.uris, content.type)
                    if (prepared == null) rejectShare()
                    else requestedSharedDraft = SharedDraftRequest(
                        prepared.draft, ++shareSerial, inCurrentConversation,
                        rejected = prepared.failures, overLimit = content.overLimit,
                    )
                }
            }
        }
    }

    private var updateWatch: Job? = null

    override fun onStart() {
        super.onStart()
        // The user previously clicked "Complete Exit": open MAX and come back. The capsule and the startup work skipped when exiting are completed here.
        com.hmx.assistant.MaxQuit.resume(this)
        // The owner manually opened MAX: to clear the record of "actively stopped in the system" and rescheduled the periodic check for incoming call standby according to the existing authorization.
        CallStandbyRecoveryJob.onOwnerOpenedApp(application as MaxApp)
        monitor.start()
        // Every time it is opened, it will quietly check for new versions (only once if it is opened within two minutes), and no sound will be made if it fails.
        val app = application as MaxApp
        val check = app.updates.autoCheckInBackground()
        updateWatch = lifecycleScope.launch {
            check.join()
            app.automaticUpdates.watch(app.updates.state)
        }
        // The computer connection is open but the service is not there (it was stopped by the system and failed to get up from the background): the interface is restored when it is in the foreground.
        (application as MaxApp).mcp.ensureRunning()
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        monitor.refresh()
        recentsExclusion.reapply()
        // When returning to the front desk, check the automatic archive according to the latest settings (it also checks it at startup, taking care of processes that do not exit for a long time)
        (application as MaxApp).autoArchiveNow()
    }

    override fun onStop() {
        updateWatch?.cancel()
        monitor.stop()
        foreground = false
        super.onStop()
    }

    override fun onDestroy() {
        shareJob?.cancel()
        // Private copies that have not been bound to the conversation will be cleared at the end of this reception; accepted drafts are restored by CurrentChat and are not deleted here.
        requestedSharedDraft?.let { (application as MaxApp).sharedDrafts.discard(it.draft.attachments) }
        requestedSharedDraft = null
        if (isFinishing) {
            (application as MaxApp).chat.cancelPendingSharedDraft()
        }
        super.onDestroy()
    }

    private val phone get() = PhoneServices.of(this)

    private fun perform(fix: Fix) {
        when (fix) {
            Fix.OpenAccessibility -> open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Fix.OpenAppInfo -> open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            Fix.AllowNotifications -> {
                val needsGrant = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                if (needsGrant) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else openNotificationSettings()
            }
            Fix.OpenAttentionChannel -> openChannelSettings(TaskService.CHANNEL_ATTENTION)
            Fix.OpenResultChannel -> openChannelSettings(TaskService.CHANNEL_RESULT)
            Fix.OpenProgressChannel -> openChannelSettings(TaskService.CHANNEL_PROGRESS)
            Fix.OpenLiveTaskSettings -> if (Build.VERSION.SDK_INT >= 36) {
                try {
                    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                } catch (_: ActivityNotFoundException) {
                    openNotificationSettings()
                }
            } else openNotificationSettings()
            Fix.OpenPairingChannel -> openChannelSettings(PairingNotifier.ensureChannel(this).id)
            Fix.AddModel -> Unit // handled by the settings page itself
            // Page breaks are handled by MaxRoot
            Fix.OpenPhoneSetup, Fix.OpenPhoneOps, Fix.RepairPhoneHelper, Fix.OpenPause -> Unit
            Fix.RetryPhoneHelper -> phone.pairing.scope.launch {
                phone.sharedShell.reconnect()
                phone.shellControl.retry()
            }
            Fix.UnpairPhoneHelper -> phone.pairing.scope.launch { phone.recovery.unpair() }
            Fix.OpenAboutPhone -> openFirst(DeveloperSettings.aboutPhone())
            Fix.OpenDeveloperOptions -> openFirst(DeveloperSettings.developerOptionsPage())
            Fix.OpenUsbDebugging -> openFirst(DeveloperSettings.usbDebuggingPage())
            Fix.OpenWirelessDebugging -> openFirst(DeveloperSettings.wirelessDebuggingPage())
            Fix.OpenWifi -> openFirst(DeveloperSettings.wifiPage())
        }
    }

    private fun appNotificationSettings() =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)

    private fun openNotificationSettings() = open(appNotificationSettings())

    /** Directly open the settings page of a certain notification channel; if the system does not have this page, return to the application notification general page. */
    private fun openChannelSettings(channelId: String) {
        val channelPage = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
        firstThatStarts(listOf(channelPage, appNotificationSettings())) { intent ->
            if (intent.resolveActivity(packageManager) == null) false
            else try { startActivity(intent); true } catch (e: ActivityNotFoundException) { false }
        }
    }

    /** Try them in order, and use the first one that can be opened: Not all settings pages agree with the same entrance. */
    private fun openFirst(intents: List<Intent>) {
        val hit = intents.firstOrNull { it.resolveActivity(packageManager) != null } ?: intents.last()
        open(hit)
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "no activity for ${intent.action}", e)
        }
    }

    private fun takeTeach(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_TEACH, false)) return
        openTeach = true
        (application as MaxApp).teach.prefill(intent.getStringExtra(EXTRA_TEACH_GOAL))
        intent.removeExtra(EXTRA_OPEN_TEACH)
    }

    /** The capsule menu "Voice Chat" opens directly: the signal +1 is given to the interface layer; it is removed after being read once, and the rotation is not triggered repeatedly. */
    private fun takeVoiceCall(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_VOICE_CALL, false)) return
        voiceCallSignal++
        intent.removeExtra(EXTRA_OPEN_VOICE_CALL)
    }

    /** The on-call notification "Go to processing" directly opens the on-call check of the phone page: a one-time request, the phone page opens the check page and clears it; it is removed after being read once, and the rotation is not triggered repeatedly. */
    private fun takeCallStandby(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_CALL_STANDBY, false)) return
        requestedCallStandby = true
        intent.removeExtra(EXTRA_OPEN_CALL_STANDBY)
    }

    companion object {
        const val EXTRA_OPEN_CONVERSATION = "open_conversation"
        const val EXTRA_OPEN_CALLS = "open_calls"
        const val EXTRA_CALL_HISTORY_ID = "call_history_id"
        const val EXTRA_OPEN_CALL_STANDBY = "open_call_standby"
        const val EXTRA_OPEN_TEACH = "open_teach"
        const val EXTRA_TEACH_GOAL = "teach_goal"
        const val EXTRA_OPEN_VOICE_CALL = "open_voice_call"
        private const val STATE_SHARE_IN_CURRENT = "share_in_current"
        private const val STATE_SHARE_HANDLED = "share_handled"
        private const val STATE_VERIFIED_SHARE_URIS = "verified_share_uris"
        private const val TAG = "MaxMain"

        /** Whether the main interface (chat) is visible in the foreground at this moment. When the task is completed, it is decided whether to pop up the completion notification (#731). */
        @Volatile var foreground: Boolean = false
    }
}

/**
 * Open web links (GitHub, X, documentation, etc.: MAX comes with its own browser, and web pages will always be opened in a new tab of the built-in browser;
 * Links that are not web pages (or the built-in browser is not ready yet) are handed over to the system.
 */
internal fun openInBrowser(context: Context, url: String) {
    val web = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
    if (web && InAppLinks.open?.invoke(url) == true) return
    openInSystemBrowser(context, url)
}

/** The built-in browser opens the entrance to the web page and is hung up by the main interface when it is displayed. */
internal object InAppLinks {
    @Volatile var open: ((String) -> Boolean)? = null
}

/** Be sure to use the system browser to open it: the login authorization page will jump back to MAX, so you have to use the system browser. */
internal fun openInSystemBrowser(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, AboutCopy.NO_BROWSER, Toast.LENGTH_SHORT).show()
    }
}

/** Try [candidates] in sequence, and if the first [start] succeeds, stop; if it fails, return to false. Not all companies have a system settings page, so you can use this to return to the general page. */
internal fun <T> firstThatStarts(candidates: List<T>, start: (T) -> Boolean): Boolean = candidates.any(start)

private data class SharedDraftRequest(
    val draft: SharedDraft,
    val serial: Long,
    val inCurrentConversation: Boolean = false,
    val rejected: List<AttachmentFailure> = emptyList(),
    val overLimit: Int = 0,
)

/**
 * Page switching: The dialog page is the root, the sidebar and settings and other entrances are pushed into [NavStack], and the return key and the return button on the page are all [NavStack.back].
 * Each page only enters and exits through callbacks and does not know each other.
 */
@Composable
private fun MaxRoot(
    store: ProviderStore,
    monitor: SystemStatusMonitor,
    activityFix: (Fix) -> Unit,
    requestedConversation: String?,
    onConversationOpened: () -> Unit,
    requestedCalls: Boolean,
    requestedCallHistoryId: String?,
    onCallsOpened: () -> Unit,
    voiceCallSignal: Int,
    sharedDraft: SharedDraftRequest?,
    onSharedDraftOpened: (Boolean, SharedDraft) -> Unit,
    openTeach: Boolean,
    onTeachOpened: () -> Unit,
    requestedCallStandby: Boolean = false,
    onCallStandbyOpened: () -> Unit = {},
) {
    val context = LocalContext.current
    var focusedCallHistoryId by remember { mutableStateOf<String?>(null) }
    val personalStart = remember { FeatureFlags.get(context).personalStart() }
    val nav = rememberNavStack(if (personalStart && requestedConversation == null) Route.Personal else Route.Chat)
    var filesFromDrawer by rememberSaveable { mutableStateOf(false) }
    var filesConversation by rememberSaveable { mutableStateOf<String?>(null) }
    // When entering "re-pairing" from the settings page, go back to the pairing step first.
    var setupRepair by rememberSaveable { mutableStateOf(false) }
    // Which step is being taken when getting started for the first time; if it is empty, it is not in the getting started process. The configuration model page goes back to where it came from.
    var onboarding by rememberSaveable { mutableStateOf<OnboardingStep?>(null) }
    var openPhoneOps by rememberSaveable { mutableStateOf(false) }
    var openPause by rememberSaveable { mutableStateOf(false) }
    val onFix: (Fix) -> Unit = { fix ->
        when (fix) {
            Fix.AddModel -> nav.push(Route.Models)
            Fix.OpenPhoneSetup, Fix.RepairPhoneHelper -> {
                setupRepair = fix == Fix.RepairPhoneHelper
                nav.push(Route.PhoneSetup)
            }
            Fix.OpenPhoneOps -> {
                openPhoneOps = true
                nav.push(Route.Settings)
            }
            // "Pause MAX" is a page in settings: open it directly.
            Fix.OpenPause -> {
                openPause = true
                nav.push(Route.Settings)
            }
            else -> activityFix(fix)
        }
    }
    var runId by rememberSaveable { mutableStateOf<String?>(null) }
    // "Running Process" is opened from the call page: when returning, it is called to bring the call page back; when opened from elsewhere, it is null
    var reportRunId by rememberSaveable { mutableStateOf<String?>(null) }
    var playbackScreenshotId by rememberSaveable { mutableStateOf<Int?>(null) }
    var sourceRunId by rememberSaveable { mutableStateOf<String?>(null) }
    var sourceLegacyText by rememberSaveable { mutableStateOf<String?>(null) }
    val status by monitor.status.collectAsState()
    val roles by store.roles.collectAsState()
    val hasMain = roles.hasMain
    val check = Prerequisites.check(status, hasMain)
    val app = context.applicationContext as MaxApp
    val personasOn = FeatureFlags.get(context).persona()
    // Call entrance: Permanent handset button in the input field; the call page will appear as soon as the signal increases (directly open extra or button will do)
    var localVoiceCall by remember { mutableIntStateOf(0) }
    val voiceCallScope = rememberCoroutineScope()
    val voiceCallResumed = remember { MutableStateFlow(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { voiceCallResumed.value = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { voiceCallResumed.value = false }
    val voiceCallDeps = remember(app) {
        VoiceCallDeps(
            context = context,
            scope = voiceCallScope,
            appScope = app.appScope,
            profile = { app.calls.activeVoiceProfile() },
            credentials = { app.calls.voiceProfiles.credentials(it) },
            foregroundResumed = voiceCallResumed,
            desks = app.desks,
            conversationId = { app.chat.ui.value.conversationId },
            newConversation = { app.chat.claimConversation() },
            deskParent = { ConversationStore.shared(context).deskParent(it) },
            turns = { ConversationStore.shared(context).turns(it) },
            // Save while talking during the call, transfer it from the application level scope: file reading and writing is placed on IO
            appendTurn = { id, turn -> withContext(Dispatchers.IO) { ConversationStore.shared(context).append(id, turn) } },
            recordCall = { id, call -> withContext(Dispatchers.IO) { ConversationStore.shared(context).recordCall(id, call) } },
            attachService = { VoiceCallService.attach(context, it) },
            persona = { com.hmx.assistant.frontdesk.deskPersona(app) },
            openConversation = { id ->
                app.chat.openConversation(id)
                nav.reset()
            },
            // The running process is on the call page, and you will return to the call page when you return.
            openRun = { id ->
                runId = id
                nav.push(Route.Run)
            },
            calls = { ConversationStore.shared(context).observeCalls(it) },
            // Click on an item in the call history: go to the beginning of the call in the chat (calls continue, and the one with "Call in progress" at the top)
            openCallRecord = { id, callId ->
                app.chat.openConversationAt(id, com.hmx.assistant.chat.ui.ChatTarget.Call(callId))
                nav.reset()
            },
            liveRun = { id -> app.taskState.runs.value.firstOrNull { it.conversationId == id }?.runId?.value },
            screens = app.taskState.screenConversations(app.appScope),
            frames = { id -> app.taskState.runs.value.firstOrNull { it.conversationId == id }?.frames },
            meter = { ConversationStore.shared(context).meter(it) },
        )
    }
    val voiceCall = rememberVoiceCallController(voiceCallDeps)
    // The new version found: Look at it for the red dots on the sidebar, settings home page, and about page.
    val updateState by app.updates.state.collectAsState()
    val autoUpdate by app.automaticUpdates.enabled.collectAsState()
    val readyUpdate by app.automaticUpdates.ready.collectAsState()
    val mirrorEnabled by app.updateMirrors.enabled.collectAsState()
    val mirrors by app.updateMirrors.mirrors.collectAsState()
    val mirrorScope = rememberCoroutineScope()
    LaunchedEffect(requestedConversation) {
        if (requestedConversation != null) {
            if (requestedConversation == "personal-main") nav.show(Route.Personal)
            else {
                app.chat.openConversation(requestedConversation)
                nav.reset()
            }
            onConversationOpened()
        }
    }
    LaunchedEffect(requestedCalls, requestedCallHistoryId) {
        if (requestedCalls) {
            focusedCallHistoryId = requestedCallHistoryId
            nav.push(Route.Calls)
            onCallsOpened()
        }
    }
    // It is only responsible for placing the phone page at the top; the request is left until the phone page is actually opened to check the page (onCallStandbyOpened)
    LaunchedEffect(requestedCallStandby) {
        if (requestedCallStandby) {
            focusedCallHistoryId = null
            nav.bringToTop(Route.Calls)
        }
    }
    LaunchedEffect(sharedDraft) {
        val draft = sharedDraft?.draft
        if (draft != null) {
            val accepted = app.chat.openSharedDraft(
                draft,
                inCurrentConversation = sharedDraft.inCurrentConversation,
                rejected = sharedDraft.rejected,
                overLimit = sharedDraft.overLimit,
            )
            if (accepted) nav.reset()
            onSharedDraftOpened(accepted, draft)
        }
    }
    // Self-operation request submitted by consumption task or internal notification portal.
    suspend fun openSelfFile(file: com.hmx.assistant.self.SelfFileRequest) {
        if (!AttachFiles.openSent(context, file.conversationId, file.path)) {
            Toast.makeText(context, R.string.self_file_failed, Toast.LENGTH_SHORT).show()
        }
    }
    fun openSelfUrl(url: String, newTab: Boolean = false, show: Boolean = true) {
        nav.push(Route.Browser)
        val browser = UserBrowser.of(context)
        val error = if (newTab) browser.openInNewTab(url, select = show) else browser.open(url)
        error?.let { Toast.makeText(context, R.string.self_browser_failed, Toast.LENGTH_SHORT).show() }
    }
    fun openSelfLogin(host: String) {
        nav.push(Route.Browser)
        UserBrowser.of(context).openFavorite(com.hmx.assistant.browser.FavoriteSite(host, loggedIn = false))
            ?.let { Toast.makeText(context, R.string.self_browser_failed, Toast.LENGTH_SHORT).show() }
    }
    // The web links in Settings, About, and Description are all entered into the built-in browser; if you open them in this way, you will be returned to the original page.
    var browserReturn by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val open: (String) -> Boolean = { url -> browserReturn = true; openSelfUrl(url, newTab = true); true }
        InAppLinks.open = open
        onDispose { if (InAppLinks.open === open) InAppLinks.open = null }
    }
    val selfRequest by app.selfUi.request.collectAsState()
    LaunchedEffect(selfRequest?.id) {
        val r = selfRequest ?: return@LaunchedEffect
        when {
            r.url != null -> openSelfUrl(r.url, r.newTab, r.show)
            r.loginHost != null -> openSelfLogin(r.loginHost)
            r.file != null -> openSelfFile(r.file)
            r.screen != null -> nav.push(r.screen.route())
        }
        app.selfUi.consumed(r.id)
    }
    val release = remember { Build.VERSION.RELEASE }
    // Click "Look" on the result card: open skill segmentation
    val memoryRuntime = remember { MemoryRuntime.of(context) }
    val phoneSetup = remember { PhoneServices.of(context).setupPrompt }
    val openMemory by memoryRuntime.openRequest.collectAsState()
    LaunchedEffect(openMemory) { if (openMemory != null) nav.push(Route.Memory) }
    LaunchedEffect(openTeach) {
        if (openTeach) {
            nav.push(Route.Teach)
            onTeachOpened()
        }
    }
    // Open for the first time: Welcome → Configure model → Mobile operation; if you have configured the model, skip the first two steps; if the mobile operation is ready or have seen the guide, skip the last step
    val onboardingState = remember { OnboardingState(context) }
    fun onboardingInputs() = Onboarding.Inputs(
        hasMainModel = store.roles.value.hasMain,
        modelSetupDone = onboardingState.modelSetupDone(),
        phoneNeeded = status.builtinShell != BuiltinShellStatus.Running && status.sdkInt >= Prerequisites.MIN_SDK,
        phoneGuideSeen = phoneSetup.guideSeen(),
    )
    fun goOnboarding(step: OnboardingStep?) {
        onboarding = step
        when (step) {
            // Every step of getting started is placed directly above the dialogue page. When you are done, return to the dialogue page.
            OnboardingStep.Welcome -> nav.show(Route.Welcome)
            OnboardingStep.Model -> nav.show(Route.ModelSetup)
            OnboardingStep.Phone -> { setupRepair = false; nav.show(Route.PhoneSetup) }
            null -> nav.reset()
        }
    }
    LaunchedEffect(Unit) {
        if (onboarding == null && requestedConversation == null && nav.current != Route.Personal) {
            Onboarding.start(onboardingInputs())?.let(::goOnboarding)
        }
    }
    // Hands-free "Hey MAX": a microphone foreground service can only be created while MAX is visible,
    // so this visible start re-arms it after a process restart. It also re-arms after the user comes
    // back from system settings: granting the microphone or notifications there must take effect
    // without a restart or a switch toggle. It does nothing when the switch is off.
    val appVisible by app.foreground.visible.collectAsState()
    LaunchedEffect(appVisible) {
        if (appVisible) com.hmx.assistant.voice.wake.WakeListenService.sync(context.applicationContext)
    }
    val phoneSetupNeed by phoneSetup.needed.collectAsState()
    // When the page has its own return processing (subpages and sidebars in the settings page), they are connected first; here we just return to the previous page.
    BackHandler(enabled = nav.canGoBack) { nav.back() }
    val back: () -> Unit = { nav.back() }
    // When each page leaves the combination tree, the list position and input content are retained: the pages still in the return stack are restored as they were returned, the pages that are popped out of the stack are lost, and the next time they come in, they start from the beginning;
    // The conversation page and personal assistant are the root pages that can be switched back and forth, and they remain
    val screenStates = rememberPageStates(keep = { it == Route.Chat.name || it == Route.Personal.name })
    val sidebarPage = nav.current in setOf(Route.Chat, Route.Personal, Route.Plans, Route.Memory, Route.Browser)
    // When the call page is not at the top, the top one is "In call · Return to call"; the following pages start below it
    val liveCall = voiceCall.liveCall()
    val callBar = liveCall != null && nav.current != Route.VoiceCall
    Column(Modifier.fillMaxSize()) {
    if (callBar && liveCall != null) VoiceCallBar(liveCall) { nav.bringToTop(Route.VoiceCall) }
    Box(Modifier.weight(1f).fillMaxWidth().then(if (callBar) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) {
    AdaptiveWindow(navigation = sidebarPage) {
        val page: @Composable (() -> Unit) -> Unit = { openDrawer ->
    // Global page change sets sliding push transition; always use route within the page and do not use nav.current: During the transition animation, the old page is still rendering, and the face will change instantly when reading the real-time status
    NavSlide(nav.stack, depth = { it.size }, states = screenStates, pageKey = { it.last().name }) { stack ->
    val route = stack.last()
    when (route) {
        Route.PhoneSetup -> PhoneSetupScreen(status, setupRepair, onFix, onboarding = onboarding == OnboardingStep.Phone) {
            phoneSetup.markGuideSeen()
            if (onboarding == OnboardingStep.Phone) goOnboarding(null) else nav.back()
        }
        Route.Welcome -> WelcomeScreen { goOnboarding(OnboardingStep.Model) }
        Route.ModelSetup -> {
            val inOnboarding = onboarding == OnboardingStep.Model
            ModelSetupScreen(
                store, onboarding = inOnboarding,
                onBack = { if (inOnboarding) goOnboarding(OnboardingStep.Welcome) else nav.back() },
                onDone = {
                    if (inOnboarding) {
                        onboardingState.markModelSetupDone()
                        goOnboarding(Onboarding.next(OnboardingStep.Model, onboardingInputs()))
                    } else nav.back()
                },
            )
        }
        Route.Chat, Route.Personal -> {
            // The conversation page is visible again (returning to the front desk, coming back from other pages): make up for rounds saved elsewhere, and pick up tasks started elsewhere.
            LifecycleStartEffect(Unit) {
                app.chat.refresh()
                onStopOrDispose {}
            }
            // When the chat page is visible, the front desk reports that it is in the conversation; when you leave or retreat to the background, you return the notification (notification)
            LifecycleStartEffect(route) {
                app.chat.pageShown(route == Route.Chat)
                onStopOrDispose { app.chat.pageShown(false) }
            }
            Box(Modifier.fillMaxSize()) {
                    val readyRelease = readyUpdate?.takeIf { autoUpdate && it.apkUrl == updateState.update?.apkUrl }
                    val updateBackdrop = if (readyRelease != null) rememberGlassBackdrop() else null
                    Box(Modifier.fillMaxSize().glassSource(updateBackdrop)) {
                        if (route == Route.Personal) PersonalAgentScreen(
                            runtime = app.personal,
                            voice = app.voice,
                            onOpenDrawer = openDrawer,
                            onOpenTask = { id -> app.chat.openPersonalTask(id); nav.reset() },
                            memoryRuntime = memoryRuntime,
                            onModels = { nav.push(Route.Models) },
                            onPickSpeech = { nav.push(Route.SpeechModel) },
                            onOpenVoicePacks = { nav.push(Route.VoicePacks) },
                        ) else ChatScreen(
                            vm = app.chat,
                            check = check,
                            frames = app.taskState.frames,
                            webOpen = app.tasks.webScreenOpen,
                            pipInput = app.taskState.pipInput,
                            screens = remember(app) { app.taskState.screenConversations(app.appScope) },
                            pipSoundOn = app.taskState.pipSoundOn,
                            pipOperateEnabled = FeatureFlags.get(context).pipOperate(),
                            reduceMotion = MaxTheme.reduceMotion,
                            onOpenDrawer = openDrawer,
                            openSettings = { nav.push(Route.Settings) },
                            openUsage = { nav.push(Route.Usage) },
                            onOpenBrowser = { nav.push(Route.Browser) },
                            openRun = { runId = it; nav.push(Route.Run) },
                            phoneSetupNeed = (if (status.builtinShell != BuiltinShellStatus.Running) phoneSetupNeed else null),
                            openPhoneSetup = { onFix(Fix.OpenPhoneSetup) },
                            voice = app.voice,
                            openSpeechModel = { nav.push(Route.SpeechModel) },
                            openVoicePacks = { nav.push(Route.VoicePacks) },
                            onOpenTeach = { hint ->
                                app.teach.prefill(hint)
                                nav.push(Route.Teach)
                            },
                            // Permanent entrance: When no credentials are provided/the protocol is incompatible, the access control page is entered (instruction + go to configuration) and does not disappear silently.
                            onVoiceCall = { localVoiceCall++ },
                            openDeskRun = { id, phase ->
                                voiceCallScope.launch {
                                    val live = app.taskState.runs.value.firstOrNull { it.conversationId == id }?.runId?.value
                                    val run = withContext(Dispatchers.IO) {
                                        com.hmx.assistant.voicecall.VoiceCallTaskLink.runFor(phase, live) { ConversationStore.shared(context).turns(id) }
                                    }
                                    if (run == null) app.chat.openConversation(id) else { runId = run; nav.push(Route.Run) }
                                }
                            },
                            openCallSettings = { nav.push(Route.CallMode) },
                        )
                    }
                    var installUpdate by remember { mutableStateOf<ReleaseInfo?>(null) }
                    readyRelease?.let { release ->
                        UpdateReadyCapsule(
                            release,
                            onInstall = {
                                installUpdate = release
                                app.automaticUpdates.dismiss(release)
                            },
                            onTimeout = { app.automaticUpdates.dismiss(release) },
                            onDisable = { app.automaticUpdates.setEnabled(false) },
                            backdrop = updateBackdrop,
                            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 54.dp),
                        )
                    }
                    installUpdate?.let { release ->
                        UpdateSheet(release, BuildConfig.VERSION_NAME, BuildConfig.BETA,
                            onOpenUrl = { openInBrowser(context, it) }, onDismiss = { installUpdate = null })
                    }
                }
        }
        Route.Settings -> {
            val autonomous by app.approvals.autonomous.collectAsState()
            // Simple list for setting: light gray page, pure white grouping, icons without bottom block
            com.hmx.assistant.ui.components.PlainListTheme { SettingsScreen(store, status, release, onFix, onBack = back, onOpenMemory = { nav.push(Route.Memory) },
                onOpenModels = { nav.push(Route.Models) },
                onOpenBrowser = { nav.push(Route.Browser) },
                onOpenFiles = { filesFromDrawer = false; filesConversation = app.chat.ui.value.conversationId; nav.push(Route.Files) },
                onOpenPersonal = { nav.show(Route.Personal) },
                onOpenPlans = { nav.push(Route.Plans) },
                onOpenPersonas = if (personasOn) ({ nav.push(Route.Persona) }) else null,
                autonomous = autonomous, onAutonomous = app.approvalControl::setAutonomous,
                updateVersion = updateState.update?.version, onOpenAbout = { nav.push(Route.About) },
                onOpenVoiceCatalog = { nav.push(Route.VoiceServices) },
                mcpServers = app.mcpServers,
                openPhoneOps = openPhoneOps, onPhoneOpsOpened = { openPhoneOps = false },
                openPause = openPause, onPauseOpened = { openPause = false },
                onOpenModelRoute = { route ->
                    nav.push(when (route) {
                        SettingsModelRoute.Usage -> Route.Usage
                        SettingsModelRoute.Speech -> Route.SpeechModel
                        SettingsModelRoute.Voice -> Route.VoiceModel
                        SettingsModelRoute.CallMode -> Route.CallMode
                        SettingsModelRoute.VoiceServices -> Route.VoiceServices
                        SettingsModelRoute.Image -> Route.ImageModel
                        SettingsModelRoute.Video -> Route.VideoModel
                    })
                }) }
        }
        // The independent page clicked in the settings also uses a simple list style.
        Route.Models -> com.hmx.assistant.ui.components.PlainListTheme { ModelsScreen(store, onBack = back, onOpenSpeech = { nav.push(Route.SpeechModel) }, onOpenVoice = { nav.push(Route.VoiceModel) }, onOpenImage = { nav.push(Route.ImageModel) }, onOpenVideo = { nav.push(Route.VideoModel) }, onOpenUsage = { nav.push(Route.Usage) }, onOpenVoiceCatalog = { nav.push(Route.VoiceServices) }, onOpenCallMode = { nav.push(Route.CallMode) }) }
        Route.VoiceModel -> com.hmx.assistant.ui.components.PlainListTheme { VoiceModelScreen(store, onBack = back, onOpenServices = { nav.push(Route.VoiceServices) }) }
        Route.VoiceCall -> VoiceCallScreen(voiceCall, onGone = { nav.leave(Route.VoiceCall) })
        Route.CallMode -> com.hmx.assistant.ui.components.PlainListTheme { CallModeScreen(onBack = back, onOpenStt = { nav.push(Route.SpeechModel) }, onOpenThink = { nav.push(Route.CallThink) }, onOpenTts = { nav.push(Route.VoiceModel) }, onOpenRealtime = { nav.push(Route.RealtimeVoice) }) }
        Route.CallThink -> com.hmx.assistant.ui.components.PlainListTheme { com.hmx.assistant.calls.ui.CallThinkScreen(store, onBack = back, onOpenModels = { nav.push(Route.Models) }) }
        Route.RealtimeVoice -> com.hmx.assistant.ui.components.PlainListTheme { RealtimeVoiceScreen(store, onBack = back, onOpenCalls = { nav.push(Route.Calls) }, onOpenServices = { nav.push(Route.VoiceServices) }) }
        Route.VoiceServices -> com.hmx.assistant.ui.components.PlainListTheme { VoiceServicesScreen(store, onBack = back, onOpenCustom = { nav.push(Route.VoiceCatalog) }) }
        Route.VoiceCatalog -> com.hmx.assistant.ui.components.PlainListTheme { VoiceCatalogScreen(com.hmx.assistant.voice.model.VoiceModelEnvironment.get(context), onBack = back) }
        Route.ImageModel -> com.hmx.assistant.ui.components.PlainListTheme { ImageModelScreen(store, onBack = back) }
        Route.VideoModel -> com.hmx.assistant.ui.components.PlainListTheme { VideoModelScreen(store, onBack = back) }
        Route.Persona -> com.hmx.assistant.ui.components.PlainListTheme { if (personasOn) PersonaScreen(app.personas, onBack = back) else LaunchedEffect(Unit) { nav.back() } }
        Route.Usage -> com.hmx.assistant.ui.components.PlainListTheme { UsageScreen(app.usage, store, onBack = back) }
        Route.SpeechModel -> com.hmx.assistant.ui.components.PlainListTheme { SpeechModelScreen(store, onBack = back, onOpenServices = { nav.push(Route.VoiceServices) }, onOpenVoicePacks = { nav.push(Route.VoicePacks) }) }
        Route.VoicePacks -> com.hmx.assistant.ui.components.PlainListTheme { com.hmx.assistant.voice.ui.VoicePacksScreen(onBack = back) }
        Route.About -> com.hmx.assistant.ui.components.PlainListTheme { AboutScreen(
            versionName = BuildConfig.VERSION_NAME, build = BuildConfig.GIT_HASH, beta = BuildConfig.BETA,
            update = updateState,
            issueUrl = remember {
                MaxLinks.issueUrl(
                    MaxLinks.Device(
                        Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT,
                        BuildConfig.VERSION_NAME, BuildConfig.GIT_HASH,
                    ),
                )
            },
            onCheck = app.updates::checkInBackground,
            autoUpdate = autoUpdate,
            onAutoUpdate = app.automaticUpdates::setEnabled,
            mirrorEnabled = mirrorEnabled,
            mirrorCount = mirrors.size,
            onMirrorEnabled = { on ->
                mirrorScope.launch {
                    val error = withContext(Dispatchers.IO) { app.updateMirrors.setEnabled(on) }
                    if (error != null) Toast.makeText(context, R.string.about_mirrors_save_failed, Toast.LENGTH_SHORT).show()
                }
            },
            onOpenMirrors = { nav.push(Route.UpdateMirrors) },
            onOpenUrl = { openInBrowser(context, it) },
            onSaveQr = { QrImage.saveToPictures(context) },
            onOpenLicense = { nav.push(Route.License) },
            onBack = back,
            diagnostics = {
                Diagnostics.render(DiagnosticsCollector.collect(context, status))
            },
        ) }
        Route.UpdateMirrors -> com.hmx.assistant.ui.components.PlainListTheme { UpdateMirrorsScreen(app.updateMirrors, onBack = back) }
        Route.License -> com.hmx.assistant.ui.components.PlainListTheme { LicensesScreen(onBack = back) }
        Route.Browser -> com.hmx.assistant.ui.components.PlainListTheme { BrowserScreen(remember { UserBrowser.of(context) }, onBack = { browserReturn = false; back() }, returnOnClose = browserReturn) }
        Route.Files -> com.hmx.assistant.ui.components.PlainListTheme { FileLibraryScreen(app.chat, filesConversation, filesFromDrawer, onBack = back, onAdded = { id ->
            app.chat.openConversation(id)
            val opened = app.chat.ui.value.conversationId == id
            if (opened) nav.reset()
            opened
        }, onOpenSource = { id, target ->
            app.chat.openConversationAt(id, target)
            val opened = app.chat.ui.value.conversationId == id
            if (opened) nav.reset()
            opened
        }) }
        Route.Memory -> com.hmx.assistant.ui.components.PlainListTheme {
            val registry = remember { WebSites.registry(context) }
            val sites by registry.entries.collectAsState()
            val webSites = WebSitesState(
                sites = sites,
                onOpenLogin = { WebHandover.showLogin(context, it) },
                onLogout = { WebSites.login(context).logout(it) },
                onLogoutAll = { WebSites.logoutAll(context) },
            )
            val routeStore = remember { FileRouteStore.shared(context) }
            var routeCount by remember { mutableStateOf<Int?>(null) }
            // The first time you retrieve the memory, you need to read the disk and decrypt it, and put it in the background thread; the coroutine of the page follows this screen.
            val vmScope = rememberCoroutineScope()
            LaunchedEffect(Unit) { routeCount = withContext(Dispatchers.IO) { runCatching { routeStore.count() }.getOrNull() } }
            val vm by produceState<MemoryViewModel?>(null) {
                value = withContext(Dispatchers.IO) {
                    val bundled = GuideCatalog.loadBundled()
                    MemoryViewModel(
                        memoryRuntime.store(), memoryRuntime.settings(), memoryRuntime.skills(),
                        vmScope, memoryRuntime.file().brokenNotice,
                        wipe = { memoryRuntime.scope.launch(Dispatchers.IO) { memoryRuntime.wipeAll() } },
                        onForgotten = { id -> memoryRuntime.scope.launch(Dispatchers.IO) { memoryRuntime.stripMemory(setOf(id)) } },
                        runnableScripts = bundled.runnableScripts(),
                        appDrafts = memoryRuntime.appKnowledge(),
                        builtinSkillNames = bundled.items.map { it.name }.toSet(),
                        onSkillRetired = { app.teach.forget(it) },
                    )
                }
            }
            vm?.let { m ->
                // Enter from "Look" on the result card: look directly at the skill segment
                LaunchedEffect(m) {
                    val open = memoryRuntime.openRequest.value
                    if (open != null) m.select(if (open.draftId != null) Segment.Pending else Segment.Skills)
                }
                MemoryDataScreen(
                    m, webSites, routeCount,
                    onClearRoutes = {
                        vmScope.launch { routeCount = withContext(Dispatchers.IO) { routeStore.clear(); routeStore.count() } }
                    },
                    onBack = { memoryRuntime.requestOpen(null); nav.back() },
                )
            }
        }
        Route.Run -> {
            val id = runId
            val vm = remember(id) { id?.let { RunTimelineViewModel(
                    RunStore(context), it, resolveMemory = app.chat::usedMemoryTexts,
                    alive = { run -> app.taskState.runs.value.any { r -> r.runId.value == run } },
                ) } }
            if (vm != null) RunTimelineScreen(vm, back) else LaunchedEffect(Unit) { nav.back() }
        }
        Route.Report, Route.Playback -> {
            val id = reportRunId
            val vm = remember(id) { id?.let { TaskReportViewModel(RunStore(context), it) } }
            if (vm == null) LaunchedEffect(Unit) { nav.back() }
            else if (route == Route.Report) TaskReportScreen(vm, back,
                onReplay = { playbackScreenshotId = it; nav.push(Route.Playback) },
                onTimeline = { runId = id; nav.push(Route.Run) })
            else TaskPlaybackScreen(vm, playbackScreenshotId, back)
        }
        Route.Source -> {
            val vm = remember(sourceRunId, sourceLegacyText) {
                SourceViewModel(RunStore(context), sourceRunId, sourceLegacyText) { ConfirmationNotifier.appLabel(context, it) }
            }
            SourceScreen(vm, back)
        }
        Route.Plans -> com.hmx.assistant.ui.components.PlainListTheme { PlansScreen(context, onBack = back, onOpenConversation = {
            app.chat.openConversation(it)
            nav.reset()
        }) }
        Route.Teach -> TeachScreen(
            app.teach,
            onBack = { nav.back() },
        )
        Route.Screens -> ScreensScreen(app.taskState, onBack = back, onOpenConversation = {
            app.chat.openConversation(it)
            nav.reset()
        })
        Route.Calls -> CallSettingsScreen(app.calls, onBack = back, initialHistoryCallId = focusedCallHistoryId,
            openStandbyChecklist = requestedCallStandby, onStandbyChecklistOpened = onCallStandbyOpened,
            onOpenVoiceCatalog = { nav.push(Route.VoiceServices) })
    }
    }
        }
        val permanent = LocalAdaptiveLayout.current.hasNavigation
        if (nav.current == Route.Chat || nav.current == Route.Personal || (permanent && sidebarPage)) {
            fun openFromSidebar(route: Route) {
                if (permanent && nav.current != Route.Chat && nav.current != Route.Personal) nav.reset()
                nav.pushFromDrawer(route)
            }
            ChatWithDrawer(
                vm = app.chat,
                check = check,
                reduceMotion = MaxTheme.reduceMotion,
                conversations = { ConversationStore.shared(context).list(includeArchived = true) },
                conversationChanges = ConversationStore.shared(context).changes,
                conversationTitle = { ConversationStore.shared(context).title(it) },
                search = ConversationStore.shared(context).search,
                onSettings = { openFromSidebar(Route.Settings) },
                onScreens = { openFromSidebar(Route.Screens) },
                onAbout = { openFromSidebar(Route.About) },
                updateAvailable = AboutCopy.drawerDot(updateState),
                reopen = nav.reopenDrawer,
                onReopened = nav::drawerReopened,
                onRegularChat = nav::reset,
                resetKey = nav.resetSerial,
                onPersonal = { nav.show(Route.Personal) },
                onPlans = { openFromSidebar(Route.Plans) },
                onMemory = { openFromSidebar(Route.Memory) },
                onBrowser = { openFromSidebar(Route.Browser) },
                onTeach = { app.teach.prefill(""); openFromSidebar(Route.Teach) },
                onCalls = { openFromSidebar(Route.Calls) },
                frames = if (nav.current == Route.Chat) app.taskState.frames else null,
                operationRun = app.taskState::run,
                chatActive = nav.current == Route.Chat || nav.current == Route.Personal,
                content = page,
            )
        } else page({})
    }
    }
    }

    // The host of the call is outside the navigation: the call page is a page in the page stack. If you leave it, the call will continue (the service is kept alive), and you can go back at any time.
    VoiceCallHost(voiceCall, voiceCallSignal + localVoiceCall, showPage = { nav.bringToTop(Route.VoiceCall) }, hidePage = { nav.leave(Route.VoiceCall) }, onGoConfigure = { gate ->
        // Standard calls lack listening and speaking models, go to "Call Mode"; real-time calls lack credentials, go to the voice settings on the phone page
        nav.push(if (gate == com.hmx.assistant.voicecall.ui.VoiceCallGateStage.NeedListenSpeak) Route.CallMode else Route.Calls)
    })

    var showLanguagePrompt by rememberSaveable { mutableStateOf(!AppLanguage.hasPrompted(context)) }
    if (showLanguagePrompt && onboarding == null) {
        LanguagePromptDialog(
            initial = AppLanguage.current(context),
            onConfirm = { lang ->
                showLanguagePrompt = false
                AppLanguage.markPrompted(context)
                AppLanguage.set(context, lang)
            },
            onDismiss = {
                showLanguagePrompt = false
                AppLanguage.markPrompted(context)
            },
        )
    }
}

/** MAX top-level pages that can be opened by own tools; only these pages are given, and permissions/root/ are not given to the developer subpages. */
private fun com.hmx.assistant.core.self.SelfScreen.route(): Route = when (this) {
    com.hmx.assistant.core.self.SelfScreen.Chat -> Route.Chat
    com.hmx.assistant.core.self.SelfScreen.Settings -> Route.Settings
    com.hmx.assistant.core.self.SelfScreen.Memory -> Route.Memory
    com.hmx.assistant.core.self.SelfScreen.Plans -> Route.Plans
    com.hmx.assistant.core.self.SelfScreen.Browser -> Route.Browser
    com.hmx.assistant.core.self.SelfScreen.Models -> Route.Models
    com.hmx.assistant.core.self.SelfScreen.Usage -> Route.Usage
    com.hmx.assistant.core.self.SelfScreen.Screens -> Route.Screens
    com.hmx.assistant.core.self.SelfScreen.About -> Route.About
}
