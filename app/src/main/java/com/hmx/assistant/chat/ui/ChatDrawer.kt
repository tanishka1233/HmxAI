package com.hmx.assistant.chat.ui


import com.hmx.assistant.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.background
import com.hmx.assistant.chat.DeleteBatch
import com.hmx.assistant.chat.Project
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape

import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hmx.assistant.chat.ConversationSearch
import com.hmx.assistant.core.agent.AssistantMode
import com.hmx.assistant.settings.Prerequisites
import androidx.compose.ui.geometry.Rect
import com.hmx.assistant.ui.components.MaxLogo
import com.hmx.assistant.ui.components.lazyListScrollbar
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import com.hmx.assistant.ui.theme.WordmarkWeight

/**
 * Sidebar: slides out from the starting side along with the chat card. The top is the logo and status; the navigation entrance; the middle is the ongoing (the right side of the section title enters the "Backstage Screen" page) and recent conversations; the bottom is settings and about side by side.
 * The drawer tube is opened and closed by the outside. Only the content is placed here, and what is clicked is handed over to the callback.
 */
@Composable
fun ChatDrawer(
    check: Prerequisites.Check,
    sections: DrawerSections,
    /** The words in the search box; when it is not empty, the sidebar enters the search results, and the entrance area gives way to the results. */
    query: String = "",
    onQueryChange: (String) -> Unit = {},
    /** The results of the current query; [DrawerSearch.searching] is true when the search has not been completed. */
    search: DrawerSearch? = null,
    /** The search box is only displayed when there is a conversation to search for. */
    canSearch: Boolean = false,
    /** Archive filtering of search results: All / View only unarchived / View only archived. */
    searchFilter: SearchArchiveFilter = SearchArchiveFilter.All,
    onSearchFilterChange: (SearchArchiveFilter) -> Unit = {},
    onNew: () -> Unit,
    onPersonal: () -> Unit = {},
    onPlans: () -> Unit = {},
    onMemory: () -> Unit = {},
    onBrowser: () -> Unit = {},
    onTeach: () -> Unit = {},
    onCalls: () -> Unit = {},
    /** Current conversation's primary mode; exactly two controls are shown above search and history. */
    mode: AssistantMode = AssistantMode.Chat,
    onMode: (AssistantMode) -> Unit = {},
    onScreens: () -> Unit = {},
    onSettings: () -> Unit,
    onOpen: (DrawerConversation) -> Unit,
    onAbout: () -> Unit = {},
    /** There is a new version: "About MAX" with a little red dot. */
    aboutDot: Boolean = false,
    /** Long press a saved conversation: the operation menu will pop up in its place (pin to top, rename, delete); the position and size of that line in the window will be displayed. */
    onActions: (DrawerConversation, Rect) -> Unit = { _, _ -> },
    /** Multi-select mode: A check box appears on the left side of each row. Click a row to check it; the bottom is changed to "N selected / select all / delete". */
    selecting: Boolean = false,
    selected: Set<String> = emptySet(),
    onExitSelect: () -> Unit = {},
    onToggleSelect: (DrawerConversation) -> Unit = {},
    onSelectAll: () -> Unit = {},
    onDeleteSelected: () -> Unit = {},
    /** "Unarchive" after multiple selections in the archive view; not available in the normal sidebar. */
    onUnarchiveSelected: () -> Unit = {},
    /** "Archive" after multiple selections in the normal sidebar; not available in the archive view. */
    onArchiveSelected: () -> Unit = {},
    /** The progress and results of batch deletion are displayed at the bottom, and will be cleared outside after a few seconds after deletion. */
    deleteBatch: DeleteBatch? = null,
    /** The results of batch archiving are displayed at the bottom and will be cleared outside after a few seconds. */
    archiveBatch: ArchiveBatch? = null,
    /** The one that was just archived; "Undo" is displayed at the bottom, and it will be cleared from the outside in a few seconds. */
    archiveUndo: ArchiveUndo? = null,
    onUndoArchive: () -> Unit = {},
    /** Conversations listed in archive view; in reverse order of archive date. */
    archived: List<DrawerConversation> = emptyList(),
    /** Looking at the archive view: the list is replaced by the archive dialog, and the search box and navigation portal are hidden. */
    archivedView: Boolean = false,
    onOpenArchive: () -> Unit = {},
    onExitArchive: () -> Unit = {},
    showProjectsSection: Boolean = false,
    collapsedProjects: Set<String> = emptySet(),
    onToggleProject: (String) -> Unit = {},
    onNewProject: () -> Unit = {},
    onNewInProject: (String) -> Unit = {},
    onProjectActions: (Project, Rect) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    containerColor: Color = MaxTheme.colors.bg,
    permanent: Boolean = false,
    onShowScreen: (() -> Unit)? = null,
) {
    val c = MaxTheme.colors
    // What can be checked are the conversations that are listed in the sidebar at the moment and have been saved (the current draft that has not been saved has no number and cannot be deleted); the archive view is the archived ones.
    val selectableIds = remember(sections, archived, archivedView) {
        drawerSelectableIds(sections, archived, archivedView)
    }
    val selectedCount = selected.count { it in selectableIds }
    val allSelected = selectableIds.isNotEmpty() && selectedCount == selectableIds.size
    // When searching, close several entrances and give height to the results; clear them and return them as they are. The search box is above the entrance and the location does not jump.
    val searchActive = canSearch && !selecting && !archivedView && query.isNotBlank()
    Column(
        modifier.fillMaxHeight().then(if (permanent) Modifier else Modifier.widthIn(max = DrawerWidth)).fillMaxWidth()
            .background(containerColor)
            .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.navigationBars))
            .testTag("drawer"),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 14.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MaxLogo(32.dp, corner = 9.dp)
            Text("MAX", Modifier.weight(1f), style = MaxType.Title.copy(fontWeight = WordmarkWeight), color = c.ink)
            // New conversations are placed to the right of the title; they are hidden during search, multiple selection, and archiving.
            if (!searchActive && !selecting && !archivedView) NewConversationButton(onNew)
            // Multi-select from the long press menu; after entering, change it to "Cancel", and the return key can also exit.
            if (selecting) HeaderAction(stringResource(R.string.cancel), "drawer-select-cancel", c.ink2, onExitSelect)
        }
        if (!selecting && !archivedView) {
            DrawerModes(mode, onMode, Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
        }
        if (!searchActive && !selecting && !archivedView) {
            // The three main capabilities are always at the top; the rest are in the settings
            DrawerShortcuts(onBrowser, onTeach, onCalls, Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            if (permanent) onShowScreen?.let {
                Column(Modifier.padding(horizontal = 12.dp)) { NavEntry(MaxIcons.Screens, stringResource(R.string.screens_preview), onClick = it) }
            }
        }
        if (canSearch && !selecting && !archivedView) {
            DrawerSearchField(query, onQueryChange, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp))
        }
        // When searching, filter by archive status below the search box; there is no search in the archive view, and naturally there is no such line.
        if (searchActive) SearchArchiveFilterRow(searchFilter, onSearchFilterChange)
        // When the sidebar is closed, only the last item is left in the list; when the sidebar is opened, the dialogue is inserted in front of it, and the list will stop at the bottom according to the original item. If the top item changes, return to the top
        val list = rememberLazyListState()
        val first = when {
            archivedView -> "h-archive"
            searchActive -> "h-search"
            sections.running.isNotEmpty() -> "h-running"
            showProjectsSection -> "h-projects"
            sections.pinned.isNotEmpty() -> "h-pinned"
            sections.recent.isNotEmpty() -> "h-recent"
            else -> "end"
        }
        LaunchedEffect(first) { list.requestScrollToItem(0) }
        val terms = remember(query) { ConversationSearch.termsOf(query) }
        // Archive view is grouped by this week/month/earlier; grouping also follows the list
        val archiveGrouping = remember(archived) { archiveGroups(archived, System.currentTimeMillis()) }
        LazyColumn(Modifier.fillMaxWidth().weight(1f).lazyListScrollbar(list), state = list) {
            if (searchActive) {
                item("h-search") { SectionLabel(stringResource(R.string.drawer_search_results)) }
                // It keeps prompting while scanning the text; it also prompts when the title hits are already listed, indicating that the results will be completed.
                if (search?.searching != false) item("searching") { SearchHint(stringResource(R.string.drawer_searching)) }
                items(search?.hits.orEmpty(), key = { "s-${it.id}" }) {
                    // When "See only archived", each line is archived and does not need to be marked; for other filters, use the small archive icon to mark the closed conversations.
                    ConversationEntry(it, onOpen, onActions, terms, showArchivedMark = searchFilter != SearchArchiveFilter.Archived, showProjectMark = true)
                }
                if (search != null && !search.searching && search.hits.isEmpty()) {
                    item("search-empty") { SearchEmpty(query) }
                }
                if (search?.truncated == true) {
                    item("search-more") { SearchHint(stringResource(R.string.drawer_search_truncated, ConversationSearch.MAX_HITS)) }
                }
            } else if (archivedView) {
                item("h-archive") { ArchiveHeader(archived.size, onExitArchive) }
                if (archived.isEmpty()) item("archive-empty") { ArchiveEmpty() }
                archiveGrouping.forEach { group ->
                    item("h-archive-${group.period.name}") { SectionLabel(archivePeriodLabel(group.period)) }
                    items(group.rows, key = { "a-${it.id}" }) {
                        ConversationEntry(
                            it, onOpen, onActions, showArchivedMark = false, showProjectMark = true,
                            selecting = selecting, selected = it.id in selected, onToggleSelect = onToggleSelect,
                        )
                    }
                }
            } else {
                if (sections.running.isNotEmpty()) {
                    // Go to the "Backstage Screen" page on the right side of the "In Progress" section: see which App and real-time screen are being used for each running task
                    item("h-running") { RunningLabel(onScreens) }
                    items(sections.running, key = { "r-${it.id}" }) {
                        ConversationEntry(it, onOpen, onActions, selecting = selecting, selected = it.id in selected, onToggleSelect = onToggleSelect, showProjectMark = true)
                    }
                }
                if (showProjectsSection) {
                    item("h-projects") { ProjectsHeader(onNewProject = onNewProject) }
                    sections.projects.forEach { group ->
                        val collapsed = group.project.id in collapsedProjects
                        item("proj-h-${group.project.id}") {
                            ProjectGroupHeader(
                                project = group.project,
                                count = group.rows.size,
                                collapsed = collapsed,
                                onToggle = { onToggleProject(group.project.id) },
                                onNewChat = { onNewInProject(group.project.id) },
                                onActions = { bounds -> onProjectActions(group.project, bounds) },
                            )
                        }
                        if (!collapsed) {
                            if (group.rows.isEmpty()) {
                                item("proj-empty-${group.project.id}") {
                                    Text(
                                        stringResource(R.string.drawer_project_empty),
                                        Modifier.padding(start = 36.dp, end = 20.dp, top = 2.dp, bottom = 6.dp),
                                        style = MaxType.Hint, color = c.ink3,
                                    )
                                }
                            } else {
                                items(group.rows, key = { "proj-${group.project.id}-${it.id}" }) {
                                    ConversationEntry(
                                        it, onOpen, onActions, selecting = selecting, selected = it.id in selected,
                                        onToggleSelect = onToggleSelect,
                                    )
                                }
                            }
                        }
                    }
                }
                if (sections.pinned.isNotEmpty()) {
                    item("h-pinned") { SectionLabel(stringResource(R.string.drawer_pinned)) }
                    items(sections.pinned, key = { "p-${it.id}" }) {
                        ConversationEntry(
                            it, onOpen, onActions, selecting = selecting, selected = it.id in selected,
                            onToggleSelect = onToggleSelect,
                        )
                    }
                }
                if (sections.recent.isNotEmpty()) {
                    item("h-recent") { SectionLabel(stringResource(R.string.drawer_recent)) }
                    items(sections.recent, key = { "c-${it.id}" }) {
                        ConversationEntry(
                            it, onOpen, onActions, selecting = selecting, selected = it.id in selected,
                            onToggleSelect = onToggleSelect,
                        )
                    }
                }
            }
            if (!searchActive && !selecting && !archivedView && archived.isNotEmpty()) {
                item("archive-entry") { ArchiveEntry(archived.size, onOpenArchive) }
            }
            item("end") { Box(Modifier.height(12.dp)) }
        }
        // The progress/results of batch deletion stay at the bottom for a few seconds
        deleteBatch?.let { DeleteStatusBar(it) }
        archiveBatch?.let { ArchiveStatusBar(it) }
        if (!selecting) archiveUndo?.let { ArchiveUndoBar(it, onUndoArchive) }
        if (selecting) {
            SelectBar(selectedCount, allSelected, onSelectAll, archivedView, onArchiveSelected, onUnarchiveSelected, onDeleteSelected)
        } else {
            // The settings are fixed at the bottom left of the sidebar; when there is a new version, "Update" will appear on the right with a red dot. Click it to enter "About MAX"
            Row(
                Modifier.fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp).testTag("drawer-footer"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsEntry(onSettings)
                // Right: When there is a new version, it is "updated", otherwise it is the current status.
                if (aboutDot) NavEntry(MaxIcons.Refresh, stringResource(R.string.drawer_update), Modifier, dot = true, onClick = onAbout)
                else {
                    val (state, ok) = readiness(check)
                    Row(
                        Modifier.height(46.dp).padding(horizontal = 12.dp).testTag("drawer-status"),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(Modifier.size(6.dp).background(if (ok) c.ok else c.warnSolid, CircleShape))
                        Text(state, style = MaxType.Hint, color = if (ok) c.ink3 else c.warn)
                    }
                }
            }
        }
    }
}
