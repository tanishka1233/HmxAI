package com.hmx.assistant.settings.ui

import android.Manifest
import android.app.ActivityManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.hmx.assistant.BuildConfig
import com.hmx.assistant.R
import com.hmx.assistant.cap.phone.a11y.ScreenAccessibility
import com.hmx.assistant.cap.sandbox.SandboxState
import com.hmx.assistant.cap.web.WebProxy
import com.hmx.assistant.capsule.CapsuleMode
import com.hmx.assistant.capsule.CapsuleSetup
import com.hmx.assistant.core.agent.SpeedFlags
import com.hmx.assistant.core.cap.sandbox.SandboxStatus
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.core.device.shell.BuiltinShellStatus
import com.hmx.assistant.i18n.AppLanguage
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.i18n.trPlural
import com.hmx.assistant.record.RunStore
import com.hmx.assistant.settings.AccessibilityState
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.settings.NetProxyStore
import com.hmx.assistant.settings.Prerequisites
import com.hmx.assistant.settings.Problem
import com.hmx.assistant.settings.ProviderConnection
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.SystemStatus
import com.hmx.assistant.settings.WebSearchConfig
import com.hmx.assistant.settings.WebSearchSettings
import com.hmx.assistant.settings.configFor
import com.hmx.assistant.settings.notificationOverview
import com.hmx.assistant.settings.setVisionGroundingVerified
import com.hmx.assistant.task.ParallelCapability
import com.hmx.assistant.ui.components.ButtonKind
import com.hmx.assistant.ui.components.ButtonSize
import com.hmx.assistant.ui.components.FocusTargetHost
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.GroupLabel
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.components.LocalFocusTarget
import com.hmx.assistant.ui.components.MaxButton
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.components.MaxSwitch
import com.hmx.assistant.ui.components.PageScaffold
import com.hmx.assistant.ui.components.PageScrolls
import com.hmx.assistant.ui.components.PillTone
import com.hmx.assistant.ui.components.RowChevron
import com.hmx.assistant.ui.components.RowValue
import com.hmx.assistant.ui.components.ValueTone
import com.hmx.assistant.ui.components.StateCard
import com.hmx.assistant.ui.components.StatusPill
import com.hmx.assistant.ui.components.TileTone
import com.hmx.assistant.ui.components.focusHighlightTarget
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.wechat.WechatConnectionState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.hmx.assistant.about.ui.AboutCopy
import com.hmx.assistant.about.ui.TrailingValue
import com.hmx.assistant.backup.ui.BackupScreen
import com.hmx.assistant.calls.ui.CallSettingsScreen
import com.hmx.assistant.capsule.ui.CapsuleScreen
import com.hmx.assistant.capsule.ui.CapsuleSettingsCopy
import com.hmx.assistant.chat.ui.AutoArchiveDialog
import com.hmx.assistant.files.ui.DeviceDirectoriesScreen
import com.hmx.assistant.mcp.ui.McpScreen
import com.hmx.assistant.mcp.ui.McpServersScreen
import com.hmx.assistant.memory.ui.Link
import com.hmx.assistant.plugin.ui.PluginsScreen
import com.hmx.assistant.selfcheck.ui.SelfCheckScreen
import com.hmx.assistant.settings.ui.models.edit
import com.hmx.assistant.settings.ui.models.refresh
import com.hmx.assistant.task.ui.RecommendedTasksScreen
import com.hmx.assistant.task.ui.RunStatsScreen
import com.hmx.assistant.task.ui.SavedChecklistsScreen
import com.hmx.assistant.ui.openInBrowser
import com.hmx.assistant.wechat.ui.WechatEntryStatus
import com.hmx.assistant.wechat.ui.WechatSettingsScreen
import com.hmx.assistant.workflow.ui.WorkflowsScreen

private const val SHIZUKU_SETUP_GUIDE_URL = "https://shizuku.rikka.app/guide/setup/"

/**
 * Settings page: General status card + Common / My data / Others. Advanced and other only add one layer, and each sub-page returns to the original page.
 * The model page is handed over to [onOpenModels], the memory and data is handed over to [onOpenMemory], and the about page is handed over to Activity from [onOpenAbout].
 * The repair actions are handed over by [onFix] to Activity (request permissions, jump to system settings).
 */
