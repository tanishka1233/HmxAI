package com.hmx.assistant.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hmx.assistant.R
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType

/** The small button at the end of a row in the operation panel (such as audition): click it to only do this thing, do not select this row, and do not close the panel. [description] read to the screen reader. */
class SheetTrailing(
    val icon: ImageVector,
    val description: String,
    val onClick: () -> Unit,
)

/**
 * An item in the operation panel; [icon] is placed to the left of the text; when [destructive] is true, the text is in error red.
 * [searchable] Items that are false (such as "manual input" and "default") are always retained when searching.
 */
class SheetAction(
    val label: String,
    val icon: ImageVector? = null,
    val destructive: Boolean = false,
    val trailing: SheetTrailing? = null,
    val searchable: Boolean = true,
    val onClick: () -> Unit,
)

/** When the number of items reaches this many (and the caller gives searchHint), a search box appears on the top. */
const val SHEET_SEARCH_MIN = 12

/** Press [query] to leave the items containing it in the text (not case-sensitive); items that do not participate in the search are always left. */
internal fun filterSheetActions(actions: List<SheetAction>, query: String): List<SheetAction> {
    val q = query.trim()
    if (q.isEmpty()) return actions
    return actions.filter { !it.searchable || it.label.contains(q, ignoreCase = true) }
}

/**
 * The operation panel that rises from the bottom after clicking on a line: the top line explains what operation is being performed, and the bottom line has one line for each item.
 * Clicking on any item will execute it first and then close the panel. When there are too many items to fit on one screen (for example, hundreds of sounds of the engine) the list slides up and down in the panel, but the title does not move.
 * When [searchHint] is given and the number of items is not less than [SHEET_SEARCH_MIN], there will be an additional search box under the title to filter by text.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ActionSheet(title: String?, actions: List<SheetAction>, searchHint: String? = null, onDismiss: () -> Unit) {
    val c = MaxTheme.colors
    val searching = searchHint != null && actions.size >= SHEET_SEARCH_MIN
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(actions, query, searching) { if (searching) filterSheetActions(actions, query) else actions }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surface,
        shape = MaxShapes.SheetTop,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 8.dp)) {
            if (!title.isNullOrEmpty()) {
                Text(
                    title, Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    style = MaxType.Caption, color = c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (searching) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    SearchField(
                        query, { query = it }, searchHint!!,
                        modifier = Modifier.testTag("sheet-search"),
                        onClear = { query = "" }, clearTag = "sheet-search-clear",
                    )
                }
            }
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                if (searching && shown.none { it.searchable }) {
                    EmptyNote(stringResource(R.string.sheet_no_matches))
                }
                shown.forEachIndexed { i, a ->
                    ListRow(
                        a.icon, a.label, first = i == 0,
                        titleColor = if (a.destructive) c.bad else c.ink,
                        onClick = { a.onClick(); onDismiss() },
                    ) {
                        a.trailing?.let { t ->
                            // IconButton comes with a 48dp touch area; the icon itself is not divided into left and right, RTL is mirrored to the left along with the bottom line
                            IconButton(onClick = t.onClick) {
                                Icon(t.icon, t.description, Modifier.size(20.dp), tint = c.accent)
                            }
                        }
                    }
                }
            }
        }
    }
}
