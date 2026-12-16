package com.hmx.assistant.settings.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.hmx.assistant.MaxApp
import com.hmx.assistant.R
import com.hmx.assistant.opencode.OpenCodeDiff
import com.hmx.assistant.opencode.OpenCodeForm
import com.hmx.assistant.opencode.OpenCodeFormField
import com.hmx.assistant.opencode.OpenCodeMessage
import com.hmx.assistant.opencode.OpenCodeModel
import com.hmx.assistant.opencode.OpenCodePermission
import com.hmx.assistant.opencode.OpenCodeServerState
import com.hmx.assistant.opencode.OpenCodeUiState
import com.hmx.assistant.ui.components.ButtonKind
import com.hmx.assistant.ui.components.ButtonSize
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.GroupLabel
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.components.MaxButton
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.components.MaxTextField
import com.hmx.assistant.ui.components.PageScaffold
import com.hmx.assistant.ui.components.RowValue
import com.hmx.assistant.ui.components.SegmentedControl
import com.hmx.assistant.ui.components.ValueTone
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale

/**
 * Settings › Advanced › OpenCode agent: the AntiGem-style coding screen on top of the OpenCode CLI.
 *
 * The free Zen models are only reachable through OpenCode itself, so this screen installs the CLI into the sandbox, keeps
 * one loopback server, and shows the same things a coding agent needs: sessions, streamed replies, approval cards, diffs
 * and a checkpoint-style undo.
 */
@Composable
fun OpenCodeScreen(onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as MaxApp
    val agent = app.openCode
    val state by agent.state.collectAsState()
    var prompt by remember { mutableStateOf("") }
    var choosingModel by remember { mutableStateOf(false) }
    var confirmingRemove by remember { mutableStateOf(false) }
    var answering by remember { mutableStateOf<OpenCodeForm?>(null) }

    LaunchedEffect(Unit) { agent.refresh() }

    PageScaffold(stringResource(R.string.opencode_title), onBack) {
        OpenCodeStatusCard(state, agent, onRemove = { confirmingRemove = true })
        state.error?.let { message ->
            GroupCard {
                ListRow(
                    icon = null, title = message, first = true, titleColor = MaxTheme.colors.bad,
                    onClick = agent::clearError,
                ) { RowValue(stringResource(R.string.opencode_dismiss)) }
            }
        }
        if (!state.install.installed) {
            GroupLabel(stringResource(R.string.opencode_title))
            GroupCard {
                Text(
                    stringResource(R.string.opencode_install_first),
                    Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    style = MaxType.Body, color = MaxTheme.colors.ink2,
                )
            }
        } else {
            OpenCodeSessionCard(state, agent, onChooseModel = { choosingModel = true })
            OpenCodeApprovals(state, agent)
            if (state.forms.isNotEmpty()) {
                GroupLabel(stringResource(R.string.opencode_form))
                GroupCard {
                    state.forms.forEachIndexed { index, form ->
                        ListRow(
                            icon = null, title = form.title.ifBlank { stringResource(R.string.opencode_form) },
                            subtitle = form.fields.joinToString(" · ") { it.title },
                            first = index == 0, onClick = { answering = form },
                        ) { RowValue(stringResource(R.string.opencode_answer_hint)) }
                    }
                }
            }
            OpenCodeChat(state, agent, prompt, onPrompt = { prompt = it })
            OpenCodeDiffCard(state)
            if (state.log.isNotEmpty()) {
                GroupLabel(stringResource(R.string.opencode_log))
                GroupCard {
                    Text(
                        state.log.joinToString("\n"),
                        Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        style = MaxType.Caption.copy(fontFamily = FontFamily.Monospace),
                        color = MaxTheme.colors.ink3,
                    )
                }
            }
        }
    }

    if (choosingModel) {
        OpenCodeModelDialog(state.models, state.model, onDismiss = { choosingModel = false }, onPick = { model ->
            agent.selectModel(model)
            choosingModel = false
        })
    }
    if (confirmingRemove) {
        MaxDialog(
            onDismissRequest = { confirmingRemove = false },
            title = { Text(stringResource(R.string.opencode_remove_title)) },
            text = { Text(stringResource(R.string.opencode_remove_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmingRemove = false
                    agent.uninstall()
                }) { Text(stringResource(R.string.opencode_uninstall), color = MaxTheme.colors.bad) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingRemove = false }) { Text(stringResource(R.string.opencode_cancel)) }
            },
        )
    }
    answering?.let { form ->
        OpenCodeFormDialog(form, onDismiss = { answering = null }, onSubmit = { answer ->
            agent.answerForm(form, answer)
            answering = null
        })
    }
}

