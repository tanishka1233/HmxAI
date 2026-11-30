package com.hmx.assistant.cap.phone.a11y

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.hmx.assistant.core.screen.uistate.SkipNode
import com.hmx.assistant.core.screen.uistate.SkipScan
import com.hmx.assistant.core.screen.uistate.normalize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Targeted search for open-screen ads (see [com.hmx.assistant.core.screen.uistate.ScreenPort.skipScan]).
 * Use findAccessibilityNodeInfosByText / ByViewId to let the system search in the App process and only return the hit control without pulling the entire tree;
 * It takes a few milliseconds to open a screen page, and only one to two hundred milliseconds for a large page. For ideas, refer to GKD's fastQuery and Android-Touch-Helper. The code is written by myself.
 */
internal class SplashScan(
    /** The window on this screen; when the screen is not yet open, it is null. */
    private val windows: () -> List<AccessibilityWindowInfo>?,
    /** The width and height of the screen in pixels. */
    private val size: () -> Pair<Int, Int>,
    /** Click this control (or its clickable ancestor), and you cannot gesture-click its center. */
    private val clickNode: suspend (AccessibilityNodeInfo) -> Boolean,
) {
    /** MAX own screen (the one where App is opened in the task). */
    constructor(screen: AndroidScreen) : this(
        { if (screen.hasDisplay) screen.windows() else null },
        { screen.screenWidth to screen.screenHeight },
        { screen.click(it) },
    )

    private val found = ConcurrentHashMap<Int, AccessibilityNodeInfo>()

    /** Those window root nodes and package names at the top App; when they cannot be read, the package name is null. */
    private fun roots(all: List<AccessibilityWindowInfo>): Pair<String?, List<AccessibilityNodeInfo>> {
        val roots = ScreenReader.contentWindows(all).filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { it.root }
        val pkg = roots.firstOrNull()?.packageName?.toString() ?: return null to emptyList()
        return pkg to roots.filter { it.packageName?.toString() == pkg }
    }

    /** [ids]: Remember the App button id (full name), the first to check; if the visible one is hit, there will be no word search and general id this round. */
    suspend fun scan(thorough: Boolean, ids: List<String> = emptyList()): SkipScan? = withContext(Dispatchers.IO) {
        val all = windows() ?: return@withContext null
        val (w, h) = size()
        val (pkg, mine) = roots(all)
        var visible = emptyList<AccessibilityNodeInfo>()
        if (pkg != null && ids.isNotEmpty()) {
            val known = LinkedHashSet<AccessibilityNodeInfo>()
            for (root in mine) ids.forEach { known += root.findAccessibilityNodeInfosByViewId(it).orEmpty() }
            visible = known.filter { it.isVisibleToUser }
        }
        if (visible.isEmpty()) {
            val hits = LinkedHashSet<AccessibilityNodeInfo>()
            if (pkg != null) for (root in mine) {
                TEXTS.forEach { hits += root.findAccessibilityNodeInfosByText(it).orEmpty() }
                if (thorough) {
                    MORE_TEXTS.forEach { hits += root.findAccessibilityNodeInfosByText(it).orEmpty() }
                    IDS.map { "$pkg:id/$it" }.filter { it !in ids }.forEach { hits += root.findAccessibilityNodeInfosByViewId(it).orEmpty() }
                }
            }
            visible = hits.filter { it.isVisibleToUser }
        }
        val rect = Rect()
        found.clear()
        val nodes = visible.mapIndexed { i, n ->
            n.getBoundsInScreen(rect)
            found[i] = n
            SkipNode(
                key = i,
                text = (n.text ?: n.contentDescription)?.toString().orEmpty(),
                id = n.viewIdResourceName,
                bounds = listOf(normalize(rect.left, w), normalize(rect.top, h), normalize(rect.right, w), normalize(rect.bottom, h)),
                centerX = rect.centerX(), centerY = rect.centerY(),
            )
        }
        SkipScan(pkg, nodes, w, h)
    }

    suspend fun click(key: Int): Boolean {
        val n = found[key] ?: return false
        return withContext(Dispatchers.IO) { n.refresh() && clickNode(n) }
    }

    /** The number of controls with words or clickable and visible controls will stop when the count reaches [cap]. */
    suspend fun content(cap: Int): Int? = withContext(Dispatchers.IO) {
        val (pkg, mine) = roots(windows() ?: return@withContext null)
        if (pkg == null) return@withContext 0
        var n = 0
        for (root in mine) {
            if (n >= cap) break
            n += root.breadthFirst(MAX_VISIT).filter {
                it.isVisibleToUser && (it.isClickable || !it.text.isNullOrBlank() || !it.contentDescription.isNullOrBlank())
            }.take(cap - n).count()
        }
        n
    }

    companion object {
        /**
         * The system matches text and descriptions "inclusive, case-insensitive". Every time a word is looked up, the main thread needs to answer App once (it is busy when it is first started, and it takes tens of milliseconds at a time).
         * Therefore, only the two most common ones are checked in each round, and the rest are checked every few rounds.
         */
        val TEXTS = listOf("跳过", "skip")
        val MORE_TEXTS = listOf("跳過", "关闭广告")
        /** Common ads SDK and App have their own skip button id (the skip button often has no words, only id). */
        val IDS = listOf("tt_splash_skip_btn", "skip", "skip_view", "skip_btn", "btn_skip", "tv_skip", "splash_skip", "ksad_splash_skip_view")
        /** If the tree of the open screen page is small, it will be completed after dozens of nodes; if the number of large pages reaches the upper limit, or it will stop after reaching this many nodes. */
        const val MAX_VISIT = 300
    }
}
