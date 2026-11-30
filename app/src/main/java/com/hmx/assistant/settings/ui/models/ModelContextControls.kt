package com.hmx.assistant.settings.ui.models

import com.hmx.assistant.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.components.MaxTextField
import androidx.compose.foundation.layout.padding
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.components.InputRow
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.settings.ModelContextSettings
import com.hmx.assistant.settings.MODEL_READ_TIMEOUT_SECONDS
import com.hmx.assistant.settings.ModelOption
import com.hmx.assistant.settings.ProviderConfig
import com.hmx.assistant.settings.RoleChoice
import com.hmx.assistant.ui.components.CapabilityTag
import com.hmx.assistant.ui.components.TagTone
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType

internal fun hasModelContextControl(ui: ModelSetupUi, role: ModelRole): Boolean =
    (ui.roles[role] is RoleChoice.Model || ui.roles[role] is RoleChoice.Group) && ui.configFor(role) != null

@Composable
internal fun ModelContextControl(ui: ModelSetupUi, role: ModelRole,
    onSave: (String, ModelContextSettings) -> Boolean, modifier: Modifier = Modifier,
) {
    // Specific models and groups can be set; for groups, the first member is assigned first, and member-level settings are set on the group edit page.
    if (ui.roles[role] !is RoleChoice.Model && ui.roles[role] !is RoleChoice.Group) return
    val cfg = ui.configFor(role) ?: return
    val saved = ui.providerOf(cfg)?.contextSettings?.get(cfg.model) ?: ModelContextSettings()
    var open by rememberSaveable(cfg.id) { mutableStateOf(false) }
    ModelOptionButton(stringResource(R.string.model_context_title), "context-${role.name.lowercase()}", modifier) { open = true }
    if (!open) return
    ModelContextDialog(cfg, saved, "context", { settings -> onSave(cfg.id, settings) }) {
        open = false
    }
}

/** A context window for model configuration/compression trigger points; shared between the Usage page and the Group Edit page. [onSave] Leave a description on the dialog when returning false. */
@Composable
internal fun ModelContextDialog(
    cfg: ProviderConfig, saved: ModelContextSettings, tagPrefix: String,
    onSave: (ModelContextSettings) -> Boolean, onDismiss: () -> Unit,
) {
    var window by rememberSaveable(cfg.id) { mutableStateOf(saved.windowTokens?.toString().orEmpty()) }
    var trigger by rememberSaveable(cfg.id) { mutableStateOf(saved.triggerTokens?.toString().orEmpty()) }
    var readTimeout by rememberSaveable(cfg.id) { mutableStateOf(saved.readTimeoutSeconds?.toString().orEmpty()) }
    var saveFailed by remember { mutableStateOf(false) }
    fun positiveInt(text: String) = text.trim().takeIf { it.all { c -> c in '0'..'9' } }?.toIntOrNull()?.takeIf { it > 0 }
    val settings = ModelContextSettings(positiveInt(window), positiveInt(trigger),
        positiveInt(readTimeout)?.takeIf { it in MODEL_READ_TIMEOUT_SECONDS })
    val modelWindow = cfg.capabilities.contextTokens
    val limits = settings.limits(modelWindow)
    val badWindow = window.isNotBlank() && settings.windowTokens == null
    val badTrigger = trigger.isNotBlank() && (settings.triggerTokens == null || (!badWindow && settings.triggerTokens != limits.trigger))
    val badReadTimeout = readTimeout.isNotBlank() && settings.readTimeoutSeconds == null
    val keyboard = KeyboardOptions(keyboardType = KeyboardType.Number)
    MaxDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.imePadding(),
        title = { Text(stringResource(R.string.model_context_title)) },
        text = {
            val c = MaxTheme.colors
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${cfg.model} · ${stringResource(R.string.model_context_note)}", style = MaxType.Hint, color = c.ink3)
                // A group of three numbers is placed in a shallow bottom block, which is the same set as the input line on the setting page; leave it blank to use automatic values, and write the automatic values in the placeholder.
                Column(Modifier.fillMaxWidth().clip(MaxShapes.Button).background(c.fill)) {
                    InputRow(stringResource(R.string.model_context_window), window, { window = it; saveFailed = false },
                        modelWindow.toString(), first = true, keyboard = KeyboardType.Number,
                        labelWidth = 150.dp, modifier = Modifier.testTag("$tagPrefix-window"))
                    InputRow(stringResource(R.string.model_context_trigger), trigger, { trigger = it; saveFailed = false },
                        limits.trigger.toString(), keyboard = KeyboardType.Number,
                        labelWidth = 150.dp, modifier = Modifier.testTag("$tagPrefix-trigger"))
                    InputRow(stringResource(R.string.model_context_read_timeout), readTimeout, { readTimeout = it; saveFailed = false },
                        "120", keyboard = KeyboardType.Number,
                        labelWidth = 150.dp, modifier = Modifier.testTag("context-read-timeout"))
                }
                val problem = when {
                    badWindow || badTrigger -> stringResource(R.string.model_context_integer)
                    badReadTimeout -> "${stringResource(R.string.model_context_integer)} (1–${MODEL_READ_TIMEOUT_SECONDS.last})"
                    saveFailed -> stringResource(R.string.model_context_save_failed)
                    else -> null
                }
                if (problem != null) Text(problem, style = MaxType.Hint, color = c.bad)
                if (!badWindow && (trigger.isBlank() || settings.triggerTokens != null)) Text(
                    stringResource(R.string.model_context_effective, limits.window, limits.trigger) +
                        if (limits.usable > 0) " · " + stringResource(R.string.model_context_range, limits.minTrigger.coerceAtLeast(1), limits.usable) else "",
                    Modifier.testTag("$tagPrefix-effective"), style = MaxType.Hint, color = c.ink3)
                Text(stringResource(R.string.reset), Modifier.clip(MaxShapes.Chip)
                    .clickable { window = ""; trigger = ""; readTimeout = ""; saveFailed = false }
                    .padding(vertical = 6.dp), style = MaxType.Label, color = c.ink2)
            }
        },
        confirmButton = { TextButton(onClick = {
            if (onSave(settings)) onDismiss() else saveFailed = true
        }, enabled = !badWindow && !badTrigger && !badReadTimeout, modifier = Modifier.testTag("$tagPrefix-save")) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The model's ability tag; [accent] is always a neutral color when false (the accent color in the list row is reserved for "in use" capsules). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Tags(o: ModelOption, forVision: Boolean = false, accent: Boolean = true) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ModelSetupCopy.tags(o, forVision).forEach { (text, strong) -> CapabilityTag(text, if (strong && accent) TagTone.Accent else TagTone.Neutral) }
    }
}

internal val ModelIdStyle = MaxType.Value.copy(fontWeight = FontWeight.Medium, fontFamily = FontFamily.Monospace)
