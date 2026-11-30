package com.hmx.assistant.voice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.settings.Provider
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.VoiceSettings
import com.hmx.assistant.ui.components.ActionSheet
import com.hmx.assistant.ui.components.ButtonKind
import com.hmx.assistant.ui.components.ButtonSize
import com.hmx.assistant.ui.components.CapabilityTag
import com.hmx.assistant.ui.components.FooterNote
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.GroupLabel
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.components.MaxButton
import com.hmx.assistant.ui.components.PillTone
import com.hmx.assistant.ui.components.RadioRow
import com.hmx.assistant.ui.components.RowChevron
import com.hmx.assistant.ui.components.RowValue
import com.hmx.assistant.ui.components.SheetAction
import com.hmx.assistant.ui.components.SheetTrailing
import com.hmx.assistant.ui.components.StatusPill
import com.hmx.assistant.ui.components.TagTone
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import com.hmx.assistant.voice.VoicePlayer
import com.hmx.assistant.voice.model.ProviderVoiceOffers
import com.hmx.assistant.voice.model.adapters.SttHooks
import com.hmx.assistant.voice.model.SttSelection
import com.hmx.assistant.voice.model.SttSelectionController
import com.hmx.assistant.core.model.TtsCapabilities
import com.hmx.assistant.voice.model.VoiceAccount
import com.hmx.assistant.voice.model.VoiceAccountManager
import com.hmx.assistant.voice.model.CallEngine
import com.hmx.assistant.voice.model.VoiceCapability
import com.hmx.assistant.voice.model.VoiceCatalogSnapshot
import com.hmx.assistant.voice.model.VoiceModel
import com.hmx.assistant.voice.model.VoiceModelEnvironment
import com.hmx.assistant.voice.model.VoiceModelError
import com.hmx.assistant.voice.model.VoiceModelProbe
import com.hmx.assistant.voice.model.VoiceModelRef
import com.hmx.assistant.voice.model.VoiceVoices
import com.hmx.assistant.core.model.TtsRequest
import com.hmx.assistant.calls.ui.callModeLine
import com.hmx.assistant.calls.ui.listenUnusableForCalls
import com.hmx.assistant.settings.ui.models.ModelIdStyle
import com.hmx.assistant.settings.ui.models.Page
import com.hmx.assistant.settings.ui.models.listed
import com.hmx.assistant.settings.ui.models.pick
import com.hmx.assistant.settings.ui.models.use

/** Catalog state, probes and account actions shared by the voice pages; one per page, players stop with it. */
@Composable
internal fun rememberVoiceCatalogViewModel(voiceModels: VoiceModelEnvironment): VoiceCatalogViewModel {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val player = remember { VoicePlayer(context) }
    val viewModel = remember(voiceModels) {
        val manager = VoiceAccountManager(voiceModels.catalog, requireNotNull(voiceModels.credentialStore))
        val probe = VoiceModelProbe(
            environment = voiceModels,
            startStt = { ref -> voiceModels.stt.start(context, ref, null, SttHooks()) },
            synthesize = { ref, request ->
                voiceModels.tts.createTts(context, ref, TtsCapabilities()).synthesize(request)
            },
            connectRealtime = { ref ->
                val controller = voiceModels.realtime
                controller.provider(ref).connect(controller.profile(ref), controller.credentials(ref), "", false).close()
            },
        )
        VoiceCatalogViewModel(
            environment = voiceModels,
            manager = manager,
            probe = probe,
            scope = scope,
            playAudio = { bytes, mime -> player.play(bytes, mime) },
            playAudioWithStatus = { bytes, mime, onStarted -> player.playAndAwait(bytes, mime, onStarted) },
            onStopAudio = { player.stop() },
        )
    }
    DisposableEffect(viewModel) { onDispose { viewModel.stopAllProbes() } }
    return viewModel
}

/**
 * Change the reading model. The timbre will then return to the new model's own default: the timbre name of the previous model will probably not exist in the new model, and bringing it over will only cause the synthesis to fail.
 * The same is true for selecting the reading model on the phone (see the calling place of [com.hmx.assistant.voice.model.VoiceCatalogStore.setPhoneVoice].
 * Write the model first, and then clear the timbre after writing it (the same order as [chooseSystemTtsEngine] when changing the system reading engine.
 * Reselect the current model without changing the sound. Even when the old settings have not been migrated into the directory (the migration was unsuccessful), they will not change: the timbres recorded in the old selection were still used for reading at that time.
 * The selection here has no effect on it.
 */
