package com.hmx.assistant.voice.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import com.hmx.assistant.ui.components.RowChevron
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.components.SegmentedControl
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxType
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hmx.assistant.MaxApp
import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.ui.components.CapabilityTag
import com.hmx.assistant.ui.components.FooterNote
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.GroupLabel
import com.hmx.assistant.ui.components.PillTone
import com.hmx.assistant.ui.components.RadioRow
import com.hmx.assistant.ui.components.StatusPill
import com.hmx.assistant.ui.components.InputRow
import com.hmx.assistant.ui.components.MaxButton
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.voice.SpeechChoice
import com.hmx.assistant.voice.SpeechOptions
import com.hmx.assistant.voice.SystemSpeech
import com.hmx.assistant.voice.DoubaoCredentials
import com.hmx.assistant.voice.DoubaoProtocol
import com.hmx.assistant.voice.BailianProtocol
import com.hmx.assistant.voice.BailianRegion
import com.hmx.assistant.voice.FunAsrProtocol
import com.hmx.assistant.voice.LiveAsrTransport
import com.hmx.assistant.voice.probeLiveAsr
import com.hmx.assistant.voice.model.SttSelection
import com.hmx.assistant.voice.model.SttSelectionController
import com.hmx.assistant.voice.model.VoiceModelEnvironment
import com.hmx.assistant.voice.model.VoiceModelRef
import com.hmx.assistant.voice.model.VoiceCapability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.hmx.assistant.settings.ui.models.ListState
import com.hmx.assistant.settings.ui.models.ManualModel
import com.hmx.assistant.settings.ui.models.ModelIdStyle
import com.hmx.assistant.settings.ui.models.ModelSetupCopy
import com.hmx.assistant.settings.ui.models.ModelSetupUi
import com.hmx.assistant.settings.ui.models.ModelSetupViewModel
import com.hmx.assistant.settings.ui.models.ModelsCopy
import com.hmx.assistant.settings.ui.models.Page
import com.hmx.assistant.settings.ui.models.clearSpeechProbe
import com.hmx.assistant.settings.ui.models.edit
import com.hmx.assistant.settings.ui.models.ensureListed
import com.hmx.assistant.settings.ui.models.pick
import com.hmx.assistant.settings.ui.models.pickSpeech
import com.hmx.assistant.settings.ui.models.pickSpeechModel
import com.hmx.assistant.settings.ui.models.pickSttModel

/** Select an action on the page. */
class SpeechPickActions(
    /** "Comes with your phone" or "No need": it will take effect on the spot and return. */
    val pick: (SpeechChoice) -> Unit = {},
    /** Migrated directory model: only references are saved, no networking is required. */
    val pickRef: (VoiceModelRef) -> Unit = {},
    /** (Service provider id, model name): Try the transfer first, then select and return after it passes; both those clicked in the list and those filled in by hand go here. */
    val pickModel: (String, String) -> Unit = { _, _ -> },
    /** Enter the settings page of bean bag streaming recognition. */
    val openDoubao: () -> Unit = {},
    /** (API Key, App ID, Access Token, billing method): Encrypt the credentials and select them; not connected to the Internet. */
    val saveDoubao: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    /** Inherit the saved credentials, switch to this billing method and select it. */
    val useDoubao: (String) -> Unit = {},
    val clearDoubao: () -> Unit = {},
    /** Enter the settings page of self-built Fun-ASR and Bailian. */
    /** Enter the settings page of "Qianwen Real-time Speech Recognition" (three tabs: self-built, Bailian Beijing, and Bailian Singapore). */
    val openFunAsr: () -> Unit = {},
    /** Use the same one as last time (a self-built address, or a model of a certain area in Bailian) and select it on the spot. */
    val useFunAsr: () -> Unit = {},
)

/**
 * Settings › Model › Speech-to-text: Bring a model status yourself, which can be entered directly from elsewhere (for example, "Voice input is not yet available" in the input box).
 * After selecting (the service provider model that comes with the phone, is not used, and passes the trial transfer), return to the page you entered.
 */
