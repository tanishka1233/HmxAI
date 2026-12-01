package com.hmx.assistant.browser

import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import android.content.Context
import android.content.MutableContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewDatabase
import com.hmx.assistant.cap.web.LoginProbe
import com.hmx.assistant.cap.web.LoginState
import com.hmx.assistant.cap.web.SiteRegistry
import com.hmx.assistant.cap.web.WebSites
import com.hmx.assistant.cap.web.WebTab
import com.hmx.assistant.core.cap.web.ExternalLink
import com.hmx.assistant.core.cap.web.WebUrlPolicy
import com.hmx.assistant.core.screen.uistate.PageDialog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/**
 * The web page that the browser page is open at the moment. [desktop]: The label is currently using the computer version of the web page; [loginFor]: This time it is "Login for MAX", which is the website to be logged in
 * (Open as MAX as MAX, see [BrowserIdentity]), normal browsing is null.
 */
data class BrowserPage(
    val url: String,
    val title: String,
    val progress: Int,
    val loading: Boolean,
    val canBack: Boolean,
    val canForward: Boolean,
    val desktop: Boolean = false,
    val loginFor: String? = null,
)

/** In the file selection box that pops up on the web page in the user's browser, the selected URI is only given to the tag that initiated the request. */
class FilePickRequest(val tab: WebTab, val callback: ValueCallback<Array<Uri>>, val params: WebChromeClient.FileChooserParams) {
    val id: String = UUID.randomUUID().toString()
    @Volatile var started = false
}

/** One item in the tab list: [active] is the one you are looking at at the moment. */
data class BrowserTab(val id: String, val title: String, val url: String, val host: String?, val active: Boolean)

/** Full-screen video: The view given by the web page and the callback it requires. */
class FullscreenVideo(val view: View, val callback: WebChromeClient.CustomViewCallback)

/** Search within the page: whether it is open, the words searched, how many places in total, and which place it is now (all counted from 1). */
data class FindState(val active: Boolean = false, val query: String = "", val matches: Int = 0, val index: Int = 0)

/** The current matching sequence number given by WebView is counted from 0; the interface display is counted from 1, and it is 0 when there is no match. */
internal fun findMatchIndex(active: Int, matches: Int): Int =
    if (matches > 0) (active + 1).coerceIn(1, matches) else 0

/**
 * The user's own browser (sidebar "Browser"): a visible [WebTab], and the tag of Agent is the same as the web page configuration (Cookie, web page storage).
 * I'm logged in here, MAX and I'm logged in when I'm working. Which version of the web page to use is determined by [BrowserIdentity]: usually the mobile version is the default, and you can switch to the computer version by pressing the website
 * (recorded in [modes]), "Log in to MAX according to the version of MAX when working; the rules are only installed on this label (WebDevtools.setModePolicy),
 * Tags Agent are not affected.
 *
 * It does not enter the tag pool of any task, nor does it take over the [com.hmx.assistant.cap.web.WebHandover] tag: Agent tags and takeovers proceed as usual without affecting each other.
 * The tag is placed in the process (the same WebView is used when switching screens and page reconstruction), and is closed when leaving the browser page. When there is more than one instance of the interface, the browser page may have several places at the same time:
 * Where the view is hung and where it is left before closing the web page, see [PageHosts].
 * The environment of WebView is [MutableContextWrapper]: when it is hung up on the interface, it is changed to Activity (drop-down box, long press menu to get it), and when it is taken off, it is changed back to App.
 * Go through [WebUrlPolicy.checkNavigable] before opening the page; the visited pages are recorded in [recent]; after the page stops, take a look at the login status and record it in the site registration form.
 * When the user asks MAX on the page, the page he is looking at is assigned to the conversation task as the current web page label (see [loans]): when the page switches and pops up, the borrowed page will be changed accordingly.
 * When the page is closed, it is handed over to the task for continued use and not destroyed; when the user touches the page ([userTouched]), it tells the task that relies on it.
 * Only called on the main thread.
 */
