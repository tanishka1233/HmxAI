package com.hmx.assistant.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.agent.AgentOption
import com.hmx.assistant.agent.AgentUi
import com.hmx.assistant.core.agent.AssistantMode
import com.hmx.assistant.core.agent.BuiltInAgentIds
import com.hmx.assistant.ui.components.GlassSurface
import com.hmx.assistant.ui.components.RadioRow
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType

/** Localized label for the two primary conversation modes. */
@Composable
fun modeLabel(mode: AssistantMode): String = stringResource(
    when (mode) {
        AssistantMode.Chat -> R.string.drawer_mode_chat
        AssistantMode.Coding -> R.string.drawer_mode_coding
    }
)

/** Conversation agent selector above the composer, separate from the main model chip. */
@Composable
fun AgentChip(ui: AgentUi, busy: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    if (!ui.available && ui.selectedId == null) return
    val c = MaxTheme.colors
    val label = when {
        ui.statusNote == "not-installed" -> stringResource(R.string.agent_chip_unavailable, ui.selectedName)
        ui.statusNote == "mode-unavailable" -> stringResource(R.string.agent_chip_unavailable, ui.selectedName)
        ui.selectedId == null -> stringResource(R.string.agent_chip_auto, ui.selectedName, modeLabel(ui.mode))
        else -> stringResource(R.string.agent_chip_selected, ui.selectedName, modeLabel(ui.mode))
    }
    Column(modifier.padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        GlassSurface(modifier = Modifier.testTag("agent-chip").clickable(onClick = onClick)) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(MaxIcons.Spark, stringResource(R.string.agent_chip_label), Modifier.size(13.dp), tint = c.ink2)
                Text(label, style = MaxType.Hint, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(MaxIcons.Chevron, null, Modifier.size(11.dp), tint = c.ink3)
            }
        }
        if (busy) {
            Text(stringResource(R.string.chat_model_next_task), Modifier.padding(top = 3.dp), style = MaxType.Hint, color = c.ink3)
        }
    }
}

@Composable
private fun optionSubtitle(option: AgentOption): String {
    val parts = mutableListOf<String>()
    if (option.id == null) {
        parts += stringResource(R.string.agent_auto_subtitle)
    } else {
        parts += option.role
        when {
            !option.installed -> parts += stringResource(R.string.agent_status_not_installed)
            !option.compatible -> parts += stringResource(R.string.agent_status_mode_unavailable)
            else -> {
                parts += stringResource(R.string.agent_status_ready)
                if (option.id == BuiltInAgentIds.OPENCODE) {
                    parts += stringResource(
                        if (option.serverRunning) R.string.agent_status_server_running
                        else R.string.agent_status_server_stopped
                    )
                    parts += if (option.availableModels > 0) {
                        stringResource(R.string.agent_status_models, option.freeModels, option.availableModels)
                    } else {
                        stringResource(R.string.agent_status_models_loading)
                    }
                    option.selectedModel?.let { parts += stringResource(R.string.agent_status_model_selected, it) }
                    if (option.tokensIn > 0L || option.tokensOut > 0L) {
                        parts += stringResource(R.string.agent_status_usage, option.tokensIn, option.tokensOut)
                    }
                }
            }
        }
    }
    return parts.joinToString(" · ")
}

/** Agent picker: automatic selection (MAX Assistant) or any installed/available agent compatible with the current mode. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentSheet(
    ui: AgentUi,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = MaxTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surface,
        shape = MaxShapes.SheetTop,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("agent-sheet")) {
            Text(stringResource(R.string.agent_sheet_title), Modifier.padding(horizontal = 16.dp), style = MaxType.BodyStrong, color = c.ink)
            Text(stringResource(R.string.agent_sheet_note), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaxType.Caption, color = c.ink3)
            if (ui.options.isEmpty()) {
                Text(stringResource(R.string.agent_sheet_empty), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaxType.Caption, color = c.ink3)
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
                    items(ui.options, key = { it.id ?: "auto" }) { option ->
                        val enabled = option.id == null || (option.installed && option.compatible)
                        val selected = option.id == ui.selectedId
                        RadioRow(
                            title = if (option.id == null) stringResource(R.string.agent_auto_name, option.name) else option.name,
                            subtitle = optionSubtitle(option),
                            selected = selected,
                            enabled = enabled,
                            first = option.id == null,
                            onClick = { if (enabled) { onPick(option.id); onDismiss() } },
                        )
                    }
                }
            }
        }
    }
}
