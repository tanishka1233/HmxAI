package com.hmx.assistant.chat.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.material3.Icon
import androidx.compose.ui.platform.testTag
import com.hmx.assistant.MaxApp
import com.hmx.assistant.R
import com.hmx.assistant.core.learn.knowledge.FrontMatter
import com.hmx.assistant.core.learn.skills.SkillStatus
import com.hmx.assistant.settings.RecommendedTask
import com.hmx.assistant.ui.components.ButtonKind
import com.hmx.assistant.ui.components.ButtonSize
import com.hmx.assistant.ui.components.DirectionalIcon
import com.hmx.assistant.ui.components.MaxButton
import com.hmx.assistant.ui.components.MaxCard
import com.hmx.assistant.ui.components.RowChevron
import com.hmx.assistant.ui.components.PlainListTheme
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.hmx.assistant.ui.Route

/** An item in the skill list: the display name and description written in the header of the interface are SKILL.md. */
internal data class PlusSkill(val name: String, val display: String, val description: String)

/** The page you are viewing in the "+" panel. */
private enum class PlusView { Main, Photos, Skills, Tasks }

/** The height of the handle at the top of the pop-up window; it needs to be removed within 82% of the entire screen. */
private val PlusHandleHeight = 22.dp
private val PlusInset = 12.dp

/** Text in the clipboard; null when there is no or only non-text content. */
internal fun readClipboardText(context: Context): String? {
    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()
}

/**
 * The function panel opened by "+": rise from the bottom and occupy half of the screen; drag up (or scroll) to 82%, drag down, click mask or return to close.
 * It is divided into three layers: the top row of four buttons and recent photos, put something into this message; the two big cards in the middle (teaching MAX, skills) determine what to do in this round;
 * The "Commonly Used" line at the bottom contains commonly used expressions, saved lists, and processes. For photo albums, skills, and frequently used items, turn to the second page in the panel.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatPlusSheet(
    selected: List<PendingAttachment>,
    onDismiss: () -> Unit,
    onPicked: (List<String>) -> Unit,
    onToggle: (PendingAttachment) -> Boolean,
    onFull: () -> Unit,
    onDeviceFiles: (() -> Unit)?,
    onPaste: () -> Unit,
    /** The demonstration can only be started when it is empty; when the task is running, it is null, and this line does not appear. */
    onTeach: (() -> Unit)?,
    onChecklists: () -> Unit,
    onWorkflows: () -> Unit,
    tasks: List<RecommendedTask>,
    onPickTask: (RecommendedTask) -> Unit,
    onPickSkill: (PlusSkill) -> Unit,
) {
    val context = LocalContext.current
    val attach = rememberAttachLaunchers(onPicked, onToggle, onFull, onDeviceFiles)
    var view by remember { mutableStateOf(PlusView.Main) }
    // Skills require disk reading; they can only be read when you reach the "Skills" page. No additional reading is required when opening and closing the panel.
    val skills by produceState<List<PlusSkill>?>(null, view) {
        if (view == PlusView.Skills && value == null) {
            value = withContext(Dispatchers.IO) { loadSkills(context) }
        }
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = false)
    // The same simple list color scheme as the settings page: white blocks on a light gray background, no strokes
    PlainListTheme {
    val c = MaxTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = c.bg,
        shape = MaxShapes.SheetTop,
        dragHandle = { PlusHandle() },
        scrimColor = Color.Black.copy(alpha = 0.28f),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // Half screen → expand to 82% of the full screen: the handle plus the content is exactly this high
            val body = (maxHeight * 0.82f - PlusHandleHeight).coerceAtLeast(0.dp)
            Column(Modifier.fillMaxWidth().height(body)) {
                when (view) {
                    PlusView.Main -> Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = PlusInset, vertical = 4.dp),
                    ) {
                        // The first piece: put something into this message. Four buttons and recent photos in the same white card
                        MaxCard {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp)) {
                                QuickButton(MaxIcons.PhotoCamera, AttachCopy.CAMERA, "plus-camera", attach.camera)
                                QuickButton(MaxIcons.Photo, AttachCopy.ALBUM, "plus-album") { view = PlusView.Photos }
                                QuickButton(MaxIcons.Paperclip, AttachCopy.FILES, "plus-files", attach.files)
                                QuickButton(MaxIcons.Copy, stringResource(R.string.plus_clipboard), "plus-clipboard", onPaste)
                            }
                            val recent = attach.recent.orEmpty()
                            if (attach.access != PhotoAccess.None && recent.isNotEmpty()) {
                                PlusRecentRow(recent, selected, attach.toggle, onMore = { view = PlusView.Photos })
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        // The second piece: How to do this round and use the saved ones again. The same list as the settings page
                        MaxCard {
                            var first = true
                            onTeach?.let { teach ->
                                PlusRow(MaxIcons.Hand, stringResource(R.string.teach_menu), stringResource(R.string.plus_sub_teach), first = true, onClick = teach, tag = "plus-teach")
                                first = false
                            }
                            PlusRow(MaxIcons.Book, stringResource(R.string.memory_skills), null, first = first, onClick = { view = PlusView.Skills }, tag = "plus-skills", trailing = { RowChevron() })
                            PlusRow(
                                MaxIcons.Star, stringResource(R.string.plus_reuse), null,
                                onClick = { view = PlusView.Tasks }, tag = "plus-reuse",
                                trailing = {
                                    Text(stringResource(R.string.plus_reuse_hint), style = MaxType.Caption, color = c.ink3)
                                    RowChevron()
                                },
                            )
                            attach.deviceFiles?.let { open ->
                                PlusRow(MaxIcons.Folder, stringResource(R.string.device_browser_title), null, onClick = open, trailing = { RowChevron() })
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                    }
                    PlusView.Photos -> PlusPhotosPage(
                        access = attach.access,
                        recent = attach.recent,
                        selected = selected,
                        onToggle = attach.toggle,
                        onGrant = attach.grant,
                        onAlbum = attach.album,
                        onBack = { view = PlusView.Main },
                    )
                    PlusView.Skills -> PlusSkillsPage(
                        skills = skills,
                        onPick = onPickSkill,
                        onBack = { view = PlusView.Main },
                    )
                    PlusView.Tasks -> PlusReusePage(
                        tasks = tasks,
                        onPick = onPickTask,
                        onChecklists = onChecklists,
                        onWorkflows = onWorkflows,
                        onBack = { view = PlusView.Main },
                    )
                }
            }
        }
    }
}
}