class UserBrowser private constructor(private val app: Context) {
    val sites: SiteRegistry = WebSites.registry(app)
    private val dir = File(app.filesDir, "web")
    val recent = RecentPages(dir)
    val favorites = BrowserFavorites(dir)
    val bookmarks = PageBookmarks(dir)
    val looks = SiteLooks(dir)
    /** User browser download: leave it to the system to download, and ask the system for the list. */
    val downloads = BrowserDownloads(app, dir)
    /** The search engine used for the start page and address bar; users can change it on the start page or add it themselves. */
    val searchEngine = SearchEngineStore(dir)
    private val modes = UserSiteModes(dir)
    /** Looking at this page lends the task (see [PageLoans]). */
    val loans = PageLoans<WebTab>()
    /** Tag number: Each one is different (the page and its pop-up window may be lent to the same task one after another). */
    private var tabCount = 0

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val wrapper = MutableContextWrapper(app)
    /** Ordinary tabs (pop-up windows are not inside), according to the opening order. */
    private val openTabs = ArrayList<WebTab>()
    private var tab: WebTab? = null
        set(value) {
            if (field !== value) denyPendingPermissions()
            field = value
        }
    /** When the pop-up window on the page is open ([tab] is a pop-up window, the page that opens it; if there is no pop-up window, it is null. */
    private var opener: WebTab? = null
    private val hosts = PageHosts<ViewGroup, Context>()
    /** Each tag has its own "Login for MAX" website; normal browsing is null. */
    private val loginFor = HashMap<WebTab, String?>()
    /** Each tag has its own login detection task. */
    private val probes = HashMap<WebTab, Runnable>()

    private val _page = MutableStateFlow<BrowserPage?>(null)
    /** When null there is no open web page (show start page). */
    val page: StateFlow<BrowserPage?> = _page.asStateFlow()

    private val _tabs = MutableStateFlow<List<BrowserTab>>(emptyList())
    /** Open ordinary tags, in order of opening; [BrowserTab.active] is the one you are looking at. */
    val tabs: StateFlow<List<BrowserTab>> = _tabs.asStateFlow()

    private val _find = MutableStateFlow(FindState())
    /** The status of the in-page lookup; when off, [FindState.active] = false. */
    val find: StateFlow<FindState> = _find.asStateFlow()

    private val _fullscreen = MutableStateFlow<FullscreenVideo?>(null)
    /** Video playing full screen; not available for null. */
    val fullscreen: StateFlow<FullscreenVideo?> = _fullscreen.asStateFlow()

    private val _dialog = MutableStateFlow<PageDialog?>(null)
    /** The page pops up and waits for the user to reply. */
    val dialog: StateFlow<PageDialog?> = _dialog.asStateFlow()

    private val _notice = MutableStateFlow<String?>(null)
    /** A reminder to the user (something was blocked, the page crashed); adjust [noticeShown] after displaying. */
    val notice: StateFlow<String?> = _notice.asStateFlow()

    private val _filePick = MutableStateFlow<FilePickRequest?>(null)
    /** To select a file on a web page, wait for the interface to pop up the system selector; after selecting, adjust [answerFileChooser]. */
    val filePick: StateFlow<FilePickRequest?> = _filePick.asStateFlow()

    private val mediaPermissions = BrowserPermissionRequests<PermissionRequest>()
    /** If the web page requires a camera, microphone, etc., ask the user on the interface; dial [answerPagePermission] when answering. */
    internal val pagePermission = mediaPermissions.pending

    private val locationPermissions = BrowserPermissionRequests<GeolocationPermissions.Callback>()
    /** To locate the web page, wait for the interface to ask the user; when answering, dial [answerGeolocation]. */
    internal val geoPermission = locationPermissions.pending

    /** The system selector is back: hand over web page; cancel (empty) hand over null. */
    fun answerFileChooser(id: String, uris: List<Uri>?) {
        val r = _filePick.takeFileRequest(id, FilePickRequest::id) ?: return
        r.callback.onReceiveValue(uris?.takeIf { tab === r.tab && it.isNotEmpty() }?.toTypedArray())
    }

    /** Users agree or deny the use of cameras and microphones on web pages. */
    fun answerPagePermission(id: String, grant: Boolean) {
        val request = mediaPermissions.take(id)?.value ?: return
        if (grant) {
            // Only the camera and microphone are allowed. MIDI and protected media included in the request will not be released.
            val allowed = request.resources
                .filter { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE || it == PermissionRequest.RESOURCE_VIDEO_CAPTURE }
                .toTypedArray()
            request.grant(allowed)
        } else {
            request.deny()
        }
    }

    /** The user agrees or denies the web page to use positioning. */
    fun answerGeolocation(id: String, grant: Boolean) {
        val r = locationPermissions.take(id) ?: return
        r.value.invoke(r.origin, grant, false)
    }

    private fun answerPendingRequests() {
        _filePick.value?.callback?.onReceiveValue(null)
        _filePick.value = null
        denyPendingPermissions()
    }

