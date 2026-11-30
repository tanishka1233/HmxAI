package com.hmx.assistant.settings.ui.models

import com.hmx.assistant.R
import com.hmx.assistant.core.model.chatgpt.ChatGptAuth
import com.hmx.assistant.core.model.oauth.OpenRouterAuth
import com.hmx.assistant.MaxApp
import com.hmx.assistant.voice.SystemSpeech
import com.hmx.assistant.settings.ChatGptSignIns
import com.hmx.assistant.i18n.tr
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.settings.ModelContextSettings
import com.hmx.assistant.settings.DecisionSettings
import com.hmx.assistant.settings.ModelOption
import com.hmx.assistant.settings.ModelOptions
import com.hmx.assistant.settings.ProviderConfig
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.VoiceChoice
import com.hmx.assistant.voice.model.VoiceCatalogSnapshot
import com.hmx.assistant.settings.VoiceSettings
import com.hmx.assistant.ui.components.FooterNote
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.components.RowChevron
import com.hmx.assistant.ui.components.MaxButton
import com.hmx.assistant.ui.components.PageBackground
import com.hmx.assistant.ui.components.ProgressDots
import com.hmx.assistant.ui.components.TopBar
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import com.hmx.assistant.settings.ui.JevSettingsScreen
import com.hmx.assistant.settings.ui.UsageAllowanceCard
import com.hmx.assistant.settings.ui.UsageCopy
import com.hmx.assistant.setup.ui.Onboarding
import com.hmx.assistant.setup.ui.OnboardingStep
import com.hmx.assistant.ui.NavSlide
import com.hmx.assistant.ui.rememberPageStates
import com.hmx.assistant.ui.Route
import com.hmx.assistant.ui.openInBrowser
import com.hmx.assistant.voice.ui.VoiceHubSection
import com.hmx.assistant.voice.ui.voiceState

/**
 * Configuration model: two parts: purpose (main model, graph viewing model, lightweight model) and service provider. [onboarding] is true when first started
 * (The service provider comes first, with pagination points and "Next" at the bottom); Settings › Model ([ModelsScreen] is also on this page, with a different title and guide, and no bottom button.
 * Select usage, service provider details, and all service provider models are subpages in this page. When getting started, click "Next Step" to select the main model, and click [onDone].
 */
