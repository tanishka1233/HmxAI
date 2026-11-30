package com.hmx.assistant.cap.web

import android.util.Log
import com.hmx.assistant.core.cap.web.cdp.CdpSession
import com.hmx.assistant.core.screen.uistate.ActionResult
import com.hmx.assistant.core.screen.uistate.ElementLocator
import com.hmx.assistant.core.screen.uistate.ScreenSnapshot
import com.hmx.assistant.core.screen.uistate.UiElement
import com.hmx.assistant.core.cap.web.ElementProbe
import com.hmx.assistant.core.cap.web.PageTree
import com.hmx.assistant.core.screen.uistate.WebInfo
import com.hmx.assistant.core.screen.uistate.PageDialog
import com.hmx.assistant.core.cap.web.DIALOG_OPEN
import com.hmx.assistant.core.cap.web.WebUrlPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import com.hmx.assistant.cap.web.WebScreen.Ready
import com.hmx.assistant.cap.web.WebScreen.Snap
import com.hmx.assistant.cap.web.WebScreen.Companion.TAG
import com.hmx.assistant.cap.web.WebScreen.Companion.NO_TAB
import com.hmx.assistant.cap.web.WebScreen.Companion.TAB_CRASHED
import com.hmx.assistant.cap.web.WebScreen.Companion.HANDED_OVER
import com.hmx.assistant.cap.web.WebScreen.Companion.UNZOOM_STEPS
import com.hmx.assistant.cap.web.WebScreen.Companion.UNZOOM_SETTLE_MS
import com.hmx.assistant.cap.web.WebScreen.Companion.PINCH_PROBE

// Web page screen: page reading snapshot, dialog box snapshot, element positioning and viewport zoom
internal fun WebScreen.ready(): Ready {
    val tab = currentTab() ?: return Ready.Fail(ActionResult.Failed(if (crashedTab() != null) TAB_CRASHED else NO_TAB))
    if (tab.crashed) return Ready.Fail(ActionResult.Failed(TAB_CRASHED))
    // The user is operating this page in the takeover interface: Agent and cannot move it at the same time.
    if (pool?.isLocked(tab.id) == true) return Ready.Fail(ActionResult.Failed(HANDED_OVER))
    // The page stops when the page pop-up box hangs, and neither clicking nor typing can land on the page: Reply first
    if (tab.dialogs.current != null) return Ready.Fail(ActionResult.Failed(DIALOG_OPEN))
    return Ready.Tab(tab)
}

/** [fuse] is true and the label has DevTools Element fusion is performed during the session; screen reading for verification and obstacle determination is not performed to keep it fast. */
internal suspend fun WebScreen.read(tab: WebTab, key: String?, id: String, fuse: Boolean = false): Snap {
    // The page script stops when the pop-up box is hanging, and reading the page will only wait until timeout: only the pop-up box is reported
    tab.dialogs.current?.let { d -> return dialogSnap(tab, id, d) }
    val s = script(tab)
    val urlBefore = url(tab)
    val mutBefore = s.mutationCount()
    val json = s.tree(key)
    val (w, h) = viewSize(tab)
    val urlAfter = url(tab)
    val root = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull()
    val mut = (root?.get("mut") as? JsonPrimitive)?.longOrNull ?: mutBefore
    val vw = (root?.get("vw") as? JsonPrimitive)?.doubleOrNull?.takeIf { it > 0 }
    val info = WebInfo(urlAfter.orEmpty(), title(tab), tab.id, tab.httpErrorStatus)
    val parsed = PageTree.parse(json, w, h, id, info)
    val snapshot = parsed.copy(
        packageName = urlAfter?.let(WebUrlPolicy::host),
        changedDuringRead = urlBefore != urlAfter || mut != mutBefore,
    )
    val scale = vw?.let { w / it } ?: 1.0
    val session = if (fuse && snapshot.elements.isNotEmpty()) tab.devtools.session(tab) else null
    if (session != null) fused(tab, s, session, key, id, snapshot, scale, mut)?.let { return it }
    return Snap(id, tab, key, snapshot, locators(snapshot.elements), scale, mut)
}

