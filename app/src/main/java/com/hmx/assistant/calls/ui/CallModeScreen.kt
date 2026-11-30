package com.hmx.assistant.calls.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.foundation.text.KeyboardOptions
import com.hmx.assistant.ui.components.MaxTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.input.KeyboardType
import com.hmx.assistant.ui.components.MaxDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.settings.VoiceSettings
import com.hmx.assistant.ui.components.FooterNote
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.GroupLabel
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.components.MaxSwitch
import com.hmx.assistant.ui.components.PillTone
import com.hmx.assistant.ui.components.RadioRow
import com.hmx.assistant.ui.components.RowChevron
import com.hmx.assistant.ui.components.SegmentedControl
import com.hmx.assistant.ui.components.StatusPill
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import com.hmx.assistant.voice.model.CallEngine
import com.hmx.assistant.voice.model.SttSelection
import com.hmx.assistant.voice.model.SttSelectionController
import com.hmx.assistant.voice.model.ThinkModel
import com.hmx.assistant.voice.model.VoiceCatalogSnapshot
import com.hmx.assistant.voice.model.VoiceModelEnvironment
import com.hmx.assistant.voice.model.VoiceSelections
import com.hmx.assistant.voice.model.VoiceVoices
import com.hmx.assistant.voice.model.VoiceCapability
import com.hmx.assistant.voice.model.VoiceModelRef
import com.hmx.assistant.voice.ondevice.OnDeviceCatalog
import com.hmx.assistant.voice.ui.VoiceOption
import com.hmx.assistant.voice.ui.voiceOptions
import com.hmx.assistant.settings.Provider
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.fallbackChain
import com.hmx.assistant.settings.ui.models.ModelsCopy
import com.hmx.assistant.core.model.ModelRole
import java.util.Locale
import kotlin.math.roundToInt
import com.hmx.assistant.settings.ui.models.Page
import com.hmx.assistant.settings.ui.models.use
import com.hmx.assistant.voice.ui.nameOf

/**
 * True when a call could not hear with this listen choice: device recognition only hears the microphone, and
 * offline voice packs are too slow for a call (calls use cloud speech-to-text only).
 */
internal fun VoiceSelections.listenUnusableForCalls(): Boolean = when (val s = stt) {
    is SttSelection.Model -> !s.ref.usableForCalls()
    else -> true
}

/** A listen model a call can use: not the phone's own recognition and not an offline voice pack. */
internal fun VoiceModelRef.usableForCalls(): Boolean = this != SttSelectionController.SYSTEM_STT_REF && !OnDeviceCatalog.isOnDevice(this)

/** The listen choices a call picker offers: cloud speech-to-text only. */
internal fun callListenOptions(snapshot: VoiceCatalogSnapshot, providers: List<Provider>): List<VoiceOption> =
    voiceOptions(VoiceCapability.STT, snapshot, providers).filter { it.ref.usableForCalls() }

/** One line for the hub row and the phone page: which engine calls use. */
@Composable
internal fun callModeLine(snapshot: VoiceCatalogSnapshot, engine: CallEngine): String = when (engine) {
    CallEngine.Standard -> stringResource(R.string.voice_call_mode_standard_line)
    CallEngine.Realtime -> stringResource(
        R.string.voice_call_mode_realtime_line,
        snapshot.nameOf(snapshot.selections.realtime) ?: stringResource(R.string.voice_hub_none),
    )
}

/** Tips for the "Think" line: When a light model is selected, it means that if there is no light model, the main model will be used ([deskModel] This is how to exit); there is no prompt when selecting a main model or a custom model. */
internal fun thinkFallbackHint(think: ThinkModel): Int? = when (think) {
    ThinkModel.Light -> R.string.call_mode_think_light_note
    ThinkModel.Main, ThinkModel.Own -> null
}

@Composable
internal fun callThinkSummary(
    store: ProviderStore,
    configs: List<com.hmx.assistant.settings.ProviderConfig>,
    roles: com.hmx.assistant.settings.RoleChoices,
    s: VoiceSelections,
): Pair<String, String?> {
    val label = when (s.think) {
        ThinkModel.Own -> {
            val cfg = s.thinkOwnConfigId?.let { id -> configs.firstOrNull { it.id == id } }
            if (cfg != null) {
                val pName = store.provider(cfg.providerId)?.let { ModelsCopy.providerName(it) }
                if (!pName.isNullOrBlank()) "$pName · ${cfg.model}" else cfg.model
            } else {
                stringResource(R.string.voice_hub_none)
            }
        }
        ThinkModel.Main -> stringResource(R.string.call_mode_think_main)
        ThinkModel.Light -> stringResource(R.string.call_mode_think_light)
    }
    val backupCount = when (s.think) {
        ThinkModel.Own -> s.thinkOwnFallbacks.count { id -> id != s.thinkOwnConfigId && configs.any { it.id == id } }
        ThinkModel.Main -> store.fallbackChain(ModelRole.Main).first.size
        ThinkModel.Light -> {
            val lightCount = store.fallbackChain(ModelRole.Light).first.size
            if (roles.resolve(ModelRole.Light) != null) lightCount
            else store.fallbackChain(ModelRole.Main).first.size
        }
    }
    val subtitle = if (s.thinkUseFallbackChain && backupCount > 0) {
        "$label · ${stringResource(R.string.call_think_backups_badge, backupCount)}"
    } else {
        label
    }
    val detail = thinkFallbackHint(s.think)?.let { stringResource(it) }
    return subtitle to detail
}

