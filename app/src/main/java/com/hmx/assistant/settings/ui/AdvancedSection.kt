package com.hmx.assistant.settings.ui

import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.components.MaxTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hmx.assistant.core.cap.sandbox.SandboxStatus
import com.hmx.assistant.cap.sandbox.RootfsInstaller
import com.hmx.assistant.cap.sandbox.RuntimePreparer
import com.hmx.assistant.cap.sandbox.SandboxState
import kotlinx.coroutines.launch
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.components.TileTone
import com.hmx.assistant.ui.components.MaxSwitch
import com.hmx.assistant.ui.theme.MaxType
import com.hmx.assistant.ui.components.RowValue
import com.hmx.assistant.ui.components.RowChevron
import com.hmx.assistant.ui.components.GroupLabel
import com.hmx.assistant.ui.components.focusHighlightTarget
import com.hmx.assistant.MaxApp
import com.hmx.assistant.cap.sandbox.SandboxDirs
import com.hmx.assistant.cap.sandbox.SandboxUsage
import com.hmx.assistant.cap.sandbox.SandboxUsageReader
import com.hmx.assistant.cap.sandbox.WorkspaceKey
import com.hmx.assistant.cap.sandbox.WorkspaceUsage
import com.hmx.assistant.chat.WorkspaceResolver
import com.hmx.assistant.ui.terminal.TerminalLauncher
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import com.hmx.assistant.chat.ui.ChatCopy
import com.hmx.assistant.memory.ui.Link

/**
 * Copywriting for Settings › Files and Computing Environment (pure function, easy for testing). The runtime environment is an implementation detail that is invisible to the user (product decisions):
 * Literally, it only says "script", "processing file" and "running environment", without technical terms such as sandbox, Linux, PRoot, Alpine, etc.
 */
object SandboxCopy {
    val NETWORK_TITLE: String get() = tr(R.string.sandbox_network)
    val NETWORK_SUBTITLE: String get() = tr(R.string.sandbox_network_sub)
    val NETWORK_EXPLAIN: String get() = tr(R.string.sandbox_network_explain)
    val USAGE_TITLE: String get() = tr(R.string.sandbox_usage)
    val USAGE_NOTE: String get() = tr(R.string.sandbox_usage_note)
    val CLEAR: String get() = tr(R.string.sandbox_usage_clear)
    val CLEAR_TITLE: String get() = tr(R.string.sandbox_usage_clear_title)
    val CLEAR_ALL: String get() = tr(R.string.sandbox_usage_clear_all)
    val CLEAR_ALL_TITLE: String get() = tr(R.string.sandbox_usage_clear_all_title)
    val CLEAR_ALL_BODY: String get() = tr(R.string.sandbox_usage_clear_all_body)

    fun clearBody(w: WorkspaceUsage): String = tr(R.string.sandbox_usage_clear_body, workspaceTitle(w))

    /** The name of the row in the workspace: the project workspace is marked as shared by the project; the title is used for ordinary conversations, and the deleted ones are marked. */
    fun workspaceTitle(w: WorkspaceUsage): String {
        val name = w.title?.let(ChatCopy::plainTitle)?.takeIf(String::isNotBlank) ?: tr(R.string.sandbox_usage_deleted_chat)
        return if (w.projectId != null) "${tr(R.string.chat_project_shared)} · $name" else name
    }

    fun usageRows(u: SandboxUsage): List<Pair<String, Long>> = listOf(
        tr(R.string.sandbox_usage_total) to u.total,
        tr(R.string.sandbox_usage_runtime) to u.runtime,
        tr(R.string.sandbox_usage_skills) to u.skills,
        tr(R.string.sandbox_usage_workspaces) to u.workspacesTotal,
    )

    /** The number of bytes is written in human-readable units. */
    fun size(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "%.1f GB".format(Locale.ROOT, bytes.toDouble() / (1L shl 30))
        bytes >= 1L shl 20 -> "%.1f MB".format(Locale.ROOT, bytes.toDouble() / (1L shl 20))
        bytes >= 1L shl 10 -> "%.0f KB".format(Locale.ROOT, bytes.toDouble() / (1L shl 10))
        else -> "$bytes B"
    }
    val ISOLATION_UNAVAILABLE: String get() = tr(R.string.sandbox_isolation_unavailable)
    val RESET_TITLE: String get() = tr(R.string.sandbox_reset_title)
    val RESET_BODY: String get() = tr(R.string.sandbox_reset_body)