/** Top handle: A short 36×5 horizontal line; dragging and clicking semantics are given by the popup shell of Material. */
@Composable
private fun PlusHandle() {
    Box(Modifier.fillMaxWidth().height(PlusHandleHeight), contentAlignment = Alignment.Center) {
        Box(Modifier.size(width = 36.dp, height = 5.dp).background(MaxTheme.colors.ink3.copy(alpha = 0.35f), CircleShape))
    }
}

/**
 * A line in the panel: icon block, title, a description, and an arrow or something else on the right.
 * [first] does not draw a dividing line when it is the first line of the card; the dividing line starts from the text.
 */
@Composable
private fun PlusRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    first: Boolean = false,
    onClick: () -> Unit,
    tag: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val c = MaxTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .then(if (first) Modifier else Modifier.drawBehind {
                val x = 50.dp.toPx()
                drawLine(c.hair, Offset(x, 0f), Offset(size.width, 0f), strokeWidth = 0.5.dp.toPx())
            })
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = c.ink2)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaxType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!subtitle.isNullOrEmpty()) {
                Text(subtitle, style = MaxType.Caption, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        trailing?.invoke(this)
    }
}

/** A line at the top of the secondary page: return, title, and links on the right. */
@Composable
private fun SheetHead(title: String, onBack: () -> Unit, trailing: (@Composable RowScope.() -> Unit)? = null) {
    val c = MaxTheme.colors
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 6.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack),
            contentAlignment = Alignment.Center,
        ) {
            DirectionalIcon(MaxIcons.Back, stringResource(R.string.back), Modifier.size(16.dp), tint = c.ink)
        }
        Text(title, Modifier.weight(1f), style = MaxType.Label, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing?.invoke(this)
    }
}

