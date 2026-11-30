package com.hmx.assistant.browser.ui

import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.hmx.assistant.ui.components.MaxTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hmx.assistant.browser.CustomSearchEngine
import com.hmx.assistant.browser.FavoriteSite
import com.hmx.assistant.browser.PageBookmark
import com.hmx.assistant.browser.RecentItem
import com.hmx.assistant.browser.SearchEngine
import com.hmx.assistant.browser.SearchEngineSpec
import com.hmx.assistant.browser.SiteFace
import com.hmx.assistant.browser.StartPageModel
import com.hmx.assistant.browser.Suggestion
import com.hmx.assistant.core.cap.web.WebUrlPolicy
import com.hmx.assistant.ui.components.BarIconButton
import com.hmx.assistant.ui.components.GroupCard
import com.hmx.assistant.ui.components.Hairline
import com.hmx.assistant.ui.components.MaxDialog
import com.hmx.assistant.ui.components.RadioRow
import com.hmx.assistant.ui.components.TopBar
import com.hmx.assistant.ui.components.cardSurface
import com.hmx.assistant.ui.components.keepsKeyboard
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxSpace
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import com.hmx.assistant.ui.theme.MaxRadius
import com.hmx.assistant.settings.ui.models.Page

val BROWSER_SEARCH_HINT: String get() = tr(R.string.browser_search_hint)
val BROWSER_LOGIN_LEGEND: String get() = tr(R.string.browser_login_legend)
val BROWSER_ADD_HINT: String get() = tr(R.string.browser_add_hint)
private const val COLUMNS = 4

/** There are at most a few bookmarks listed on the start page, and more are listed in "All". */
private const val MAX_BOOKMARKS = 5

/**
 * The start page of the browser: the top bar is return, download, more and "browser"; a large search box (use [engine] to search, click on the line of small words below to switch engines and add your own engine),
 * When typing, the following is the association (first search for this sentence or open this URL, and then search for the matching one in recent openings);
 * There are four "frequently used websites" in a row (icon, name, registered one with a small green dot, and the last box "+"), "Organize" or long press to organize (the icon shakes slightly, × to remove, "Finish" to exit);
 * "Bookmark" the recently added items, "All" to open the bookmark page;
 * "Recently Opened" the last 10 items (the right side is the time, and "All" on the right side of the title opens the complete history). Press Return during sorting and input to exit them first.
 */
