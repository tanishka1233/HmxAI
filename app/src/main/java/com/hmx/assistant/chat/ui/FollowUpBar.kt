package com.hmx.assistant.chat.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.task.QueuedFollowUp
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType

/** The supplementary messages (left after the interruption) are arranged above the input field; when there are no tasks, you can start from the first one. There is no longer a "Guide" arrow after chatting to the front desk. */
@Composable
fun FollowUpTray(
    items: List<QueuedFollowUp>,
    active: Boolean,
    onEdit: (String) -> Unit,
    onCancel: (String) -> Unit,
    onStartNow: () -> Unit,
    onActions: (QueuedFollowUp) -> Unit = {},
) {
    if (items.isEmpty()) return
    val c = MaxTheme.colors
    Column(
        Modifier.fillMaxWidth().testTag("follow-up-tray").heightIn(max = 180.dp)
            .verticalScroll(rememberScrollState()).padding(bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (!active) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    tr(R.string.follow_up_count, items.size) + " · " + tr(R.string.follow_up_idle_hint),
                    Modifier.weight(1f), style = MaxType.Hint, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    tr(R.string.follow_up_start_now), Modifier.clip(MaxShapes.Pill)
                        .clickable(role = Role.Button, onClick = onStartNow).padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaxType.Hint, color = c.accent,
                )
            }
        }
        items.forEach { item -> PendingRow(item, onActions) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PendingRow(
    item: QueuedFollowUp,
    onActions: (QueuedFollowUp) -> Unit,
) {
    val c = MaxTheme.colors
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            ChatCopy.plainTitle(item.text),
            Modifier.weight(1f, fill = false).testTag("follow-up-bubble")
                .background(c.accent.copy(alpha = 0.14f), MaxShapes.UserBubble).clip(MaxShapes.UserBubble)
                .combinedClickable(
                    onLongClickLabel = stringResource(R.string.drawer_actions),
                    onLongClick = { onActions(item) },
                    onClick = {},
                )
                .padding(horizontal = 14.dp, vertical = 10.dp),
            style = MaxType.Body, color = c.ink, maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
    }
}