@Composable
fun SettingsScreen(
    store: ProviderStore,
    status: SystemStatus,
    androidRelease: String,
    onFix: (Fix) -> Unit,
    onBack: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenMemory: (() -> Unit)? = null,
    onOpenBrowser: () -> Unit = {},
    onOpenFiles: () -> Unit = {},
    onOpenPersonal: () -> Unit = {},
    onOpenPlans: () -> Unit = {},
    /** "Autonomous mode" in task running: current value and how to change it. */
    autonomous: Boolean = false,
    onAutonomous: (Boolean) -> Unit = {},
    /** The new version number found; when it is found, the "About MAX" line reads "x can be updated" with a red dot. */
    updateVersion: String? = null,
    onOpenAbout: () -> Unit = {},
    /** After the call settings are migrated, open the unified voice model directory. */
    onOpenVoiceCatalog: () -> Unit = {},
    /** External MCP server Settings(outbound); Does not display the entry when empty. */
    mcpServers: com.hmx.assistant.settings.McpServerStore? = null,
    /** Personality settings; do not display the entrance when empty. */
    onOpenPersonas: (() -> Unit)? = null,
    openPhoneOps: Boolean = false,
    onPhoneOpsOpened: () -> Unit = {},
    /** "Go to the pause page" elsewhere (such as the prompt that the assistant has been paused) directly opens the "pause MAX" page. */
    openPause: Boolean = false,
    onPauseOpened: () -> Unit = {},
    /** The subpages under the model (usage, voice input, reading aloud, call methods, voice services, picture/video models) are opened by the Activity route. */
    onOpenModelRoute: ((SettingsModelRoute) -> Unit)? = null,
) {
    val configs by store.configs.collectAsState()
    val roles by store.roles.collectAsState()
    val groups by store.groups.collectAsState()
    // "View image positioning verified" in the developer options follows the image model (when using the main model to view images, it is the configuration of the main model)
    val visionConfig = remember(configs, roles) { store.configFor(ModelRole.Vision) }
    var page by rememberSaveable { mutableStateOf(
        when {
            openPhoneOps -> SettingsPage.PhoneOps
            openPause -> SettingsPage.Pause
            else -> SettingsPage.Home
        },
    ) }
    // When entering a sub-page, the current page leaves the group, and the scroll position it has recorded is lost; there are several pages that can be entered into sub-pages, and the pages that can be entered are recorded here, and then return to the previous position.
    val pageScrolls = rememberSaveable(saver = PageScrolls.Saver) { PageScrolls() }
    val focusHost = remember { FocusTargetHost() }
    var explaining by remember { mutableStateOf<Problem?>(null) }
    // "Completely exit" first question: tasks, capsules and notifications will all stop
    var confirmingQuit by remember { mutableStateOf(false) }

    LaunchedEffect(openPhoneOps) {
        if (openPhoneOps) {
            focusHost.clear()
            page = SettingsPage.PhoneOps
            onPhoneOpsOpened()
        }
    }
    LaunchedEffect(openPause) {
        if (openPause) {
            focusHost.clear()
            page = SettingsPage.Pause
            onPauseOpened()
        }
    }

    fun fix(f: Fix) = when (f) {
        Fix.AddModel -> onOpenModels()
        Fix.OpenPhoneOps -> { focusHost.clear(); page = SettingsPage.PhoneOps }
        Fix.OpenPause -> { focusHost.clear(); page = SettingsPage.Pause }
        else -> onFix(f)
    }
    val onProblem: (Problem) -> Unit = { p -> StatusCopy.directFix(p)?.let(::fix) ?: run { explaining = p } }

    val context = LocalContext.current
    val recommendedTasks = remember { (context.applicationContext as com.hmx.assistant.MaxApp).recommendedTasks }
    val savedChecklists = remember { (context.applicationContext as com.hmx.assistant.MaxApp).savedChecklists }
    val workflows = remember { (context.applicationContext as com.hmx.assistant.MaxApp).workflows }
    val shellManager = remember { com.hmx.assistant.cap.phone.PhoneServices.of(context).shellManager }
    val root = remember { shellManager.root }
    val rootState by root.state.collectAsState()
    LaunchedEffect(Unit) { root.refresh() }
    val wechat = remember { (context.applicationContext as com.hmx.assistant.MaxApp).wechat }
    val wechatState by wechat.state.collectAsState()
    val mikaPaused by com.hmx.assistant.settings.MaxPause.get(context).state.collectAsState()
    val flags = remember { FeatureFlags.get(context) }
    // What the listener is actually doing. The switch alone proves nothing: the microphone service
    // can be refused, the microphone can be busy, and while MAX is on screen it is intentionally off.
    val wakeState by com.hmx.assistant.voice.wake.WakeListenService.state.collectAsState()
    var wakeNotifyBlocked by remember {
        mutableStateOf(com.hmx.assistant.voice.wake.WakeListenService.notificationsBlocked(context))
    }
    // The wake-word service can only be started while MAX is visible; re-arm it here in case the
    // process was restarted since the switch was turned on.
    LaunchedEffect(Unit) {
        wakeNotifyBlocked = com.hmx.assistant.voice.wake.WakeListenService.notificationsBlocked(context)
        com.hmx.assistant.voice.wake.WakeListenService.sync(context)
    }
    // Without the microphone Android refuses the service, and without notifications it cannot show
    // the "MAX sun raha hai" sign. Ask for both when the switch is turned on, so the switch can never
    // promise something the system silently blocks.
    val wakePermissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        wakeNotifyBlocked = com.hmx.assistant.voice.wake.WakeListenService.notificationsBlocked(context)
        com.hmx.assistant.voice.wake.WakeListenService.sync(context)
    }
    var personalStart by remember { mutableStateOf(flags.personalStart()) }
    var splashSkip by remember { mutableStateOf(flags.splashSkip()) }
    var wakeOn by remember { mutableStateOf(flags.handsFreeWake()) }
    // The row shows its normal explanation unless these say otherwise: a model download is running,
    // or it could not be installed and hands-free stayed off.
    var wakeDownloading by remember { mutableStateOf(false) }
    var wakeFailure by remember { mutableStateOf<String?>(null) }
    var wakePercent by remember { mutableStateOf<Int?>(null) }
    var parallelMax by remember { mutableIntStateOf(flags.parallelMax()) }
    var keepScreenOn by remember { mutableStateOf(flags.keepScreenOn()) }
    val pocketPrefs = remember { context.getSharedPreferences(com.hmx.assistant.pocket.PocketGuardManager.PREFS, 0) }
    var pocketGuard by remember { mutableStateOf(pocketPrefs.getBoolean(com.hmx.assistant.pocket.PocketGuardManager.ENABLED, false)) }
    var pocketCompletionLock by remember { mutableStateOf(pocketPrefs.getBoolean(com.hmx.assistant.pocket.PocketGuardManager.LOCK_ON_COMPLETION, false)) }
    var showTaskCost by remember { mutableStateOf(flags.showTaskCost()) }
    var muteTarget by remember { mutableStateOf(flags.muteTarget()) }
    var operatingPace by remember { mutableStateOf(flags.operatingPace()) }
    var stepLimit by remember { mutableStateOf(flags.taskStepLimit()) }
    var triggerRunMinutes by remember { mutableStateOf(flags.triggerRunMinutes()) }
    var sandboxBudgetMinutes by remember { mutableStateOf(flags.sandboxBudgetMinutes()) }
    var attachmentMaxMb by remember { mutableStateOf(flags.attachmentMaxMb()) }
    var workspaceMaxGb by remember { mutableStateOf(flags.workspaceMaxGb()) }
    var tokenBudget by remember { mutableStateOf(flags.taskTokenBudget()) }
    var selfConfig by remember { mutableStateOf(flags.selfConfig()) }
    var selfOperate by remember { mutableStateOf(flags.selfOperate()) }
    var deviceFiles by remember { mutableStateOf(flags.deviceFiles()) }
    var pipOperate by remember { mutableStateOf(flags.pipOperate()) }
    var externalSchedule by remember { mutableStateOf(flags.externalSchedule()) }
    var autoArchiveDays by remember { mutableStateOf(flags.autoArchiveDays()) }
    var editingAutoArchive by remember { mutableStateOf(false) }
    val capsuleMode by remember(flags) { flags.capsuleModeChanges() }.collectAsState(flags.capsuleMode())
    var capsuleIdleOpacity by remember { mutableStateOf(flags.capsuleIdleOpacity()) }
    var capsuleCardScale by remember { mutableStateOf(flags.capsuleCardScale()) }
    // The interface will be rebuilt when you change the language. Just read it here every time you come in.
    val language = remember { AppLanguage.current(context) }
    var speed by remember { mutableStateOf(flags.speedFlags()) }
    val scope = rememberCoroutineScope()
    val sandboxStatus by remember { SandboxState.get(context) }.status.collectAsState()
    // Network proxy: only change it here; read settings to decrypt, see if the browser supports it and load WebView, all in the background
    val proxies = remember { NetProxyStore.get(context) }
    var proxy by remember { mutableStateOf<String?>(null) }
    var browserProxy by remember { mutableStateOf<WebProxy.Mode?>(null) }
    var editingProxy by remember { mutableStateOf(false) }
    LaunchedEffect(proxy) {
        if (proxy == null) proxy = withContext(Dispatchers.IO) { proxies.get() }
        browserProxy = withContext(Dispatchers.IO) { WebProxy.mode() }
    }
    val searchSettings = remember { WebSearchSettings.get(context) }
    var webSearch by remember { mutableStateOf<WebSearchConfig?>(null) }
    var editingSearch by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { webSearch = withContext(Dispatchers.IO) { searchSettings.get() } }
    val mcp = remember { (context.applicationContext as com.hmx.assistant.MaxApp).mcp }
    val mcpServerList = mcpServers?.servers?.collectAsState()?.value
    val mcpNetworkOn by mcp.settings.enabled.collectAsState()
    val mcpUsbOn by mcp.usb.enabled.collectAsState()
    val mcpOn = mcpNetworkOn || mcpUsbOn
    val pluginRegistry = remember { (context.applicationContext as com.hmx.assistant.MaxApp).plugins }
    val pluginRecords by pluginRegistry.plugins.collectAsState()
    // Number of tasks operating the mobile phone simultaneously (mobile phone seats): available in all versions; device capabilities are calculated as of this moment
    val parallel = ParallelSetting(
        parallelMax,
        ParallelCapability.detect(
            status.sdkInt, context.getSystemService(ActivityManager::class.java).isLowRamDevice, parallelMax,
        ),
    )
    // Developer options are only listed in the debug version and performance test version: the default values of each switch in the release version are determined based on the evaluation results.
    // Active abilities are not included: the entrance is on the settings homepage, which is available in every version, and is turned off by default.
    val showDeveloper = com.hmx.assistant.record.DetailedTraces.supportedBuild
    // The return button on the top bar and the system return key return to the previous level (see parent()). Do not write another copy in the sub-page; discard the unused positioning request when leaving.
    val back: () -> Unit = { focusHost.clear(); page = page.parent() }

    if (page != SettingsPage.Home) BackHandler { back() }

    // Set up search: The words in the search box are recorded here. Click into the sub-page from the results and come back; the capability conditions are consistent with the display conditions of each entrance below.
    var searchQuery by rememberSaveable { mutableStateOf("") }
    val searchAvailable = buildSet {
        if (status.sdkInt >= Prerequisites.MIN_SDK) add(SettingsRequirement.Recovery)
        if (sandboxStatus !is SandboxStatus.Unsupported) add(SettingsRequirement.Sandbox)
        if (mcpServers != null) add(SettingsRequirement.McpServers)
        if (rootState.suPresent) add(SettingsRequirement.Root)
        if (showDeveloper) add(SettingsRequirement.Developer)
        if (personalStart) add(SettingsRequirement.PersonalStart)
        if (onOpenPersonas != null) add(SettingsRequirement.Personas)
        if (onOpenMemory != null) add(SettingsRequirement.Memory)
        if (onOpenModelRoute != null) add(SettingsRequirement.ModelSubPages)
        if (status.sdkInt >= 36) add(SettingsRequirement.LiveTaskUpdates)
    }
    val openSearchResult: (SettingsDestination) -> Unit = { d ->
        // For each jump, the last unused positioning request is discarded first, and only new entries in the page are sent.
        focusHost.clear()
        when (d) {
            is SettingsDestination.Page -> {
                d.item?.let(focusHost::request)
                if (d.page == SettingsPage.Home) {
                    searchQuery = ""
                } else {
                    page = d.page
                }
            }
            SettingsDestination.Models -> onOpenModels()
            is SettingsDestination.ModelRoute -> onOpenModelRoute?.invoke(d.route)
            SettingsDestination.Plans -> onOpenPlans()
            SettingsDestination.Files -> onOpenFiles()
            SettingsDestination.Personal -> onOpenPersonal()
            SettingsDestination.Personas -> onOpenPersonas?.invoke()
            SettingsDestination.Memory -> onOpenMemory?.invoke()
            SettingsDestination.AutoArchive -> editingAutoArchive = true
            SettingsDestination.Proxy -> editingProxy = true
            SettingsDestination.WebSearch -> editingSearch = true
            SettingsDestination.Quit -> confirmingQuit = true
            SettingsDestination.About -> onOpenAbout()
        }
    }

    val visiblePage = when {
        !showDeveloper && (page == SettingsPage.Developer || page == SettingsPage.DeviceDirectories || page == SettingsPage.RunStats) -> SettingsPage.Home
        page == SettingsPage.Root && !rootState.suPresent -> SettingsPage.Advanced
        else -> page
    }
    CompositionLocalProvider(LocalFocusTarget provides focusHost) {
    when (visiblePage) {
        SettingsPage.Home -> SettingsContent(
            status = status, androidRelease = androidRelease,
            mainModel = roles.main?.let { id -> configs.firstOrNull { it.id == id } }?.let(ProviderConnection::displayName)
                ?: roles.mainGroup?.let { id -> groups.firstOrNull { it.id == id }?.name },
            onBack = onBack, onProblem = onProblem, onOpenModels = onOpenModels,
            onOpenPhoneOps = { page = SettingsPage.PhoneOps },
            onOpenCalls = { page = SettingsPage.Calls },
            wechatState = wechatState, wechatBound = wechat.store.account() != null,
            onOpenWechat = { page = SettingsPage.Wechat },
            onOpenProactive = { page = SettingsPage.Proactive },
            onOpenAppAccess = { page = SettingsPage.AppAccess },
            onOpenSmsLogin = { page = SettingsPage.SmsLogin },
            onOpenDuringWork = { page = SettingsPage.DuringWork },
            capsuleMode = capsuleMode, onOpenCapsule = { page = SettingsPage.Capsule },
            onOpenNotifications = { page = SettingsPage.Notifications },
            language = language, onOpenLanguage = { page = SettingsPage.Language },
            personalStart = personalStart,
            onPersonalStart = { flags.setPersonalStart(it); personalStart = it },
            splashSkip = splashSkip,
            onSplashSkip = { flags.setSplashSkip(it); splashSkip = it },
            wakeOn = wakeOn,
            wakeSub = when {
                wakeDownloading && wakePercent != null ->
                    stringResource(R.string.voice_pack_status_downloading_percent, wakePercent ?: 0)
                wakeDownloading -> stringResource(R.string.wake_settings_downloading)
                // The failure text is captured when it happens so an unsupported phone says so
                // instead of repeating "download it again" forever.
                wakeFailure != null -> wakeFailure
                // A hidden notification is a broken privacy promise, so this outranks the state.
                wakeOn && wakeNotifyBlocked -> stringResource(R.string.wake_state_notify_off)
                // Then the listener's own state: "listening" is a fact, not the switch position.
                wakeOn -> when (val state = wakeState) {
                    is com.hmx.assistant.voice.wake.WakeState.Failed ->
                        stringResource(R.string.wake_state_failed, state.reason)
                    com.hmx.assistant.voice.wake.WakeState.Listening -> stringResource(R.string.wake_state_listening)
                    com.hmx.assistant.voice.wake.WakeState.Paused -> stringResource(R.string.wake_state_paused)
                    com.hmx.assistant.voice.wake.WakeState.Waiting -> stringResource(R.string.wake_state_busy)
                    com.hmx.assistant.voice.wake.WakeState.Starting -> stringResource(R.string.wake_state_starting)
                    com.hmx.assistant.voice.wake.WakeState.Off -> stringResource(R.string.wake_state_off)
                }
                else -> null
            },
            onWake = { on ->
                if (!on) {
                    wakeFailure = null
                    flags.setHandsFreeWake(false)
                    wakeOn = false
                    com.hmx.assistant.voice.wake.WakeListenService.sync(context)
                } else {
                    wakeFailure = null
                    flags.setHandsFreeWake(true)
                    wakeOn = true
                    // The two permissions the feature cannot work without. Asking here is the only
                    // moment the system shows the dialogs without MAX appearing to nag.
                    val missing = buildList {
                        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            add(Manifest.permission.RECORD_AUDIO)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                    if (missing.isNotEmpty()) wakePermissions.launch(missing.toTypedArray())
                    // Turning the switch on is the user's consent to fetch the local model; it is
                    // only downloaded once, and the service starts as soon as it is ready.
                    scope.launch {
                        // Both the catalog lookup and the download touch disk: keep them off the main thread.
                        val installed = withContext(Dispatchers.IO) {
                            com.hmx.assistant.voice.wake.WakePack.installed(context) != null
                        }
                        val result = if (installed) {
                            com.hmx.assistant.voice.wake.WakeSetup.Result.Ready
                        } else {
                            wakeDownloading = true
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    com.hmx.assistant.voice.wake.WakeSetup.ensure(context) { wakePercent = it }
                                }
                            }.getOrDefault(com.hmx.assistant.voice.wake.WakeSetup.Result.Failed)
                        }
                        wakeDownloading = false
                        wakePercent = null
                        if (result == com.hmx.assistant.voice.wake.WakeSetup.Result.Ready) {
                            com.hmx.assistant.voice.wake.WakeListenService.sync(context)
                        } else {
                            // No model, so hands-free must not stay on: the switch goes back off
                            // and the row says why.
                            flags.setHandsFreeWake(false)
                            wakeOn = false
                            wakeFailure = when (result) {
                                com.hmx.assistant.voice.wake.WakeSetup.Result.Unsupported ->
                                    context.getString(R.string.install_unsupported)
                                is com.hmx.assistant.voice.wake.WakeSetup.Result.NoSpace -> context.getString(
                                    R.string.install_no_space,
                                    (result.needed / (1024 * 1024)).toInt(),
                                    (result.free / (1024 * 1024)).toInt(),
                                )
                                else -> context.getString(R.string.wake_model_missing)
                            }
                        }
                    }
                }
            },
            autoArchiveDays = autoArchiveDays,
            onOpenAutoArchive = { editingAutoArchive = true },
            onOpenMemory = onOpenMemory,
            onOpenBackup = { page = SettingsPage.Backup },
            onOpenPause = { page = SettingsPage.Pause },
            mikaPaused = mikaPaused,
            onOpenRecommendations = { page = SettingsPage.Recommendations },
            onOpenPersonas = onOpenPersonas,
            onOpenAdvanced = { page = SettingsPage.Advanced },
            onOpenBrowser = onOpenBrowser,
            onOpenFiles = onOpenFiles,
            onOpenPersonal = onOpenPersonal,
            onOpenPlans = onOpenPlans,
            versionName = BuildConfig.VERSION_NAME, updateVersion = updateVersion, onOpenAbout = onOpenAbout,
            searchQuery = searchQuery, onSearchQuery = { searchQuery = it },
            searchAvailable = searchAvailable, onOpenSearchResult = openSearchResult,
            scrollState = pageScrolls.of(SettingsPage.Home),
        )
        SettingsPage.Advanced -> AdvancedSettingsContent(
            proxy = proxy, proxyNote = proxy?.let { NetProxyCopy.subtitle(it, browserProxy) }, onOpenProxy = { editingProxy = true },
            webSearch = webSearch, onOpenWebSearch = { editingSearch = true },
            sandbox = sandboxStatus, onOpenSandbox = { page = SettingsPage.Sandbox },
            showOpenCode = sandboxStatus !is SandboxStatus.Unsupported, onOpenOpenCode = { page = SettingsPage.OpenCode },
            pluginsCount = pluginRecords.size, onOpenPlugins = { page = SettingsPage.Plugins },
            onOpenEnvVars = { page = SettingsPage.EnvVars },
            showRecovery = status.sdkInt >= Prerequisites.MIN_SDK, onOpenRecovery = { page = SettingsPage.Recovery },
            computerAccess = mcpOn, onOpenComputerAccess = { page = SettingsPage.ComputerAccess },
            mcpServersCount = mcpServerList?.size, onOpenMcpServers = { page = SettingsPage.McpServers },
            showRoot = rootState.suPresent, rootCommands = rootState.commands, onOpenRoot = { page = SettingsPage.Root },
            showDeveloper = showDeveloper, onOpenDeveloper = { page = SettingsPage.Developer },
            onBack = back,
            onQuit = { confirmingQuit = true },
            scrollState = pageScrolls.of(SettingsPage.Advanced),
        )
        SettingsPage.AppAccess -> AppAccessScreen(onBack = back)
        SettingsPage.SmsLogin -> SmsLoginSettingsScreen(onBack = back)
        SettingsPage.Wechat -> WechatSettingsScreen(wechat, onBack = back)
        SettingsPage.PhoneOps -> PhoneOpsScreen(
            status, androidRelease, onProblem,
            onRepair = { onFix(Fix.RepairPhoneHelper) }, onUnpair = { onFix(Fix.UnpairPhoneHelper) }, onBack = back,
            onSelectTransport = { shellManager.engine.selectTransport(it) },
            onGrantShizuku = {
                if (!shellManager.shizuku.openGrantPermissionOrApp(context)) {
                    openInBrowser(context, SHIZUKU_SETUP_GUIDE_URL)
                }
            },
            onOpenShizukuGuide = { openInBrowser(context, SHIZUKU_SETUP_GUIDE_URL) },
            onRefreshShizuku = { shellManager.refreshShizukuAsync() },
        )
        SettingsPage.Calls -> CallSettingsScreen((context.applicationContext as com.hmx.assistant.MaxApp).calls, onBack = back, onOpenVoiceCatalog = onOpenVoiceCatalog)
        SettingsPage.Notifications -> NotificationsScreen(status, onFix = ::fix, onBack = back)
        SettingsPage.DuringWork -> DuringWorkScreen(
            keepScreenOn, onKeepScreenOn = { flags.setKeepScreenOn(it); keepScreenOn = it },
            muteTarget, onMuteTarget = { flags.setMuteTarget(it); muteTarget = it },
            parallel, onParallelMax = { flags.setParallelMax(it); parallelMax = it }, onBack = back,
            autonomous = autonomous, onAutonomous = onAutonomous,
            operatingPace = operatingPace, onOperatingPace = { flags.setOperatingPace(it); operatingPace = it },
            stepLimit = stepLimit, onStepLimit = { flags.setTaskStepLimit(it); stepLimit = it },
            triggerRunMinutes = triggerRunMinutes, onTriggerRunMinutes = { flags.setTriggerRunMinutes(it); triggerRunMinutes = it },
            sandboxBudgetMinutes = sandboxBudgetMinutes, onSandboxBudgetMinutes = { flags.setSandboxBudgetMinutes(it); sandboxBudgetMinutes = it },
            attachmentMaxMb = attachmentMaxMb, onAttachmentMaxMb = { flags.setAttachmentMaxMb(it); attachmentMaxMb = it },
            workspaceMaxGb = workspaceMaxGb, onWorkspaceMaxGb = { flags.setWorkspaceMaxGb(it); workspaceMaxGb = it },
            tokenBudget = tokenBudget, onTokenBudget = { flags.setTaskTokenBudget(it); tokenBudget = it },
            showTaskCost = showTaskCost, onShowTaskCost = { flags.setShowTaskCost(it); showTaskCost = it },
            pocketGuard = pocketGuard, onPocketGuard = { pocketPrefs.edit().putBoolean(com.hmx.assistant.pocket.PocketGuardManager.ENABLED, it).apply(); pocketGuard = it },
            pocketCompletionLock = pocketCompletionLock, onPocketCompletionLock = { pocketPrefs.edit().putBoolean(com.hmx.assistant.pocket.PocketGuardManager.LOCK_ON_COMPLETION, it).apply(); pocketCompletionLock = it },
            selfConfig = selfConfig, onSelfConfig = { flags.setSelfConfig(it); selfConfig = it },
            selfOperate = selfOperate, onSelfOperate = { flags.setSelfOperate(it); selfOperate = it },
            pipOperate = pipOperate, onPipOperate = { flags.setPipOperate(it); pipOperate = it },
            externalSchedule = externalSchedule, onExternalSchedule = { flags.setExternalSchedule(it); externalSchedule = it },
            onOpenAppPace = { page = SettingsPage.AppPace },
            deviceAccess = (context.applicationContext as com.hmx.assistant.MaxApp).deviceAccess.settings,
            scrollState = pageScrolls.of(SettingsPage.DuringWork),
        )
        SettingsPage.AppPace -> AppPaceScreen(operatingPace, flags, onBack = back)
        SettingsPage.Language -> LanguageScreen(language, onLanguage = { AppLanguage.set(context, it) }, onBack = back)
        SettingsPage.Recommendations -> RecommendedTasksScreen(recommendedTasks, onBack = back,
            onOpenChecklists = { page = SettingsPage.Checklists },
            onOpenWorkflows = { page = SettingsPage.Workflows })
        SettingsPage.Checklists -> SavedChecklistsScreen(savedChecklists, onBack = back)
        SettingsPage.Workflows -> WorkflowsScreen(workflows, onBack = back)
        SettingsPage.Capsule -> CapsuleScreen(
            capsuleMode, onMode = {
                flags.setCapsuleMode(it)
                if (CapsuleSetup.needsAccessibility(it, ScreenAccessibility.instance.value != null)) onFix(Fix.OpenAccessibility)
            }, onBack = back,
            idleOpacity = capsuleIdleOpacity,
            onIdleOpacity = { flags.setCapsuleIdleOpacity(it); capsuleIdleOpacity = it },
            cardScale = capsuleCardScale,
            onCardScale = { flags.setCapsuleCardScale(it); capsuleCardScale = it },
        )
        SettingsPage.Plugins -> PluginsScreen(pluginRegistry, onBack = back)
        SettingsPage.EnvVars -> EnvVarSettingsScreen(remember { com.hmx.assistant.settings.EnvVarStore.get(context) }, onBack = back)
        SettingsPage.Sandbox -> SandboxScreen(onBack = back)
        SettingsPage.OpenCode -> OpenCodeScreen(onBack = back)
        SettingsPage.Recovery -> RecoveryScreen(
            onBack = back, onOpenSelfCheck = { page = SettingsPage.SelfCheck }, scrollState = pageScrolls.of(SettingsPage.Recovery),
        )
        SettingsPage.SelfCheck -> SelfCheckScreen(status, onBack = back)
        SettingsPage.ComputerAccess -> McpScreen(mcp, onBack = back)
        SettingsPage.McpServers -> mcpServers?.let { McpServersScreen(it, onBack = back) }
        SettingsPage.Root -> RootScreen(helperRow = status.sdkInt >= Prerequisites.MIN_SDK, onBack = back)
        SettingsPage.Developer -> DeveloperOptionsScreen(
            speed, onSpeed = { flags.setSpeed(it); speed = it }, onBack = back,
            deviceFiles = deviceFiles, onDeviceFiles = { flags.setDeviceFiles(it); deviceFiles = it },
            grounding = visionConfig?.let { GroundingSetting(it.model, it.capabilities.groundingVerified) },
            onGrounding = { verified -> scope.launch { withContext(Dispatchers.IO) { store.setVisionGroundingVerified(verified) } } },
            onOpenRunStats = { page = SettingsPage.RunStats },
            onDeviceDirectories = { page = SettingsPage.DeviceDirectories },
            scrollState = pageScrolls.of(SettingsPage.Developer),
        )
        SettingsPage.DeviceDirectories -> DeviceDirectoriesScreen(
            remember { com.hmx.assistant.settings.DeviceDirectoryStore.get(context) },
            remember { com.hmx.assistant.cap.phone.PhoneServices.of(context).hub },
            onBack = back,
        )
        SettingsPage.RunStats -> RunStatsScreen(remember { RunStore(context).metrics }, onBack = back)
        SettingsPage.Proactive -> com.hmx.assistant.proactive.ProactiveScreen(onBack = back)
        SettingsPage.Backup -> BackupScreen(onBack = back)
        SettingsPage.Pause -> PauseScreen(onBack = back, onFix = ::fix)
    }
    }

    if (editingProxy) NetProxyDialog(
        initial = proxy.orEmpty(),
        onDismiss = { editingProxy = false },
        onSave = { v ->
            scope.launch {
                withContext(Dispatchers.IO) { proxies.set(v) }
                proxy = v.trim()
                editingProxy = false
            }
        },
    )

    if (editingSearch) WebSearchDialog(
        initial = webSearch ?: WebSearchConfig(),
        onDismiss = { editingSearch = false },
        onSave = { config ->
            scope.launch {
                withContext(Dispatchers.IO) { searchSettings.set(config) }
                webSearch = searchSettings.get()
                editingSearch = false
            }
        },
    )

    explaining?.let { p ->
        val e = StatusCopy.explain(p, androidRelease)
        MaxDialog(
            onDismissRequest = { explaining = null },
            title = { Text(e.title) },
            text = {
                Column {
                    Text(e.body)
                    e.secondaryAction?.let { (label, destination) ->
                        TextButton(onClick = {
                            explaining = null
                            fix(destination)
                        }) { Text(label) }
                    }
                }
            },
            confirmButton = {
                if (e.action != null && e.fix != null) {
                    TextButton({ explaining = null; fix(e.fix) }) { Text(e.action) }
                } else {
                    TextButton({ explaining = null }) { Text(stringResource(R.string.ok_got_it)) }
                }
            },
            dismissButton = if (e.fix != null) ({ TextButton({ explaining = null }) { Text(stringResource(R.string.cancel)) } }) else null,
        )
    }

    if (confirmingQuit) {
        AlertDialog(
            onDismissRequest = { confirmingQuit = false },
            title = { Text(stringResource(R.string.quit_title)) },
            text = { Text(stringResource(R.string.quit_confirm_body)) },
            confirmButton = {
                TextButton({ confirmingQuit = false; com.hmx.assistant.MaxQuit.quit(context) }) {
                    Text(stringResource(R.string.quit_confirm_action), color = MaxTheme.colors.bad)
                }
            },
            dismissButton = { TextButton({ confirmingQuit = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (editingAutoArchive) {
        AutoArchiveDialog(
            current = autoArchiveDays,
            onPick = { days ->
                flags.setAutoArchiveDays(days)
                autoArchiveDays = days
                editingAutoArchive = false
                // After selecting, run it immediately according to the new settings, and the old conversations will be archived immediately.
                (context.applicationContext as com.hmx.assistant.MaxApp).autoArchiveNow()
            },
            onDismiss = { editingAutoArchive = false },
        )
    }
}

/** Set the homepage without status for easy testing. The homepage only lists common entrances, and advanced capabilities can be entered from [onOpenAdvanced]. */
@Composable
internal fun SettingsContent(
    status: SystemStatus,
    androidRelease: String,
    /** The name of the current main model; empty if no main model is available. */
    mainModel: String?,
    onBack: () -> Unit,
    onProblem: (Problem) -> Unit,
    onOpenModels: () -> Unit,
    onOpenPhoneOps: () -> Unit = {},
    onOpenCalls: () -> Unit = {},
    wechatState: WechatConnectionState = WechatConnectionState.NeedsBinding,
    wechatBound: Boolean = false,
    onOpenWechat: () -> Unit = {},
    /** The entrance to "active ability" is between "WeChat" and "Task Running". */
    onOpenProactive: () -> Unit = {},
    onOpenAppAccess: () -> Unit = {},
    onOpenSmsLogin: () -> Unit = {},
    onOpenDuringWork: () -> Unit = {},
    /** The current selection of the suspended capsule is written to the right of the "suspended capsule" line. */
    capsuleMode: CapsuleMode = CapsuleMode.DEFAULT,
    onOpenCapsule: () -> Unit = {},
    onOpenNotifications: () -> Unit = {},
    /** The interface language selected at this time is written on the right side of the "Language and Appearance" line. */
    language: AppLanguage = AppLanguage.System,
    onOpenLanguage: () -> Unit = {},
    onOpenMemory: (() -> Unit)? = null,
    onOpenBackup: (() -> Unit)? = null,
    /** The entrance to the "Pause MAX" page; when paused, this line on the homepage says "Paused". */
    onOpenPause: (() -> Unit)? = null,
    mikaPaused: Boolean = false,
    onOpenRecommendations: () -> Unit = {},
    onOpenPersonas: (() -> Unit)? = null,
    onOpenAdvanced: () -> Unit = {},
    onOpenBrowser: () -> Unit = {},
    onOpenFiles: () -> Unit = {},
    onOpenPersonal: () -> Unit = {},
    onOpenPlans: () -> Unit = {},
    versionName: String = "",
    updateVersion: String? = null,
    onOpenAbout: () -> Unit = {},
    personalStart: Boolean = false,
    onPersonalStart: ((Boolean) -> Unit)? = null,
    splashSkip: Boolean = true,
    onSplashSkip: ((Boolean) -> Unit)? = null,
    /** Hands-free "Hey MAX": listens for the wake phrase in the background; off by default. */
    wakeOn: Boolean = false,
    /** Replaces the row's explanation while the model downloads, or says why it could not. */
    wakeSub: String? = null,
    onWake: ((Boolean) -> Unit)? = null,
    /** Auto-archiving: How long it takes for conversations without new messages to be automatically archived; 0 means off. */
    autoArchiveDays: Int = 0,
    onOpenAutoArchive: () -> Unit = {},
    /** The words in the search box at the top; if it is not empty, this page will be replaced by search results, and the return key will clear it first. The status is held by the party that cuts the page. It will still be there when you click into the sub-page from the result and come back. */
    searchQuery: String = "",
    onSearchQuery: (String) -> Unit = {},
    /** Abilities possessed at the moment: When the entrance to a certain ability (see [SettingsSearchIndex] is not displayed in the settings, it will not appear in the search either. */
    searchAvailable: Set<SettingsRequirement> = emptySet(),
    onOpenSearchResult: (SettingsDestination) -> Unit = {},
    /** The scrolling state of this page; the side that cuts the page comes in, and it can't stop until it comes back from the sub-page. */
    scrollState: ScrollState = rememberScrollState(),
) {
    val check = Prerequisites.check(status, hasMainModel = mainModel != null)
    if (searchQuery.isNotEmpty()) BackHandler { onSearchQuery("") }
    PageScaffold(stringResource(R.string.settings_title), onBack, scrollState = scrollState, viewportModifier = Modifier.imePadding()) {
        SettingsSearchBar(searchQuery, onSearchQuery)
        Spacer(Modifier.height(12.dp))
        if (searchQuery.isNotBlank()) {
            SettingsSearchResults(searchQuery, remember(searchAvailable) { SettingsSearchIndex.available(searchAvailable) }, onOpenSearchResult)
            return@PageScaffold
        }

        StatusSummary(check, onProblem)

        GroupLabel(stringResource(R.string.settings_model))
        GroupCard {
            ListRow(MaxIcons.Spark, stringResource(R.string.settings_model), first = true, onClick = onOpenModels) {
                RowValue(mainModel ?: stringResource(R.string.settings_not_set))
                RowChevron()
            }
        }

        GroupLabel(stringResource(R.string.settings_capabilities))
        GroupCard {
            ListRow(MaxIcons.Phone, stringResource(R.string.settings_phone_ops), first = true, onClick = onOpenPhoneOps) {
                PhoneOpsPill(status)
                RowChevron()
            }
            onOpenPause?.let {
                ListRow(
                    MaxIcons.Power, stringResource(R.string.pause_title),
                    stringResource(if (mikaPaused) R.string.pause_row_sub_paused else R.string.pause_row_sub_active),
                    onClick = it,
                ) {
                    RowValue(
                        stringResource(if (mikaPaused) R.string.pause_helper_paused else R.string.pause_state_active),
                        if (mikaPaused) ValueTone.Plain else ValueTone.Ok,
                    )
                    RowChevron()
                }
            }
            ListRow(MaxIcons.Clock, stringResource(R.string.drawer_plans), onClick = onOpenPlans) { RowChevron() }
            ListRow(MaxIcons.Paperclip, stringResource(R.string.file_library_title), onClick = onOpenFiles) { RowChevron() }
            ListRow(MaxIcons.Chats, stringResource(R.string.wechat_title), onClick = onOpenWechat) {
                WechatEntryStatus(wechatState, wechatBound)
                RowChevron()
            }
            ListRow(MaxIcons.Ripple, stringResource(R.string.proactive_title), onClick = onOpenProactive) { RowChevron() }
            if (personalStart) {
                ListRow(MaxIcons.Message, stringResource(R.string.drawer_personal), onClick = onOpenPersonal) { RowChevron() }
            }
        }

        GroupLabel(stringResource(R.string.settings_preferences))
        GroupCard {
            ListRow(MaxIcons.Moon, stringResource(R.string.settings_during_work), first = true, onClick = onOpenDuringWork) { RowChevron() }
            ListRow(MaxIcons.Message, CapsuleSettingsCopy.TITLE, onClick = onOpenCapsule) {
                RowValue(CapsuleSettingsCopy.label(capsuleMode))
                RowChevron()
            }
            ListRow(MaxIcons.Globe, stringResource(R.string.settings_language_appearance), onClick = onOpenLanguage) {
                RowValue(languageLabel(language))
                RowChevron()
            }
            // Personality, language, and appearance are of the same type: global values ​​that determine how MAX behaves. The end of the line is currently in use, there is no other place to display it on the main interface.
            onOpenPersonas?.let { open ->
                val personas = (LocalContext.current.applicationContext as? com.hmx.assistant.MaxApp)?.personas
                ListRow(MaxIcons.Chats, stringResource(R.string.persona_title), onClick = open) {
                    if (personas != null) RowValue(personaSummaryValue(personas))
                    RowChevron()
                }
            }
            val (notifText, notifTone) = StatusCopy.notificationSummary(status.notificationOverview().summary)
            ListRow(MaxIcons.Bell, StatusCopy.NOTIFICATIONS, onClick = onOpenNotifications) {
                RowValue(notifText, notifTone)
                RowChevron()
            }
            onPersonalStart?.let { change ->
                val label = stringResource(R.string.settings_personal_start)
                ListRow(MaxIcons.Spark, label, modifier = Modifier.focusHighlightTarget(SettingsFocusKey.PERSONAL_START)) {
                    MaxSwitch(personalStart, change, Modifier.semantics { contentDescription = label })
                }
            }
            onSplashSkip?.let { change ->
                val label = stringResource(R.string.settings_splash_skip)
                ListRow(MaxIcons.Phone, label, stringResource(R.string.settings_splash_skip_sub)) {
                    MaxSwitch(splashSkip, change, Modifier.semantics { contentDescription = label })
                }
            }
            onWake?.let { change ->
                val label = stringResource(R.string.wake_settings_title)
                ListRow(MaxIcons.Ripple, label, wakeSub ?: stringResource(R.string.wake_settings_summary)) {
                    MaxSwitch(wakeOn, change, Modifier.semantics { contentDescription = label })
                }
            }
        }

        GroupLabel(stringResource(R.string.settings_data))
        GroupCard {
            onOpenMemory?.let {
                ListRow(MaxIcons.Heart, stringResource(R.string.memory_and_skills), first = true, onClick = it) { RowChevron() }
            }
            onOpenBackup?.let {
                ListRow(MaxIcons.Archive, stringResource(R.string.backup_title), first = onOpenMemory == null, onClick = it) { RowChevron() }
            }
            ListRow(
                MaxIcons.Archive,
                stringResource(R.string.settings_auto_archive),
                first = onOpenMemory == null && onOpenBackup == null,
                onClick = onOpenAutoArchive,
            ) {
                RowValue(
                    if (autoArchiveDays <= 0) stringResource(R.string.state_off)
                    else pluralStringResource(R.plurals.settings_auto_archive_days, autoArchiveDays, autoArchiveDays),
                )
                RowChevron()
            }
            ListRow(
                MaxIcons.Message,
                stringResource(R.string.recommendations_title),
                onClick = onOpenRecommendations,
            ) { RowChevron() }
            ListRow(MaxIcons.Shield, stringResource(R.string.appaccess_title), onClick = onOpenAppAccess) { RowChevron() }
            ListRow(MaxIcons.Shield, stringResource(R.string.sms_login_title), onClick = onOpenSmsLogin) { RowChevron() }
        }

        GroupLabel(stringResource(R.string.settings_advanced))
        GroupCard {
            ListRow(MaxIcons.Wrench, stringResource(R.string.settings_advanced), first = true, onClick = onOpenAdvanced) { RowChevron() }
        }
        GroupCard {
            ListRow(MaxIcons.Info, stringResource(R.string.settings_about), first = true, onClick = onOpenAbout) {
                TrailingValue(AboutCopy.settingsValue(updateVersion, versionName))
                RowChevron()
            }
        }
    }
}

/** Advanced and Others: Three groups: Network and Connection, Maintenance, and Developer; each ability still uses the original complete subpage. */
@Composable
fun AdvancedSettingsContent(
    onBack: () -> Unit,
    proxy: String? = null,
    proxyNote: String? = null,
    onOpenProxy: () -> Unit = {},
    webSearch: WebSearchConfig? = null,
    onOpenWebSearch: () -> Unit = {},
    sandbox: SandboxStatus? = null,
    onOpenSandbox: () -> Unit = {},
    showOpenCode: Boolean = true,
    onOpenOpenCode: () -> Unit = {},
    pluginsCount: Int? = null,
    onOpenPlugins: () -> Unit = {},
    onOpenEnvVars: () -> Unit = {},
    showRecovery: Boolean = true,
    onOpenRecovery: () -> Unit = {},
    computerAccess: Boolean? = null,
    onOpenComputerAccess: () -> Unit = {},
    mcpServersCount: Int? = null,
    onOpenMcpServers: () -> Unit = {},
    showRoot: Boolean = false,
    rootCommands: Boolean = false,
    onOpenRoot: () -> Unit = {},
    showDeveloper: Boolean = false,
    onOpenDeveloper: () -> Unit = {},
    onQuit: () -> Unit = {},
    scrollState: ScrollState = rememberScrollState(),
) {
    PageScaffold(stringResource(R.string.settings_advanced), onBack, scrollState = scrollState) {
        val sandboxRow = sandbox?.takeIf { it !is SandboxStatus.Unsupported }
        if (computerAccess != null || mcpServersCount != null || pluginsCount != null || showRoot) {
            GroupLabel(stringResource(R.string.settings_extensions))
            GroupCard {
                var first = true
                fun take(): Boolean = first.also { first = false }
                computerAccess?.let { on ->
                    ListRow(MaxIcons.Desktop, stringResource(R.string.mcp_title), first = take(), onClick = onOpenComputerAccess) {
                        RowValue(stringResource(if (on) R.string.state_on else R.string.state_off)); RowChevron()
                    }
                }
                mcpServersCount?.let { count ->
                    ListRow(MaxIcons.Link, stringResource(R.string.mcp_servers_title), first = take(), onClick = onOpenMcpServers) {
                        RowValue(stringResource(R.string.mcp_servers_count, count)); RowChevron()
                    }
                }
                pluginsCount?.let {
                    ListRow(MaxIcons.Spark, stringResource(R.string.plugins_title), first = take(), onClick = onOpenPlugins) {
                        RowValue(trPlural(R.plurals.plugins_count, it)); RowChevron()
                    }
                }
                if (showRoot) {
                    ListRow(MaxIcons.Key, PhoneSetupCopy.ROOT_GROUP, PhoneSetupCopy.rootEntryLine(rootCommands), first = take(), onClick = onOpenRoot) {
                        RowChevron()
                    }
                }
            }
        }
        GroupCard {
            ListRow(MaxIcons.Code, stringResource(R.string.env_vars_title), first = true, onClick = onOpenEnvVars) { RowChevron() }
        }
        if (proxy != null || webSearch != null) {
            GroupLabel(stringResource(R.string.settings_network))
            GroupCard {
                var first = true
                fun take(): Boolean = first.also { first = false }
                proxy?.let {
                    ListRow(MaxIcons.Link, NetProxyCopy.TITLE, proxyNote, first = take(), onClick = onOpenProxy) {
                        RowValue(NetProxyCopy.value(it))
                        RowChevron()
                    }
                }
                webSearch?.let { config ->
                    ListRow(MaxIcons.Globe, stringResource(R.string.web_search_title), first = take(), onClick = onOpenWebSearch) {
                        RowValue(WebSearchCopy.value(config)); RowChevron()
                    }
                }
            }
        }
        if (sandboxRow != null) {
            GroupLabel(stringResource(R.string.settings_runtime))
            GroupCard {
                var first = true
                fun take(): Boolean = first.also { first = false }
                ListRow(MaxIcons.Terminal, stringResource(R.string.settings_sandbox), first = take(), onClick = onOpenSandbox) {
                    RowValue(sandboxValue(sandboxRow)); RowChevron()
                }
                if (showOpenCode) {
                    ListRow(MaxIcons.Code, stringResource(R.string.opencode_title), first = take(), onClick = onOpenOpenCode) { RowChevron() }
                }
            }
        }
        if (showRecovery) {
            GroupLabel(stringResource(R.string.settings_maintenance))
            GroupCard {
                ListRow(MaxIcons.Wrench, stringResource(R.string.settings_recovery), first = true, onClick = onOpenRecovery) { RowChevron() }
            }
        }
        if (showDeveloper) {
            GroupLabel(stringResource(R.string.settings_developer_group))
            GroupCard {
                ListRow(MaxIcons.Code, stringResource(R.string.settings_developer), first = true, onClick = onOpenDeveloper) { RowChevron() }
            }
        }

        // Completely exit: Unlike accessibility services, it just makes MAX quiet; it will come back next time you open App
        GroupCard {
            ListRow(
                MaxIcons.Power, stringResource(R.string.quit_title), note = stringResource(R.string.quit_row_sub),
                first = true, titleColor = MaxTheme.colors.bad, onClick = onQuit,
            ) { RowChevron() }
        }
    }
}

/** Status capsule at the end of the "Mobile Operation" line: "Available" only when accessibility and built-in assistants are ready. */
@Composable
private fun PhoneOpsPill(status: SystemStatus) {
    when {
        status.sdkInt < Prerequisites.MIN_SDK -> StatusPill(stringResource(R.string.pill_unsupported), PillTone.Neutral)
        status.builtinShell == BuiltinShellStatus.Running && status.accessibility == AccessibilityState.On -> StatusPill(stringResource(R.string.pill_available), PillTone.Ok)
        else -> StatusPill(stringResource(R.string.pill_needs_attention), PillTone.Warn)
    }
}

private fun sandboxValue(s: SandboxStatus): String = when (s) {
    is SandboxStatus.Ready -> tr(R.string.sandbox_ready)
    is SandboxStatus.Installing -> tr(R.string.sandbox_preparing)
    is SandboxStatus.Broken -> tr(R.string.pill_needs_attention)
    else -> tr(R.string.sandbox_not_prepared)
}

/**
 * The overall status at the top of the page: If everything is normal, it means "everything is ready"; otherwise, it becomes a prompt for the first problem with a repair button.
 * The focus reminder cannot be changed. It is only prompted in the "System Version" line of the mobile phone operation page and does not occupy this space.
 */
@Composable
private fun StatusSummary(check: Prerequisites.Check, onProblem: (Problem) -> Unit) {
    val problem = check.problems.firstOrNull { it != Problem.FocusMayLeak }
    if (problem == null) {
        StateCard(MaxIcons.Check, stringResource(R.string.all_ready), tone = TileTone.Ok, modifier = Modifier.testTag("settings-status"))
    } else {
        val copy = StatusCopy.banner(problem)
        StateCard(
            MaxIcons.Exclaim, copy.title, copy.detail,
            if (problem in check.blockers) TileTone.Bad else TileTone.Warn,
            Modifier.testTag("settings-status"),
        ) {
            MaxButton(copy.link, { onProblem(problem) }, kind = ButtonKind.Tonal, size = ButtonSize.Small)
        }
    }
}