    private fun denyPendingPermissions() {
        pagePermission.value?.let { answerPagePermission(it.id, false) }
        geoPermission.value?.let { answerGeolocation(it.id, false) }
    }

    /**
     * Opens a sentence in the address bar or search box (see [AddressInput]). The reason why it is returned to the user when it cannot be opened, and the current page is not moved.
     */
    fun submit(input: String): String? {
        val url = AddressInput.resolve(input, searchEngine.choices.value.selected) ?: return null
        return open(url)
    }

    /** Open the URL for normal browsing; return the reason when it cannot be opened. */
    fun open(url: String): String? = load(url, null)

    /** Open a page in a new tab; when [select] is false, it stays in the background and does not switch to it. The reason is returned when it cannot be opened. */
    fun openInNewTab(url: String, select: Boolean): String? {
        refusal(url)?.let { return it }
        val prev = tab
        newTab()
        val error = open(url)
        if (error != null) {
            tab?.let { closeTab(it.id) }
            prev?.let { selectTab(it.id) }
            return error
        }
        if (!select && prev != null) selectTab(prev.id)
        return null
    }

    /** Open frequently used websites: If you haven't logged in yet, go to "Log in for MAX" and open it according to the version where MAX works. */
    fun openFavorite(site: FavoriteSite): String? =
        load("https://${site.host}/", site.host.takeIf { BrowserIdentity.loginFlow(site) })

    /**
     * Change the current website to the computer version ([desktop] or switch back to the mobile version. Remember, do the same next time; it will no longer count as "login for MAX".
     * Reopen the current page with a new version.
     */
    fun setDesktop(desktop: Boolean) {
        val t = tab ?: return
        val url = currentUrl() ?: return
        val host = WebUrlPolicy.host(url) ?: return
        modes.set(host, desktop)
        loginFor[t] = null
        navigate(t, url)
    }

    /** "Log in to MAX" The website you want to log in at this time; normal browsing is null. Only called on the main thread. */
    fun loginHost(): String? = tab?.let { loginFor[it] }

    /**
     * Click "Log in" in "Log in to MAX": Take a look at the page. If you see that you are not logged in, you will be prompted; if you see that you are logged in, or if you cannot see it (if you believe the user), you will be prompted.
     * Mark this website as logged in and return to the home page. If the page is still loading and cannot be viewed, wait for [CONFIRM_WAIT_MS] and then press "Cannot View".
     */
    fun confirmLogin() {
        val t = tab ?: return
        val site = loginFor[t] ?: return
        var done = false
        fun finish(state: LoginState) {
            if (done || t !== tab || t.destroyed) return
            done = true
            if (state == LoginState.SignedOut) {
                _notice.value = tr(R.string.browser_not_logged_in)
                return
            }
            sites.markLoggedIn(site)
            currentUrl()?.let(WebUrlPolicy::host)?.takeIf { it != site && BrowserFavorites.siteKey(it) == BrowserFavorites.siteKey(site) }?.let(sites::markLoggedIn)
            WebTab.cookieManager().flush()
            Log.i(TAG, "browser login confirmed for $site ($state)")
            _notice.value = LOGGED_IN_NOTICE
            closeActiveTab()
        }
        val timeout = Runnable { finish(LoginState.Unknown) }
        main.postDelayed(timeout, CONFIRM_WAIT_MS)
        LoginProbe.probe(t) { _, state ->
            main.post {
                main.removeCallbacks(timeout)
                finish(state)
            }
        }
    }

    private fun load(url: String, login: String?): String? {
        refusal(url)?.let { return it }
        stopFind()
        val t = tab ?: newTopTab()
        loginFor[t] = login
        _page.value = BrowserPage(url, "", 0, true, false, false, desktop = !t.devtools.isMobile(t), loginFor = login)
        navigate(t, url)
        return null
    }

    private fun navigate(t: WebTab, url: String) {
        scope.launch {
            // Same as the label of Agent: before navigating, change the settings and simulation of the desktop or mobile version according to the rules of this label (wait for a short while at most)
            t.devtools.beforeLoad(t, url)
            if (!t.destroyed) t.view.loadUrl(url)
        }
    }

    private fun currentUrl(): String? = tab?.view?.url?.takeIf { it.startsWith("http") } ?: _page.value?.url

    fun back() { tab?.view?.takeIf { it.canGoBack() }?.goBack() }
    fun forward() { tab?.view?.takeIf { it.canGoForward() }?.goForward() }
    fun reload() { tab?.view?.reload() }
    fun stop() {
        tab?.view?.stopLoading()
        refresh()
    }