@Composable
private fun OpenCodeStatusCard(state: OpenCodeUiState, agent: com.hmx.assistant.opencode.OpenCodeAgent, onRemove: () -> Unit) {
    GroupLabel(stringResource(R.string.opencode_title))
    GroupCard {
        Text(
            stringResource(R.string.opencode_intro),
            Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            style = MaxType.Caption, color = MaxTheme.colors.ink3,
        )
        ListRow(
            icon = null,
            title = if (state.install.installed) {
                stringResource(R.string.opencode_installed, state.install.version.orEmpty())
            } else {
                stringResource(R.string.opencode_not_installed)
            },
            subtitle = if (state.install.installed) stringResource(R.string.opencode_download_note) else null,
            first = true,
        )
        ListRow(
            icon = null,
            title = stringResource(R.string.opencode_server),
            subtitle = when (val server = state.server) {
                is OpenCodeServerState.Running -> stringResource(R.string.opencode_server_running, server.version?.let { " · $it" }.orEmpty())
                is OpenCodeServerState.Failed -> server.message
                OpenCodeServerState.Starting -> stringResource(R.string.opencode_busy)
                OpenCodeServerState.Stopped -> stringResource(R.string.opencode_server_stopped)
            },
        )
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MaxButton(
                stringResource(if (state.install.installed) R.string.opencode_update else R.string.opencode_install),
                onClick = agent::install,
                enabled = state.busy == null,
                size = ButtonSize.Medium,
                modifier = Modifier.weight(1f),
            )
            if (state.install.installed) {
                val running = state.server is OpenCodeServerState.Running
                MaxButton(
                    stringResource(if (running) R.string.opencode_stop else R.string.opencode_start),
                    onClick = if (running) agent::stopServer else agent::startServer,
                    enabled = state.busy == null,
                    kind = ButtonKind.Tonal,
                    size = ButtonSize.Medium,
                    modifier = Modifier.weight(1f),
                )
                MaxButton(
                    stringResource(R.string.opencode_uninstall),
                    onClick = onRemove,
                    enabled = state.busy == null,
                    kind = ButtonKind.Text,
                    size = ButtonSize.Medium,
                )
            }
        }
        if (state.busy != null || state.note != null) {
            Text(
                state.busy ?: state.note.orEmpty(),
                Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp),
                style = MaxType.Hint, color = MaxTheme.colors.ink3,
            )
        }
    }
}