@Composable
fun SpeechModelScreen(
    store: ProviderStore, onBack: () -> Unit, onOpenServices: (() -> Unit)? = null, onOpenVoicePacks: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val settings = (context.applicationContext as? MaxApp)?.speech
    val voiceModels = remember { VoiceModelEnvironment.get(context) }
    var doubaoConfigured by remember { mutableStateOf(settings?.hasDoubaoCredentials == true) }
    // The setting page of Doubao is stacked on this page; press the return key to close it first
    var doubaoOpen by remember { mutableStateOf(false) }
    // The saved content of the three tabs of "Qianwen Real-time Speech Recognition"; reread after saving or deleting
    fun funAsrSaved() = settings?.let { s ->
        FunAsrSaved(
            s.funAsrUrl, BailianRegion.entries.filter(s::hasBailianKey).toSet(),
            BailianRegion.entries.associateWith(s::bailianModel), BailianRegion.entries.associateWith(s::bailianWorkspace),
            s.funAsrLanguage, BailianRegion.entries.associateWith(s::bailianLanguage),
        )
    } ?: FunAsrSaved()
    var funAsrSaved by remember { mutableStateOf(funAsrSaved()) }
    var funAsrLast by remember { mutableStateOf(settings?.lastLive) }
    var funAsrOpen by remember { mutableStateOf(false) }
    var liveProbe by remember { mutableStateOf(LiveProbeUi()) }
    // First, go through the opening and ending once, and then save if you pass; if you fail, leave the reason on the settings page.
    fun probeThen(protocol: com.hmx.assistant.voice.LiveAsrProtocol, url: String, headers: Map<String, String>, save: () -> Unit) {
        if (liveProbe.testing) return
        liveProbe = LiveProbeUi(testing = true)
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                runCatching { probeLiveAsr(protocol, { LiveAsrTransport().connect(url, headers) }) }.exceptionOrNull()
            }
            liveProbe = if (error == null) {
                runCatching(save).exceptionOrNull()?.let { LiveProbeUi(error = tr(R.string.speech_doubao_save_failed)) } ?: LiveProbeUi()
            } else LiveProbeUi(error = SpeechOptions.probeFailure(error))
        }
    }
    val vm = remember {
        ModelSetupViewModel(
            store, scope,
            speech = settings,
            systemSpeech = {
                val silent = settings?.systemSilent?.value ?: false
                SystemSpeech.capability(context.applicationContext, silent)
            },
            stt = voiceModels.stt,
        )
    }
    val ui by vm.state.collectAsState()
    val probe by vm.speechProbe.collectAsState()
    LaunchedEffect(ui.sttCatalog != null) {
        if (ui.sttCatalog == null) vm.ensureListed()
        vm.clearSpeechProbe()
    }
    val actions = SpeechPickActions(
        pick = { vm.pickSpeech(it); onBack() },
        pickRef = { vm.pickSttModel(it) },
        pickModel = { pid, model -> vm.pickSpeechModel(pid, model, onPicked = onBack) },
        openDoubao = { doubaoOpen = true },
        // After saving, return to the speech-to-text page and see that it has been selected.
        saveDoubao = { key, appId, token, resource ->
            checkNotNull(settings).saveDoubao(DoubaoCredentials(key, appId, token), resource)
            doubaoConfigured = true
            vm.pickSpeech(SpeechChoice.Doubao(resource))
            doubaoOpen = false
        },
        useDoubao = { resource -> vm.pickSpeech(SpeechChoice.Doubao(resource)); doubaoOpen = false },
        clearDoubao = {
            settings?.clearDoubao()
            doubaoConfigured = false
            settings?.let { vm.pickSpeech(it.choice.value) }
            doubaoOpen = false
        },
        openFunAsr = { liveProbe = LiveProbeUi(); funAsrOpen = true },
        // Use the last one (self-built or a certain area of Bailian); the time setting page cannot be used
        useFunAsr = {
            when (val last = settings?.lastLive) {
                is SpeechChoice.FunAsr -> { settings.saveFunAsr(last.url, last.language); vm.pickSpeech(settings.choice.value) }
                is SpeechChoice.Bailian -> { settings.saveBailian("", last); vm.pickSpeech(settings.choice.value) }
                else -> { liveProbe = LiveProbeUi(); funAsrOpen = true }
            }
        },
    )
    fun funAsrDone() {
        funAsrSaved = funAsrSaved(); funAsrLast = settings?.lastLive
        settings?.let { vm.pickSpeech(it.choice.value) }
    }
    when {
        doubaoOpen -> {
            BackHandler { doubaoOpen = false }
            DoubaoSetupPage(ui.speech, doubaoConfigured, actions) { doubaoOpen = false }
        }
        funAsrOpen -> {
            BackHandler { funAsrOpen = false }
            FunAsrSetupPage(
                FunAsrTab.of(ui.speech.takeIf { it is SpeechChoice.FunAsr || it is SpeechChoice.Bailian } ?: funAsrLast), funAsrSaved, liveProbe,
                onTab = { if (!liveProbe.testing) liveProbe = LiveProbeUi() },
                onSaveLocal = { url, language ->
                    probeThen(FunAsrProtocol(language), url, emptyMap()) {
                        checkNotNull(settings).saveFunAsr(url, language)
                        funAsrDone(); funAsrOpen = false
                    }
                },
                onSaveBailian = { input ->
                    val usable = input.key.ifBlank { settings?.bailianKey(input.region).orEmpty() }
                    if (usable.isBlank()) liveProbe = LiveProbeUi(error = tr(R.string.speech_live_auth))
                    else probeThen(BailianProtocol(input.model, input.language), input.region.endpoint(input.workspace), mapOf("Authorization" to "Bearer $usable")) {
                        checkNotNull(settings).saveBailian(input.key, SpeechChoice.Bailian(input.model, input.region, input.workspace, input.language))
                        funAsrDone(); funAsrOpen = false
                    }
                },
                onClearBailian = { region -> settings?.clearBailian(region); funAsrDone() },
            ) { funAsrOpen = false }
        }
        ui.sttCatalog != null -> MigratedSpeechModelContent(ui, actions, onBack, onOpenServices, onOpenVoicePacks)
        else -> SpeechModelContent(ui, probe, actions, onBack, doubaoConfigured, funAsrLast != null)
    }
}