@Composable
fun ModelSetupScreen(
    store: ProviderStore, onboarding: Boolean, onBack: () -> Unit, onDone: () -> Unit,
    /** Click the "Speech to Text" card in the settings to go to the selection page; if you don't upload the onboarding process, the card will not appear. */
    onOpenSpeech: (() -> Unit)? = null,
    /** Click the "Sound Model" card in the settings to go to the settings page; if you don't upload the start-up process, the card will not appear. */
    onOpenVoice: (() -> Unit)? = null,
    /** Click the "Image Model" card in the settings to go to the settings page; if you don't upload the start-up process, the card will not appear. */
    onOpenImage: (() -> Unit)? = null,
    /** Click the "Video Model" card in the settings to go to the settings page; if you don't upload the start-up process, the card will not appear. */
    onOpenVideo: (() -> Unit)? = null,
    /** Check Token usage in settings; the getting started process will not be uploaded. */
    onOpenUsage: (() -> Unit)? = null,
    /** Open the unified voice model directory in settings; the getting started process will not be uploaded. */
    onOpenVoiceCatalog: (() -> Unit)? = null,
    /** Open the "Voice Call" selection page in settings; the onboarding process will not be uploaded. */
    onOpenCallMode: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val vm = remember {
        val signIns = (context.applicationContext as? MaxApp)?.chatGptSignIn ?: ChatGptSignIns(scope)
        val voiceModels = com.hmx.assistant.voice.model.VoiceModelEnvironment.get(context.applicationContext)
        val voiceAccounts = voiceModels.credentialStore?.let {
            com.hmx.assistant.voice.model.VoiceAccountManager(voiceModels.catalog, it)
        }
        ModelSetupViewModel(
            store, scope, browser = AndroidSignInBrowser(context.applicationContext), signIns = signIns,
            speech = (context.applicationContext as? MaxApp)?.speech,
            systemSpeech = {
                val silent = (context.applicationContext as? MaxApp)?.speech?.systemSilent?.value ?: false
                SystemSpeech.capability(context.applicationContext, silent)
            },
            voiceAccounts = voiceAccounts,
        )
    }
    val ui by vm.state.collectAsState()
    val voiceSettings = if (onOpenVoice != null) (context.applicationContext as? VoiceSettings.Owner)?.voiceSettings else null
    val voiceState = voiceSettings?.state?.collectAsState()?.value
    val voiceChoice = voiceState?.choice
    // The read/call options have been changed in the sub-page. You need to see it immediately when you return to this page, so just follow the directory without waiting. vm Synchronize next time
    val liveVoiceCatalog = if (onOpenCallMode != null) {
        remember { com.hmx.assistant.voice.model.VoiceModelEnvironment.get(context) }.catalog.state.collectAsState().value
    } else null
    var picking by rememberSaveable { mutableStateOf<ModelRole?>(null) }
    var pickingFallbackRole by rememberSaveable { mutableStateOf<ModelRole?>(null) }
    var pickingFallbackSlot by rememberSaveable { mutableStateOf<Int?>(null) }
    var groupsOpen by rememberSaveable { mutableStateOf(false) }
    // "" means create a new one, null means not in the editing group
    var groupEditing by rememberSaveable { mutableStateOf<String?>(null) }
    var openProvider by rememberSaveable { mutableStateOf<String?>(null) }
    var allModels by rememberSaveable { mutableStateOf(false) }
    var openDecision by rememberSaveable { mutableStateOf(false) }
    var showProviders by rememberSaveable { mutableStateOf(false) }
    // Account login panel: It can be opened in the add form and service provider details. It can be closed during login without interrupting login.
    var signInSheet by rememberSaveable { mutableStateOf<SignInKind?>(null) }

    // Successfully logged in with the account: close the panel and open the details of this company (see account and model, set the main model)
    LaunchedEffect(ui.signedInProvider) {
        val id = ui.signedInProvider ?: return@LaunchedEffect
        signInSheet = null
        if (picking == null && pickingFallbackSlot == null) {
            openProvider = id
            allModels = false
            showProviders = false
        }
        vm.signedInShown()
    }
    // ChatGPT If you log in successfully, you will still stay on this page (the current package amount will be explained for the first time), and the panel will be closed.
    LaunchedEffect(ui.chatGptAccount?.signedIn, ui.chatGptSignIn) {
        if (signInSheet == SignInKind.ChatGpt && ui.chatGptAccount?.signedIn == true && ui.chatGptSignIn == ListState.Idle) signInSheet = null
    }

    val provider = openProvider?.let { id -> ui.providers.firstOrNull { it.id == id } }
    val role = picking
    val actions = ModelSetupActions(
        selectPreset = vm::selectPreset, setKind = vm::setKind, setBaseUrl = vm::setBaseUrl, setAccountId = vm::setAccountId, setApiKey = vm::setApiKey,
        setModel = vm::setModel, setManual = vm::setManual, setName = vm::setName, setNickname = vm::setNickname,
        testAndSave = vm::testAndSave,
        saveUntested = vm::saveWithoutTest,
        openForm = vm::openForm, closeForm = vm::closeForm,
        // When entering details from the service provider page, leave showProviders: to return to the service provider page, not the model page.
        openProvider = {
            if (ui.formOpen) vm.closeForm()
            openProvider = it
            allModels = false
        }, pickRole = { picking = it },
        pickFallback = { pickingFallbackRole = ModelRole.Main; pickingFallbackSlot = it },
        pickRoleFallback = { r, s -> pickingFallbackRole = r; pickingFallbackSlot = s },
        clearFallback = vm::clearFallback,
        moveFallback = vm::moveFallback,
        openProviders = { showProviders = true },
        openGroups = { groupsOpen = true },
        next = onDone, openSpeech = onOpenSpeech,
        openVoice = onOpenVoice, openImage = onOpenImage, openVideo = onOpenVideo, openUsage = onOpenUsage,
        openVoiceCatalog = onOpenVoiceCatalog, openCallMode = onOpenCallMode,
        openDecision = { openDecision = true }, openSignIn = { signInSheet = it },
        setReasoningEffort = vm::setReasoningEffort, setModelContext = vm::setModelContext,
    )
    // Internal subpages: stable logo (no animation will be repeated when changing data), with hierarchy (determines the sliding direction)
    val origin: ModelSubPage = when {
        openDecision -> ModelSubPage.Decision
        groupEditing != null -> ModelSubPage.GroupEdit(groupEditing ?: "")
        groupsOpen -> ModelSubPage.Groups
        provider != null && allModels -> ModelSubPage.AllModels(provider.id, showProviders)
        provider != null -> ModelSubPage.Detail(provider.id, showProviders)
        showProviders -> ModelSubPage.Providers
        pickingFallbackSlot != null -> ModelSubPage.FallbackPick(pickingFallbackRole ?: ModelRole.Main, pickingFallbackSlot!!)
        role != null -> ModelSubPage.RolePick(role)
        else -> ModelSubPage.Main
    }
    val subPage = if (ui.formOpen) ModelSubPage.AddProvider(origin.depth + 1) else origin
    // The old page is still rendering during the page change animation: even when the service provider has just deleted it, the details page can also get the data from the cache and exit after drawing.
    var heldProviders by remember { mutableStateOf(ui.providers) }
    if (ui.providers.isNotEmpty()) heldProviders = ui.providers
    // The scroll position of sub-pages, etc.: restored when returning to the previous level, and the exited sub-pages are discarded (see PageStates for rules)
    val pageStates = rememberPageStates()
    NavSlide(subPage, depth = { it.depth }, states = pageStates) { page ->
    when (page) {
        is ModelSubPage.AddProvider -> {
            BackHandler(onBack = vm::closeForm)
            Page(ModelsCopy.ADD_PROVIDER, onBack = vm::closeForm) {
                AddProviderForm(ui, actions, standalone = true)
            }
        }
        is ModelSubPage.Decision -> JevSettingsScreen(remember { DecisionSettings.get(context) }, onBack = { openDecision = false })
        is ModelSubPage.Detail, is ModelSubPage.AllModels -> {
            val pid = if (page is ModelSubPage.Detail) page.id else (page as ModelSubPage.AllModels).id
            val p = ui.providers.firstOrNull { it.id == pid } ?: heldProviders.firstOrNull { it.id == pid }
            if (p != null) {
                LaunchedEffect(p.id) { vm.ensureListed() }
                val accountKind = when {
                    p.kind == ProviderConfig.Kind.Xai -> SignInKind.Xai
                    p.signIn == ProviderStore.OPENROUTER_SIGN_IN -> SignInKind.OpenRouter
                    else -> null
                }
                val detailActions = ProviderDetailActions(
                    refresh = { vm.refresh(p.id) }, changeKey = { vm.changeKey(p.id, it) },
                    addKey = { vm.addProviderKey(p.id, it) },
                    removeKey = { vm.removeProviderKey(p.id, it) },
                    remove = { vm.removeProvider(p.id); openProvider = null; allModels = false },
                    use = { r, model, done -> vm.useFromProvider(r, p.id, model, done) },
                    clearPick = vm::clearManualPick,
                    setVision = { model, sees -> vm.setModelVision(p.id, model, sees) },
                    setServiceTier = { model, tier -> vm.setModelServiceTier(p.id, model, tier) },
                    showAll = { allModels = true },
                    retestModel = { model -> vm.retestModel(p.id, model) },
                    voiceUsage = vm::providerVoiceUsage,
                    // ChatGPT Go to the browser to log in directly as usual; xAI, OpenRouter Open the help panel first
                    signIn = { if (accountKind != null) signInSheet = accountKind else vm.signInWithChatGpt() },
                    signOut = { if (accountKind != null) vm.signOutAccount(p.id) else vm.signOutChatGpt(p.id) },
                    manageUsage = {
                        openInBrowser(context, when (accountKind) {
                            SignInKind.Xai -> ModelsCopy.ACCOUNT_MANAGE_URL
                            SignInKind.OpenRouter -> OpenRouterAuth.KEYS_PAGE
                            else -> ChatGptAuth.USAGE_URL
                        })
                    },
                    useAsMain = { vm.useAsMain(p.id) },
                    setDailyBudget = { vm.setDailyTokenBudget(p.id, it) },
                    rename = { vm.renameProvider(p.id, it) },
                )
                if (page is ModelSubPage.AllModels) {
                    BackHandler { allModels = false }
                    AllModelsContent(ui, p, detailActions, onBack = { allModels = false })
                } else {
                    BackHandler { openProvider = null }
                    ProviderDetailContent(ui, p, detailActions, onBack = { openProvider = null })
                }
            }
        }
        is ModelSubPage.Groups -> {
            BackHandler { groupsOpen = false }
            ModelGroupsScreen(
                ui, onBack = { groupsOpen = false },
                onNew = { groupEditing = "" },
                onEdit = { groupEditing = it },
            )
        }
        is ModelSubPage.GroupEdit -> {
            BackHandler { groupEditing = null }
            ModelGroupEditorScreen(
                ui, page.id.takeIf { it.isNotEmpty() },
                onBack = { groupEditing = null },
                onSave = { vm.saveGroup(it) },
                onDelete = { vm.deleteGroup(it) },
                ensureConfig = { p, m -> vm.ensureConfig(p, m) },
                onSetContext = vm::setModelContext,
            )
        }
        is ModelSubPage.Providers -> {
            BackHandler { showProviders = false }
            Page(ModelsCopy.PROVIDERS, onBack = { showProviders = false }) {
                ProvidersSection(ui, actions)
                // The current quota of each service provider follows the service provider and is not placed on the Token usage page.
                UsageAllowanceCard(ui.providers, store, onOpenUrl = { openInBrowser(context, it) })
            }
        }
        is ModelSubPage.FallbackPick -> {
            val role = page.role
            val slot = page.slot
            BackHandler { pickingFallbackSlot = null; pickingFallbackRole = null }
            LaunchedEffect(role, slot) { vm.ensureListed(); vm.clearManualPick() }
            RolePickerContent(
                ui, role,
                RolePickerActions(
                    pick = { pid, model ->
                        vm.pickFallback(role, slot, pid, model) {
                            pickingFallbackSlot = null
                            pickingFallbackRole = null
                        }
                    },
                    pickManual = { pid, model ->
                        vm.pickFallbackManual(role, slot, pid, model) {
                            pickingFallbackSlot = null
                            pickingFallbackRole = null
                        }
                    },
                    addProvider = vm::openForm,
                ),
                onBack = { pickingFallbackSlot = null; pickingFallbackRole = null },
                titleOverride = ModelsCopy.fallbackLabel(role, slot),
                hintOverride = "",
                pickedOverride = { pid, model ->
                    ui.roles.fallbacks(role).getOrNull(slot)?.let { id -> ui.configs.firstOrNull { it.id == id } }
                        ?.let { it.providerId == pid && it.model == model } == true
                },
                exclude = { pid, model ->
                    val primaryCfg = ui.configs.firstOrNull { it.id == ui.roles.resolve(role) }
                    primaryCfg != null && primaryCfg.providerId == pid && primaryCfg.model == model
                },
                clearAction = { vm.clearFallback(role, slot); pickingFallbackSlot = null; pickingFallbackRole = null },
                clearSelected = ui.roles.fallbacks(role).getOrNull(slot) == null,
            )
        }
        is ModelSubPage.RolePick -> {
            val role = page.role
            BackHandler { picking = null }
            LaunchedEffect(role) { vm.ensureListed(); vm.clearManualPick() }
            RolePickerContent(
                ui, role,
                RolePickerActions(
                    pick = { pid, model -> vm.pick(role, pid, model) { picking = null } },
                    pickManual = { pid, model -> vm.pickManual(role, pid, model) { picking = null } },
                    choose = { vm.choose(role, it); picking = null },
                    chooseGroup = { vm.chooseGroup(role, it); picking = null },
                    manageGroups = { picking = null; groupsOpen = true },
                    addProvider = vm::openForm,
                ),
                onBack = { picking = null },
            )
        }
        is ModelSubPage.Main -> {
            if (ui.chatGptWelcome) ChatGptWelcome(vm::dismissChatGptWelcome)
            BackHandler(onBack = onBack)
            ModelSetupContent(ui, onboarding, actions, voiceChoice = voiceChoice, readAloudOn = voiceState?.enabled ?: false,
                liveVoiceCatalog = liveVoiceCatalog, onBack = onBack)
        }
    }
    }

    signInSheet?.let { kind ->
        SignInSheet(
            ui, kind,
            SignInSheetActions(
                start = { k -> k.account?.let(vm::signInWithAccount) ?: vm.signInWithChatGpt() },
                cancel = { k -> if (k.account != null) vm.cancelAccountSignIn() else vm.cancelChatGptSignIn() },
                useApiKey = { k ->
                    signInSheet = null
                    vm.openForm()
                    k.keyPreset?.let(vm::selectPreset)
                },
                dismiss = {
                    signInSheet = null
                    // I have seen the reasons for the failure; if you are still logged in, do not interrupt.
                    if (!ui.accountSignIn.running) vm.dismissAccountFailure()
                },
            ),
        )
    }
}