    /** The line below "Reset the operating environment": explain what will happen in normal times, tell the truth when preparing or when preparation fails. */
    fun resetSubtitle(s: SandboxStatus): String = when (s) {
        is SandboxStatus.Installing -> tr(R.string.runtime_preparing)
        is SandboxStatus.Broken -> tr(R.string.sandbox_broken, s.reason)
        else -> tr(R.string.sandbox_reset_sub)
    }
}

/**
 * Connected to the real status of the "File and Computing Environment" page content: Network switch read and write [SandboxState]; the agent is modified in the advanced and other pages, and is not repeated here;
 * Read the used space in the background when entering the page, clean it up [SandboxUsageReader](don't clean conversations with running tasks); reset it and prepare it again in the background immediately.
 */
@Composable
fun AdvancedSettings() {
    val context = LocalContext.current
    val state = remember { SandboxState.get(context) }
    val status by state.status.collectAsState()
    var network by remember { mutableStateOf(state.networkAllowed) }
    val app = context.applicationContext as MaxApp
    val usageReader = remember {
        SandboxUsageReader(
            SandboxDirs(context),
            { app.conversations.list(includeArchived = true) },
            { app.taskState.activeConversations.value },
            { app.projects.projects.value },
            WorkspaceResolver.resolver(context),
        )
    }
    var usage by remember { mutableStateOf<SandboxUsage?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) {
        usage = withContext(Dispatchers.IO) { runCatching { usageReader.read() }.getOrNull() }
    }
    val scope = rememberCoroutineScope()
    fun clearing(block: suspend () -> Unit) {
        scope.launch {
            runCatching { block() }
            reload++
        }
    }
    AdvancedSection(
        status = status, networkAllowed = network, isolationIssue = state.isolationIssue != null,
        onNetworkChange = { state.networkAllowed = it; network = it },
        usage = usage,
        onOpenTerminal = { w ->
            val pid = w.projectId
            val cid = w.conversationId
            if (pid != null) TerminalLauncher.openWorkspace(context, WorkspaceKey.Project(pid), w.title)
            else if (cid != null) TerminalLauncher.open(context, cid, w.title)
        },
        onClearWorkspace = { w -> clearing { usageReader.clear(w.dirName) } },
        onClearAll = { clearing { usageReader.clearAll() } },
        onReset = {
            scope.launch {
                RootfsInstaller.create(context).reset()
                RuntimePreparer.ensure(context, retryFailed = true)
                reload++
            }
        },
    )
}