/** After migration, only the models in the directory are selected; the system health instructions are retained, and the model selection itself does not send a request. */
@Composable
private fun MigratedSpeechModelContent(
    ui: ModelSetupUi, actions: SpeechPickActions, onBack: () -> Unit, onOpenServices: (() -> Unit)?,
    onOpenVoicePacks: (() -> Unit)?,
) {
    val context = LocalContext.current
    val environment = remember { VoiceModelEnvironment.get(context) }
    val voiceVm = rememberVoiceCatalogViewModel(environment)
    // The file may have been deleted (or downloaded) elsewhere: read "Download Required" again when returning to this page
    val resumed = rememberResumeCount()
    val packsAvailable = remember { environment.hasRunnableVoicePacks() }
    val catalog = requireNotNull(ui.sttCatalog)
    val system = ui.systemSpeech
    val selection = catalog.selections.stt
    val systemSelected = system.usable &&
        (selection == SttSelection.Model(SttSelectionController.SYSTEM_STT_REF) || selection == SttSelection.Auto)
    val c = MaxTheme.colors
    Page(tr(R.string.voice_hub_stt), onBack) {
        Text(
            tr(R.string.speech_hint), Modifier.padding(top = 4.dp, bottom = 12.dp), style = MaxType.Body, color = c.ink2,
        )
        GroupCard {
            RadioRow(
                tr(R.string.speech_system), selected = systemSelected, enabled = system.available,
                onClick = { actions.pick(SpeechChoice.System) }, first = true,
                subtitle = tr(
                    when {
                        !system.available -> R.string.speech_system_none_note
                        !system.responsive -> R.string.speech_system_silent_note
                        system.onDevice -> R.string.speech_system_note
                        else -> R.string.speech_system_note_online
                    },
                ),
                trailing = {
                    when {
                        system.usable -> StatusPill(tr(R.string.speech_tag_ok), PillTone.Ok)
                        system.available -> StatusPill(tr(R.string.speech_tag_silent), PillTone.Neutral)
                        else -> StatusPill(tr(R.string.speech_tag_none), PillTone.Neutral)
                    }
                },
            )
            RadioRow(
                tr(R.string.models_off), selected = selection == SttSelection.Off,
                onClick = { actions.pick(SpeechChoice.Off) }, note = tr(R.string.speech_off_note),
            )
        }
        val choices = voiceOptions(VoiceCapability.STT, catalog, ui.providers).filter { it.source != VoiceSource.Device }
        if (choices.isNotEmpty()) {
            GroupLabel(tr(R.string.voice_choices_label))
            VoiceOptionList(
                choices, (selection as? SttSelection.Model)?.ref, tr(R.string.voice_try_stt), voiceVm,
                onPick = { choice -> actions.pickRef(voiceVm.ensureInCatalog(choice)) },
                onTest = { choice -> voiceVm.tryChoice(choice, "") },
                badge = voicePackBadge(environment, catalog, resumed),
            )
        }
        if (packsAvailable && onOpenVoicePacks != null) {
            GroupCard(Modifier.padding(top = 4.dp)) {
                ListRow(
                    MaxIcons.Download, tr(R.string.voice_packs_title), tr(R.string.voice_packs_entry_sub), first = true,
                    onClick = onOpenVoicePacks, modifier = Modifier.testTag("speech-voice-packs"),
                ) { RowChevron() }
            }
        }
        VoiceFallbackSection(VoiceCapability.STT, catalog, ui.providers, voiceVm)
        onOpenServices?.let { VoiceMoreServices(it) }
        FooterNote(tr(R.string.voice_stt_footer), Modifier.padding(top = 8.dp))
    }
}

