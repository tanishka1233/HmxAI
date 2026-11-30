package com.hmx.assistant.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import com.hmx.assistant.ui.theme.MaxTheme

/** Pages in App. The dialog is the root page, everything else goes in from it (or from the settings), and when you return, you go back to the page you came in from. */
enum class Route { Chat, Personal, Settings, Memory, Plans, Browser, Files, Run, Source, PhoneSetup, Models, Usage, SpeechModel, VoiceModel, ImageModel, Welcome, ModelSetup, About, License, UpdateMirrors, Screens, Teach, Calls, Report, Playback, Persona, VoiceCatalog, RealtimeVoice, VoiceServices, CallMode, CallThink, VoiceCall, VideoModel, VoicePacks }

/**
 * Page stack: The bottom is always the conversation page. [push] Go forward one page, [back] go back to the previous page (return to false when you are in the dialogue page, and leave it to the system to exit).
 * The return key and the return button on the page use the same [back], so the two are always consistent.
 */
@Stable
class NavStack(initial: List<Route> = listOf(Route.Chat), fromDrawer: Boolean = false) {
    var stack: List<Route> by mutableStateOf(normalize(initial))
        private set

    /** This list of pages is entered from the sidebar: when returning to the conversation page, you must return to the open sidebar. */
    private var fromDrawer = fromDrawer && stack.size > 1

    /** The page you just entered from the sidebar returns to the conversation page. The sidebar should be reopened; after opening, call [drawerReopened]. */
    var reopenDrawer: Boolean by mutableStateOf(false)
        private set

    /** Each time an external jump or system sharing returns to the conversation page, it will be incremented and the expanded sidebar will be collapsed. */
    var resetSerial: Int by mutableStateOf(0)
        private set

    val current: Route get() = stack.last()
    val canGoBack: Boolean get() = stack.size > 1

    /** Advance one page; do not push the stack again when already on this page. */
    fun push(route: Route) {
        if (route == Route.Chat) return reset()
        if (current != route) stack = stack + route
    }

    /** Enter a page from the sidebar: When you return all the way to the conversation page later, the sidebar is open. */
    fun pushFromDrawer(route: Route) {
        fromDrawer = true
        push(route)
    }

    fun back(): Boolean {
        if (!canGoBack) return false
        stack = stack.dropLast(1)
        if (!canGoBack && fromDrawer) {
            fromDrawer = false
            reopenDrawer = true
        }
        return true
    }

    /** Put [route] on the top: if it is already on the stack, return it (the page above is closed), if it is not there, push it in. */
    fun bringToTop(route: Route) {
        if (route == Route.Chat) return reset()
        val at = stack.indexOf(route)
        stack = if (at < 0) stack + route else stack.take(at + 1)
    }

    /** [route] Leave the page stack: when it is at the top, it means to go back one page; when it is at the bottom, it will be removed; it will not stay in the stack. */
    fun leave(route: Route) {
        if (route == Route.Chat || route !in stack) return
        if (current == route) back() else stack = stack - route
    }

    fun drawerReopened() {
        reopenDrawer = false
    }

    /** Only two layers are left: the dialogue page and [route] (used for every step of getting started for the first time). */
    fun show(route: Route) {
        fromDrawer = false
        stack = normalize(listOf(route))
    }

    /** Return to the conversation page (when opening a conversation). */
    fun reset() {
        fromDrawer = false
        reopenDrawer = false
        stack = listOf(Route.Chat)
        resetSerial++
    }

    companion object {
        private const val DRAWER_MARK = "fromDrawer"

        private fun normalize(list: List<Route>): List<Route> =
            listOf(Route.Chat) + list.filter { it != Route.Chat }

        val Saver: Saver<NavStack, ArrayList<String>> = Saver(
            save = { ArrayList(it.stack.map(Route::name) + listOfNotNull(DRAWER_MARK.takeIf { _ -> it.fromDrawer })) },
            restore = { names ->
                NavStack(names.mapNotNull { n -> Route.entries.firstOrNull { it.name == n } }, fromDrawer = DRAWER_MARK in names)
            },
        )
    }
}

@Composable
fun rememberNavStack(first: Route = Route.Chat): NavStack =
    rememberSaveable(saver = NavStack.Saver) { NavStack(listOf(first)) }