/** The content of the "File and Computing Environment" page without status is convenient for testing. The entire group of unsupported devices is not displayed. */
@Composable
fun AdvancedSection(
    status: SandboxStatus,
    networkAllowed: Boolean,
    isolationIssue: Boolean,
    onNetworkChange: (Boolean) -> Unit,
    onReset: () -> Unit,
    /** Used space; not yet read out as null (this group will not be displayed yet). */
    usage: SandboxUsage? = null,
    onOpenTerminal: (WorkspaceUsage) -> Unit = {},
    onClearWorkspace: (WorkspaceUsage) -> Unit = {},
    onClearAll: () -> Unit = {},
) {
    if (status is SandboxStatus.Unsupported) return
    var confirming by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf<WorkspaceUsage?>(null) }
    var clearingAll by remember { mutableStateOf(false) }

    GroupCard {
        ListRow(
            MaxIcons.Link, SandboxCopy.NETWORK_TITLE, first = true,
            modifier = Modifier.focusHighlightTarget(SettingsFocusKey.SANDBOX_NETWORK),
        ) {
            MaxSwitch(networkAllowed, onNetworkChange, Modifier.testTag("sandbox-network"))
        }
        Note(SandboxCopy.NETWORK_EXPLAIN, if (networkAllowed) MaxTheme.colors.warn else MaxTheme.colors.ink3)
        if (isolationIssue) Note(SandboxCopy.ISOLATION_UNAVAILABLE, MaxTheme.colors.bad)
        ListRow(
            MaxIcons.Close, tr(R.string.sandbox_reset), SandboxCopy.resetSubtitle(status),
            titleColor = MaxTheme.colors.bad, tone = TileTone.Bad,
            onClick = if (status is SandboxStatus.Installing) null else ({ confirming = true }),
            modifier = Modifier.focusHighlightTarget(SettingsFocusKey.SANDBOX_RESET),
        )
    }

    usage?.let { u -> UsageGroup(u, onOpenTerminal, onClear = { clearing = it }, onClearAll = { clearingAll = true }) }

    clearing?.let { w ->
        MaxDialog(
            onDismissRequest = { clearing = null },
            title = { Text(SandboxCopy.CLEAR_TITLE) },
            text = { Text(SandboxCopy.clearBody(w)) },
            confirmButton = { TextButton({ clearing = null; onClearWorkspace(w) }) { Text(SandboxCopy.CLEAR, color = MaxTheme.colors.bad) } },
            dismissButton = { TextButton({ clearing = null }) { Text(tr(R.string.cancel)) } },
        )
    }
    if (clearingAll) {
        MaxDialog(
            onDismissRequest = { clearingAll = false },
            title = { Text(SandboxCopy.CLEAR_ALL_TITLE) },
            text = { Text(SandboxCopy.CLEAR_ALL_BODY) },
            confirmButton = { TextButton({ clearingAll = false; onClearAll() }) { Text(SandboxCopy.CLEAR, color = MaxTheme.colors.bad) } },
            dismissButton = { TextButton({ clearingAll = false }) { Text(tr(R.string.cancel)) } },
        )
    }

    if (confirming) {
        MaxDialog(
            onDismissRequest = { confirming = false },
            title = { Text(SandboxCopy.RESET_TITLE) },
            text = { Text(SandboxCopy.RESET_BODY) },
            confirmButton = { TextButton({ confirming = false; onReset() }) { Text(tr(R.string.reset), color = MaxTheme.colors.bad) } },
            dismissButton = { TextButton({ confirming = false }) { Text(tr(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Note(text: String, color: Color) {
    Text(text, Modifier.fillMaxWidth().padding(start = 60.dp, end = 16.dp, bottom = 10.dp), style = MaxType.Hint, color = color)
}

/**
 * Used space: Total, operating environment, skills, and dialogue workspaces each occupy; the workspaces are listed below by dialogue (largest first), click on a line to clear it (confirm first),
 * The dialogue with tasks running indicates that it cannot be cleared at the moment; the last line clears all work areas.
 */
@Composable
private fun UsageGroup(
    u: SandboxUsage,
    onOpenTerminal: (WorkspaceUsage) -> Unit,
    onClear: (WorkspaceUsage) -> Unit,
    onClearAll: () -> Unit,
) {
    val c = MaxTheme.colors
    GroupLabel(SandboxCopy.USAGE_TITLE)
    GroupCard {
        Column(Modifier.fillMaxWidth().focusHighlightTarget(SettingsFocusKey.SANDBOX_USAGE)) {
            SandboxCopy.usageRows(u).forEachIndexed { i, (name, bytes) ->
                ListRow(null, name, first = i == 0) { RowValue(SandboxCopy.size(bytes)) }
            }
        }
    }
    if (u.workspaces.isNotEmpty()) {
        GroupCard(Modifier.padding(top = 8.dp)) {
            u.workspaces.forEachIndexed { i, w ->
                ListRow(
                    null, SandboxCopy.workspaceTitle(w), if (w.busy) tr(R.string.sandbox_usage_busy) else null, first = i == 0,
                    onClick = if (w.busy) null else ({ onClear(w) }),
                ) {
                    if (w.conversationId != null || w.projectId != null) {
                        Text(
                            tr(R.string.terminal_open_action),
                            Modifier
                                .clickable { onOpenTerminal(w) }
                                .padding(end = 12.dp)
                                .testTag("sandbox-workspace-terminal"),
                            style = MaxType.Caption,
                            color = c.accent,
                        )
                    }
                    RowValue(SandboxCopy.size(w.bytes))
                }
            }
            if (u.workspaces.any { !it.busy }) {
                ListRow(null, SandboxCopy.CLEAR_ALL, titleColor = c.bad, onClick = onClearAll)
            }
        }
    }
    Text(SandboxCopy.USAGE_NOTE, Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp), style = MaxType.Hint, color = c.ink3)
}