/** The selection page without status is convenient for testing: the top paragraph states, "comes with the phone" and "does not need to be used", and the following is grouped by service provider for single selection. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SpeechModelContent(
    ui: ModelSetupUi, probe: Map<String, String>, actions: SpeechPickActions, onBack: () -> Unit, doubaoConfigured: Boolean = false,
    funAsrConfigured: Boolean = false,
) {
    val c = MaxTheme.colors
    val system = ui.systemSpeech
    val choice = ui.speech
    // When I didn’t select it, I had a mobile phone that came with it and I was using it, so I marked it as selected even if I didn’t select it.
    // When it is marked as unresponsive, it is not marked; the line can still be clicked. If you re-select it, clear the mark and try again.
    val systemSelected = system.usable && (choice == SpeechChoice.System || choice == SpeechChoice.Auto)
    Page(tr(R.string.role_speech), onBack) {
        Text(
            tr(R.string.speech_hint), Modifier.padding(top = 4.dp, bottom = 12.dp), style = MaxType.Body, color = c.ink2,
        )
        GroupCard {
            RadioRow(
                tr(R.string.speech_system), selected = systemSelected, enabled = system.available,
                onClick = { actions.pick(SpeechChoice.System) }, first = true,
                subtitle = tr(
                    when {
                        !system.available -> R.string.speech_system_none_note
                        !system.responsive -> R.string.speech_system_silent_note
                        system.onDevice -> R.string.speech_system_note
                        else -> R.string.speech_system_note_online
                    },
                ),
                trailing = {
                    when {
                        system.usable -> StatusPill(tr(R.string.speech_tag_ok), PillTone.Ok)
                        system.available -> StatusPill(tr(R.string.speech_tag_silent), PillTone.Neutral)
                        else -> StatusPill(tr(R.string.speech_tag_none), PillTone.Neutral)
                    }
                },
            )
            RadioRow(
                tr(R.string.models_off), selected = choice == SpeechChoice.Off, onClick = { actions.pick(SpeechChoice.Off) },
                note = tr(R.string.speech_off_note),
            )
        }
        LiveRows(choice, doubaoConfigured, funAsrConfigured, actions)
        SpeechOptions.groups(ui.providers).forEach { g ->
            val p = g.provider
            val testing = ui.speechTesting == p.id
            GroupLabel(ModelsCopy.providerName(p))
            // The model selected by hand is not in the list, and a line is added to mark it as selected, so that people can see which one is being used.
            val picked = (choice as? SpeechChoice.Provider)
                ?.takeIf { it.providerId == p.id }?.model
            val rows = if (picked != null && picked !in g.models) g.models + picked else g.models
            GroupCard {
                rows.forEachIndexed { i, id ->
                    RadioRow(
                        id, selected = id == picked, onClick = { actions.pickModel(p.id, id) }, first = i == 0,
                        titleStyle = ModelIdStyle, enabled = ui.speechTesting == null,
                        trailing = { CapabilityTag(tr(R.string.speech_tag_speech)) },
                    )
                }
                // What is not in the list (the list is incomplete or this company does not provide a list) must be filled in by hand
                Box(Modifier.testTag("speech-manual-${p.name}")) {
                    ManualModel(p, if (testing) ListState.Running else null, first = rows.isEmpty()) { actions.pickModel(p.id, it) }
                }
            }
            when {
                probe[p.id] != null -> {
                    // The reason why the list is too long is that it falls outside the screen and there is no response when I click on it: when it comes out, scroll until it is visible.
                    val why = probe.getValue(p.id)
                    val into = remember { BringIntoViewRequester() }
                    LaunchedEffect(why) { into.bringIntoView() }
                    FooterNote(why, Modifier.bringIntoViewRequester(into).testTag("speech-pick-failed"), color = c.bad)
                }
                testing && rows.isNotEmpty() -> FooterNote(ModelSetupCopy.TESTING, Modifier.testTag("speech-pick-running"))
            }
        }
        FooterNote(tr(R.string.speech_footer), Modifier.padding(top = 8.dp))
    }
}

/**
 * A group of "speech-and-transfer voice services": one line each for Doubao and "Qianwen Real-time Speech Recognition" (self-built service, Bailian Beijing, Bailian Singapore).
 * If it has not been set, click the settings page; after setting it, click the circle to use it (Fun-ASR, use the last one), go to "Settings" on the right to change or delete it.
 * The credentials are stored separately from the chat service provider, the model is not listed, and there is no trial transfer.
 */