/** Animation parameters for page switching: duration, parallax ratio (the old page moves a quarter), and curve. */
private object NavAnim {
    const val MS = 280
    const val PARALLAX = 4
    val EASE = FastOutSlowInEasing
}

/**
 * The interface status of each page when changing pages (scroll position, input box, expanded subpages...). The rules are the same as the return stack:
 * When the page is still pressed on the stack (shallower than the current page), it is retained. Press return to restore it to the original state; when it exits the stack (returns to a shallower page or changes to another page on the same layer), it is discarded.
 * The next time you come in from the entrance is a new page. Pages where [keep] are true are always retained (root pages such as conversation pages and personal assistants can be switched back and forth).
 *
 * By the caller remember outside the page change animation: when the page frame (sidebar resident/drawer) changes state, [NavSlide] will be reorganized, and the state cannot be lost.
 */
@Stable
class PageStates internal constructor(
    internal val holder: SaveableStateHolder,
    private val depths: HashMap<String, Int>,
    private val keep: (String) -> Boolean,
) {
    /** Entering [key] this page (level [depth]): Other pages at the same level and deeper have been popped off the stack, discarding their stored status. */
    internal fun enter(key: String, depth: Int) {
        for (gone in stalePages(depths, key, depth, keep)) {
            depths -= gone
            holder.removeState(gone)
        }
        depths[key] = depth
    }

    internal companion object {
        /** The page that should be discarded when entering [key]/[depth]: It is not shallower than it, it is not itself, and it is not a resident page. */
        fun stalePages(known: Map<String, Int>, key: String, depth: Int, keep: (String) -> Boolean): List<String> =
            known.filter { (k, d) -> k != key && d >= depth && !keep(k) }.keys.toList()

        val DepthsSaver: Saver<HashMap<String, Int>, ArrayList<String>> = Saver(
            save = { m -> ArrayList(m.map { (k, d) -> "$d:$k" }) },
            restore = { list -> HashMap(list.associate { it.substringAfter(':') to it.substringBefore(':').toInt() }) },
        )
    }
}

@Composable
fun rememberPageStates(keep: (String) -> Boolean = { false }): PageStates {
    val holder = rememberSaveableStateHolder()
    val depths = rememberSaveable(saver = PageStates.DepthsSaver) { HashMap() }
    return remember(holder, depths) { PageStates(holder, depths, keep) }
}

/**
 * Slide-to-push transition for page switching: [depth] The new page slides in from the right when it becomes darker, the old page moves slightly to the left (parallax), and it reverses when it becomes lighter.
 * Replacement at the same level is handled by push; when the system turns off animation ([MaxTheme.reduceMotion]), it is replaced directly.
 * The value of [targetState] should be used in the content (the old page is still there during the animation), and do not read the real-time status of the navigation.
 *
 * When [states] is given, the interface status of each page is saved as [pageKey] (for rules, see [PageStates]). The same [pageKey] are regarded as the same page:
 * However, if the page data changes, the page change effect will not be repeated, and two pages with the same name will not be in the combination tree at the same time.
 */
@Composable
fun <T> NavSlide(
    targetState: T,
    depth: (T) -> Int,
    modifier: Modifier = Modifier,
    states: PageStates? = null,
    pageKey: (T) -> String = { it.toString() },
    content: @Composable AnimatedContentScope.(T) -> Unit,
) {
    val reduce = MaxTheme.reduceMotion
    if (states != null) {
        val key = pageKey(targetState)
        val level = depth(targetState)
        SideEffect { states.enter(key, level) }
    }
    AnimatedContent(
        targetState = targetState,
        modifier = modifier,
        transitionSpec = {
            if (reduce) {
                fadeIn(snap()) togetherWith fadeOut(snap())
            } else {
                val slide = tween<IntOffset>(NavAnim.MS, easing = NavAnim.EASE)
                if (depth(targetState) >= depth(initialState)) {
                    slideInHorizontally(slide) { it } togetherWith slideOutHorizontally(slide) { -it / NavAnim.PARALLAX }
                } else {
                    slideInHorizontally(slide) { -it / NavAnim.PARALLAX } togetherWith slideOutHorizontally(slide) { it }
                }
            }
        },
        label = "nav-slide",
        contentKey = { if (states != null) pageKey(it) else it },
    ) { page ->
        if (states != null) states.holder.SaveableStateProvider(pageKey(page)) { content(page) }
        else content(page)
    }
}