internal fun selectReadAloud(voiceModels: VoiceModelEnvironment, settings: VoiceSettings, ref: VoiceModelRef) {
    val switching = voiceModels.tts.migrated && voiceModels.tts.current() != ref
    // Change the model first, then clear the timbre after writing it: when the directory writing fails (throws out), the model and timbre remain the same.
    voiceModels.tts.select(ref)
    if (switching) settings.setVoice("")
}

/** Writes a chat-account offer into the catalog the first time it is picked or tested. */
internal fun VoiceCatalogViewModel.ensureInCatalog(choice: VoiceOption): VoiceModelRef {
    val provider = choice.provider ?: return choice.ref
    val offer = choice.offer ?: return choice.ref
    return ProviderVoiceOffers.adopt(catalog, provider, offer, choice.ref.capability)
}

/** Runs the capability's own test: a real sentence for speech input, a played sample for reading, a connection for calls. */
internal fun VoiceCatalogViewModel.tryChoice(choice: VoiceOption, sample: String, ttsRequest: TtsRequest = TtsRequest(sample)) {
    val ref = ensureInCatalog(choice)
    when (ref.capability) {
        VoiceCapability.STT -> verifyStt(ref)
        VoiceCapability.TTS -> verifyTts(ref, ttsRequest)
        VoiceCapability.REALTIME -> verifyRealtime(ref)
    }
}

@Composable
internal fun voiceSourceLabel(source: VoiceSource): String = when (source) {
    VoiceSource.Device -> stringResource(R.string.voice_source_device)
    VoiceSource.OnDevice -> stringResource(R.string.voice_engine_on_device)
    is VoiceSource.ChatAccount -> stringResource(R.string.voice_source_account, source.name)
    is VoiceSource.Service -> stringResource(R.string.voice_source_service, source.name)
}

@Composable
private fun voiceTraitLabel(trait: VoiceTrait): String = stringResource(
    when (trait) {
        VoiceTrait.Live -> R.string.voice_trait_live
        VoiceTrait.AfterSpeech -> R.string.voice_trait_after
        VoiceTrait.Free -> R.string.voice_trait_free
        VoiceTrait.StreamingRead -> R.string.voice_trait_streaming_read
        VoiceTrait.WholeRead -> R.string.voice_trait_whole_read
        VoiceTrait.Interruptible -> R.string.voice_trait_interruptible
        VoiceTrait.PhoneOnly -> R.string.voice_trait_phone_only
    },
)

