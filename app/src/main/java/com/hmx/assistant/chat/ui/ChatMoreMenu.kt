package com.hmx.assistant.chat.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.core.frontdesk.DeskTaskView
import com.hmx.assistant.ui.components.GlassBackdrop
import com.hmx.assistant.ui.components.GlassSurface
import com.hmx.assistant.ui.components.ListRow
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxSize
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType

/** ⋯ in the upper right corner of the chat page: new conversation, call history, events in this conversation, and call settings. */
@Composable
internal fun ChatMoreMenu(
    backdrop: GlassBackdrop?,
    onNew: () -> Unit,
    onRecords: () -> Unit,
    onTasks: () -> Unit,
    onCallSettings: () -> Unit,
    /** Put it in the shared glass block on the top bar: only draw the icon, without its own bottom. */
    bare: Boolean = false,
) {
    val c = MaxTheme.colors
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.more)
    Box {
        if (bare) {
            TopBarIcon(MaxIcons.More, label, "chat-more") { open = true }
        } else GlassSurface(modifier = Modifier.size(MaxSize.IconButton), backdrop = backdrop, shape = CircleShape) {
            Box(
                Modifier.fillMaxSize().clip(CircleShape).clickable(onClickLabel = label) { open = true }.testTag("chat-more"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(MaxIcons.More, label, Modifier.size(MaxSize.Icon), tint = c.ink)
            }
        }
        DropdownMenu(open, { open = false }) {
            MenuRow(R.string.chat_new, MaxIcons.New, "chat-menu-new") { open = false; onNew() }
            MenuRow(R.string.voicecall_records, MaxIcons.Clock, "chat-menu-records") { open = false; onRecords() }
            MenuRow(R.string.chat_menu_tasks, MaxIcons.ListChecks, "chat-menu-tasks") { open = false; onTasks() }
            MenuRow(R.string.voicecall_settings, MaxIcons.Handset, "chat-menu-call-settings") { open = false; onCallSettings() }
        }
    }
}

/** The shape of the three pieces of glass on the top rail: the corners are slightly rounded and not made into a capsule. */
internal val TopBarShape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp)

/** An icon in the glass block on the top bar: no bottom of its own, only water waves when pressed. */
@Composable
internal fun TopBarIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tag: String,
    badge: Boolean = false,
    onClick: () -> Unit,
) {
    val c = MaxTheme.colors
    Box(
        Modifier.size(width = 44.dp, height = MaxSize.IconButton + 4.dp).clip(TopBarShape)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = label, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(MaxSize.Icon), tint = c.ink)
        if (badge) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 9.dp).size(8.dp)
                    .background(c.bg, CircleShape).padding(1.dp).background(c.accent, CircleShape),
            )
        }
    }
}

@Composable
private fun MenuRow(text: Int, icon: androidx.compose.ui.graphics.vector.ImageVector, tag: String, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(stringResource(text)) },
        leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
        onClick = onClick,
        modifier = Modifier.testTag(tag),
    )
}

/** One thing the front desk sent in this conversation: [goal] is the original words given to the back desk, and [view] is what it looks like when it is still on the front desk list at this moment. */
internal data class DeskTaskItem(val taskId: String, val goal: String, val view: DeskTaskView?)

/**
 * In this dialogue, for everything that was done by the front desk, the new one is on top. Orders are recorded in [Exchange.deskTasks] in each round
 * (The first thing in the reporting round is the one that was reported, not the new one); the one that is still on the front desk list makes up for what it looks like at the moment.
 */
internal fun deskTaskItems(exchanges: List<Exchange>, active: List<DeskTaskView>): List<DeskTaskItem> {
    val goals = LinkedHashMap<String, String>()
    exchanges.forEach { ex -> ex.deskCards.forEach { goals.putIfAbsent(it, ex.goal) } }
    active.forEach { goals.putIfAbsent(it.taskId, it.goal.orEmpty()) }
    val views = active.associateBy { it.taskId }
    return goals.map { (id, goal) ->
        val view = views[id]
        DeskTaskItem(id, view?.goal?.takeIf(String::isNotBlank) ?: goal, view)
    }.asReversed()
}

/** "Things in this conversation": one line for each item (name, original words, still in progress); click on a line to record its operation. [titles] is the title of each conversation. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DeskTasksSheet(items: List<DeskTaskItem>, titles: Map<String, String>, onPick: (DeskTaskItem) -> Unit, onDismiss: () -> Unit) {
    val c = MaxTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surface,
        shape = MaxShapes.SheetTop,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp).testTag("desk-tasks-sheet")) {
            Text(stringResource(R.string.chat_menu_tasks), Modifier.padding(horizontal = 16.dp), style = MaxType.BodyStrong, color = c.ink)
            if (items.isEmpty()) {
                Text(
                    stringResource(R.string.desk_tasks_empty),
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaxType.Caption, color = c.ink3,
                )
            }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
                itemsIndexed(items, key = { _, it -> it.taskId }) { i, item ->
                    val title = item.view?.title?.takeIf(String::isNotBlank) ?: titles[item.taskId] ?: item.goal
                    val phase = item.view?.let { deskPhaseStyle(it) }
                    ListRow(
                        MaxIcons.ListChecks, title,
                        subtitle = item.goal.takeIf { it.isNotBlank() && it != title },
                        first = i == 0,
                        detail = phase?.label,
                        detailColor = phase?.fg ?: c.ink3,
                        onClick = { onPick(item) },
                        modifier = Modifier.testTag("desk-task-item"),
                    )
                }
            }
        }
    }
}