@Composable
private fun OpenCodeSessionCard(
    state: OpenCodeUiState,
    agent: com.hmx.assistant.opencode.OpenCodeAgent,
    onChooseModel: () -> Unit,
) {
    GroupLabel(stringResource(R.string.opencode_sessions))
    GroupCard {
        state.sessions.take(5).forEachIndexed { index, session ->
            ListRow(
                icon = null,
                title = session.title.ifBlank { session.id },
                subtitle = usageLine(session.cost, session.tokensIn, session.tokensOut),
                first = index == 0,
                onClick = { agent.selectSession(session.id) },
            ) {
                if (session.id == state.sessionID) RowValue("●", tone = ValueTone.Link)
            }
        }
        if (state.sessions.isEmpty()) {
            Text(
                stringResource(R.string.opencode_no_sessions),
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaxType.Caption, color = MaxTheme.colors.ink3,
            )
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MaxButton(
                stringResource(R.string.opencode_new_session),
                onClick = agent::newSession,
                enabled = state.busy == null,
                size = ButtonSize.Medium,
                kind = ButtonKind.Secondary,
            )
            Spacer(Modifier.width(2.dp))
            MaxButton(
                text = state.model?.let { model -> "${model.name}${if (model.free) " · " + stringResource(R.string.opencode_free) else ""}" }
                    ?: stringResource(R.string.opencode_choose_model),
                onClick = onChooseModel,
                enabled = state.models.isNotEmpty(),
                size = ButtonSize.Medium,
                kind = ButtonKind.Tonal,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun OpenCodeApprovals(state: OpenCodeUiState, agent: com.hmx.assistant.opencode.OpenCodeAgent) {
    if (state.permissions.isEmpty()) return
    GroupLabel(stringResource(R.string.opencode_approval))
    GroupCard {
        state.permissions.forEachIndexed { index, permission ->
            PermissionCard(permission, first = index == 0) { decision -> agent.permissionDecision(permission, decision) }
        }
    }
}

@Composable
private fun PermissionCard(permission: OpenCodePermission, first: Boolean, onDecision: (String) -> Unit) {
    ListRow(
        icon = null,
        title = permission.action.ifBlank { "OpenCode" },
        subtitle = permission.resources.joinToString("\n").ifBlank { permission.message },
        first = first,
    )
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        MaxButton(stringResource(R.string.opencode_allow_once), { onDecision("once") }, size = ButtonSize.Small)
        MaxButton(stringResource(R.string.opencode_allow_always), { onDecision("always") }, size = ButtonSize.Small, kind = ButtonKind.Tonal)
        MaxButton(stringResource(R.string.opencode_reject), { onDecision("reject") }, size = ButtonSize.Small, kind = ButtonKind.Text)
    }
}

@Composable
private fun OpenCodeChat(
    state: OpenCodeUiState,
    agent: com.hmx.assistant.opencode.OpenCodeAgent,
    prompt: String,
    onPrompt: (String) -> Unit,
) {
    GroupLabel(stringResource(R.string.opencode_model))
    GroupCard {
        val visible = state.messages.takeLast(20)
        visible.forEach { message ->
            MessageCard(message, onUndo = { agent.undoTo(message.id) })
        }
        if (state.streaming.isNotBlank()) {
            Text(
                state.streaming,
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                style = MaxType.Body, color = MaxTheme.colors.ink,
            )
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MaxTextField(
                value = prompt,
                onValueChange = onPrompt,
                placeholder = { Text(stringResource(R.string.opencode_prompt_hint)) },
                minLines = 2,
                maxLines = 6,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                MaxButton(
                    stringResource(R.string.opencode_send),
                    onClick = {
                        agent.send(prompt)
                        onPrompt("")
                    },
                    enabled = prompt.isNotBlank() && state.sessionID != null,
                    size = ButtonSize.Medium,
                )
                MaxButton(
                    stringResource(R.string.opencode_queue),
                    onClick = {
                        agent.send(prompt, queue = true)
                        onPrompt("")
                    },
                    enabled = prompt.isNotBlank() && state.sessionID != null,
                    size = ButtonSize.Medium,
                    kind = ButtonKind.Tonal,
                )
                if (state.running) {
                    MaxButton(
                        stringResource(R.string.opencode_interrupt),
                        onClick = { agent.stop() },
                        size = ButtonSize.Medium,
                        kind = ButtonKind.Text,
                    )
                }
            }
        }
    }
}

@Composable
private fun MessageCard(message: OpenCodeMessage, onUndo: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            if (message.role == "user") "You" else "OpenCode",
            style = MaxType.Label,
            color = if (message.role == "user") MaxTheme.colors.ink3 else MaxTheme.colors.accent,
        )
        if (message.text.isNotBlank()) {
            Text(message.text, style = MaxType.Body, color = MaxTheme.colors.ink)
        }
        if (message.reasoning.isNotBlank()) {
            Text(message.reasoning, style = MaxType.Hint, color = MaxTheme.colors.ink3)
        }
        message.tools.forEach { tool ->
            Text(
                "${tool.name} · ${tool.status}${if (tool.summary.isBlank()) "" else " · " + tool.summary}",
                style = MaxType.Hint.copy(fontFamily = FontFamily.Monospace),
                color = MaxTheme.colors.ink3,
            )
        }
        message.error?.let { Text(it, style = MaxType.Hint, color = MaxTheme.colors.bad) }
        if (message.role == "assistant") {
            Text(
                stringResource(R.string.opencode_undo),
                Modifier.padding(top = 2.dp).clickable(onClick = onUndo),
                style = MaxType.Hint,
                color = MaxTheme.colors.accent,
            )
        }
    }
}

@Composable
private fun OpenCodeDiffCard(state: OpenCodeUiState) {
    GroupLabel(stringResource(R.string.opencode_changes))
    GroupCard {
        if (state.diff.isEmpty()) {
            Text(
                stringResource(R.string.opencode_no_changes),
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaxType.Caption, color = MaxTheme.colors.ink3,
            )
        }
        var expanded by remember { mutableStateOf(emptySet<String>()) }
        state.diff.forEachIndexed { index, diff ->
            DiffRow(
                diff = diff,
                first = index == 0,
                expanded = diff.file in expanded,
                onToggle = {
                    expanded = if (diff.file in expanded) expanded - diff.file else expanded + diff.file
                },
            )
        }
    }
}

@Composable
private fun DiffRow(diff: OpenCodeDiff, first: Boolean, expanded: Boolean, onToggle: () -> Unit) {
    ListRow(
        icon = null,
        title = diff.file,
        subtitle = "+${diff.additions} −${diff.deletions} · ${diff.status}",
        first = first,
        onClick = onToggle,
    )
    if (expanded && diff.patch.isNotBlank()) {
        Text(
            diff.patch.take(20_000),
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 10.dp),
            style = MaxType.Caption.copy(fontFamily = FontFamily.Monospace),
            color = MaxTheme.colors.ink3,
        )
    }
}