    /** System return key: Go back if the webpage can go back, close the pop-up window if it cannot be opened, otherwise close the current tab. Returns false when there is no open web page. */
    /** Can the current label still retreat within itself. */
    fun canGoBackInTab(): Boolean = tab?.view?.canGoBack() == true

    fun systemBack(): Boolean {
        val v = tab?.view ?: return false
        if (v.canGoBack()) v.goBack() else if (opener != null) closePopup() else closeActiveTab()
        return true
    }

    /** Close all tabs and return to the home page. The tag lent to the task is given to the task for further use (it will not be destroyed after the task accepts it). */
    fun closePage() {
        answerPendingRequests()
        stopFind()
        clearFullscreen()
        probes.values.forEach(main::removeCallbacks)
        probes.clear()
        loginFor.clear()
        opener = null
        tab?.takeIf { it !in openTabs }?.let { popup ->
            if (!loans.closing(popup)) popup.destroy() else handedOff(popup)
        }
        val all = openTabs.toList()
        openTabs.clear()
        all.forEach { t ->
            if (!loans.closing(t)) t.destroy() else handedOff(t)
        }
        loans.withdraw()
        tab = null
        _page.value = null
        _dialog.value = null
        publishTabs()
    }

    /** Open an empty tab and display the start page. */
    fun newTab() {
        if (opener != null) closePopup()
        stopFind()
        clearFullscreen()
        newTopTab()
        _page.value = null
        _dialog.value = null
    }

    /** Change to label [id]; cannot be found. */
    fun selectTab(id: String) {
        val target = openTabs.firstOrNull { it.id == id } ?: return
        if (target === tab && opener == null) return
        if (opener != null) closePopup()
        if (target === tab) return
        stopFind()
        exitFullscreen()
        val prev = tab
        if (prev != null && loans.closing(prev)) {
            openTabs.remove(prev)
            loginFor.remove(prev)
            probes.remove(prev)?.let(main::removeCallbacks)
            handedOff(prev)
        }
        tab = target
        showActive()
        publishTabs()
    }

    /** Close the label [id]; if it is closed, you can change it to the one next to it. If it is not closed, go back to the home page. */
    fun closeTab(id: String) {
        val t = openTabs.firstOrNull { it.id == id } ?: return
        // What is closed is the parent page of the pop-up window: put the pop-up window away first, otherwise it will return to a page that has disappeared when the pop-up window is closed.
        if (t === opener) closePopup()
        if (t === tab) denyPendingPermissions()
        val index = openTabs.indexOf(t)
        openTabs.removeAt(index)
        loginFor.remove(t)
        probes.remove(t)?.let(main::removeCallbacks)
        // Only the lending/viewing tags are subject to the lending logic; closing the background tag should not invalidate the portion of the current page that is allowed to be lent.
        val handed = if (t === tab || loans.current?.tab === t) loans.closing(t) else false
        if (!handed) t.destroy() else handedOff(t)
        if (t === tab) {
            stopFind()
            clearFullscreen()
            tab = openTabs.getOrNull(index) ?: openTabs.lastOrNull()
            if (tab == null) {
                _page.value = null
                _dialog.value = null
                wrapper.baseContext = app
            } else {
                showActive()
            }
        }
        publishTabs()
    }

    /** Close the tab you are looking at (if there is a pop-up window, close the pop-up window first). */
    fun closeActiveTab() {
        if (opener != null) {
            closePopup()
            return
        }
        tab?.let { closeTab(it.id) } ?: run {
            _page.value = null
            publishTabs()
        }
    }

    private fun newTopTab(): WebTab = createTab().also {
        openTabs += it
        tab = it
        loginFor[it] = null
        place()
        publishTabs()
    }

    private fun publishTabs() {
        val active = tab
        _tabs.value = openTabs.map { t ->
            val url = t.view.url?.takeIf { it.startsWith("http") }.orEmpty()
            val title = t.view.title?.takeIf { it.isNotBlank() && it != url } ?: url
            BrowserTab(t.id, title, url, WebUrlPolicy.host(url), t === active)
        }
    }

    /** Hang the tab you are looking at on the interface; open a new tab that has not yet been loaded and return to the start page. */
    private fun showActive() {
        val t = tab ?: run {
            _page.value = null
            return
        }
        place()
        val url = t.view.url
        if (url == null || url.isEmpty() || url == "about:blank") _page.value = null else refresh()
        _dialog.value = t.dialogs.current
    }