/** Small links on the secondary page ("All Photos" and "Change Range"). */
@Composable
private fun SheetLink(text: String, onClick: () -> Unit) {
    Text(
        text,
        Modifier.clip(MaxShapes.Tile).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 6.dp, vertical = 4.dp),
        style = MaxType.Hint, color = MaxTheme.colors.accent,
    )
}

/**
 * Recent photos in the first card: the latest four thumbnails, with a "More" at the end to enter the "Recent Photos" page.
 * Click to select or cancel, long press to see the big picture (the selected state remains unchanged); when [onPreview] is empty, use the built-in view page of App.
 */
@Composable
internal fun PlusRecentRow(
    recent: List<PendingAttachment>,
    selected: List<PendingAttachment>,
    onToggle: (PendingAttachment) -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
    onPreview: ((PendingAttachment) -> Unit)? = null,
) {
    val preview = onPreview ?: rememberPhotoPreview()
    Row(
        modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        recent.take(4).forEach { p ->
            Box(Modifier.weight(1f)) {
                RecentCell(p, AttachTray.order(selected, p.uri), onClick = { onToggle(p) }, onPreview = { preview(p) })
            }
        }
        MorePhotosTile(onMore)
    }
}

/** "More" at the end of recent photos: a gray brick the same size as the thumbnail, with an icon plus a line of text. If the words cannot fit, omit them and do not break lines. */
@Composable
private fun RowScope.MorePhotosTile(onClick: () -> Unit) {
    val c = MaxTheme.colors
    Box(
        Modifier.weight(1f).aspectRatio(1f).clip(MaxShapes.Tile).background(c.fill)
            .clickable(role = Role.Button, onClick = onClick).testTag("plus-more-photos"),
        contentAlignment = Alignment.Center,
    ) {
        // The icon is weighted but not full: Column Measure the text first. When the grid is short, the icon will be shrunk and the text will not be cropped.
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Icon(MaxIcons.Photos, null, Modifier.weight(1f, fill = false).size(22.dp), tint = c.ink2)
            Text(
                AttachCopy.MORE, Modifier.testTag("plus-more-photos-label"),
                style = MaxType.Caption, color = c.ink2, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Secondary page of the album: four columns of recent photos (click once to select, the serial number is in the upper right corner; click again to cancel; long press to see the enlarged picture, the selected status remains unchanged). [onGrant] is when photo permission is not given. */
@Composable
internal fun PlusPhotosPage(
    access: PhotoAccess,
    recent: List<PendingAttachment>?,
    selected: List<PendingAttachment>,
    onToggle: (PendingAttachment) -> Unit,
    onGrant: () -> Unit,
    onAlbum: () -> Unit,
    onBack: () -> Unit,
) {
    val c = MaxTheme.colors
    val preview = rememberPhotoPreview()
    Column(Modifier.fillMaxSize().padding(horizontal = PlusInset)) {
        SheetHead(
            title = if (access == PhotoAccess.Partial) AttachCopy.RECENT_PARTIAL else AttachCopy.RECENT,
            onBack = onBack,
            trailing = {
                if (access == PhotoAccess.Partial) SheetLink(AttachCopy.CHANGE, onGrant)
                SheetLink(AttachCopy.ALL, onAlbum)
            },
        )
        when {
            access == PhotoAccess.None -> Column(
                Modifier.fillMaxSize().padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
            ) {
                Text(AttachCopy.NEED_ACCESS, style = MaxType.Caption, color = c.ink2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                MaxButton(AttachCopy.GRANT, onGrant, kind = ButtonKind.Primary, size = ButtonSize.Medium)
                Text(AttachCopy.GRANT_HINT, style = MaxType.Hint, color = c.ink3, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            recent == null -> Box(Modifier.fillMaxSize())
            recent.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(AttachCopy.NO_PHOTOS, style = MaxType.Caption, color = c.ink3)
            }
            else -> LazyVerticalGrid(
                GridCells.Fixed(4),
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(top = 2.dp, bottom = 12.dp),
            ) {
                items(recent, key = { it.uri }) { p ->
                    RecentCell(p, AttachTray.order(selected, p.uri), onClick = { onToggle(p) }, onPreview = { preview(p) })
                }
            }
        }
    }
}

/** Second-level page of skills: Click one and write "Use this skill" into the input box to return to the dialog page. */
@Composable
private fun PlusSkillsPage(skills: List<PlusSkill>?, onPick: (PlusSkill) -> Unit, onBack: () -> Unit) {
    val c = MaxTheme.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = PlusInset)) {
        SheetHead(title = stringResource(R.string.memory_skills), onBack = onBack)
        when {
            skills == null -> Box(Modifier.fillMaxWidth())
            skills.isEmpty() -> Text(
                stringResource(R.string.plus_skills_empty),
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
                style = MaxType.Caption, color = c.ink3,
            )
            else -> MaxCard {
                skills.forEachIndexed { i, skill ->
                    PlusRow(MaxIcons.Book, skill.display, skill.description, first = i == 0, onClick = { onPick(skill) })
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Second-level page of "Commonly used": go to the saved list and process at the top, and the commonly used sayings below (click one to fill in the input box, it will not be automatically sent). */
@Composable
private fun PlusReusePage(
    tasks: List<RecommendedTask>,
    onPick: (RecommendedTask) -> Unit,
    onChecklists: () -> Unit,
    onWorkflows: () -> Unit,
    onBack: () -> Unit,
) {
    val c = MaxTheme.colors
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = PlusInset)) {
        SheetHead(title = stringResource(R.string.plus_reuse), onBack = onBack)
        MaxCard {
            PlusRow(MaxIcons.ListChecks, stringResource(R.string.checklists_title), null, first = true, onClick = onChecklists, trailing = { RowChevron() })
            PlusRow(MaxIcons.Route, stringResource(R.string.workflows_title), null, onClick = onWorkflows, trailing = { RowChevron() })
        }
        Spacer(Modifier.height(16.dp))
        PlusLabel(stringResource(R.string.plus_reuse_phrases))
        if (tasks.isEmpty()) {
            Text(
                stringResource(R.string.recommendations_empty),
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaxType.Caption, color = c.ink3,
            )
        } else {
            MaxCard {
                tasks.forEachIndexed { i, task ->
                    PlusRow(MaxIcons.Star, task.title, task.prompt, first = i == 0, onClick = { onPick(task) })
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PlusLabel(text: String) {
    Text(text, Modifier.padding(start = 16.dp, bottom = 6.dp), style = MaxType.Caption, color = MaxTheme.colors.ink3)
}

/** The buttons in the first row: icons and a line of words below, the whole block can be clicked. */
@Composable
private fun RowScope.QuickButton(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    val c = MaxTheme.colors
    Column(
        Modifier.weight(1f).clip(MaxShapes.Tile).clickable(role = Role.Button, onClick = onClick).padding(vertical = 10.dp).testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(icon, null, Modifier.size(26.dp), tint = c.ink)
        Text(label, style = MaxType.Caption, color = c.ink2, maxLines = 1)
    }
}

/** Received personal skills; disabled ones are not listed (it is no longer used), and the display name and description are SKILL.md header. */
private fun loadSkills(context: Context): List<PlusSkill> {
    val files = (context.applicationContext as? MaxApp)?.memory?.skills() ?: return emptyList()
    return files.list()
        .filter { it.status != SkillStatus.suspended }
        .map { s ->
            val meta = FrontMatter.parse(s.markdown).first
            PlusSkill(
                name = s.name,
                display = (meta["display"] as? String)?.takeIf { it.isNotBlank() } ?: s.name,
                description = (meta["description"] as? String).orEmpty(),
            )
        }
}