@Composable
private fun OpenCodeModelDialog(
    models: List<OpenCodeModel>,
    selected: OpenCodeModel?,
    onDismiss: () -> Unit,
    onPick: (OpenCodeModel) -> Unit,
) {
    MaxDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.opencode_choose_model)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                items(models, key = { it.providerID + "/" + it.id }) { model ->
                    ListRow(
                        icon = null,
                        title = model.name,
                        subtitle = model.providerID + if (model.free) " · " + stringResource(R.string.opencode_free) else "",
                        first = false,
                        onClick = { onPick(model) },
                    ) {
                        if (model.id == selected?.id && model.providerID == selected.providerID) {
                            RowValue("●", tone = ValueTone.Link)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.opencode_cancel)) } },
    )
}

@Composable
private fun OpenCodeFormDialog(form: OpenCodeForm, onDismiss: () -> Unit, onSubmit: (JsonObject) -> Unit) {
    val answers = remember(form.id) {
        mutableStateMapOf<String, JsonElement>().apply {
            form.fields.forEach { field -> defaultValue(field)?.let { put(field.key, it) } }
        }
    }
    val missing = form.fields.any { it.required && !hasAnswer(answers[it.key]) }
    MaxDialog(
        onDismissRequest = onDismiss,
        title = { Text(form.title.ifBlank { stringResource(R.string.opencode_form) }) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(form.fields, key = { it.key }) { field ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(field.title, style = MaxType.Label, color = MaxTheme.colors.ink)
                        if (field.description.isNotBlank()) {
                            Text(field.description, style = MaxType.Hint, color = MaxTheme.colors.ink3)
                        }
                        FormFieldInput(field, answers[field.key]) { value -> answers[field.key] = value }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSubmit(JsonObject(answers.toMap())) }, enabled = !missing) {
                Text(stringResource(R.string.opencode_submit))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.opencode_cancel)) } },
    )
}

@Composable
private fun FormFieldInput(field: OpenCodeFormField, value: JsonElement?, onChange: (JsonElement) -> Unit) {
    when (field.type) {
        "boolean" -> {
            val yes = (value as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
            SegmentedControl(
                listOf("No", "Yes"),
                if (yes) 1 else 0,
                onSelect = { onChange(JsonPrimitive(it == 1)) },
            )
        }
        "multiselect" -> {
            val chosen = (value as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }?.toSet().orEmpty()
            field.options.forEachIndexed { index, option ->
                ListRow(
                    icon = null,
                    title = option.label,
                    first = index == 0,
                    onClick = {
                        val next = if (option.value in chosen) chosen - option.value else chosen + option.value
                        onChange(JsonArray(next.map(::JsonPrimitive)))
                    },
                ) {
                    if (option.value in chosen) RowValue("✓", tone = ValueTone.Link)
                }
            }
        }
        else -> {
            if (field.options.isNotEmpty()) {
                val current = (value as? JsonPrimitive)?.content
                field.options.forEachIndexed { index, option ->
                    ListRow(
                        icon = null,
                        title = option.label,
                        first = index == 0,
                        onClick = { onChange(JsonPrimitive(option.value)) },
                    ) {
                        if (option.value == current) RowValue("●", tone = ValueTone.Link)
                    }
                }
            } else {
                MaxTextField(
                    value = (value as? JsonPrimitive)?.content.orEmpty(),
                    onValueChange = { text ->
                        val number = text.trim().toDoubleOrNull()
                        if (field.type == "number" && number != null) onChange(JsonPrimitive(number))
                        else if (field.type == "integer" && text.trim().toLongOrNull() != null) onChange(JsonPrimitive(text.trim().toLong()))
                        else onChange(JsonPrimitive(text))
                    },
                    singleLine = field.type != "string",
                    placeholder = { Text(stringResource(R.string.opencode_answer_hint)) },
                )
            }
        }
    }
}

private fun defaultValue(field: OpenCodeFormField): JsonElement? = when (field.type) {
    "boolean" -> field.default?.toBooleanStrictOrNull()?.let(::JsonPrimitive)
    "number" -> field.default?.toDoubleOrNull()?.let(::JsonPrimitive)
    "integer" -> field.default?.toLongOrNull()?.let(::JsonPrimitive)
    "multiselect" -> null
    else -> field.default?.takeIf { it.isNotBlank() }?.let(::JsonPrimitive)
}

private fun hasAnswer(value: JsonElement?): Boolean = when (value) {
    null -> false
    is JsonArray -> value.isNotEmpty()
    is JsonPrimitive -> value.content.isNotBlank() || value.content == "false"
    else -> true
}

private fun usageLine(cost: Double, tokensIn: Long, tokensOut: Long): String =
    String.format(Locale.US, "\$%.4f · %,d in / %,d out", cost, tokensIn, tokensOut)