/** Element fusion; DevTools timeout or error is null (note the reason), and read the screen according to the result of the page script. */
internal suspend fun WebScreen.fused(tab: WebTab, s: PageScript, session: CdpSession, key: String?, id: String, snapshot: ScreenSnapshot, scale: Double, mut: Long): Snap? {
    val outcome = try {
        ElementProbe(session).enrich(snapshot, s.refNodesExpression(key), scale)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ElementProbe.Outcome.Skipped(e.message ?: e.javaClass.simpleName)
    }
    if (outcome !is ElementProbe.Outcome.Fused) {
        Log.i(TAG, "element fusion skipped on tab ${tab.id}: ${(outcome as ElementProbe.Outcome.Skipped).reason}")
        return null
    }
    Log.d(TAG, "element fusion $id: ${outcome.stats}")
    val r = outcome.result
    // The page moved again during the process of supplementing information: mark it truthfully
    val moved = s.mutationCount() != mut
    val out = snapshot.copy(
        elements = r.elements,
        changedDuringRead = snapshot.changedDuringRead || moved,
        web = snapshot.web?.let { it.copy(truncated = it.truncated || r.omitted > 0, omitted = r.omitted) },
    )
    return Snap(id, tab, key, out, locators(out.elements), scale, mut, r.pageRefs, r.backendIds, outcome.anchors)
}

internal suspend fun WebScreen.dialogSnap(tab: WebTab, id: String, d: PageDialog): Snap {
    val u = url(tab).orEmpty()
    val (w, h) = viewSize(tab)
    val snapshot = ScreenSnapshot(id, WebUrlPolicy.host(u), emptyList(), w, h,
        web = WebInfo(u, title(tab), tab.id, tab.httpErrorStatus, dialog = d))
    return Snap(id, tab, null, snapshot, emptyList(), 1.0, 0L)
}

internal fun WebScreen.emptySnapshot(tab: WebTab?) = ScreenSnapshot(
    snapshotId = "w${tab?.id ?: "none"}-empty", packageName = null, elements = emptyList(),
    width = host.width, height = host.height, hasWindow = false,
)

// The context is the most recent element with a name in the traversal order to prevent elements with the same name elsewhere from being misidentified.
internal fun WebScreen.locators(elements: List<UiElement>): List<ElementLocator> {
    var last: String? = null
    return elements.map { e ->
        ElementLocator(e.role, e.name, e.resourceId, e.centerX, e.centerY, last, hint = e.hint).also {
            if (e.name.isNotBlank()) last = e.name
        }
    }
}

/** The current label is borrowed (in the user interface, not on the web page display). */
internal fun WebScreen.borrowed(tab: WebTab): Boolean = pool?.isExternal(tab.id) == true

/**
 * What the borrowed label looks like now: draw the view itself into a picture (one-to-one correspondence with the view pixels, click on the coordinates to apply), without the interface (dialog panel) covering it.
 * When the view has not been typeset, it is null.
 */
internal suspend fun WebScreen.viewFrame(tab: WebTab): android.graphics.Bitmap? = withContext(Dispatchers.Main) {
    val v = tab.view
    if (tab.destroyed || v.width <= 0 || v.height <= 0) return@withContext null
    runCatching {
        android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) }
    }.onFailure { Log.w(TAG, "could not draw borrowed tab ${tab.id}", it) }.getOrNull()
}

/**
 * The user has zoomed in on the borrowed label with two fingers: retract the entire page and read the screen again. The page script reports the coordinates according to the layout viewport. After zooming in, only one part is visible.
 * If you don't retract the numbered coordinates, they won't fit on the screen. If it is not zoomed in, do nothing; if it cannot be zoomed in (the page is not zoomed in, etc.), it will still be read.
 */
internal suspend fun WebScreen.unzoom(tab: WebTab) {
    if (!pinched(tab)) return
    repeat(UNZOOM_STEPS) {
        val more = withContext(Dispatchers.Main) { !tab.destroyed && tab.view.zoomOut() }
        delay(UNZOOM_SETTLE_MS)
        if (!more || !pinched(tab)) return
    }
}

// The visible area (visual viewport) is narrower than the layout viewport, or moved away: the user has zoomed in
internal suspend fun WebScreen.pinched(tab: WebTab): Boolean {
    val raw = kotlinx.coroutines.withTimeoutOrNull(UNZOOM_SETTLE_MS * 4) {
        kotlinx.coroutines.suspendCancellableCoroutine<String?> { c ->
            tab.view.post {
                if (tab.destroyed) c.resumeWith(Result.success(null))
                else tab.view.evaluateJavascript(PINCH_PROBE) { c.resumeWith(Result.success(it)) }
            }
        }
    }
    return raw?.trim('"') == "1"
}