/**
 * The options card every use page shares: name, where it comes from, what it is like, and a test right beside it.
 * Picking never leaves the page, so the user can test what they just chose.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VoiceOptionList(
    choices: List<VoiceOption>,
    selected: VoiceModelRef?,
    testLabel: String,
    viewModel: VoiceCatalogViewModel,
    onPick: (VoiceOption) -> Unit,
    onTest: (VoiceOption) -> Unit,
    pickable: (VoiceOption) -> Boolean = { true },
    extraTop: (@Composable () -> Unit)? = null,
    /** There is an additional reminder label under the name (such as "need to download" for the local voice package); null is not available. */
    badge: (VoiceOption) -> String? = { null },
) {
    val probes by viewModel.probes.collectAsState()
    val transcripts by viewModel.transcripts.collectAsState()
    val c = MaxTheme.colors
    GroupCard {
        extraTop?.invoke()
        choices.forEachIndexed { index, choice ->
            val fp = if (choice.offer == null) viewModel.probeFingerprint(choice.ref) else null
            val probe = fp?.let { probes[it] } ?: VoiceProbeUi.Idle
            val transcript = fp?.let { transcripts[it] }.orEmpty()
            RadioRow(
                voiceModelDisplayName(choice.model),
                selected = choice.ref == selected,
                enabled = pickable(choice),
                onClick = { onPick(choice) },
                subtitle = voiceSourceLabel(choice.source),
                first = index == 0 && extraTop == null,
                titleStyle = ModelIdStyle,
                modifier = Modifier.testTag("voice-choice-${choice.ref.serviceId}-${choice.ref.modelId}"),
                below = {
                    Column {
                        val note = badge(choice)
                        if (choice.traits.isNotEmpty() || note != null) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                note?.let { StatusPill(it, PillTone.Warn, Modifier.testTag("voice-badge-${choice.ref.serviceId}-${choice.ref.modelId}")) }
                                choice.traits.forEach { trait ->
                                    CapabilityTag(voiceTraitLabel(trait), if (trait == VoiceTrait.Live || trait == VoiceTrait.StreamingRead || trait == VoiceTrait.Interruptible) TagTone.Accent else TagTone.Neutral)
                                }
                            }
                        }
                        when (probe) {
                            VoiceProbeUi.Idle -> if (choice.verified) Text(stringResource(R.string.voice_catalog_verified), Modifier.padding(top = 4.dp), style = MaxType.Hint, color = c.ok)
                            VoiceProbeUi.Running -> Text(stringResource(R.string.voice_catalog_testing), Modifier.padding(top = 4.dp), style = MaxType.Hint, color = c.ink3)
                            is VoiceProbeUi.Listening -> if (probe.converting) {
                                Text(stringResource(R.string.voice_catalog_testing), Modifier.padding(top = 4.dp), style = MaxType.Hint, color = c.ink3)
                            } else {
                                Row(
                                    Modifier
                                        .padding(top = 6.dp)
                                        .background(c.fill, MaxShapes.Button)
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        VoiceWave(probe.level, flat = false, reduceMotion = MaxTheme.reduceMotion, color = c.accent)
                                        Text(probe.transcript.ifBlank { stringResource(R.string.voice_catalog_listening) }, style = MaxType.Hint, color = c.ink2)
                                    }
                                    if (probe.canFinish) {
                                        MaxButton(
                                            stringResource(R.string.voice_result_done),
                                            onClick = { viewModel.finishStt(choice.ref) },
                                            kind = ButtonKind.Primary,
                                            size = ButtonSize.Small,
                                        )
                                    }
                                }
                            }
                            VoiceProbeUi.Playing -> Text(stringResource(R.string.voice_playing), Modifier.padding(top = 4.dp), style = MaxType.Hint, color = c.ink2)
                            is VoiceProbeUi.Failed -> Text(voiceErrorText(probe.error), Modifier.padding(top = 4.dp), style = MaxType.Hint, color = c.bad)
                            VoiceProbeUi.Verified -> {
                                val label = if (transcript.isNotBlank()) "${stringResource(R.string.voice_catalog_verified)} · “$transcript”"
                                else stringResource(R.string.voice_catalog_verified)
                                Text(label, Modifier.padding(top = 4.dp), style = MaxType.Hint, color = c.ok)
                            }
                        }
                    }
                },
                trailing = {
                    MaxButton(
                        if (probe.isActive) stringResource(R.string.chat_audio_stop) else testLabel,
                        onClick = { if (probe.isActive) viewModel.stopProbe(choice.ref) else onTest(choice) },
                        kind = if (probe.isActive) ButtonKind.Secondary else ButtonKind.Tonal,
                        size = ButtonSize.Small,
                        modifier = Modifier.testTag("voice-try-${choice.ref.serviceId}-${choice.ref.modelId}"),
                    )
                },
            )
        }
    }
}

/**
 * A list of voices in a bottom sheet; the saved one is listed even when it is not a known voice. The last row takes
 * any voice id (a cloned voice, one newer than the list), so the list never limits what can be used. The first row goes
 * back to the service's default voice. With [onAudition] each voice gets a listen button; the caller owns playback and
 * stops it when the sheet goes away.
 */
@Composable
internal fun VoicePickerSheet(
    voices: List<String>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
    model: VoiceModel? = null,
    onAudition: ((String) -> Unit)? = null,
    auditioningVoice: String? = null,
) {
    var typing by remember { mutableStateOf(false) }
    if (typing) {
        TextEntryDialog(
            title = stringResource(R.string.voice_enter_voice_id), label = stringResource(R.string.voice_voice_id),
            onDismiss = onDismiss, onConfirm = { onPick(it); onDismiss() }, tag = "voice-id-input",
        )
        return
    }
    val actions = listOf(SheetAction(stringResource(R.string.voice_voice_default), searchable = false) { onPick("") }) +
        voices.filter { it.isNotBlank() }.map { voice ->
            val label = VoiceVoices.label(model, voice)
            val playing = auditioningVoice == voice
            SheetAction(
                label,
                trailing = onAudition?.let { play ->
                    SheetTrailing(
                        if (playing) MaxIcons.Stop else MaxIcons.Sound,
                        if (playing) stringResource(R.string.chat_audio_stop) else stringResource(R.string.voice_audition, label),
                    ) { play(voice) }
                },
            ) {
                onPick(voice)
            }
        } +
        SheetAction(stringResource(R.string.voice_enter_voice_id), MaxIcons.Edit, searchable = false) { typing = true }
    // When "Manual Input" is selected, the panel will be closed smoothly. Stop it here and let the input box continue to appear.
    ActionSheet(stringResource(R.string.voice_voice), actions, searchHint = stringResource(R.string.search)) { if (!typing) onDismiss() }
}