@Composable
fun BrowserStart(
    sites: List<FavoriteSite>,
    recent: List<RecentItem>,
    face: (String) -> SiteFace,
    onBack: () -> Unit,
    onSubmit: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenSite: (FavoriteSite) -> Unit,
    onRemoveSite: (FavoriteSite) -> Unit,
    onAddHint: () -> Unit,
    onClearRecent: () -> Unit = {},
    bookmarks: List<PageBookmark> = emptyList(),
    onOpenBookmark: (PageBookmark) -> Unit = {},
    onShowBookmarks: () -> Unit = {},
    onDownloads: () -> Unit = {},
    tabsCount: Int = 0,
    onMenu: () -> Unit = {},
    onHistory: () -> Unit = {},
    engine: SearchEngineSpec = SearchEngine.Bing,
    custom: List<CustomSearchEngine> = emptyList(),
    onPickEngine: (SearchEngineSpec) -> Unit = {},
    onAddEngine: (CustomSearchEngine) -> Unit = {},
    onRemoveEngine: (CustomSearchEngine) -> Unit = {},
    now: Long = System.currentTimeMillis(),
) {
    val c = MaxTheme.colors
    var query by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable { mutableStateOf(false) }
    var pickingEngine by rememberSaveable { mutableStateOf(false) }
    var addingEngine by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = editing || query.isNotEmpty()) {
        if (editing) editing = false else query = ""
    }
    Column(Modifier.fillMaxSize()) {
        if (editing) {
            TopBar(tr(R.string.browser_edit_favorites), right = {
                Text(
                    tr(R.string.done), Modifier.clip(MaxShapes.Pill).clickable(role = Role.Button) { editing = false }.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaxType.BodyStrong, color = c.accent,
                )
            })
        } else {
            TopBar(tr(R.string.drawer_browser), MaxIcons.Back, onBack, tr(R.string.back), right = {
                BarIconButton(MaxIcons.Download, tr(R.string.browser_downloads), onDownloads)
                BarIconButton(MaxIcons.More, tr(R.string.more), onMenu, badge = tabsCount > 0)
            })
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = MaxSpace.Page),
        ) {
            if (editing) {
                SectionHeader(tr(R.string.browser_tap_x))
                SiteGrid(sites, face, editing = true, onOpen = {}, onRemove = onRemoveSite, onEdit = {}, onAdd = null)
                Legend(tr(R.string.browser_long_press), dot = false)
            } else {
                Spacer(Modifier.height(MaxSpace.S20))
                BigSearchField(query, { query = it }, onGo = {
                    if (query.isNotBlank()) {
                        val q = query
                        query = ""
                        onSubmit(q)
                    }
                })
                if (query.isBlank()) {
                    EngineNote(engine) { pickingEngine = true }
                    SectionHeader(tr(R.string.browser_favorites), if (sites.isEmpty()) null else tr(R.string.browser_edit)) { editing = true }
                    SiteGrid(sites, face, editing = false, onOpen = onOpenSite, onRemove = {}, onEdit = { editing = true }, onAdd = onAddHint)
                    if (sites.any { it.loggedIn }) Legend(BROWSER_LOGIN_LEGEND, dot = true)
                    SectionHeader(tr(R.string.browser_bookmarks), if (bookmarks.isEmpty()) null else tr(R.string.browser_all), onShowBookmarks)
                    BookmarkCard(bookmarks, face, onOpenBookmark)
                    SectionHeader(tr(R.string.browser_recent_source), if (recent.isEmpty()) null else tr(R.string.browser_all), onHistory)
                    RecentCard(recent, face, now, onOpenUrl)
                } else {
                    val suggestions = remember(query, recent, engine) { StartPageModel.suggestions(query, recent, engine) }
                    SuggestionCard(suggestions, face) { s ->
                        query = ""
                        onOpenUrl(s.url)
                    }
                    Caption(tr(R.string.browser_typing_note, engine.displayName))
                }
            }
            Spacer(Modifier.height(MaxSpace.S24))
        }
        if (pickingEngine) {
            EnginePicker(
                engine, custom,
                onPick = { pickingEngine = false; onPickEngine(it) },
                onAdd = { pickingEngine = false; addingEngine = true },
                onRemove = onRemoveEngine,
                onDismiss = { pickingEngine = false },
            )
        }
        if (addingEngine) {
            CustomEngineDialog(
                onSave = { addingEngine = false; onAddEngine(it) },
                onDismiss = { addingEngine = false },
            )
        }
    }
}

/** Large search box: 52-meter-high white capsule with a circle of accent color when focused; "Go" on the keyboard. */
@Composable
private fun BigSearchField(value: String, onChange: (String) -> Unit, onGo: () -> Unit) {
    val c = MaxTheme.colors
    var focused by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().height(52.dp).keepsKeyboard().cardSurface(c, MaxShapes.Pill)
            .then(if (focused) Modifier.border(1.5.dp, c.accent, MaxShapes.Pill) else Modifier)
            .padding(start = 18.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(MaxIcons.Search, null, Modifier.size(20.dp), tint = c.ink3)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(BROWSER_SEARCH_HINT, style = BigText, color = c.ink3, maxLines = 1)
            BasicTextField(
                value, onChange,
                Modifier.fillMaxWidth().testTag("browser-search").onFocusChanged { focused = it.isFocused },
                singleLine = true,
                textStyle = BigText.copy(color = c.ink, textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onGo = { onGo() }),
            )
        }
        if (value.isNotEmpty()) {
            Box(
                Modifier.size(36.dp).clip(CircleShape).clickable(onClickLabel = tr(R.string.browser_clear_input), role = Role.Button) { onChange("") },
                contentAlignment = Alignment.Center,
            ) { Icon(MaxIcons.Close, tr(R.string.browser_clear_input), Modifier.size(16.dp), tint = c.ink3) }
        }
    }
}