    // ---------- Search within page ----------

    /** Open the in-page search bar. */
    fun startFind() {
        if (tab == null) return
        _find.value = FindState(active = true)
    }

    fun setFindQuery(query: String) {
        val v = tab?.view ?: return
        val q = query.trim()
        if (q.isEmpty()) {
            v.clearMatches()
            _find.value = FindState(active = true)
        } else {
            v.findAllAsync(q)
            _find.value = FindState(active = true, query = query, matches = 0, index = 0)
        }
    }

    fun findNext(forward: Boolean) {
        tab?.view?.findNext(forward)
    }

    fun stopFind() {
        tab?.view?.clearMatches()
        _find.value = FindState()
    }

    // ---------- Full screen video ----------

    /** Exit full screen and let the web page resume inline playback. */
    fun exitFullscreen() {
        val f = _fullscreen.value ?: return
        _fullscreen.value = null
        f.callback.onCustomViewHidden()
    }

    private fun clearFullscreen() {
        val f = _fullscreen.value ?: return
        _fullscreen.value = null
        (f.view.parent as? ViewGroup)?.removeView(f.view)
    }

    // ---------- Clear browsing data ----------

    /** Clear selected browsing data. Site data will be logged out of all sites, including those used by MAX to do business. */
    fun clearBrowsingData(history: Boolean, siteData: Boolean, cache: Boolean) {
        if (history) recent.clear()
        if (siteData) {
            runCatching {
                WebTab.cookieManager().removeAllCookies(null)
                WebTab.cookieManager().flush()
                WebTab.webStorage().deleteAllData()
                WebViewDatabase.getInstance(app).clearHttpAuthUsernamePassword()
                sites.clear()
            }
            loginFor.keys.forEach { loginFor[it] = null }
            refresh()
        }
        if (cache) {
            openTabs.forEach { runCatching { it.view.clearCache(true) } }
            tab?.let { runCatching { it.view.clearCache(true) } }
        }
    }

    // The label assigned to the task is no longer here (the view has been linked to its web page display by the task), and the environment has been changed back to App (no interface remains)
    private fun handedOff(t: WebTab) {
        wrapper.baseContext = app
        Log.i(TAG, "browser page ${t.id} handed to the task that borrowed it")
    }

    // ----------Ask MAX on this page ----------

    /** The page I am looking at at the moment (for the explanation of MAX); the web page that is not open is null. */
    fun pageInfo(): com.hmx.assistant.core.agent.AttachedPage.Page? {
        val url = currentUrl()?.takeIf { it.startsWith("http") } ?: return null
        val title = tab?.view?.title?.takeIf { it != url }.orEmpty().ifEmpty { _page.value?.title.orEmpty() }
        return com.hmx.assistant.core.agent.AttachedPage.Page(url, title)
    }

    /** Read the word selected by the user on the page and hand it to [onText](null when nothing is selected or it cannot be read). */
    fun readSelection(onText: (String?) -> Unit) {
        val t = tab ?: return onText(null)
        t.view.evaluateJavascript(SELECTION_SCRIPT) { raw ->
            val text = runCatching { org.json.JSONArray("[$raw]").optString(0) }.getOrNull()
            onText(text?.takeIf { raw != "null" && it.isNotBlank() })
        }
    }

    /** The user asked on this page, which lent the conversation [conversationId] to the next task to run. */
    fun lend(conversationId: String) = loans.offer(conversationId)

    /** The task [runKey] of the dialogue [conversationId] is to pick up the page that was lent to it when it started running; when it was not agreed, the page is gone, or it has been lent, it is null. */
    fun claim(conversationId: String, runKey: String): PageLoans.Loan<WebTab>? =
        loans.claim(conversationId, runKey, tab?.takeIf { !it.destroyed && !it.crashed })

    /** The user touched the page he was looking at (a real touch, not an input sent by MAX himself). */
    fun userTouched() {
        tab?.let(loans::touched)
    }

    /** Answer the page pop-up box. */
    fun answerDialog(accept: Boolean, text: String?) {
        tab?.dialogs?.answer(accept, text)
        _dialog.value = tab?.dialogs?.current
    }

    fun noticeShown() {
        _notice.value = null
    }

    /** The location to be used on a browser page (on an instance of the interface); given to [openHost], [setContainer], [hostStarted], [closeHost]. */
    fun newHost(activity: Context): PageHosts.Host<ViewGroup, Context> = PageHosts.Host(activity)