/**
 * Subpages inside the model page: Use stable values for identification (service provider id, purpose, slot), and the page change animation will not be repeated if the data changes;
 * [depth] Determine the sliding direction - homepage 0, service provider list and each selection page 1, details 1 (directly from the homepage) or 2 (from the service provider list), and all models are one level deeper.
 */
private sealed class ModelSubPage(val depth: Int) {
    data object Main : ModelSubPage(0)
    data object Decision : ModelSubPage(1)
    data object Providers : ModelSubPage(1)
    data object Groups : ModelSubPage(1)
    /** id is an empty string to create a new group. */
    data class GroupEdit(val id: String) : ModelSubPage(2)
    data class AddProvider(val level: Int) : ModelSubPage(level)
    data class Detail(val id: String, val fromProviders: Boolean) : ModelSubPage(if (fromProviders) 2 else 1)
    data class AllModels(val id: String, val fromProviders: Boolean) : ModelSubPage(if (fromProviders) 3 else 2)
    data class FallbackPick(val role: ModelRole, val slot: Int) : ModelSubPage(1)
    data class RolePick(val role: ModelRole) : ModelSubPage(1)
}

/** All actions on the main page. */
class ModelSetupActions(
    val selectPreset: (String) -> Unit = {},
    val setKind: (ProviderConfig.Kind) -> Unit = {},
    val setBaseUrl: (String) -> Unit = {},
    val setAccountId: (String) -> Unit = {},
    val setApiKey: (String) -> Unit = {},
    val setModel: (String) -> Unit = {},
    /** Opening and closing of "Manually fill in model name". */
    val setManual: (Boolean) -> Unit = {},
    val setName: (String) -> Unit = {},
    /** Account notes filled in when adding (see [com.hmx.assistant.settings.Provider.nickname]). */
    val setNickname: (String) -> Unit = {},
    val testAndSave: () -> Unit = {},
    /** Do not test, save directly (see [ModelSetupViewModel.saveWithoutTest]). */
    val saveUntested: () -> Unit = {},
    val openForm: () -> Unit = {},
    val closeForm: () -> Unit = {},
    val openProvider: (String) -> Unit = {},
    val pickRole: (ModelRole) -> Unit = {},
    val pickFallback: (Int) -> Unit = {},
    val pickRoleFallback: (ModelRole, Int) -> Unit = { _, _ -> },
    val clearFallback: (ModelRole, Int) -> Unit = { _, _ -> },
    val moveFallback: (ModelRole, Int, Int) -> Unit = { _, _, _ -> },
    /** Open the "Service Provider" page (Connected Service Provider + Add Form). */
    val openProviders: () -> Unit = {},
    /** Open the "Speech to Text" selection page; this card will not be displayed when it is null (getting started). */
    val openSpeech: (() -> Unit)? = null,
    /** Open the "Sound Model" settings page; this card will not be displayed when it is null (getting started). */
    val openVoice: (() -> Unit)? = null,
    /** Open the "Image Model" settings page; this card will not be displayed when it is null (getting started). */
    val openImage: (() -> Unit)? = null,
    /** Open the "Video Model" settings page; this card will not be displayed when it is null (getting started). */
    val openVideo: (() -> Unit)? = null,
    /** Open Token usage; when it is null, the entrance will not be displayed (getting started). */
    val openUsage: (() -> Unit)? = null,
    /** Open the unified speech model directory; when it is null, the entrance will not be displayed (getting started). */
    val openVoiceCatalog: (() -> Unit)? = null,
    /** Open the "Voice Call" selection page; it will not be displayed when it is null (getting started). */
    val openCallMode: (() -> Unit)? = null,
    /** Independent opt-in decision service; the three model roles remain unchanged. */
    val openDecision: (() -> Unit)? = null,
    val next: () -> Unit = {},
    /** Open the instructions panel for logging in to an account. */
    val openSignIn: (SignInKind) -> Unit = {},
    /** Open the model group management page; the entry will not be displayed for the getting started process. */
    val openGroups: () -> Unit = {},
    val setReasoningEffort: (ModelRole, String?) -> Unit = { _, _ -> },
    val setModelContext: (String, ModelContextSettings) -> Boolean = { _, _ -> false },
)

