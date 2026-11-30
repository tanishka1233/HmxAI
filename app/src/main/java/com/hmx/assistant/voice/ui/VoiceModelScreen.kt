package com.hmx.assistant.voice.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.core.model.TtsRequest
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.TtsProtocol
import com.hmx.assistant.settings.VoiceChoice
import com.hmx.assistant.settings.VoiceSettings
import com.hmx.assistant.settings.normalizeVoiceSpeed
import com.hmx.assistant.settings.ttsModel
import com.hmx.assistant.ui.components.FooterNote
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.GroupLabel
import com.hmx.assistant.ui.components.InputRow
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.components.MaxButton
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.components.MaxSwitch
import com.hmx.assistant.ui.components.MaxTextField
import com.hmx.assistant.ui.components.RadioRow
import com.hmx.assistant.ui.components.RowChevron
import com.hmx.assistant.ui.components.RowValue
import com.hmx.assistant.voice.VoicePlayback
import com.hmx.assistant.voice.VoicePlayer
import com.hmx.assistant.voice.model.VoiceCapability
import com.hmx.assistant.voice.model.VoiceModelEnvironment
import com.hmx.assistant.voice.model.VoiceModelError
import com.hmx.assistant.voice.model.VoiceModelRef
import com.hmx.assistant.voice.model.VoiceVoices
import com.hmx.assistant.voice.model.settingsProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale
import com.hmx.assistant.settings.ui.models.Page

/**
 * Settings › Model › Sound model: Select service provider, model, interface, timbre, speaking speed; turn on reading/automatic reading/active speaking.
 * Not in [com.hmx.assistant.core.model.ModelRole]; as independent as speech transcription and image models.
 */
@Composable
fun VoiceModelScreen(store: ProviderStore, onBack: () -> Unit, onOpenServices: (() -> Unit)? = null) {
    val context = LocalContext.current
    val settings = VoiceSettings.get(context)
    val voiceModels = remember { VoiceModelEnvironment.get(context) }
    if (voiceModels.tts.migrated) {
        MigratedVoiceModelContent(voiceModels, settings, store, onBack, onOpenServices)
    } else {
        VoiceModelContent(store, settings, onBack)
    }
}