private val BigText = MaxType.Body

@Composable
private fun Caption(text: String) {
    Text(
        text, Modifier.fillMaxWidth().padding(top = 8.dp), style = MaxType.Hint, color = MaxTheme.colors.ink3, textAlign = TextAlign.Center,
    )
}

/** A line of small words under the search box reads "Search with Bing": Click to change the search engine. */
@Composable
private fun EngineNote(engine: SearchEngineSpec, onClick: () -> Unit) {
    val c = MaxTheme.colors
    Text(
        tr(R.string.browser_engine_note, engine.displayName),
        Modifier.fillMaxWidth().clip(MaxShapes.Pill)
            .clickable(role = Role.Button, onClickLabel = tr(R.string.browser_engine_choose), onClick = onClick)
            .padding(top = 8.dp, bottom = 2.dp).testTag("browser-engine"),
        style = MaxType.Hint, color = c.ink3, textAlign = TextAlign.Center,
    )
}

/** Pop-up window for changing search engines: Built-in and customized options are arranged in a row, and they will be closed when selected; you can add another one below, and the customized ones can be deleted. */
@Composable
private fun EnginePicker(
    engine: SearchEngineSpec,
    custom: List<CustomSearchEngine>,
    onPick: (SearchEngineSpec) -> Unit,
    onAdd: () -> Unit,
    onRemove: (CustomSearchEngine) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = MaxTheme.colors
    val engines: List<SearchEngineSpec> = SearchEngine.entries + custom
    MaxDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.browser_engine_choose)) },
        text = {
            Column(Modifier.testTag("browser-engine-picker")) {
                engines.forEachIndexed { i, e ->
                    RadioRow(
                        e.displayName, selected = e.id == engine.id, onClick = { onPick(e) }, first = i == 0,
                        trailing = {
                            if (e is CustomSearchEngine) {
                                val remove = tr(R.string.browser_engine_custom_remove, e.displayName)
                                Box(
                                    Modifier.size(36.dp).clip(CircleShape)
                                        .clickable(role = Role.Button, onClickLabel = remove) { onRemove(e) }
                                        .testTag("browser-engine-remove"),
                                    contentAlignment = Alignment.Center,
                                ) { Icon(MaxIcons.Close, remove, Modifier.size(16.dp), tint = c.ink3) }
                            }
                        },
                    )
                }
                TextButton(onClick = onAdd, modifier = Modifier.testTag("browser-engine-add")) {
                    Text(tr(R.string.browser_engine_custom_add))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.done)) } },
    )
}

/** Add a custom search engine: name and a URL template using %s to represent the search term; if it is illegal, it will prompt and will not be closed. */
@Composable
private fun CustomEngineDialog(onSave: (CustomSearchEngine) -> Unit, onDismiss: () -> Unit) {
    val c = MaxTheme.colors
    var name by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }
    var invalid by rememberSaveable { mutableStateOf(false) }
    MaxDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.browser_engine_custom_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MaxTextField(
                    name, { name = it; invalid = false }, Modifier.fillMaxWidth().testTag("browser-engine-name"),
                    singleLine = true, placeholder = { Text(tr(R.string.browser_engine_custom_name)) },
                )
                MaxTextField(
                    url, { url = it; invalid = false }, Modifier.fillMaxWidth().testTag("browser-engine-url"),
                    singleLine = true, placeholder = { Text(tr(R.string.browser_engine_custom_url)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                )
                Text(tr(R.string.browser_engine_custom_hint), style = MaxType.Hint, color = c.ink3)
                if (invalid) Text(tr(R.string.browser_engine_custom_invalid), style = MaxType.Hint, color = c.warn)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val engine = CustomSearchEngine.create(name, url)
                    if (engine == null) invalid = true else onSave(engine)
                },
                modifier = Modifier.testTag("browser-engine-save"),
            ) { Text(tr(R.string.add)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr(R.string.cancel)) } },
    )
}