@Composable
private fun LiveRows(choice: SpeechChoice, doubao: Boolean, funAsr: Boolean, actions: SpeechPickActions) {
    GroupLabel(tr(R.string.speech_doubao_group))
    GroupCard {
        val plan = (choice as? SpeechChoice.Doubao)?.resourceId ?: DoubaoProtocol.DURATION
        val doubaoSelected = doubao && choice is SpeechChoice.Doubao
        LiveServiceRow(
            tr(R.string.speech_doubao_model),
            if (doubaoSelected) tr(R.string.speech_doubao_configured, tr(planName(plan))) else tr(R.string.speech_doubao_note),
            selected = doubaoSelected, configured = doubao, first = true, tag = "speech-doubao-edit",
            onPick = { actions.pick(SpeechChoice.Doubao(plan)) }, onOpen = actions.openDoubao,
        )
        val using = when (choice) {
            is SpeechChoice.FunAsr -> funAsrTabName(FunAsrTab.Local) + " · " + FunAsrProtocol.hostOf(choice.url)
            is SpeechChoice.Bailian -> funAsrTabName(FunAsrTab.of(choice)) + " · " + choice.model
            else -> null
        }
        LiveServiceRow(
            tr(R.string.speech_funasr_service), using ?: tr(R.string.speech_funasr_choose_note),
            selected = using != null, configured = funAsr, first = false, tag = "speech-funasr-edit",
            onPick = actions.useFunAsr, onOpen = actions.openFunAsr,
        )
    }
}

private fun planName(resource: String): Int =
    if (resource == DoubaoProtocol.CONCURRENT) R.string.speech_doubao_concurrent else R.string.speech_doubao_duration