internal fun silenceSeconds(ms: Int): String = String.format(Locale.getDefault(), "%.1f", ms / 1000f)

/**
 * "Call method": standard calls listen, think and speak with the chosen models; realtime is the advanced choice.
 * Applies to in-app voice calls, and to phone calls unless they have their own setting.
 */
@Composable
fun CallModeScreen(
    onBack: () -> Unit,
    onOpenStt: () -> Unit,
    onOpenThink: () -> Unit = {},
    onOpenTts: () -> Unit,
    onOpenRealtime: () -> Unit,
) {
    val context = LocalContext.current
    val voiceModels = remember { VoiceModelEnvironment.get(context) }
    val catalog = voiceModels.catalog
    val snapshot by catalog.state.collectAsState()
    val voice by remember { VoiceSettings.get(context) }.state.collectAsState()
    val store = remember { ProviderStore.get(context) }
    val configs by store.configs.collectAsState()
    val roles by store.roles.collectAsState()
    val s = snapshot.selections
    val engine = s.resolvedEngine
    val c = MaxTheme.colors
    Page(stringResource(R.string.voice_hub_call_mode), onBack) {
        Text(stringResource(R.string.call_mode_lead), Modifier.padding(top = 4.dp, bottom = 12.dp), style = MaxType.Body, color = c.ink2)
        GroupCard {
            RadioRow(
                stringResource(R.string.call_mode_standard), engine == CallEngine.Standard,
                onClick = { catalog.setCallStyle(engine = CallEngine.Standard) },
                note = stringResource(R.string.call_mode_standard_sub), first = true,
                modifier = Modifier.testTag("call-mode-standard"),
            ) { StatusPill(stringResource(R.string.call_mode_recommended), PillTone.Ok) }
            RadioRow(
                stringResource(R.string.call_mode_realtime), engine == CallEngine.Realtime,
                onClick = { catalog.setCallStyle(engine = CallEngine.Realtime) },
                note = stringResource(R.string.call_mode_realtime_sub),
                modifier = Modifier.testTag("call-mode-realtime"),
            )
        }
        if (engine == CallEngine.Standard) {
            val listenBad = s.listenUnusableForCalls()
            GroupLabel(stringResource(R.string.call_mode_steps))
            GroupCard {
                ListRow(
                    MaxIcons.Mic, stringResource(R.string.call_mode_listen),
                    (s.stt as? SttSelection.Model)?.let { snapshot.nameOf(it.ref) } ?: stringResource(R.string.voice_source_device),
                    first = true, onClick = onOpenStt,
                    detail = if (listenBad) stringResource(R.string.call_mode_listen_device) else null, detailColor = c.warn,
                    modifier = Modifier.testTag("call-mode-listen"),
                ) { RowChevron() }
                val thinkSummary = callThinkSummary(store, configs, roles, s)
                val thinkReady = remember(s, configs, roles) {
                    com.hmx.assistant.frontdesk.resolveDeskModelList(store, s).isNotEmpty()
                }
                ListRow(
                    MaxIcons.Spark,
                    stringResource(R.string.call_mode_think),
                    subtitle = thinkSummary.first,
                    detail = thinkSummary.second,
                    onClick = onOpenThink,
                    modifier = Modifier.testTag("call-mode-think"),
                ) {
                    if (!thinkReady) StatusPill(stringResource(R.string.voice_hub_setup), PillTone.Warn)
                    RowChevron()
                }
                val speakName = snapshot.nameOf(s.tts) ?: stringResource(R.string.voice_hub_none)
                ListRow(
                    MaxIcons.Sound, stringResource(R.string.call_mode_speak),
                    if (s.tts != null && voice.voice.isNotBlank()) "$speakName · ${VoiceVoices.label(voice.voice)}" else speakName,
                    onClick = onOpenTts, modifier = Modifier.testTag("call-mode-speak"),
                ) {
                    if (s.tts == null) StatusPill(stringResource(R.string.voice_hub_setup), PillTone.Warn)
                    RowChevron()
                }
            }
            GroupLabel(stringResource(R.string.call_mode_rhythm))
            GroupCard {
                // When dragging, only the local value is changed, and it is written to the directory only when you let go, so as not to lose every frame.
                var dragging by remember(s.silenceMs) { mutableFloatStateOf(s.silenceMs.toFloat()) }
                ListRow(null, stringResource(R.string.call_mode_silence),
                    stringResource(R.string.call_mode_silence_sub, silenceSeconds(dragging.roundToInt())), first = true)
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Slider(
                        value = dragging,
                        onValueChange = { dragging = (it / 250f).roundToInt() * 250f },
                        onValueChangeFinished = { catalog.setCallStyle(silenceMs = dragging.roundToInt()) },
                        valueRange = VoiceSelections.MIN_SILENCE_MS.toFloat()..VoiceSelections.MAX_SILENCE_MS.toFloat(),
                        modifier = Modifier.testTag("call-silence"),
                    )
                }
                ListRow(null, stringResource(R.string.call_mode_barge), note = stringResource(R.string.call_mode_barge_sub)) {
                    MaxSwitch(s.bargeIn, { catalog.setCallStyle(bargeIn = it) }, Modifier.testTag("call-barge-in"))
                }
            }
        } else {
            GroupLabel(stringResource(R.string.call_mode_realtime_model))
            GroupCard {
                val name = snapshot.nameOf(s.realtime)
                ListRow(MaxIcons.Handset, stringResource(R.string.call_mode_realtime_model), name ?: stringResource(R.string.voice_hub_none),
                    first = true, onClick = onOpenRealtime, modifier = Modifier.testTag("call-mode-realtime-model")) {
                    if (name == null) StatusPill(stringResource(R.string.voice_hub_setup), PillTone.Warn)
                    RowChevron()
                }
            }
            FooterNote(stringResource(R.string.call_mode_realtime_note), Modifier.padding(top = 6.dp))
        }
        IdleHangup(s.idleMinutes) { catalog.setCallStyle(idleMinutes = it) }
    }
}

