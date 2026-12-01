package com.hmx.assistant.cap.web

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import android.content.Context
import com.hmx.assistant.core.cap.web.WebUrlPolicy
import android.os.SystemClock
import android.util.Log
import androidx.webkit.WebViewAssetLoader
import com.hmx.assistant.core.run.ResourceScope
import com.hmx.assistant.takeover.HandoverActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import com.hmx.assistant.core.workspace.WorkspaceFileGate
import com.hmx.assistant.core.net.NetProxy
import java.io.File
import com.hmx.assistant.core.workspace.SandboxTree

/**
 * A built-in browser for the job: its own backend web page display, a pool of tags, web ports and an isolated script engine.
 * One set for each task (in parallel, each current label is hung on its own display and rendered as usual). Build and close on the main thread.
 */
class WebStack private constructor(
    private val context: Context,
    val taskId: String,
    val host: WebHost,
    val pool: WebTabPool,
    workspace: Workspace?,
    /** When a page is left after the task is completed, hand it over to it; when it is null, the page cannot be left (web_keep_open reports as unavailable). */
    private val keeper: PageKeeper?,
) {
    /**
     * The workspace of this dialog: [dir] is the host directory (work/< dialog>, it will be created if it does not exist, and the sandbox is not required to be installed);
     * Downloading and writing, uploading and reading from it all go through [gate](opened once and verified by handle).
     */
    class Workspace(val dir: File, val gate: WorkspaceFileGate, val tree: SandboxTree)

    // The download is carried out in the background; the task is canceled when the task is completed, and the unfinished mark cancelled is deleted and half of the file is deleted.
    private val transfers = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Download and upload; empty when there is no workspace (both are reported as unavailable). */
    val files: WebFiles? = workspace?.let { w ->
        val downloads = WebDownloads(w.dir, w.gate, w.tree, NetProxy.shared.client(), cookies = { url -> WebTab.cookieManager().getCookie(url) }, scope = transfers)
        WebFiles(context, w.dir, downloads, w.gate, transfers)
    }

    val screen: WebScreen = WebScreen(pool, taskId, host, SystemClock::uptimeMillis, files, keptNow = keeper?.let { k -> { k.page.value } })

    /** The page left behind is recorded in whose name it is (dialogue, running records, original words); take it when the task ends. Leave no page if not given. */
    @Volatile var keepOrigin: (() -> KeptOrigin)? = null

    init {
        files?.let { f -> pool.downloadHandler = { tab, url, ua, cd, mime -> onDownload(f, tab, url, ua, cd, mime) } }
    }

    // Download triggered by the page: http(s) Get it directly, blob: let the page script read it out, data: get it directly; others (such as intent:) are ignored. The file is only saved, not opened.
    // All three methods first ask for the name given on the page link (<a download>): Download monitoring only takes the name in the response header, blob:/data: There is no response header.
    private fun onDownload(f: WebFiles, tab: WebTab, url: String, ua: String, cd: String?, mime: String?) {
        val d = f.downloads
        val pageName: suspend () -> String? = { screen.downloadName(tab, url) }
        when {
            url.startsWith("http://", true) || url.startsWith("https://", true) -> {
                val referer = tab.view.url
                // When I can't connect due to TLS, I use the browser's network stack to retrieve it from the page: only the address that has the same origin as the current page is given.
                val viaPage: (suspend (Long) -> Pair<ByteArray, String?>?)? = if (!sameOrigin(url, referer)) null else { max ->
                    (screen.readBlob(tab, url, max) as? PageScript.Blob.Ok)?.let { it.bytes to it.mime }
                }
                d.withPageName(pageName) { name -> d.start(url, ua, cd, mime, referer, name, viaPage) }
            }
            url.startsWith("blob:", true) -> d.withPageName(pageName) { name ->
                d.startFrom(url, cd, mime, name) { max ->
                    when (val b = screen.readBlob(tab, url, max)) {
                        is PageScript.Blob.Ok -> b.bytes to b.mime
                        is PageScript.Blob.Failed -> throw WebDownloads.BlobRefused(b.error)
                    }
                }
            }
            url.startsWith("data:", true) -> d.withPageName(pageName) { name -> d.dataUrl(url, cd, name) }
            else -> Log.i(TAG, "download with an unsupported address ignored")
        }
    }

    /** The two URLs have the same origin (the protocol, host, and port are the same); one of them is not false. */
    private fun sameOrigin(a: String, b: String?): Boolean {
        fun origin(u: String?) = u?.toHttpUrlOrNull()?.let { "${it.scheme}://${it.host}:${it.port}" }
        val x = origin(a) ?: return false
        return x == origin(b)
    }

    /** The label being handed to the user (taking over); not null. */
    @Volatile private var handedTab: WebTab? = null

    /** The page is now in the user's hands (under control). */
    val handedOver: Boolean get() = handedTab != null

    /** Does this task have a current tag (the current tag is visible on the web page display); it does not exist when the web page is only read in the background temporary tag. */
    val hasVisibleTab: Boolean get() = pool.current(taskId) != null

    /** The current label is borrowed from the page the user is looking at (see [borrow]): it is not on the web page display, and the picture-in-picture does not put the picture. */
    val onBorrowedTab: Boolean get() = pool.current(taskId)?.let { pool.isExternal(it.id) } == true

    // ---------- Borrowed Tags ----------

    /**
     * Borrow the tag [tab] that the user is looking at on the browser page and use it as the current tag of this task (see [WebTabPool.attachExternal]); life and death still belong to the original owner.
     * If it cannot be borrowed (closed or crashed), return false. main thread.
     */
    fun borrow(tab: WebTab): Boolean = pool.attachExternal(taskId, tab).also { if (it) Log.i(TAG, "task $taskId borrowed tab ${tab.id}") }

    /** Return the borrowed tag [tab](the task ended and the user's side no longer provides it); not the borrowed one. main thread. */
    fun giveBack(tab: WebTab) {
        if (pool.detachExternal(tab.id)) Log.i(TAG, "task $taskId returned tab ${tab.id}")
    }

    /**
     * The borrowed tag was replaced with [next](the user's page opened or closed a popup, and the visible one became another): the original one was returned and the new one was borrowed;
     * It turns out that the current label is also the new one. main thread.
     */
    fun swapBorrowed(prev: WebTab, next: WebTab) {
        val wasCurrent = pool.current(taskId) === prev
        giveBack(prev)
        if (wasCurrent || pool.current(taskId) == null) borrow(next)
    }

    /**
     * The user closes the browser page where the loan page is located, and the tag is handed over to this task ([adopt]): return the borrowed copy, and accept the same WebView in the pool as a normal tag,
     * It will run as usual when hooked to the web page display, and the page status (scrolling, form, single-page application status) will not be lost; when the task ends, it will be closed with other tags. Unable to accept (closed, crashed) return false,
     * The caller destroys it himself. main thread.
     */
    fun adopt(tab: WebTab): Boolean {
        val wasCurrent = pool.current(taskId) === tab
        giveBack(tab)
        return pool.adopt(taskId, tab, current = wasCurrent).also { if (it) Log.i(TAG, "task $taskId adopted tab ${tab.id}") }
    }

    /**
     * Takeover: Lock the current tab and bring it to the takeover interface on the home screen. Returns false when there is no current label or the interface cannot be opened.
     * [actions] Give the button on the interface to the task (processed, I finished it myself, cancel, leave it alone); [currentKey] is the waiting number of the task at the moment.
     */
    fun showForTakeover(reason: String, message: String?, waitKey: Int, actions: (WebHandover.Action) -> Unit, currentKey: () -> Int?): Boolean {
        val tab = pool.current(taskId) ?: return false
        pool.lock(tab.id)
        // The borrowed tag is already in front of the user (browser page): it will not be moved, it will be locked until the user has processed it and handed it back.
        val shown = if (pool.isExternal(tab.id)) !tab.destroyed
            else WebHandover.show(context, tab, host, reason, message, waitKey, taskId, actions, currentKey)
        if (shown) handedTab = tab else pool.unlock(tab.id)
        // Human-machine verification or access interception really blocks the task (it needs to be handed over to the user): record the website where the task is located as having encountered the interception
        if (shown && reason in SiteRegistry.CHALLENGE_KINDS) {
            tab.view.url?.takeIf { it.startsWith("http") }?.let(WebUrlPolicy::host)?.let { WebSites.registry(context).challenged(it, reason) }
        }
        return shown
    }

    /** Hand back: End the takeover interface, put the label back into the background and unlock it; [loggedIn] When the page can see that you have logged in, the website will be recorded as logged in. Not in takeover is null. */
    fun returnFromTakeover(loggedIn: Boolean): HandoverActivity? {
        val tab = handedTab ?: return null
        handedTab = null
        if (pool.isExternal(tab.id)) {
            pool.unlock(tab.id)
            if (loggedIn && !tab.destroyed) LoginProbe.probe(tab) { host, state -> if (state == LoginState.SignedIn) WebSites.registry(context).markLoggedIn(host) }
            return HandoverActivity(borrowedTouches?.invoke(tab) ?: 0, tab.view.title?.takeIf { it.isNotBlank() })
        }
        val r = WebHandover.end(loggedIn, WebSites.registry(context), tab)
        pool.unlock(tab.id)
        return r
    }

    /** How many times the user touched the borrowed tag (the result will be recorded when the tag is returned); it will be given by the lending party. */
    @Volatile var borrowedTouches: ((WebTab) -> Int)? = null

    /**
     * End of task: Take it back while it is still being taken over, and then turn off the label and display of this task. When the model marks a page with web_keep_open, that page and the display are handed over to [keeper]
     * Leave it in the background and continue running (the display will not be turned off); if it cannot be handed over (the page has been closed or collapsed), it will be closed as usual.
     */
    fun close() {
        runCatching { returnFromTakeover(loggedIn = false) }.onFailure { Log.w(TAG, "takeover not returned cleanly", it) }
        // First take out the page you want to keep from the pool. When other tabs are closed, other pages will not be hung on the display and pushed out.
        val kept = runCatching { pool.closeKeeping(taskId, screen.keepMark?.tabId) }.onFailure { Log.w(TAG, "kept page not released", it) }.getOrNull()
        runCatching { pool.close() }
        val handed = kept != null && runCatching { handOff(kept) }.onFailure { Log.w(TAG, "kept page not handed off", it) }.getOrDefault(false)
        if (kept != null && !handed) runCatching { kept.destroy() }
        if (!handed) runCatching { host.close() }
        runCatching { files?.close() }
        transfers.cancel()
    }

    /** Give the remaining page to [keeper]; accept it and return to true. */
    private fun handOff(tab: WebTab): Boolean {
        val k = keeper ?: return false
        val origin = keepOrigin?.invoke() ?: return false
        return k.keep(tab, host, origin) != null
    }

    companion object {
        private const val TAG = "MaxWebStack"

        /** Each parallel sub-task uses a set of background browsers, which are created only when navigating or reading a URL for the first time, and are closed when the sub-task is completed. */
        internal fun childPort(
            context: Context, childId: String, widthPx: Int, heightPx: Int, densityDpi: Int,
            resources: ResourceScope, assetLoaders: List<WebViewAssetLoader> = emptyList(),
        ): LazyWebPort = LazyWebPort {
            resources.acquire(Dispatchers.Main, WebStack::close) {
                create(context, childId, widthPx, heightPx, densityDpi, assetLoaders, keeper = null)
            }.screen
        }

        /** Build a set; thrown when the system WebView is unavailable and cannot be built, the caller will only give the mobile interface. Called by the main thread. */
        fun create(
            context: Context, taskId: String, widthPx: Int, heightPx: Int, densityDpi: Int,
            assetLoaders: List<WebViewAssetLoader> = emptyList(),
            workspace: Workspace? = null,
            keeper: PageKeeper? = WebOwner.of(context).pageKeeper,
        ): WebStack {
            val host = WebHost(context, widthPx, heightPx, densityDpi)
            return try {
                val pool = WebTabPool(context, host, assetLoaders = assetLoaders, registry = WebSites.registry(context))
                WebStack(context.applicationContext, taskId, host, pool, workspace, keeper)
            } catch (e: Exception) {
                host.close()
                throw e
            }
        }
    }
}