/**
 * The main page without state is convenient for testing. The changes will take effect on the spot (save the service provider if you pass the test, and use it after selecting the purpose),
 * Therefore, the only way to enter the settings is to return; when you get started, leave "Next" at the bottom, hide the keyboard when it pops up, and give space to the form.
 */
@Composable
fun ModelSetupContent(
    ui: ModelSetupUi, onboarding: Boolean, actions: ModelSetupActions,
    voiceChoice: VoiceChoice? = null, readAloudOn: Boolean = false,
    liveVoiceCatalog: VoiceCatalogSnapshot? = null, onBack: () -> Unit,
) {
    val c = MaxTheme.colors
    // After the form is closed (save it after passing the test, or cancel it), there is no place to type on the page, so you can easily close the keyboard
    val focus = LocalFocusManager.current
    LaunchedEffect(ui.showForm) { if (!ui.showForm) focus.clearFocus() }
    val onPick = actions.pickRole
    val scrollState = rememberSaveable(saver = androidx.compose.foundation.ScrollState.Saver) {
        androidx.compose.foundation.ScrollState(initial = 0)
    }
    PageBackground {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).windowInsetsPadding(WindowInsets.ime)) {
            TopBar(if (onboarding) ModelSetupCopy.TITLE else ModelsCopy.TITLE, MaxIcons.Back, onBack, stringResource(R.string.back))
            Column(Modifier.weight(1f).verticalScroll(scrollState).padding(horizontal = 16.dp)) {
                if (onboarding) {
                    Text(
                        ModelSetupCopy.LEAD, Modifier.padding(top = 4.dp, bottom = 12.dp),
                        style = MaxType.Body, color = c.ink2,
                    )
                }
                // When getting started, first connect to the service provider and then select the model; first look at the usage in the settings.
                if (onboarding) {
                    ProvidersSection(ui, actions)
                    // When getting started, leave "Context and Compression" in place and adjust it again in settings.
                    RolesSection(ui, onPick, actions.setReasoningEffort)
                    FooterNote(ModelSetupCopy.ONBOARDING_NOTE)
                } else {
                    // Subtitle of the service provider entrance: Write the number of service providers. If there are many Key in the pool, please add the Key number.
                    val providerSubtitle = KeyPoolCopy.providersSubtitle(
                        ui.providers.size,
                        ui.providers.sumOf { p -> ui.providerKeyMap[p.id]?.size ?: 0 },
                    )
                    GroupCard {
                        ListRow(MaxIcons.Key, ModelsCopy.PROVIDERS, providerSubtitle, first = true, onClick = actions.openProviders) {
                            RowChevron()
                        }
                    }
                    actions.openUsage?.let { openUsage ->
                        GroupCard {
                            ListRow(MaxIcons.Chart, UsageCopy.TITLE, first = true, onClick = openUsage) { RowChevron() }
                        }
                    }
                    // Save the service provider, instructions when the recommended model fails, and "select the main model" (under the service provider group when getting started)
                    ProbeNote(ui, actions)
                    // After migrating to the voice directory, the three purposes and source accounts receive a set of "voices"; before the migration, it was still the old scattered entrance.
                    // vm on the settings page does not have a voice controller. Whether to migrate or not depends directly on the directory itself.
                    val voiceCatalog = liveVoiceCatalog?.takeIf { it.legacyMigrationComplete } ?: ui.sttCatalog
                    val hubOpen = voiceCatalog != null && actions.openSpeech != null && actions.openVoice != null &&
                        actions.openCallMode != null && actions.openVoiceCatalog != null
                    if (voiceCatalog != null && hubOpen) {
                        RolesSection(ui, onPick, actions.setReasoningEffort, actions.setModelContext)
                        ImageModelSection(ui, actions.openImage)
                        VideoModelSection(actions.openVideo)
                        VoiceHubSection(
                            voiceCatalog, ui.providers, readAloudOn,
                            onStt = actions.openSpeech!!, onTts = actions.openVoice!!,
                            onCallMode = actions.openCallMode!!, onServices = actions.openVoiceCatalog!!,
                        )
                    } else {
                        RolesSection(ui, onPick, actions.setReasoningEffort, actions.setModelContext, actions.openVoice, voiceChoice)
                        SpeechSection(ui, actions.openSpeech)
                        ImageModelSection(ui, actions.openImage)
                        VideoModelSection(actions.openVideo)
                        VoiceCatalogSection(actions.openVoiceCatalog)
                    }
                    GroupCard(Modifier.padding(top = 8.dp)) {
                        ListRow(MaxIcons.Leaf, ModelsCopy.GROUPS, first = true, onClick = actions.openGroups) { RowChevron() }
                    }
                    actions.openDecision?.let { openDecision ->
                        GroupCard {
                            ListRow(MaxIcons.Route, stringResource(R.string.jev_title),
                                first = true, onClick = openDecision) { RowChevron() }
                        }
                    }
                    FallbackSection(ui, ModelRole.Main, actions.pickRoleFallback, actions.clearFallback, actions.moveFallback)
                    FallbackSection(ui, ModelRole.Vision, actions.pickRoleFallback, actions.clearFallback, actions.moveFallback)
                    FallbackSection(ui, ModelRole.Light, actions.pickRoleFallback, actions.clearFallback, actions.moveFallback)
                }
                Spacer(Modifier.height(16.dp))
            }
            // Check the actual height of the keyboard; isImeVisible before the system reports for the first time, the default is true, which will hide the button by mistake.
            if (onboarding && WindowInsets.ime.getBottom(LocalDensity.current) == 0) {
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
                    ProgressDots(Onboarding.DOTS, Onboarding.dot(OnboardingStep.Model), Modifier.padding(bottom = 14.dp))
                    MaxButton(ModelSetupCopy.NEXT, actions.next, Modifier.fillMaxWidth().testTag("setup-next"), enabled = ui.canNext)
                }
            }
        }
    }
}

