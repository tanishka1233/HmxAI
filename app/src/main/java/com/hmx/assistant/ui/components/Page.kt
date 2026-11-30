package com.hmx.assistant.ui.components

import com.hmx.assistant.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxSpace
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The skeleton of the subpage: bottom of the page + top bar with return + a column of scrollable content (leaving [MaxSpace.Page] on the left and right to avoid the navigation bar.
 * Put [GroupLabel] / [GroupCard] / [FooterNote] directly in the content.
 * [scrollState] When not given, use the page recorded in your own combination. This page will be lost as soon as it leaves the combination. If you cut the page at one place to display it, and turn it back to the page you want to stop at the original position,
 * Entered by [PageScrolls] from the side of the page.
 */
@Composable
fun PageScaffold(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    scrollState: ScrollState? = null,
    viewportModifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = scrollState ?: rememberScrollState()
    // When re-entering the combination with the position (cutting the page back), the content in the first frame layout that came out one frame later (the card footnote of the simple list, see rememberCardNote) has not yet occupied the space.
    // The scrollable upper limit is too small, and the position where it is carried will be truncated: wait until the upper limit grows back and no one moves during this period, and then put it back to the original position.
    // The brought-in position must be read in the combination: LaunchedEffect The coroutine is run after it is dispatched. At that time, the first frame layout may have truncated it.
    val wanted = remember(scroll) { scroll.value }
    val placed = remember(scroll) { CompletableDeferred<Unit>() }
    if (scrollState != null) LaunchedEffect(scroll) {
        placed.await()
        val clippedTo = scroll.value
        if (wanted > clippedTo && clippedTo == scroll.maxValue) {
            withTimeoutOrNull(CLIPPED_RESTORE_MS) { snapshotFlow { scroll.maxValue }.first { it >= wanted } }
            if (scroll.value == clippedTo && scroll.maxValue >= wanted) scroll.scrollTo(wanted)
        }
    }
    PageBackground(modifier) {
        Column(Modifier.fillMaxSize()) {
            TopBar(title, MaxIcons.Back, onBack, stringResource(R.string.back))
            Column(
                Modifier.weight(1f).fillMaxWidth().then(viewportModifier)
                    .onPlaced { placed.complete(Unit) }
                    .verticalScroll(scroll)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = MaxSpace.Page),
            ) {
                Spacer(Modifier.height(MaxSpace.S4))
                content()
                Spacer(Modifier.height(MaxSpace.S24))
            }
        }
    }
}

/** After the position is truncated by the first frame, you can wait up to this long for the content of one frame later to come out; any longer, it will be treated as if the content has indeed become shorter. */
private const val CLIPPED_RESTORE_MS = 500L

/**
 * The scroll position recorded by page is used for the [PageScaffold] page displayed when switching pages at one place: the current page leaves the group when switching to another page.
 * The position recorded by [rememberScrollState] will be lost accordingly, and it will return to the top when it is switched back. The position is placed at the point where the page is cut.
 * (It is always in the combination during page turning), each page uses [of] to take its own and give it to [PageScaffold]'s `scrollState`;
 * The page is brought back through [Saver] when the page is reconstructed (changing the interface language, restoring the process after being recycled). The saved positions are named by enumerations, and the pages turned at one place must be in the same enumeration.
 */
class PageScrolls(saved: Map<String, Any?> = emptyMap()) {
    /** The location where each page was saved before reconstruction, with the page on top when it was first fetched. */
    private val pending = saved.mapValues { (_, position) -> (position as? Number)?.toInt() ?: 0 }.toMutableMap()
    private val states = HashMap<Enum<*>, ScrollState>()

    /** [page] The scrolling state of this page is created when it is retrieved for the first time. */
    fun of(page: Enum<*>): ScrollState = states.getOrPut(page) {
        ScrollState(0).also { it.dispatchRawDelta((pending.remove(page.name) ?: 0).toFloat()) }
    }

    companion object {
        val Saver: Saver<PageScrolls, Any> = mapSaver(
            save = { scrolls -> scrolls.states.mapKeys { (page, _) -> page.name }.mapValues { (_, state) -> state.value } },
            restore = { PageScrolls(it) },
        )
    }
}
