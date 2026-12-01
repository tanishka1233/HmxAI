package com.hmx.assistant.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType

/** One item in the backup chain: [name] is the model name (displayed with equal width), [detail] is which company/service it belongs to; [missing] becomes dimmed when it is true. */
data class FallbackChainItem(val name: String, val detail: String = "", val missing: Boolean = false)

/**
 * "Main Model ➔ Backup 1 ➔ Backup 2..." This foldable card: The backup chain of the dialogue model and the backup chain of the voice are shared.
 * Click a row to change the model, move up/down/remove on the right (click area 48dp), there are these three actions on the row when reading the screen; confirm before removing.
 * The test tags are `[tagPrefix]-<position>`, `-up`, `-down`, `-remove`, and the "add" at the end is `[tagPrefix]-<chain length>`.
 *
 * @param title Card title (usually `model_fallback_chain_title` followed by the character name).
 * @param removeBody Confirm the text to be removed, and the parameter is the name of the model to be removed.
 * @param footer Explanation below the card when it is expanded and has backup.
 */
@Composable
fun FallbackChainCard(
    title: String,
    primary: FallbackChainItem?,
    fallbacks: List<FallbackChainItem>,
    max: Int,
    tagPrefix: String,
    icon: ImageVector,
    removeBody: @Composable (model: String) -> String,
    footer: String,
    onPick: (slot: Int) -> Unit,
    onRemove: (slot: Int) -> Unit,
    onMove: (from: Int, to: Int) -> Unit,
) {
    val hasAny = fallbacks.isNotEmpty()
    var expanded by rememberSaveable(tagPrefix) { mutableStateOf(false) }
    var removingSlot by rememberSaveable(tagPrefix) { mutableStateOf<Int?>(null) }
    val c = MaxTheme.colors

    GroupCard {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .testTag("$tagPrefix-header")
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier
                    .size(36.dp)
                    .background(if (hasAny) c.accent.copy(alpha = 0.12f) else c.neutralSoft, MaxShapes.Tile),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = if (hasAny) c.accent else c.ink3, modifier = Modifier.size(18.dp))
            }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        title,
                        style = MaxType.BodyStrong,
                        color = c.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (hasAny) {
                        Box(
                            Modifier
                                .background(c.accent.copy(alpha = 0.12f), MaxShapes.Pill)
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                stringResource(R.string.model_fallback_active_count, fallbacks.size),
                                style = MaxType.Micro.copy(fontWeight = FontWeight.SemiBold),
                                color = c.accent,
                                maxLines = 1,
                            )
                        }
                    }
                }
                val previewText = when {
                    expanded -> stringResource(R.string.model_fallback_collapse_hint)
                    hasAny -> {
                        val head = primary?.name?.substringAfterLast('/') ?: stringResource(R.string.model_fallback_primary_badge)
                        (listOf(head) + fallbacks.map { it.name.substringAfterLast('/') }).joinToString(" ➔ ")
                    }
                    else -> stringResource(R.string.model_fallback_empty_preview)
                }
                Text(
                    previewText,
                    Modifier.padding(top = 2.dp),
                    style = MaxType.Caption,
                    color = c.ink3,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                MaxIcons.Chevron,
                contentDescription = stringResource(if (expanded) R.string.collapse else R.string.expand),
                tint = c.ink3,
                modifier = Modifier
                    .size(16.dp)
                    .rotate(if (expanded) 90f else 0f),
            )
        }

        if (expanded) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp)
                    .background(c.fill, MaxShapes.Card)
                    .border(0.5.dp, c.edge, MaxShapes.Card)
                    .clip(MaxShapes.Card),
            ) {
                if (primary != null) {
                    ChainRow(
                        number = 1,
                        badge = stringResource(R.string.model_fallback_primary_badge),
                        badgeAccent = true,
                        item = primary,
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                    )
                }

                fallbacks.forEachIndexed { slot, item ->
                    Hairline(start = 14.dp)
                    val canUp = slot > 0
                    val canDown = slot < fallbacks.lastIndex
                    val moveUp = stringResource(R.string.model_fallback_move_up)
                    val moveDown = stringResource(R.string.model_fallback_move_down)
                    val remove = stringResource(R.string.model_fallback_remove_desc)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPick(slot) }
                            // Screen reading: You can move up, down, and remove on this line without having to search for the small buttons on the right one by one.
                            .semantics {
                                customActions = listOfNotNull(
                                    CustomAccessibilityAction(moveUp) { onMove(slot, slot - 1); true }.takeIf { canUp },
                                    CustomAccessibilityAction(moveDown) { onMove(slot, slot + 1); true }.takeIf { canDown },
                                    CustomAccessibilityAction(remove) { removingSlot = slot; true },
                                )
                            }
                            .testTag("$tagPrefix-$slot")
                            .padding(start = 14.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ChainRow(
                            number = slot + 2,
                            badge = stringResource(R.string.model_fallback_backup_badge, slot + 1),
                            badgeAccent = false,
                            item = item,
                            Modifier.weight(1f).padding(vertical = 7.dp),
                        )
                        Row {
                            // When there is only one backup, there is nothing to move and it does not take up space.
                            if (fallbacks.size > 1) {
                                ChainIconButton(
                                    MaxIcons.Up, stringResource(R.string.model_fallback_move_up_desc, slot + 1), canUp,
                                    Modifier.testTag("$tagPrefix-$slot-up"),
                                ) { onMove(slot, slot - 1) }
                                ChainIconButton(
                                    MaxIcons.Down, stringResource(R.string.model_fallback_move_down_desc, slot + 1), canDown,
                                    Modifier.testTag("$tagPrefix-$slot-down"),
                                ) { onMove(slot, slot + 1) }
                            }
                            ChainIconButton(MaxIcons.Close, remove, true, Modifier.testTag("$tagPrefix-$slot-remove")) {
                                removingSlot = slot
                            }
                        }
                    }
                }

                if (fallbacks.size < max) {
                    Hairline(start = 14.dp)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { onPick(fallbacks.size) }
                            .testTag("$tagPrefix-${fallbacks.size}")
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier
                                .size(28.dp)
                                .background(c.accent.copy(alpha = 0.08f), MaxShapes.Tile),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(MaxIcons.Plus, contentDescription = null, tint = c.accent, modifier = Modifier.size(15.dp))
                        }
                        Text(
                            if (fallbacks.isEmpty()) stringResource(R.string.model_fallback_add_first)
                            else stringResource(R.string.model_fallback_add_another, fallbacks.size + 1, max),
                            style = MaxType.BodyStrong,
                            color = c.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    val pendingRemoveSlot = removingSlot
    if (pendingRemoveSlot != null && pendingRemoveSlot in fallbacks.indices) {
        MaxDialog(
            onDismissRequest = { removingSlot = null },
            title = { Text(stringResource(R.string.model_fallback_remove_title)) },
            text = { Text(removeBody(fallbacks[pendingRemoveSlot].name)) },
            confirmButton = {
                TextButton(onClick = {
                    removingSlot = null
                    onRemove(pendingRemoveSlot)
                }) {
                    Text(stringResource(R.string.model_fallback_remove_confirm), color = c.bad)
                }
            },
            dismissButton = {
                TextButton(onClick = { removingSlot = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    if (hasAny && expanded) FooterNote(footer)
}

/** The left half of a row: serial number box + "Main Model/Backup #n" + model name + source. */
@Composable
private fun ChainRow(number: Int, badge: String, badgeAccent: Boolean, item: FallbackChainItem, modifier: Modifier) {
    val c = MaxTheme.colors
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier
                .size(28.dp)
                .background(if (badgeAccent) c.accent.copy(alpha = 0.14f) else c.surface, MaxShapes.Tile),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "$number",
                style = MaxType.Caption.copy(fontWeight = FontWeight.Bold),
                color = if (badgeAccent) c.accent else c.ink2,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(badge, style = MaxType.Hint, color = if (badgeAccent) c.accent else c.ink3, maxLines = 1)
            Text(
                item.name,
                Modifier.padding(top = 1.dp),
                style = MaxType.BodyStrong,
                fontFamily = FontFamily.Monospace,
                color = if (item.missing) c.ink3 else c.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.detail.isNotEmpty()) {
                Text(
                    item.detail,
                    Modifier.padding(top = 1.dp),
                    style = MaxType.Caption,
                    color = c.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Reduce the icon button on the right side of a row: the click area is 48dp, the icon is 16dp; when it cannot be used, it becomes faded and cannot be clicked. */
@Composable
private fun ChainIconButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val c = MaxTheme.colors
    Box(
        modifier
            .size(48.dp)
            .clip(MaxShapes.Pill)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = if (enabled) c.ink3 else c.ink3.copy(alpha = 0.35f),
            modifier = Modifier.size(16.dp),
        )
    }
}