/** Configure the model page (when getting started) and add the text of the service provider form (pure function, easy for testing). The purpose statement is [ModelsCopy]. */
object ModelSetupCopy {
    val TITLE: String get() = tr(R.string.model_setup_title)
    val LEAD: String get() = tr(R.string.model_setup_lead)
    val ONBOARDING_NOTE: String get() = tr(R.string.model_setup_onboarding_note)
    val CANCEL: String get() = tr(R.string.cancel)
    val KIND: String get() = tr(R.string.model_kind)
    val BASE_URL: String get() = tr(R.string.model_base_url)
    val NAME: String get() = tr(R.string.model_provider_name)
    val NAME_HINT: String get() = tr(R.string.model_provider_name_hint)
    const val API_KEY = "API Key"
    val KEY_HINT: String get() = tr(R.string.model_key_hint)
    val KEY_OPTIONAL: String get() = tr(R.string.model_key_optional)
    /** Fill in the large input box of Key: you can paste multiple entries at one time, separated by commas or newlines, and automatically rotated. */
    val KEY_POOL_HINT: String get() = tr(R.string.model_key_pool_hint)
    val KEY_INVISIBLE_REMOVED: String get() = tr(R.string.model_key_invisible_removed)
    val KEY_ILLEGAL: String get() = tr(R.string.model_key_illegal_chars)
    val KEY_WEBSITE: String get() = tr(R.string.model_key_website)
    val TEST_AND_SAVE: String get() = tr(R.string.model_test_save)
    val TESTING: String get() = tr(R.string.model_testing)
    val PICK_MAIN: String get() = tr(R.string.model_pick_main)
    val SELF_HOSTED_NOTE: String get() = tr(R.string.model_self_hosted_note)
    val MODEL_NAME: String get() = tr(R.string.model_manual_name)
    val MANUAL_ON: String get() = tr(R.string.model_manual_on)
    val MANUAL_OFF: String get() = tr(R.string.model_manual_off)
    val SAVE_UNTESTED: String get() = tr(R.string.model_save_untested)
    val SAVE_UNTESTED_TITLE: String get() = tr(R.string.model_save_untested_title)
    val SAVE_UNTESTED_BODY: String get() = tr(R.string.model_save_untested_body)
    val SAVE_UNTESTED_CONFIRM: String get() = tr(R.string.model_save_untested_confirm)