/** Which line is selected in "Automatically hang up": ready-made minutes, customized, or not to automatically hang up. */
internal sealed interface IdleChoice {
    data class Preset(val minutes: Int) : IdleChoice
    data class Custom(val minutes: Int) : IdleChoice
    data object Never : IdleChoice
}

internal fun idleChoiceOf(minutes: Int): IdleChoice = when {
    minutes <= VoiceSelections.NEVER_IDLE -> IdleChoice.Never
    minutes in VoiceSelections.IDLE_PRESETS -> IdleChoice.Preset(minutes)
    else -> IdleChoice.Custom(minutes)
}

/** Can the words in the custom duration box be stored: an integer from 1 to 120 minutes. */
internal fun customIdleMinutes(text: String): Int? =
    text.trim().toIntOrNull()?.takeIf { it in VoiceSelections.MIN_IDLE_MINUTES..VoiceSelections.MAX_IDLE_MINUTES }

/** The length of time when there is no new content in the call before hanging up (used for both standard and real-time calls; AI calls are not controlled by it). */
@Composable
private fun IdleHangup(minutes: Int, onChange: (Int) -> Unit) {
    val choice = idleChoiceOf(minutes)
    var editing by rememberSaveable { mutableStateOf(false) }
    GroupLabel(stringResource(R.string.call_mode_idle))
    GroupCard {
        VoiceSelections.IDLE_PRESETS.forEachIndexed { i, preset ->
            RadioRow(
                stringResource(R.string.call_mode_idle_minutes, preset), choice == IdleChoice.Preset(preset),
                onClick = { onChange(preset) }, first = i == 0, modifier = Modifier.testTag("call-idle-$preset"),
            )
        }
        RadioRow(
            stringResource(R.string.call_mode_idle_custom), choice is IdleChoice.Custom,
            onClick = { editing = true },
            subtitle = (choice as? IdleChoice.Custom)?.let { stringResource(R.string.call_mode_idle_custom_sub, it.minutes) },
            modifier = Modifier.testTag("call-idle-custom"),
        ) { RowChevron() }
        RadioRow(
            stringResource(R.string.call_mode_idle_never), choice == IdleChoice.Never,
            onClick = { onChange(VoiceSelections.NEVER_IDLE) }, modifier = Modifier.testTag("call-idle-never"),
        )
    }
    FooterNote(stringResource(R.string.call_mode_idle_note), Modifier.padding(top = 6.dp))
    if (editing) {
        CustomIdleDialog(
            initial = (choice as? IdleChoice.Custom)?.minutes ?: (choice as? IdleChoice.Preset)?.minutes ?: VoiceSelections.DEFAULT_IDLE_MINUTES,
            onDismiss = { editing = false },
            onSave = { onChange(it); editing = false },
        )
    }
}

@Composable
private fun CustomIdleDialog(initial: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial.toString()) }
    val value = customIdleMinutes(text)
    MaxDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.call_mode_idle_dialog_title)) },
        text = {
            MaxTextField(
                text, { text = it.filter(Char::isDigit).take(3) },
                modifier = Modifier.fillMaxWidth().testTag("call-idle-custom-input"),
                singleLine = true,
                supportingText = { Text(stringResource(R.string.call_mode_idle_dialog_hint)) },
                isError = text.isNotEmpty() && value == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        },
        confirmButton = {
            TextButton(onClick = { value?.let(onSave) }, enabled = value != null, modifier = Modifier.testTag("call-idle-custom-save")) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
