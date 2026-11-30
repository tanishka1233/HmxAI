package com.hmx.assistant.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hmx.assistant.R
import androidx.compose.ui.semantics.Role
import com.hmx.assistant.ui.components.SegmentedControl
import com.hmx.assistant.ui.components.keepsKeyboard
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType

/** When searching, filter by archive status: [All] all (archived ones are marked), [Active] only see unarchived, [Archived] only see archived. */
enum class SearchArchiveFilter { All, Active, Archived }

/** Sidebar search results: The title and hit fragment have been changed to the way the row is to be displayed; [searching] is true when the search is not completed. */
data class DrawerSearch(
    val hits: List<DrawerConversation>,
    val searching: Boolean,
    val truncated: Boolean = false,
)

/** The search box at the top of the sidebar: a 38-meter-high shallow rounded bar with a circle of accent color when focused; on the keyboard is "Search". */
@Composable
internal fun DrawerSearchField(query: String, onQueryChange: (String) -> Unit, modifier: Modifier = Modifier) {
    val c = MaxTheme.colors
    val clear = stringResource(R.string.drawer_search_clear)
    val focus = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    Row(
        modifier
            .height(38.dp)
            .keepsKeyboard()
            .clip(NavShape)
            // Only outline without coloring to distinguish it from the light gray entrance card above
            .border(1.dp, if (focused) c.accent else c.hair, NavShape)
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(MaxIcons.Search, null, Modifier.size(16.dp), tint = c.ink3)
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(stringResource(R.string.drawer_search_hint), style = SearchText, color = c.ink3, maxLines = 1)
            }
            BasicTextField(
                query, onQueryChange,
                Modifier.fillMaxWidth().testTag("drawer-search")
                    .onFocusChanged { focused = it.isFocused },
                singleLine = true,
                textStyle = SearchText.copy(color = c.ink),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            )
        }
        if (query.isNotEmpty()) {
            Box(
                Modifier.size(30.dp).clip(CircleShape)
                    .clickable(role = Role.Button, onClickLabel = clear) { onQueryChange("") }
                    .testTag("drawer-search-clear"),
                contentAlignment = Alignment.Center,
            ) { Icon(MaxIcons.Close, clear, Modifier.size(14.dp), tint = c.ink3) }
        }
    }
}

/** The three paragraphs below the search box are filtered by archive status; they are only displayed when there are search terms. */
@Composable
internal fun SearchArchiveFilterRow(selected: SearchArchiveFilter, onSelect: (SearchArchiveFilter) -> Unit) {
    SegmentedControl(
        options = listOf(
            stringResource(R.string.drawer_search_filter_all),
            stringResource(R.string.drawer_search_filter_active),
            stringResource(R.string.drawer_search_filter_archived),
        ),
        selected = SearchArchiveFilter.entries.indexOf(selected),
        onSelect = { onSelect(SearchArchiveFilter.entries[it]) },
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
        tags = listOf("drawer-search-filter-all", "drawer-search-filter-active", "drawer-search-filter-archived"),
    )
}

/** A line of prompts in the search results: Searching, there are too many results, only the first few are displayed. */
@Composable
internal fun SearchHint(text: String) {
    Text(
        text, Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 6.dp, bottom = 4.dp),
        style = MaxType.Hint, color = MaxTheme.colors.ink3,
    )
}

/** Not a single conversation was found: explain clearly where you searched so that no one thinks the function is broken. */
@Composable
internal fun SearchEmpty(query: String) {
    val c = MaxTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(MaxIcons.Search, null, Modifier.size(22.dp), tint = c.ink3)
        Text(
            stringResource(R.string.drawer_search_empty, query), style = MaxType.Body, color = c.ink2,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.drawer_search_empty_hint), style = MaxType.Hint, color = c.ink3,
            textAlign = TextAlign.Center,
        )
    }
}

/** Mark the part of [text] that appears in [terms] as an accent color; if there is no hit, return it as is. */
internal fun highlighted(text: String, terms: List<String>, color: Color): AnnotatedString {
    val ranges = matchRanges(text, terms)
    if (ranges.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        ranges.forEach { addStyle(SpanStyle(color = color, fontWeight = FontWeight.Medium), it.first, it.last + 1) }
    }
}

/** [terms] All occurrences of [text] in [text] (case-insensitive), overlapping or contiguous merges. */
internal fun matchRanges(text: String, terms: List<String>): List<IntRange> {
    if (text.isEmpty() || terms.isEmpty()) return emptyList()
    val found = ArrayList<IntRange>()
    for (term in terms) {
        if (term.isEmpty()) continue
        var from = 0
        while (from <= text.length - term.length) {
            val i = text.indexOf(term, from, ignoreCase = true)
            if (i < 0) break
            found += i until i + term.length
            from = i + term.length
        }
    }
    if (found.isEmpty()) return emptyList()
    found.sortBy { it.first }
    val merged = ArrayList<IntRange>(found.size)
    for (range in found) {
        val last = merged.lastOrNull()
        if (last != null && range.first <= last.last + 1) {
            merged[merged.lastIndex] = last.first..maxOf(last.last, range.last)
        } else {
            merged += range
        }
    }
    return merged
}

private val SearchText = MaxType.Body