/**
 * When the trial transfer fails, the user is shown a sentence: What to do if the local voice package fails (if it is not installed, it means "need to download", if the file is damaged, it means "corrupted, please download again", and the rest means "please try again"),
 * The reason for not showing English; otherwise, it is the original words of the service provider.
 */
@Composable
internal fun voiceErrorText(error: VoiceModelError): String = when (error) {
    is VoiceModelError.PackMissing -> stringResource(R.string.voice_pack_needs_download)
    is VoiceModelError.OnDeviceFailed -> stringResource(onDeviceFailureText(error))
    is VoiceModelError.NoSpeechDetected -> stringResource(R.string.voice_catalog_no_speech)
    else -> error.detail
}

/** Shown under each use page: where to connect more services. */
@Composable
internal fun VoiceMoreServices(onOpenServices: () -> Unit) {
    GroupLabel(stringResource(R.string.voice_more_label))
    GroupCard {
        ListRow(MaxIcons.Plus, stringResource(R.string.voice_more_services), first = true, onClick = onOpenServices) { RowChevron() }
    }
}

/** The model a reference points to, or null when it no longer resolves. */
internal fun VoiceCatalogSnapshot.modelOf(ref: VoiceModelRef?): VoiceModel? =
    ref?.let { r -> models.firstOrNull { it.serviceId == r.serviceId && it.id == r.modelId } }

/** The display name of a selected model, or null when the reference no longer resolves. */
@Composable
internal fun VoiceCatalogSnapshot.nameOf(ref: VoiceModelRef?): String? = modelOf(ref)?.let { voiceModelDisplayName(it) }

/** Number of accounts voice can use: the phone itself, connected chat accounts that offer voice, and voice-only services. */
internal fun voiceServiceCount(snapshot: VoiceCatalogSnapshot, providers: List<Provider>): Int {
    val accounts = providers.count { p ->
        ProviderVoiceOffers.offers(p).isNotEmpty() ||
            snapshot.services.any { (it.account as? VoiceAccount.ExistingProvider)?.providerId == p.id }
    }
    val owned = snapshot.services.count { it.account !is VoiceAccount.ExistingProvider && it.id != SttSelectionController.SYSTEM_STT_SERVICE.id }
    return 1 + accounts + owned
}

/**
 * The single "Voice" group on the models page: three uses, each saying who does it now, plus the accounts row.
 * A use that cannot work yet says so and leads to its page instead of being greyed out.
 */
@Composable
internal fun VoiceHubSection(
    snapshot: VoiceCatalogSnapshot,
    providers: List<Provider>,
    readAloudOn: Boolean,
    onStt: () -> Unit,
    onTts: () -> Unit,
    onCallMode: () -> Unit,
    onServices: () -> Unit,
) {
    val selections = snapshot.selections
    val sttLine = when (val stt = selections.stt) {
        SttSelection.Off -> stringResource(R.string.voice_hub_off)
        SttSelection.Auto -> stringResource(R.string.voice_source_device)
        is SttSelection.Model -> snapshot.nameOf(stt.ref) ?: stringResource(R.string.voice_hub_none)
    }
    val ttsName = snapshot.nameOf(selections.tts)
    val realtimeName = snapshot.nameOf(selections.realtime)
    GroupLabel(stringResource(R.string.voice_hub_group))
    GroupCard(Modifier.testTag("voice-hub")) {
        ListRow(MaxIcons.Mic, stringResource(R.string.voice_hub_stt), sttLine, first = true, onClick = onStt,
            modifier = Modifier.testTag("voice-hub-stt")) { RowChevron() }
        ListRow(MaxIcons.Sound, stringResource(R.string.voice_hub_tts),
            if (readAloudOn) ttsName ?: stringResource(R.string.voice_hub_none) else stringResource(R.string.voice_hub_off),
            onClick = onTts, modifier = Modifier.testTag("voice-hub-tts")) { RowChevron() }
        val engine = selections.resolvedEngine
        val needsSetup = when (engine) {
            CallEngine.Standard -> selections.listenUnusableForCalls() || selections.tts == null
            CallEngine.Realtime -> realtimeName == null
        }
        ListRow(MaxIcons.Handset, stringResource(R.string.voice_hub_call_mode), callModeLine(snapshot, engine),
            onClick = onCallMode, modifier = Modifier.testTag("voice-hub-call-mode")) {
            if (needsSetup) StatusPill(stringResource(R.string.voice_hub_setup), PillTone.Warn)
            RowChevron()
        }
    }
    GroupCard(Modifier.padding(top = 8.dp)) {
        ListRow(MaxIcons.Key, stringResource(R.string.voice_hub_services),
            stringResource(R.string.voice_hub_services_sub, voiceServiceCount(snapshot, providers)),
            first = true, onClick = onServices, modifier = Modifier.testTag("voice-hub-services")) { RowChevron() }
    }
    FooterNote(stringResource(R.string.voice_hub_footer), Modifier.padding(top = 6.dp))
}