    /** This is the browser page. */
    fun openHost(host: PageHosts.Host<ViewGroup, Context>) {
        hosts.open(host)
        place()
    }

    /** This is back to the front desk: the web view hangs here. */
    fun hostStarted(host: PageHosts.Host<ViewGroup, Context>) {
        hosts.started(host)
        place()
    }

    /** The container left for the web page here is available ([container]) or gone (null). */
    fun setContainer(host: PageHosts.Host<ViewGroup, Context>, container: ViewGroup?) {
        val old = host.container
        hosts.setContainer(host, container)
        if (old !== container) old?.removeAllViews()
        place()
    }

    /**
     * This point leaves the browser page. Close the webpage when it is the last place and it is not a screen rotation ([keepPage] is false);
     * If it is not the last place, the web page is left elsewhere (the view is changed to another place).
     */
    fun closeHost(host: PageHosts.Host<ViewGroup, Context>, keepPage: Boolean) {
        host.container?.removeAllViews()
        if (hosts.close(host) && !keepPage) closePage() else place()
    }

    /**
     * Hang the web view to the place where it should be hung ([PageHosts.target]), and the environment will be changed to the interface of that place; when there is no place to hang it, take it off, and the environment will be changed back to App
     * (The old interface is not retained).
     */
    private fun place() {
        val v = tab?.view
        val target = hosts.target()
        val container = target?.container
        if (v == null || container == null) {
            v?.let { (it.parent as? ViewGroup)?.removeView(it) }
            wrapper.baseContext = app
            return
        }
        if (v.parent === container) return
        (v.parent as? ViewGroup)?.removeView(v)
        wrapper.baseContext = target.activity
        container.addView(v, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun refusal(url: String): String? {
        WebUrlPolicy.checkNavigable(url) ?: return null
        return if (WebUrlPolicy.external(url) != null) tr(R.string.browser_external_link) else tr(R.string.browser_bad_scheme)
    }

    private fun createTab(): WebTab = WebTab(wrapper, "browser${++tabCount}", OWNER).also { t ->
        t.view.settings.apply {
            builtInZoomControls = true
            displayZoomControls = false
        }
        // Users can see and click with their own hands: the computer version does not have to be zoomed in and out, and can be zoomed in with two fingers.
        t.devtools.setHandOperated(t)
        t.devtools.setModePolicy(t) { host ->
            BrowserIdentity.mobile(loginForMax = loginFor[t] != null, agentMobile = t.devtools.agentWantsMobile(host), userDesktop = modes.isDesktop(host))
        }
        t.view.setFindListener { active, matches, _ ->
            if (t === tab) {
                // activeMatchOrdinal Count from 0; the interface displays counting from 1, and when it is 0, it displays 0
                _find.value = _find.value.copy(
                    matches = matches.coerceAtLeast(0),
                    index = findMatchIndex(active, matches),
                )
            }
        }
        t.listener = listener
    }

    private fun refresh() {
        val t = tab ?: return
        val v = t.view
        val url = v.url?.takeIf { it.isNotEmpty() && it != "about:blank" } ?: _page.value?.url ?: return
        _page.value = BrowserPage(
            url, v.title.orEmpty().takeIf { it != url }.orEmpty(), t.progress, t.loading, v.canGoBack(), v.canGoForward(),
            desktop = !t.devtools.isMobile(t), loginFor = loginFor[t],
        )
    }

    private val listener = object : WebTab.Listener {
        override fun onPageChanged(tab: WebTab) {
            publishTabs()
            val url = tab.view.url
            if (url != null && url.startsWith("http")) tab.view.title?.let { recent.retitle(url, it) }
            if (tab === this@UserBrowser.tab) refresh()
        }

        override fun onPageFinished(tab: WebTab) {
            publishTabs()
            val url = tab.view.url ?: return
            if (!url.startsWith("http")) return
            recent.add(url, tab.view.title?.takeIf { it != url })
            bookmarks.retitle(url, tab.view.title.orEmpty())
            WebTab.cookieManager().flush()
            readName(tab, url)
            scheduleProbe(tab, 0)
            if (tab === this@UserBrowser.tab) refresh()
        }

        override fun onIcon(tab: WebTab, icon: Bitmap) {
            val host = tab.view.url?.takeIf { it.startsWith("http") }?.let(WebUrlPolicy::host) ?: return
            if (icon.width < MIN_ICON_PX || icon.height < MIN_ICON_PX) return
            val side = minOf(maxOf(icon.width, icon.height), MAX_ICON_PX)
            val scaled = runCatching { Bitmap.createScaledBitmap(icon, side, side, true) }.getOrNull() ?: return
            scope.launch {
                val targets = looks.iconTargets(host)
                val saved = withContext(Dispatchers.IO) {
                    targets.filter { h ->
                        runCatching {
                            val f = looks.iconFile(h)
                            f.parentFile?.mkdirs()
                            f.outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        }.getOrDefault(false)
                    }
                }
                saved.forEach(looks::iconSaved)
            }
        }

        /** The user needs to select files for this label: leave it to the interface to pop up the system selector. */
        override fun onFileChooser(tab: WebTab, callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
            if (tab !== this@UserBrowser.tab) return false
            val previous = _filePick.value
            _filePick.value = FilePickRequest(tab, callback, params)
            previous?.callback?.onReceiveValue(null)
            return true
        }

        /** The label that the user sees by himself requires a camera, microphone, etc.: leave it to the interface to ask the user. */
        override fun onPermissionRequest(tab: WebTab, request: PermissionRequest): Boolean {
            if (tab !== this@UserBrowser.tab) return false
            // Only cameras and microphones are connected; MIDI, protected media, etc. are still rejected.
            if (request.resources.none { it == PermissionRequest.RESOURCE_AUDIO_CAPTURE || it == PermissionRequest.RESOURCE_VIDEO_CAPTURE }) return false
            mediaPermissions.replace(request.origin.toString(), request)?.value?.deny()
            return true
        }

        override fun onPermissionRequestCanceled(tab: WebTab, request: PermissionRequest) {
            pagePermission.value?.takeIf { it.value === request }?.let { mediaPermissions.take(it.id) }
        }

        /** The label that the user sees himself needs to be positioned: hand it to the interface and ask the user. */
        override fun onGeolocationRequest(tab: WebTab, origin: String?, callback: GeolocationPermissions.Callback): Boolean {
            if (tab !== this@UserBrowser.tab || origin.isNullOrBlank()) return false
            geoPermission.value?.let { answerGeolocation(it.id, false) }
            locationPermissions.replace(origin, callback)
            return true
        }

        override fun onGeolocationPermissionsHidePrompt(tab: WebTab) {
            if (tab === this@UserBrowser.tab) geoPermission.value?.let { locationPermissions.take(it.id) }
        }

        override fun onDialog(tab: WebTab) {
            if (tab === this@UserBrowser.tab) _dialog.value = tab.dialogs.current
        }

        override fun onFullscreen(tab: WebTab, view: View, callback: WebChromeClient.CustomViewCallback): Boolean {
            if (tab !== this@UserBrowser.tab) return false
            clearFullscreen()
            _fullscreen.value = FullscreenVideo(view, callback)
            return true
        }

        override fun onExitFullscreen(tab: WebTab) {
            if (tab === this@UserBrowser.tab) clearFullscreen()
        }

        override fun onExternalLink(tab: WebTab, link: ExternalLink) {
            if (tab === this@UserBrowser.tab) _notice.value = tr(R.string.browser_blocked_app_link)
        }

        override fun onDownload(tab: WebTab, url: String, userAgent: String, contentDisposition: String?, mime: String?) {
            scope.launch {
                val name = withContext(Dispatchers.IO) { downloads.enqueue(url, userAgent, contentDisposition, mime) }
                _notice.value = if (name != null) tr(R.string.browser_download_started, name) else tr(R.string.browser_download_failed_start)
            }
        }

        override fun onCrashed(tab: WebTab) {
            // Destroyed outside callback
            main.post {
                if (opener != null && tab === this@UserBrowser.tab) closePopup() else closeTab(tab.id)
                _notice.value = tr(R.string.browser_crashed)
            }
        }

        /**
         * The page needs to open a new window (target=_blank, window.open): only the one clicked by the user will be recognized, and only one layer will be opened. A new window is displayed over the current page,
         * The current page remains ([opener]): "Log in with a third-party account" pop-up window. After logging in, the result must be returned to the page that opened it. If the page is gone, it will stop at a white screen.
         * When the pop-up window closes itself, or when there is no way out of the pop-up window, return to the page on which it was opened.
         */
        override fun onCreateWindow(tab: WebTab, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture || tab !== this@UserBrowser.tab || opener != null) return false
            if (tab !in openTabs) return false
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            stopFind()
            val popup = createTab()
            transport.webView = popup.view
            resultMsg.sendToTarget()
            (tab.view.parent as? ViewGroup)?.removeView(tab.view)
            opener = tab
            loginFor[popup] = null
            this@UserBrowser.tab = popup
            place()
            // The one lent to the task is the visible one: then replace it with the pop-up window
            loans.swapped(tab, popup)
            publishTabs()
            return true
        }

        override fun onCloseWindow(tab: WebTab) {
            if (tab === this@UserBrowser.tab) closePopup()
        }
    }

    /** Close the pop-up window and return to the page where it was opened; if there is no pop-up window, return to false. */
    private fun closePopup(): Boolean {
        val o = opener ?: return false
        denyPendingPermissions()
        opener = null
        stopFind()
        clearFullscreen()
        tab?.let { popup ->
            loginFor.remove(popup)
            probes.remove(popup)?.let(main::removeCallbacks)
            loans.swapped(popup, o)
            popup.destroy()
        }
        tab = o
        showActive()
        publishTabs()
        return true
    }

    /**
     * Most of the page scripts draw the account area after loading: stop for a while and then check the login status; wait while it is still loading or the address has changed, at most a few times.
     * Some websites in the registration form can be recorded or deleted according to what is seen; those that do not are only recorded when logged in (the user has logged in to a new website here).
     */
    private fun scheduleProbe(t: WebTab, attempt: Int) {
        probes.remove(t)?.let(main::removeCallbacks)
        val urlThen = t.view.url
        val run = Runnable {
            probes.remove(t)
            if (t.destroyed || (t !in openTabs && t !== tab)) return@Runnable
            if (t.loading || t.view.url != urlThen) {
                if (attempt < PROBE_RETRIES) scheduleProbe(t, attempt + 1)
                return@Runnable
            }
            LoginProbe.probe(t) { host, state ->
                val known = sites.list().any { it.host == host }
                val login = loginFor[t]
                val wasIn = login != null && BrowserFavorites.loggedIn(sites.list(), login)
                when {
                    known -> sites.loginObserved(host, state)
                    state == LoginState.SignedIn -> sites.markLoggedIn(host)
                    else -> Unit
                }
                // When "Login to MAX", you can see that you have logged in: tell the user (the banner is closed with the login status)
                if (login != null && !wasIn && state == LoginState.SignedIn && BrowserFavorites.siteKey(host) == BrowserFavorites.siteKey(login)) {
                    _notice.value = LOGGED_IN_NOTICE
                }
                Log.i(TAG, "browser login probe $host: $state (known=$known)")
            }
        }
        probes[t] = run
        main.postDelayed(run, PROBE_DELAY_MS)
    }

    /** After the page is loaded, read the website name (the website name or title declared on the page) and write it down as [looks]. */
    private fun readName(t: WebTab, url: String) {
        val host = WebUrlPolicy.host(url) ?: return
        if (AddressInput.searchQuery(url, searchEngine.choices.value.all) != null) return
        t.view.evaluateJavascript(SiteNames.SCRIPT) { raw ->
            if (t.destroyed) return@evaluateJavascript
            val (declared, title) = SiteNames.parse(raw) ?: return@evaluateJavascript
            val (name, rank) = SiteNames.pick(declared, title, SiteNames.isHomePage(url)) ?: return@evaluateJavascript
            looks.named(host, name, rank)
        }
    }

    companion object {
        private const val TAG = "MaxUserBrowser"
        /** This tag does not belong to any task. */
        const val OWNER = "user-browser"
        private const val PROBE_DELAY_MS = 1_500L
        private const val PROBE_RETRIES = 3
        private const val CONFIRM_WAIT_MS = 2_500L
        /** The accepted website icon must be at least this big, and the saved website icon must be at most this big (in pixels). */
        private const val MIN_ICON_PX = 16
        private const val MAX_ICON_PX = 128
        val LOGGED_IN_NOTICE: String get() = tr(R.string.browser_logged_in)
        /** The selected words on the page (including the selected paragraph in the input box). */
        private const val SELECTION_SCRIPT = "(function(){var s=window.getSelection();var t=s?String(s):'';" +
            "var a=document.activeElement;if(!t&&a&&typeof a.selectionStart==='number'&&a.type!=='password')" +
            "t=String(a.value||'').substring(a.selectionStart,a.selectionEnd);return t;})()"

        /** The copy that already exists in the process; the browser page that has not been opened is null (do not create a copy for it). */
        fun existing(): UserBrowser? = instance

        @Volatile private var instance: UserBrowser? = null

        fun of(context: Context): UserBrowser =
            instance ?: synchronized(this) { instance ?: UserBrowser(context.applicationContext).also { instance = it } }
    }
}