/** The group title can have a small link on the right ([action]). */
@Composable
private fun SectionHeader(title: String, action: String? = null, onAction: () -> Unit = {}) {
    val c = MaxTheme.colors
    Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaxType.Label, color = c.ink3)
        if (action != null) {
            Text(
                action, Modifier.clip(MaxShapes.Pill).clickable(role = Role.Button, onClick = onAction).padding(horizontal = 6.dp, vertical = 2.dp),
                style = MaxType.Label, color = c.accent,
            )
        }
    }
}

@Composable
private fun Legend(text: String, dot: Boolean) {
    val c = MaxTheme.colors
    Row(Modifier.fillMaxWidth().padding(top = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (dot) Box(Modifier.size(9.dp).background(c.ok, CircleShape))
        Text(text, style = MaxType.Hint, color = c.ink3)
    }
}

/** Commonly used websites have four cells in a row; when [onAdd] is not null, the last cell is "+". */
@Composable
private fun SiteGrid(
    sites: List<FavoriteSite>,
    face: (String) -> SiteFace,
    editing: Boolean,
    onOpen: (FavoriteSite) -> Unit,
    onRemove: (FavoriteSite) -> Unit,
    onEdit: () -> Unit,
    onAdd: (() -> Unit)?,
) {
    val cells: List<FavoriteSite?> = sites + if (onAdd != null) listOf(null) else emptyList()
    Column(Modifier.fillMaxWidth().testTag("browser-sites"), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        cells.chunked(COLUMNS).forEachIndexed { row, chunk ->
            Row(Modifier.fillMaxWidth()) {
                chunk.forEachIndexed { col, site ->
                    Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                        if (site == null) AddCell(onAdd!!)
                        else SiteCell(site, face(site.host), editing, (row * COLUMNS + col) % 2 == 0, { onOpen(site) }, { onRemove(site) }, onEdit)
                    }
                }
                repeat(COLUMNS - chunk.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SiteCell(
    site: FavoriteSite,
    face: SiteFace,
    editing: Boolean,
    even: Boolean,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    onEdit: () -> Unit,
) {
    val c = MaxTheme.colors
    val reduce = MaxTheme.reduceMotion
    val angle = if (editing && !reduce) {
        rememberInfiniteTransition(label = "wiggle").animateFloat(
            -WIGGLE_DEG, WIGGLE_DEG, infiniteRepeatable(tween(WIGGLE_MS), RepeatMode.Reverse), label = "wiggle-angle",
        ).value
    } else 0f
    Column(
        Modifier.graphicsLayer { rotationZ = if (even) angle else -angle }
            .clip(MaxShapes.Chip)
            .combinedClickable(
                onClickLabel = if (editing) null else tr(R.string.browser_open_site, face.name),
                onLongClickLabel = if (editing) null else tr(R.string.browser_edit_favorites),
                onClick = { if (!editing) onOpen() },
                onLongClick = { if (!editing) onEdit() },
            )
            .padding(horizontal = 2.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box {
            SiteTile(face, 54.dp, TileShape, InitialLarge)
            if (site.loggedIn) {
                Box(
                    Modifier.align(Alignment.BottomEnd).offset(3.dp, 3.dp).size(15.dp)
                        .background(c.bg, CircleShape).padding(2.5.dp).background(c.ok, CircleShape).testTag("browser-site-logged-in"),
                )
            }
            if (editing) {
                Box(
                    Modifier.align(Alignment.TopStart).offset((-6).dp, (-6).dp).size(22.dp).clip(CircleShape)
                        .background(c.ink2).clickable(onClickLabel = tr(R.string.browser_remove_site, face.name), role = Role.Button, onClick = onRemove)
                        .testTag("browser-site-remove"),
                    contentAlignment = Alignment.Center,
                ) { Icon(MaxIcons.Close, tr(R.string.browser_remove_site, face.name), Modifier.size(11.dp), tint = c.bg) }
            }
        }
        Text(face.name, style = MaxType.Hint, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

@Composable
private fun AddCell(onAdd: () -> Unit) {
    val c = MaxTheme.colors
    Column(
        Modifier.clip(MaxShapes.Chip).clickable(onClickLabel = tr(R.string.browser_add_favorite), role = Role.Button, onClick = onAdd)
            .padding(horizontal = 2.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(54.dp).cardSurface(c, TileShape), contentAlignment = Alignment.Center) {
            Icon(MaxIcons.Plus, null, Modifier.size(24.dp), tint = c.ink3)
        }
        Text(tr(R.string.add), style = MaxType.Hint, color = c.ink2, maxLines = 1)
    }
}

@Composable
private fun RecentCard(recent: List<RecentItem>, face: (String) -> SiteFace, now: Long, onOpen: (String) -> Unit) {
    val c = MaxTheme.colors
    GroupCard {
        if (recent.isEmpty()) {
            Text(tr(R.string.browser_no_recent), Modifier.fillMaxWidth().padding(16.dp), style = MaxType.Body, color = c.ink3)
        }
        recent.forEachIndexed { i, r ->
            if (i > 0) Hairline(start = 56.dp)
            SmallRow(
                r.title, r.subtitle, onClick = { onOpen(r.url) },
                lead = { if (r.search || r.host == null) SearchMini() else SiteTile(face(r.host), 28.dp, MiniShape, InitialSmall) },
                trailing = { Text(StartPageModel.relativeTime(r.openedAtMs, now), style = MaxType.Hint, color = c.ink3, maxLines = 1) },
            )
        }
    }
}

/** Bookmarks on the start page: At most [MAX_BOOKMARKS] recently added; if there are none, please explain how to add them. */
@Composable
private fun BookmarkCard(bookmarks: List<PageBookmark>, face: (String) -> SiteFace, onOpen: (PageBookmark) -> Unit) {
    val c = MaxTheme.colors
    GroupCard {
        if (bookmarks.isEmpty()) {
            Text(tr(R.string.browser_bookmark_empty), Modifier.fillMaxWidth().padding(16.dp), style = MaxType.Body, color = c.ink3)
        }
        bookmarks.take(MAX_BOOKMARKS).forEachIndexed { i, b ->
            if (i > 0) Hairline(start = 56.dp)
            val host = WebUrlPolicy.host(b.url)
            val site = host?.let { face(it).name } ?: b.url
            SmallRow(
                b.title.ifBlank { site }, host ?: b.url, onClick = { onOpen(b) },
                lead = { if (host != null) SiteTile(face(host), 28.dp, MiniShape, InitialSmall) else SearchMini(MaxIcons.Bookmark) },
            )
        }
    }
}

@Composable
private fun SuggestionCard(list: List<Suggestion>, face: (String) -> SiteFace, onPick: (Suggestion) -> Unit) {
    if (list.isEmpty()) return
    GroupCard(Modifier.padding(top = 8.dp).testTag("browser-suggestions")) {
        list.forEachIndexed { i, s ->
            if (i > 0) Hairline(start = 56.dp)
            SmallRow(
                s.title, s.subtitle, onClick = { onPick(s) },
                lead = {
                    when {
                        s.search -> SearchMini()
                        s.host != null -> SiteTile(face(s.host), 28.dp, MiniShape, InitialSmall)
                        else -> SearchMini(MaxIcons.Globe)
                    }
                },
            )
        }
    }
}

/** A row on the start page: 28 small icons on the left, title (one row) and small words, and time on the right. */
@Composable
internal fun SmallRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    lead: @Composable () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    val c = MaxTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        lead()
        Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
            Text(title, style = MaxType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(subtitle, Modifier.padding(top = 2.dp), style = MaxType.Caption, color = c.ink3, maxLines = 1)
        }
        trailing()
    }
}

@Composable
private fun SearchMini(icon: ImageVector = MaxIcons.Search) {
    val c = MaxTheme.colors
    Box(Modifier.size(28.dp).background(c.neutralSoft, MiniShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(16.dp), tint = c.ink2)
    }
}

private val TileShape = MaxShapes.Card
private val InitialLarge = MaxType.Title.copy(fontWeight = FontWeight.Bold)
private const val WIGGLE_DEG = 1.5f
private const val WIGGLE_MS = 250