/**
 * "Voice call": the realtime model in-app voice calls use, which AI phone calls follow unless they pick their own.
 * The voice comes from the model's own list.
 */
@Composable
fun RealtimeVoiceScreen(store: ProviderStore, onBack: () -> Unit, onOpenCalls: () -> Unit, onOpenServices: () -> Unit) {
    val context = LocalContext.current
    val voiceModels = remember { VoiceModelEnvironment.get(context) }
    val viewModel = rememberVoiceCatalogViewModel(voiceModels)
    val snapshot by voiceModels.catalog.state.collectAsState()
    val providers by store.providers.collectAsState()
    val choices = voiceOptions(VoiceCapability.REALTIME, snapshot, providers)
    val selected = snapshot.selections.realtime
    val selectedModel = snapshot.modelOf(selected)
    var voicesOpen by rememberSaveable { mutableStateOf(false) }
    val c = MaxTheme.colors
    Page(stringResource(R.string.voice_hub_realtime), onBack) {
        Text(stringResource(R.string.realtime_lead), Modifier.padding(top = 4.dp, bottom = 12.dp), style = MaxType.Body, color = c.ink2)
        if (selected == null) {
            GroupCard {
                ListRow(null, stringResource(R.string.realtime_empty), subtitle = stringResource(R.string.realtime_empty_note), first = true)
            }
        }
        if (choices.isEmpty()) {
            FooterNote(stringResource(R.string.realtime_none_available), Modifier.padding(top = 8.dp))
        } else {
            GroupLabel(stringResource(R.string.voice_choices_label))
            VoiceOptionList(
                choices, selected, stringResource(R.string.voice_try_realtime), viewModel,
                onPick = { choice -> voiceModels.realtime.select(viewModel.ensureInCatalog(choice)) },
                onTest = { choice -> viewModel.tryChoice(choice, "") },
                // In-app voice calls can only be received with interruptible two-way protocols; models that can only make phone calls are left in the list for description, select it and go to the AI page for making and receiving calls.
                pickable = { VoiceTrait.PhoneOnly !in it.traits },
            )
        }
        val binding = selectedModel?.realtime
        if (selectedModel != null && binding != null) {
            GroupLabel(stringResource(R.string.voice_settings_of, voiceModelDisplayName(selectedModel)))
            GroupCard {
                val speaker = binding.speaker
                ListRow(null, stringResource(R.string.voice_voice), first = true, onClick = { voicesOpen = true },
                    modifier = Modifier.testTag("realtime-voice")) {
                    RowValue(if (speaker.isBlank()) stringResource(R.string.voice_voice_default) else VoiceVoices.label(speaker))
                    RowChevron()
                }
            }
            if (voicesOpen) {
                VoicePickerSheet(
                    VoiceVoices.withCurrent(VoiceVoices.realtime(binding.protocol), binding.speaker),
                    onPick = { voice -> voiceModels.catalog.upsertModel(selectedModel.copy(realtime = binding.copy(speaker = voice))) },
                    onDismiss = { voicesOpen = false },
                )
            }
        }
        GroupLabel(stringResource(R.string.realtime_also_used))
        GroupCard {
            val own = snapshot.selections.callRealtime
            ListRow(
                MaxIcons.Phone, stringResource(R.string.calls_title),
                if (own == null) stringResource(R.string.realtime_calls_follow)
                else stringResource(R.string.realtime_calls_own, snapshot.nameOf(own) ?: own.modelId),
                first = true, onClick = onOpenCalls,
            ) { RowChevron() }
        }
        VoiceMoreServices(onOpenServices)
        FooterNote(stringResource(R.string.realtime_footer), Modifier.padding(top = 8.dp))
    }
}