/**
 * Settings page for beanbao streaming recognition: fill in the credentials (API Key in the new version of the console, or App ID + Access Token in the old version) and select the billing method.
 * Save without connecting to the Internet; saved credentials will not be backfilled, and the input box will not enter a recoverable state. If you only change the billing method and do not refill the credentials, the existing credentials will be used.
 */
@Composable
fun DoubaoSetupPage(choice: SpeechChoice, configured: Boolean, actions: SpeechPickActions, onBack: () -> Unit) {
    val c = MaxTheme.colors
    var legacy by remember { mutableStateOf(false) }
    var key by remember { mutableStateOf("") }
    var appId by remember { mutableStateOf("") }
    var token by remember { mutableStateOf("") }
    var resource by remember { mutableStateOf((choice as? SpeechChoice.Doubao)?.resourceId ?: DoubaoProtocol.DURATION) }
    var failed by remember { mutableStateOf(false) }
    val credentials = DoubaoCredentials(if (legacy) "" else key.trim(), if (legacy) appId.trim() else "", if (legacy) token.trim() else "")
    val unchanged = key.isBlank() && appId.isBlank() && token.isBlank()
    Page(tr(R.string.speech_doubao_model), onBack) {
        Text(tr(R.string.speech_doubao_setup_hint), Modifier.padding(top = 4.dp, bottom = 4.dp), style = MaxType.Body, color = c.ink2)
        GroupLabel(tr(R.string.speech_doubao_credentials))
        SegmentedControl(
            listOf(tr(R.string.speech_doubao_new), tr(R.string.speech_doubao_legacy)), if (legacy) 1 else 0,
            onSelect = { legacy = it == 1; key = ""; appId = ""; token = "" },
            Modifier.padding(bottom = 8.dp),
        )
        GroupCard {
            if (legacy) {
                InputRow("App ID", appId, { appId = it }, tr(R.string.speech_doubao_enter_app), first = true, labelWidth = 110.dp)
                InputRow("Access Token", token, { token = it }, tr(R.string.speech_doubao_enter_key), secret = true, labelWidth = 110.dp)
            } else {
                InputRow("API Key", key, { key = it }, tr(R.string.speech_doubao_enter_key), first = true, secret = true, labelWidth = 110.dp)
            }
        }
        GroupLabel(tr(R.string.speech_doubao_plan))
        GroupCard {
            RadioRow(
                tr(R.string.speech_doubao_duration), selected = resource == DoubaoProtocol.DURATION, first = true,
                onClick = { resource = DoubaoProtocol.DURATION }, note = tr(R.string.speech_doubao_duration_note),
            )
            RadioRow(
                tr(R.string.speech_doubao_concurrent), selected = resource == DoubaoProtocol.CONCURRENT,
                onClick = { resource = DoubaoProtocol.CONCURRENT }, note = tr(R.string.speech_doubao_concurrent_note),
            )
        }
        FooterNote(tr(R.string.speech_doubao_privacy), Modifier.padding(top = 8.dp))
        MaxButton(
            tr(R.string.speech_doubao_save),
            onClick = {
                failed = runCatching {
                    if (configured && unchanged) actions.useDoubao(resource)
                    else actions.saveDoubao(credentials.apiKey, credentials.appId, credentials.accessKey, resource)
                }.isFailure
                key = ""; appId = ""; token = ""
            },
            Modifier.fillMaxWidth().padding(top = 8.dp).testTag("speech-doubao-save"),
            enabled = credentials.valid || configured && unchanged,
        )
        if (failed) FooterNote(tr(R.string.speech_doubao_save_failed), Modifier.padding(top = 8.dp), color = c.bad)
        if (configured) {
            Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
                Text(
                    tr(R.string.speech_doubao_remove),
                    Modifier.clip(MaxShapes.Pill).clickable(onClick = actions.clearDoubao).padding(horizontal = 16.dp, vertical = 12.dp)
                        .testTag("speech-doubao-remove"),
                    style = MaxType.Body, color = c.bad,
                )
            }
        }
    }
}
