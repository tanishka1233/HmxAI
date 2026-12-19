package com.hmx.assistant.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.core.agent.AssistantMode
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType

/** The three main capabilities at the top of the sidebar: browser, teaching MAX, AI phone, three blocks in a row of equal width. */
@Composable
internal fun DrawerShortcuts(onBrowser: () -> Unit, onTeach: () -> Unit, onCalls: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Shortcut(MaxIcons.Globe, stringResource(R.string.drawer_browser), "drawer-browser", onBrowser, Modifier.weight(1f))
        Shortcut(MaxIcons.Hand, stringResource(R.string.teach_title), "drawer-teach", onTeach, Modifier.weight(1f))
        Shortcut(MaxIcons.Handset, stringResource(R.string.drawer_calls), "drawer-calls", onCalls, Modifier.weight(1f))
    }
}

private val ShortcutShape = RoundedCornerShape(14.dp)

/** A small light gray card: the icon is at the top and the text is at the bottom, both to the left. */
@Composable
private fun Shortcut(icon: ImageVector, label: String, tag: String, onClick: () -> Unit, modifier: Modifier) {
    val c = MaxTheme.colors
    Column(
        modifier.height(70.dp).clip(ShortcutShape).background(c.fill)
            .clickable(role = Role.Button, onClick = onClick).testTag(tag)
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Icon(icon, null, Modifier.size(21.dp), tint = c.ink)
        Text(label, style = MaxType.Hint, color = c.ink, maxLines = 1)
    }
}

/** Exactly two primary conversation modes, shared above search and history in the sidebar. */
@Composable
internal fun DrawerModes(mode: AssistantMode, onMode: (AssistantMode) -> Unit, modifier: Modifier = Modifier) {
    val c = MaxTheme.colors
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            AssistantMode.Chat to ("drawer-mode-chat" to R.string.drawer_mode_chat),
            AssistantMode.Coding to ("drawer-mode-coding" to R.string.drawer_mode_coding),
        ).forEach { (entry, label) ->
            val selected = entry == mode
            Box(
                Modifier.weight(1f).height(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) c.ink else c.fill)
                    .clickable(role = Role.Button) { onMode(entry) }
                    .testTag(label.first),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(label.second), style = MaxType.Body, color = if (selected) c.bg else c.ink, maxLines = 1)
            }
        }
    }
}

/** The setting at the bottom: light gray round bottom gear + text. */
@Composable
internal fun SettingsEntry(onClick: () -> Unit) {
    val c = MaxTheme.colors
    Row(
        Modifier.height(46.dp).clip(ShortcutShape).clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp).testTag("drawer-settings"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(32.dp).clip(CircleShape).background(c.fill), contentAlignment = Alignment.Center) {
            Icon(MaxIcons.Gear, null, Modifier.size(18.dp), tint = c.ink)
        }
        Text(stringResource(R.string.settings_title), style = MaxType.Body, color = c.ink)
    }
}