@Composable
internal fun VoiceModelContent(store: ProviderStore, settings: VoiceSettings, onBack: () -> Unit) {
    val context = LocalContext.current
    val state by settings.state.collectAsState()
    val providers by store.providers.collectAsState()
    val choice = state.choice
    val player = remember { VoicePlayer(context) }
    val playback by player.state.collectAsState()
    var test by remember { mutableStateOf<String?>(null) }
    DisposableEffect(player, choice?.providerId, choice?.model) { onDispose { player.stop() } }

    fun saveChoice(next: VoiceChoice) {
        settings.setChoice(next)
        test = null
    }

    val previewScope = key(choice?.providerId, choice?.model) { rememberCoroutineScope() }
    Page(tr(R.string.role_voice), onBack) {
        GroupCard {
            ListRow(
                null, tr(R.string.voice_enable), note = tr(R.string.voice_enable_note), first = true,
                trailing = { MaxSwitch(state.enabled, settings::setEnabled) },
            )
        }

        if (providers.isEmpty()) {
            FooterNote(tr(R.string.voice_no_providers))
        }

        choice?.let {
            GroupCard {
                InputRow(
                    tr(R.string.voice_name), choice.voice, onChange = { saveChoice(choice.copy(voice = it)) },
                    placeholder = "alloy / Kore", first = true,
                )
                NumericSettingRow(
                    label = tr(R.string.voice_speed),
                    value = choice.speed.toString(),
                    placeholder = "1.0",
                    keyboard = KeyboardType.Decimal,
                    parseValid = { it.toFloatOrNull()?.takeIf { v -> v.isFinite() && v > 0f } != null },
                    onSave = { raw ->
                        raw.toFloatOrNull()?.takeIf { v -> v.isFinite() && v > 0f }?.let { v ->
                            saveChoice(choice.copy(speed = normalizeVoiceSpeed(v)))
                        }
                    },
                )
            }
            GroupLabel(tr(R.string.voice_protocol))
            GroupCard {
                RadioRow(
                    tr(R.string.voice_protocol_openai), choice.protocol == TtsProtocol.OpenAiSpeech, first = true,
                    onClick = { saveChoice(choice.copy(protocol = TtsProtocol.OpenAiSpeech)) },
                )
                RadioRow(
                    tr(R.string.voice_protocol_gemini), choice.protocol == TtsProtocol.GeminiTts,
                    onClick = { saveChoice(choice.copy(protocol = TtsProtocol.GeminiTts)) },
                )
                if (choice.protocol == TtsProtocol.OpenAiSpeech) {
                    ListRow(
                        null, tr(R.string.voice_streaming), note = tr(R.string.voice_streaming_note),
                        trailing = {
                            MaxSwitch(choice.streaming, onCheckedChange = {
                                settings.setChoice(choice.copy(streaming = it))
                                test = null
                            })
                        },
                    )
                }
            }
        }

        GroupCard {
            ListRow(
                null, tr(R.string.voice_auto_read), first = true,
                trailing = { MaxSwitch(state.autoRead, settings::setAutoRead) },
            )
            ListRow(
                null, tr(R.string.voice_speak_tool),
                trailing = { MaxSwitch(state.speakTool, settings::setSpeakTool) },
            )
            ListRow(
                null, tr(R.string.voice_save_enabled), note = tr(R.string.voice_save_note),
                trailing = { MaxSwitch(state.saveEnabled, settings::setSaveEnabled) },
            )
            ListRow(
                null, tr(R.string.voice_ask_before_save),
                trailing = { MaxSwitch(state.askBeforeSave, settings::setAskBeforeSave, enabled = state.saveEnabled) },
            )
            NumericSettingRow(
                label = tr(R.string.voice_max_chars),
                value = state.maxCharsPerSpeak.toString(),
                placeholder = "2000",
                keyboard = KeyboardType.Number,
                parseValid = { it.trim().toIntOrNull()?.let { n -> n > 0 } == true },
                onSave = { raw -> raw.trim().toIntOrNull()?.takeIf { it > 0 }?.let(settings::setMaxChars) },
            )
        }

        val isPlaying = playback is VoicePlayback.Loading || playback is VoicePlayback.Playing
        MaxButton(
            if (isPlaying) tr(R.string.chat_audio_stop) else tr(R.string.voice_test),
            onClick = {
                if (isPlaying) {
                    player.stop()
                    test = null
                    return@MaxButton
                }
                val choice = choice ?: return@MaxButton
                val caps = settings.capabilities() ?: return@MaxButton
                val tts = store.ttsModel(choice, caps) ?: return@MaxButton
                previewScope.launch {
                    test = tr(R.string.voice_testing)
                    try {
                        player.play(
                            tts,
                            TtsRequest(
                                voiceSample(context),
                                choice.voice.ifBlank { null },
                                choice.speed,
                                "wav",
                            ),
                            streaming = choice.streaming,
                        ) { test = tr(R.string.voice_test_ok) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        test = tr(R.string.voice_test_failed, e.message ?: e.javaClass.simpleName)
                    }
                }
            },
            kind = if (isPlaying) com.hmx.assistant.ui.components.ButtonKind.Secondary else com.hmx.assistant.ui.components.ButtonKind.Primary,
            enabled = choice != null || isPlaying,
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        )
        playback.let { p ->
            val line = when (p) {
                VoicePlayback.Playing -> tr(R.string.voice_playing)
                VoicePlayback.Loading -> tr(R.string.voice_loading)
                is VoicePlayback.Error -> tr(R.string.voice_play_failed, p.message)
                VoicePlayback.Idle -> null
            }
            line?.let { FooterNote(it, Modifier.padding(top = 8.dp)) }
        }
        test?.let { FooterNote(it, Modifier.padding(top = 8.dp)) }
        FooterNote(tr(R.string.voice_footer), Modifier.padding(top = 10.dp))
    }
}

/** After migration, only models declared with TTS in the directory will be selected; preferences such as timbre, speaking speed, and streaming are still saved by [VoiceSettings]. */
@Composable
private fun MigratedVoiceModelContent(
    voiceModels: VoiceModelEnvironment,
    settings: VoiceSettings,
    store: ProviderStore,
    onBack: () -> Unit,
    onOpenServices: (() -> Unit)?,
) {
    val context = LocalContext.current
    val voiceVm = rememberVoiceCatalogViewModel(voiceModels)
    val providers by store.providers.collectAsState()
    var voicesOpen by remember { mutableStateOf(false) }
    val state by settings.state.collectAsState()
    val catalog by voiceModels.catalog.state.collectAsState()
    val tts = voiceModels.tts
    val selection = catalog.selections.tts
    val ttsModels = catalog.models.filter { it.tts != null }
    val selectedModel = selection?.let { ref ->
        ttsModels.firstOrNull { it.serviceId == ref.serviceId && it.id == ref.modelId }
    }
    val player = remember { VoicePlayer(context) }
    val playback by player.state.collectAsState()
    var test by remember { mutableStateOf<String?>(null) }
    var auditioningVoice by remember { mutableStateOf<String?>(null) }
    var auditionStarted by remember { mutableStateOf(false) }
    var auditionJob by remember { mutableStateOf<Job?>(null) }
    fun stopAudition() {
        auditionJob?.cancel()
        auditionJob = null
        auditioningVoice = null
        auditionStarted = false
        player.stop()
    }
    LaunchedEffect(playback) {
        if (auditioningVoice != null) {
            if (playback is VoicePlayback.Loading || playback is VoicePlayback.Playing) {
                auditionStarted = true
            } else if (auditionStarted && (playback is VoicePlayback.Idle || playback is VoicePlayback.Error)) {
                auditioningVoice = null
                auditionStarted = false
            }
        }
    }
    DisposableEffect(player, selection) {
        onDispose {
            auditionJob?.cancel()
            auditioningVoice = null
            auditionStarted = false
            player.stop()
        }
    }

    val previewScope = key(selection) { rememberCoroutineScope() }

    // Audition in the tone panel: shared with "Test" [player], only one piece is played at the same time (the new one replaces the old one);
    // It stops even when the panel is closed, the model is changed, or the page is left. Composition and playback are suspended in VoicePlayer and do not occupy the main thread.
    fun audition(voice: String, locale: Locale? = null) {
        if (auditioningVoice == voice) {
            stopAudition()
            return
        }
        val ref = selection ?: return
        val protocol = selectedModel?.tts?.protocol ?: return
        val caps = settings.capabilities(protocol.settingsProtocol() ?: return)
        val model = try {
            tts.createTts(context, ref, caps)
        } catch (_: VoiceModelError) {
            return
        }
        auditionJob?.cancel()
        auditioningVoice = voice
        auditionStarted = false
        val request = TtsRequest(voiceSample(context, locale), voice, state.speed, "wav")
        test = null
        auditionJob = previewScope.launch {
            try {
                player.play(model, request, streaming = state.streaming)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (auditioningVoice == voice) {
                    auditioningVoice = null
                    auditionStarted = false
                }
            }
        }
    }
    Page(tr(R.string.role_voice), onBack) {
        GroupCard {
            ListRow(
                null, tr(R.string.voice_enable), note = tr(R.string.voice_enable_note), first = true,
                trailing = { MaxSwitch(state.enabled, settings::setEnabled) },
            )
        }

        val choices = voiceOptions(VoiceCapability.TTS, catalog, providers)
        if (choices.isEmpty()) {
            FooterNote(tr(R.string.voice_no_tts_models))
        } else {
            GroupLabel(tr(R.string.voice_choices_label))
            VoiceOptionList(
                choices, selection, tr(R.string.voice_try_tts), voiceVm,
                onPick = { choice ->
                    stopAudition()
                    selectReadAloud(voiceModels, settings, voiceVm.ensureInCatalog(choice))
                    test = null
                },
                onTest = { choice ->
                    stopAudition()
                    val useSelectedVoice = choice.ref == selection
                    val req = TtsRequest(
                        voiceSample(context),
                        if (useSelectedVoice) state.voice.ifBlank { null } else null,
                        if (useSelectedVoice) state.speed else 1f,
                    )
                    voiceVm.tryChoice(choice, tr(R.string.voice_try_sample), req)
                },
            )
        }
        VoiceFallbackSection(VoiceCapability.TTS, catalog, providers, voiceVm)
        onOpenServices?.let { VoiceMoreServices(it) }

        selectedModel?.let { model ->
            GroupCard {
                val pickable = if (model.tts?.protocol == com.hmx.assistant.voice.model.TtsProtocol.AndroidSystem) {
                    SystemTtsRows(
                        voiceModels, settings, onChanged = { stopAudition(); test = null },
                        onAudition = { audition(it.name, it.locale) },
                        auditioningVoice = auditioningVoice,
                        onVoicesClosed = { stopAudition() },
                    )
                    true
                } else {
                    val voices = VoiceVoices.tts(model)
                    val pickable = voices.isNotEmpty() || model.tts != null
                    if (pickable) {
                        ListRow(null, tr(R.string.voice_voice), first = true, onClick = { voicesOpen = true },
                            modifier = Modifier.testTag("tts-voice")) {
                            RowValue(state.voice.ifBlank { tr(R.string.voice_voice_default) }.let { VoiceVoices.label(model, it) })
                            RowChevron()
                        }
                    }
                    if (voicesOpen) {
                        VoicePickerSheet(
                            VoiceVoices.withCurrent(voices, state.voice),
                            onPick = { stopAudition(); settings.setVoice(it); test = null },
                            onDismiss = { voicesOpen = false; stopAudition() },
                            model = model,
                            onAudition = { audition(it) },
                            auditioningVoice = auditioningVoice,
                        )
                    }
                    pickable
                }
                NumericSettingRow(
                    label = tr(R.string.voice_speed),
                    value = state.speed.toString(),
                    placeholder = "1.0",
                    keyboard = KeyboardType.Decimal,
                    first = !pickable,
                    parseValid = { it.toFloatOrNull()?.takeIf { v -> v.isFinite() && v > 0f } != null },
                    onSave = { raw ->
                        raw.toFloatOrNull()?.takeIf { v -> v.isFinite() && v > 0f }?.let { v ->
                            settings.setSpeed(normalizeVoiceSpeed(v))
                        }
                    },
                )
                if (model.tts?.protocol == com.hmx.assistant.voice.model.TtsProtocol.OpenAiSpeech) {
                    ListRow(
                        null, tr(R.string.voice_streaming), note = tr(R.string.voice_streaming_note),
                        trailing = {
                            MaxSwitch(state.streaming, onCheckedChange = {
                                settings.setStreaming(it)
                                test = null
                            })
                        },
                    )
                }
            }
        }

        GroupCard {
            ListRow(
                null, tr(R.string.voice_auto_read), first = true,
                trailing = { MaxSwitch(state.autoRead, settings::setAutoRead) },
            )
            ListRow(
                null, tr(R.string.voice_speak_tool),
                trailing = { MaxSwitch(state.speakTool, settings::setSpeakTool) },
            )
            ListRow(
                null, tr(R.string.voice_save_enabled), note = tr(R.string.voice_save_note),
                trailing = { MaxSwitch(state.saveEnabled, settings::setSaveEnabled) },
            )
            ListRow(
                null, tr(R.string.voice_ask_before_save),
                trailing = { MaxSwitch(state.askBeforeSave, settings::setAskBeforeSave, enabled = state.saveEnabled) },
            )
            NumericSettingRow(
                label = tr(R.string.voice_max_chars),
                value = state.maxCharsPerSpeak.toString(),
                placeholder = "2000",
                keyboard = KeyboardType.Number,
                parseValid = { it.trim().toIntOrNull()?.let { n -> n > 0 } == true },
                onSave = { raw -> raw.trim().toIntOrNull()?.takeIf { it > 0 }?.let(settings::setMaxChars) },
            )
        }

        val isPlaying = playback is VoicePlayback.Loading || playback is VoicePlayback.Playing
        MaxButton(
            if (isPlaying) tr(R.string.chat_audio_stop) else tr(R.string.voice_test),
            onClick = {
                if (isPlaying) {
                    player.stop()
                    test = null
                    return@MaxButton
                }
                val ref = selection ?: return@MaxButton
                val protocol = selectedModel?.tts?.protocol ?: return@MaxButton
                val caps = settings.capabilities(protocol.settingsProtocol() ?: return@MaxButton)
                val model = try {
                    tts.createTts(context, ref, caps)
                } catch (e: VoiceModelError) {
                    test = e.detail
                    return@MaxButton
                }
                previewScope.launch {
                    test = tr(R.string.voice_testing)
                    try {
                        player.play(
                            model,
                            TtsRequest(
                                voiceSample(context),
                                state.voice.ifBlank { null },
                                state.speed,
                                "wav",
                            ),
                            streaming = state.streaming,
                        ) { test = tr(R.string.voice_test_ok) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        test = tr(R.string.voice_test_failed, e.message ?: e.javaClass.simpleName)
                    }
                }
            },
            kind = if (isPlaying) com.hmx.assistant.ui.components.ButtonKind.Secondary else com.hmx.assistant.ui.components.ButtonKind.Primary,
            enabled = selectedModel != null || isPlaying,
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
        )
        playback.let { p ->
            val line = when (p) {
                VoicePlayback.Playing -> tr(R.string.voice_playing)
                VoicePlayback.Loading -> tr(R.string.voice_loading)
                is VoicePlayback.Error -> tr(R.string.voice_play_failed, p.message)
                VoicePlayback.Idle -> null
            }
            line?.let { FooterNote(it, Modifier.padding(top = 8.dp)) }
        }
        test?.let { FooterNote(it, Modifier.padding(top = 8.dp)) }
        FooterNote(tr(R.string.voice_footer), Modifier.padding(top = 10.dp))
    }
}

@Composable
private fun NumericSettingRow(
    label: String,
    value: String,
    placeholder: String,
    keyboard: KeyboardType,
    first: Boolean = false,
    parseValid: (String) -> Boolean,
    onSave: (String) -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    ListRow(null, label, first = first, onClick = { editing = true }) {
        RowValue(value)
        RowChevron()
    }
    if (editing) {
        var draft by remember(value) { mutableStateOf(value) }
        MaxDialog(
            onDismissRequest = { editing = false },
            title = { Text(label) },
            text = {
                MaxTextField(
                    draft,
                    { draft = it },
                    Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text(placeholder) },
                    keyboardOptions = KeyboardOptions(keyboardType = keyboard),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onSave(draft)
                        editing = false
                    },
                    enabled = parseValid(draft),
                ) {
                    Text(tr(R.string.voice_result_done))
                }
            },
            dismissButton = {
                TextButton(onClick = { editing = false }) {
                    Text(tr(R.string.cancel))
                }
            },
        )
    }
}