    /** Examples of hand-filled model names, based on interface type (model names look different from company to company). */
    fun modelExample(kind: ProviderConfig.Kind): String = tr(
        when (kind) {
            ProviderConfig.Kind.Gemini -> R.string.model_example_gemini
            ProviderConfig.Kind.Anthropic -> R.string.model_example_anthropic
            ProviderConfig.Kind.OpenAiResponses, ProviderConfig.Kind.ChatGpt -> R.string.model_example_openai
            ProviderConfig.Kind.Xai -> R.string.model_example_grok
            ProviderConfig.Kind.OpenAiCompat -> R.string.model_example_compat
        },
    )

    /** It is recommended when the custom address is the official address of a certain company; add a supplement if the interface type does not match that company. */
    fun presetSuggestion(f: AddForm): String {
        val preset = f.suggestedPreset ?: return ""
        val match = tr(R.string.model_preset_match, preset.label)
        return if (!f.presetKindMismatch) match
        else match + tr(R.string.sentence_sep) + tr(R.string.model_preset_kind_mismatch, preset.label, ModelsCopy.kindLabel(preset.kind), ModelsCopy.kindLabel(f.kind))
    }

    fun usePreset(label: String) = tr(R.string.model_use_preset, label)
    val NEXT: String get() = tr(R.string.next)

    fun failed(reason: String) = tr(R.string.model_failed, reason)

    /** Model's ability label: (text, whether to accent color). The interface was not provided, the user did not say anything, and it was marked "Unconfirmed" based on the default inference. For reference only, does not prevent selection. */
    fun tags(o: ModelOption, forVision: Boolean = false): List<Pair<String, Boolean>> = buildList {
        val caps = o.capabilities
        val visionKnown = o.visionKnown || o.visionByUser != null
        if (o.typed) add(tr(R.string.cap_typed) to false)
        if (forVision) {
            add((if (visionKnown) tr(R.string.cap_vision) else tr(R.string.cap_vision_unconfirmed)) to false)
        } else {
            when {
                !caps.toolCalls -> add(tr(R.string.cap_no_tools) to false)
                o.toolCallsKnown -> add(tr(R.string.cap_tools) to true)
                else -> add(tr(R.string.cap_tools_unconfirmed) to false)
            }
            if (caps.vision && visionKnown) add(tr(R.string.cap_vision) to false)
        }
        if (caps.reasoning) add(tr(R.string.cap_reasoning) to false)
        if (o.contextKnown) add(ModelOptions.contextLabel(caps.contextTokens) to false)
    }
}
