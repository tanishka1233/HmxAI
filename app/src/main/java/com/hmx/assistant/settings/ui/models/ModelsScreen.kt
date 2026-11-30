package com.hmx.assistant.settings.ui.models

import com.hmx.assistant.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hmx.assistant.settings.Provider
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.ui.components.Hairline
import com.hmx.assistant.ui.components.PageBackground
import com.hmx.assistant.ui.components.RowChevron
import com.hmx.assistant.ui.components.TopBar
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxSize
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType

/** Settings › Model: It is the same page as the configuration model when getting started ([ModelSetupScreen]), not in the boot process. */
@Composable
fun ModelsScreen(
    store: ProviderStore, onBack: () -> Unit,
    onOpenSpeech: (() -> Unit)? = null,
    onOpenVoice: (() -> Unit)? = null,
    onOpenImage: (() -> Unit)? = null,
    onOpenVideo: (() -> Unit)? = null,
    onOpenUsage: (() -> Unit)? = null,
    onOpenVoiceCatalog: (() -> Unit)? = null,
    onOpenCallMode: (() -> Unit)? = null,
) {
    ModelSetupScreen(store, onboarding = false, onBack = onBack, onDone = onBack, onOpenSpeech = onOpenSpeech, onOpenVoice = onOpenVoice, onOpenImage = onOpenImage, onOpenVideo = onOpenVideo, onOpenUsage = onOpenUsage, onOpenVoiceCatalog = onOpenVoiceCatalog, onOpenCallMode = onOpenCallMode)
}

/** The skeleton shared by sub-pages: top bar + scrollable content. */
@Composable
internal fun Page(title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    val scrollState = rememberSaveable(saver = androidx.compose.foundation.ScrollState.Saver) {
        androidx.compose.foundation.ScrollState(0)
    }
    PageBackground {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).windowInsetsPadding(WindowInsets.ime)) {
            TopBar(title, MaxIcons.Back, onBack, stringResource(R.string.back))
            Column(Modifier.weight(1f).verticalScroll(scrollState).padding(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
                content()
            }
        }
    }
}

/** Usage card: large icon block, "name · what to do", what was selected (use monospaced fonts for the model name), and description. */
@Composable
internal fun RoleCard(icon: ImageVector, label: String, line: ModelsCopy.RoleLine, first: Boolean = false, tag: String, onClick: () -> Unit) {
    val c = MaxTheme.colors
    Column {
        if (!first) Hairline(start = 0.dp)
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).testTag(tag).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.size(40.dp).background(c.neutralSoft, RoleTileShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(21.dp), tint = c.ink)
            }
            Column(Modifier.weight(1f)) {
                Text(label, style = MaxType.Hint, color = c.ink3)
                Text(
                    line.title, Modifier.padding(top = 1.dp), style = MaxType.BodyStrong,
                    fontFamily = if (line.isModel) FontFamily.Monospace else null, color = if (line.unset) c.ink3 else c.ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                if (line.subtitle.isNotEmpty()) {
                    Text(
                        line.subtitle, Modifier.padding(top = 1.dp), style = MaxType.Caption,
                        color = if (line.subtitleOk) c.ok else c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            RowChevron()
        }
    }
}

private val RoleTileShape = MaxShapes.Chip

/** Service provider line: On the left is the icon block with the initials of the name; [warning] is a sentence to be reminded (use a reminder color to start a new line). */
@Composable
internal fun ProviderRow(p: Provider, line: String, first: Boolean, warning: String? = null, onClick: () -> Unit) {
    val c = MaxTheme.colors
    val shownName = ModelsCopy.providerName(p)
    Column {
        if (!first) Hairline()
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).testTag("provider-${p.name}").padding(horizontal = 16.dp).padding(vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(Modifier.size(MaxSize.Tile).background(c.neutralSoft, MaxShapes.Tile), contentAlignment = Alignment.Center) {
                Text(shownName.take(1).uppercase(), style = MaxType.Caption.copy(fontWeight = FontWeight.Bold), color = c.ink)
            }
            Column(Modifier.weight(1f)) {
                Text(shownName, style = MaxType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val poolCount = com.hmx.assistant.core.model.KeyPoolManager.shared.keyCount(p.id)
                Text(KeyPoolCopy.providerLine(line, poolCount), Modifier.padding(top = 2.dp), style = MaxType.Caption, color = if (poolCount > 1) c.ok else c.ink3)
                warning?.let { Text(it, Modifier.padding(top = 2.dp).testTag("provider-warning-${p.name}"), style = MaxType.Caption, color = c.warn) }
            }
            RowChevron()
        }
    }
}

// ---------- Choose which model to use for a certain purpose ----------
