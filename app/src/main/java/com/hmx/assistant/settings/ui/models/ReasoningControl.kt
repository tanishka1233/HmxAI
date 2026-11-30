package com.hmx.assistant.settings.ui.models

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.settings.ReasoningOptions
import com.hmx.assistant.settings.RoleChoice
import com.hmx.assistant.ui.components.FooterNote
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.components.RowChevron
import com.hmx.assistant.ui.components.RadioRow
import com.hmx.assistant.ui.theme.MaxShapes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.draw.clip
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType

/** Each purpose has its own gear; inheritance is explained when following the main model, and the same model can still be set independently if you explicitly select the same model. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReasoningControl(ui: ModelSetupUi, role: ModelRole, modifier: Modifier = Modifier, onSelect: (String?) -> Unit) {
    val cfg = ui.configFor(role) ?: return
    val listed = ui.providerOf(cfg)?.models?.firstOrNull { it.id == cfg.model }
    val options = ReasoningOptions.of(cfg, listed) ?: return
    val selected = ui.roles.reasoningEffort(role)
    if (options.levels.isEmpty() && selected == null) return
    if (ui.roles[role] == RoleChoice.SameAsMain) {
        FooterNote(stringResource(R.string.model_reasoning_inherit), modifier)
        return
    }
    var open by remember(role, cfg.providerId, cfg.model) { mutableStateOf(false) }
    ModelOptionButton(
        stringResource(R.string.model_reasoning_title, reasoningLabel(selected)),
        "reasoning-${role.name.lowercase()}", modifier,
    ) { open = true }
    if (open) MaxDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.model_reasoning_title, ModelsCopy.roleName(role))) },
        text = {
            val c = MaxTheme.colors
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                // The stall is a set of single choices, placed in a shallow bottom block; the small print below the harvest description
                Column(Modifier.fillMaxWidth().clip(MaxShapes.Button).background(c.fill)) {
                    (listOf<String?>(null) + options.levels).forEachIndexed { i, effort ->
                        RadioRow(reasoningLabel(effort), selected == effort, {
                            onSelect(effort)
                            open = false
                        }, first = i == 0, modifier = Modifier.testTag("reasoning-option-${effort ?: "default"}"))
                    }
                }
                val notes = listOfNotNull(
                    stringResource(R.string.model_reasoning_note),
                    if (!options.fromProvider) stringResource(R.string.model_reasoning_unknown) else null,
                )
                if (selected != null && selected !in options.levels) Text(stringResource(R.string.model_reasoning_unavailable), style = MaxType.Hint, color = c.warn)
                Text(notes.joinToString("\n"), style = MaxType.Hint, color = c.ink3)
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Lightweight settings entry below the card: no additional tables or background colors, retaining sufficient click height. */
@Composable
internal fun ModelOptionButton(text: String, tag: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(44.dp).clickable(onClick = onClick).testTag(tag).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Text(
            text, Modifier.weight(1f), style = MaxType.Hint, color = MaxTheme.colors.ink2,
            textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        RowChevron()
    }
}

internal fun hasReasoningAction(ui: ModelSetupUi, role: ModelRole): Boolean {
    if (ui.roles[role] == RoleChoice.SameAsMain) return false
    val cfg = ui.configFor(role) ?: return false
    val listed = ui.providerOf(cfg)?.models?.firstOrNull { it.id == cfg.model }
    val options = ReasoningOptions.of(cfg, listed) ?: return false
    return options.levels.isNotEmpty() || ui.roles.reasoningEffort(role) != null
}

@Composable
private fun reasoningLabel(effort: String?): String = when (effort) {
    null -> stringResource(R.string.model_reasoning_default)
    "none" -> stringResource(R.string.model_reasoning_none)
    "minimal" -> stringResource(R.string.model_reasoning_minimal)
    "low" -> stringResource(R.string.model_reasoning_low)
    "medium" -> stringResource(R.string.model_reasoning_medium)
    "high" -> stringResource(R.string.model_reasoning_high)
    "xhigh" -> stringResource(R.string.model_reasoning_xhigh)
    "max" -> stringResource(R.string.model_reasoning_max)
    else -> effort
}
