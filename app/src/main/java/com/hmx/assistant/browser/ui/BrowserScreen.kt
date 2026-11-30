package com.hmx.assistant.browser.ui

import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.imePadding
import androidx.compose.runtime.rememberCoroutineScope
import com.hmx.assistant.browser.PageAskMode
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import com.hmx.assistant.ui.components.MaxDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.hmx.assistant.ui.components.MaxTextField
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.hmx.assistant.browser.BrowserFavorites
import com.hmx.assistant.browser.ChooserMimeTypes
import com.hmx.assistant.browser.RecentPages
import com.hmx.assistant.browser.SiteLooks
import com.hmx.assistant.browser.StartPageModel
import com.hmx.assistant.browser.UserBrowser
import com.hmx.assistant.core.cap.web.WebUrlPolicy
import com.hmx.assistant.core.screen.uistate.PageDialog
import com.hmx.assistant.ui.components.PageBackground
import com.hmx.assistant.ui.theme.MaxType

/**
 * Browser page (sidebar "Browser"): When there is no open web page, it is the start page ([BrowserStart]: search box, frequently used websites, recently opened),
 * The webpage opened is ([BrowserPageBar] + webpage + [BrowserToolbar], "more" is [BrowserMoreSheet]).
 * At the bottom of the webpage is "Ask MAX" ([PageAskBar]): Ask on this page, which is lent to the task as its current webpage label; when working, the lower half of the webpage is covered with a dialogue panel
 * ([PagePanel]), a light border lights up around the page ([PageGlow]); when you touch the page MAX, it pauses, and the panel closes up with a small card ([PageCard]), with a "Continue" on top ([PausedBanner]).
 * When selecting text on a web page, there is an additional item "Ask MAX" in the text selection menu, and the selected words are brought in. Status is [PageChat].
 * The system return key first goes back in the web page. If it cannot go back to the start page, press it again on the start page to go back to where you came in.
 * The web page view is placed in the process ([UserBrowser]) and continues to be used when the screen is rotated; it is closed when leaving this page (not a screen rotation, and there is no browser page elsewhere).
 */
@Composable
fun BrowserScreen(
    browser: UserBrowser,
    onBack: () -> Unit,
    /** This is true when opening a link from elsewhere: when this page returns to the end, close the tab and return to the original page, staying on the browser homepage. */
    returnOnClose: Boolean = false,
) {
    val context = LocalContext.current
    var filePickerId by rememberSaveable { mutableStateOf<String?>(null) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val id = filePickerId
        filePickerId = null
        if (id != null) browser.answerFileChooser(id, uri?.let { listOf(it) })
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val id = filePickerId
        filePickerId = null
        if (id != null) browser.answerFileChooser(id, uris)
    }
    var mediaPermissionId by rememberSaveable { mutableStateOf<String?>(null) }
    var locationPermissionId by rememberSaveable { mutableStateOf<String?>(null) }
    val askMediaPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        val id = mediaPermissionId
        mediaPermissionId = null
        if (id != null) browser.answerPagePermission(id, granted.isNotEmpty() && granted.values.all { it })
    }
    val askLocationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
        val id = locationPermissionId
        locationPermissionId = null
        if (id != null) browser.answerGeolocation(id, granted.values.any { it })
    }
    val page by browser.page.collectAsState()
    val dialog by browser.dialog.collectAsState()
    val notice by browser.notice.collectAsState()
    val filePick by browser.filePick.collectAsState()
    val pagePermission by browser.pagePermission.collectAsState()
    val geoPermission by browser.geoPermission.collectAsState()
    val registry by browser.sites.entries.collectAsState()
    val recentPages by browser.recent.entries.collectAsState()
    val edits by browser.favorites.edits.collectAsState()
    val bookmarks by browser.bookmarks.entries.collectAsState()
    val looks by browser.looks.entries.collectAsState()
    val tabs by browser.tabs.collectAsState()
    val find by browser.find.collectAsState()
    val fullscreen by browser.fullscreen.collectAsState()
    val searchEngines by browser.searchEngine.choices.collectAsState()
    val activity = remember(context) { context.findActivity() }
    var moreOpen by rememberSaveable { mutableStateOf(false) }
    var bookmarksOpen by rememberSaveable { mutableStateOf(false) }
    var downloadsOpen by rememberSaveable { mutableStateOf(false) }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var tabsOpen by rememberSaveable { mutableStateOf(false) }
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    var clearOpen by rememberSaveable { mutableStateOf(false) }

    val face = remember(looks) { { host: String -> SiteLooks.faceOf(host, looks, browser.looks::iconFile) } }
    val favorites = remember(edits, registry) { BrowserFavorites.combine(edits, registry) }
    val allRecent = remember(recentPages, looks, searchEngines) { StartPageModel.recentRows(recentPages, { face(it).name }, searchEngines.all) }
    val recent = remember(allRecent) { allRecent.take(RecentPages.START_LIMIT) }
    val toast: (String) -> Unit = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    val scope = rememberCoroutineScope()
    val chat = remember(browser) { PageChat(context.applicationContext, browser, scope) }
    // Changed the page (I haven’t asked on this page yet) and found the next conversation again; closed the page and returned to nothing.
    val pageUrl = page?.url
    LaunchedEffect(pageUrl) { chat.onPage(pageUrl) }
    // The system selector retains the original request ID before returning, and the new request waits until the original selector ends before popping up.
    LaunchedEffect(filePick, filePickerId) {
        val request = filePick ?: return@LaunchedEffect
        if (filePickerId != null || request.started || browser.filePick.value?.id != request.id) return@LaunchedEffect
        request.started = true
        filePickerId = request.id
        val params = request.params
        val types = chooserMimeTypes(params)
        if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) pickFiles.launch(types) else pickFile.launch(types)
    }

    // This browser page: register when you come in, and ask for the web page view when you return to the front desk (when there are two instances of the interface, hang on the visible one),
    // Return it when you leave; close the web page only after leaving it at the last place (not turning the screen)
    val place = remember(browser, activity) { browser.newHost(activity ?: context.applicationContext) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(browser, place, lifecycle) {
        browser.openHost(place)
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_START) browser.hostStarted(place) }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            browser.closeHost(place, keepPage = activity?.isChangingConfigurations == true)
        }
    }
    BackHandler(enabled = page != null || tabs.isNotEmpty()) {
        val leave = returnOnClose && !browser.canGoBackInTab()
        browser.systemBack()
        if (leave) onBack()
    }
    BackHandler(enabled = find.active) { browser.stopFind() }
    LaunchedEffect(notice) {
        notice?.let {
            toast(it)
            browser.noticeShown()
        }
    }

    PageBackground {
        val p = page
        if (p == null) {
            LaunchedEffect(Unit) { moreOpen = false }
            BrowserStart(
                sites = favorites, recent = recent, face = face,
                onBack = onBack,
                onSubmit = { input -> browser.submit(input)?.let(toast) },
                onOpenUrl = { url -> browser.open(url)?.let(toast) },
                onOpenSite = { site -> browser.openFavorite(site)?.let(toast) },
                onRemoveSite = { site ->
                    browser.favorites.remove(site.host)
                    toast(tr(R.string.browser_removed, face(site.host).name))
                },
                onAddHint = { toast(BROWSER_ADD_HINT) },
                onClearRecent = browser.recent::clear,
                bookmarks = bookmarks,
                onOpenBookmark = { b -> browser.open(b.url)?.let(toast) },
                onShowBookmarks = { bookmarksOpen = true },
                onDownloads = { downloadsOpen = true },
                tabsCount = tabs.size,
                onMenu = { menuOpen = true },
                onHistory = { historyOpen = true },
                engine = searchEngines.selected,
                custom = searchEngines.custom,
                onPickEngine = browser.searchEngine::set,
                onAddEngine = browser.searchEngine::addCustom,
                onRemoveEngine = { browser.searchEngine.removeCustom(it.id) },
            )
        } else {
            val host = WebUrlPolicy.host(p.url)
            val loginBanner = p.loginFor != null && !BrowserFavorites.loggedIn(registry, p.loginFor)
            Column(Modifier.fillMaxSize()) {
                BrowserPageBar(
                    p, host?.let(face),
                    onClose = browser::closeActiveTab,
                    onSubmit = { input -> browser.submit(input)?.let(toast) },
                    onReload = browser::reload, onStop = browser::stop,
                    engines = searchEngines.all,
                )
                if (find.active) {
                    BrowserFindBar(
                        find, browser::setFindQuery,
                        onPrev = { browser.findNext(false) }, onNext = { browser.findNext(true) }, onClose = browser::stopFind,
                    )
                }
                if (loginBanner) LoginBanner(desktop = p.desktop, onDone = browser::confirmLogin)
                val mode = chat.mode
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    // The web view is put into this container by UserBrowser (the same one is put into the same one even if the label is changed); the finger press tells the task of the page, and when the text is selected, there is "Ask MAX" in the menu
                    AndroidView(
                        factory = { ctx ->
                            PageFrame(ctx, onTouch = chat::touched, onAsk = { done ->
                                browser.readSelection { text ->
                                    done()
                                    text?.let(chat::askAbout)
                                }
                            }).also { browser.setContainer(place, it) }
                        },
                        modifier = Modifier.fillMaxSize().testTag("browser-page"),
                        onRelease = { browser.setContainer(place, null) },
                    )
                    PageAskOverlay(chat, site = host?.let { face(it).name } ?: p.url, pageTitle = p.title)
                }
                if (mode == PageAskMode.Bar && p.loginFor == null) PageAskBar(chat, Modifier.imePadding())
                BrowserToolbar(
                    p, onBackPage = browser::back, onForward = browser::forward, onHome = browser::closeActiveTab,
                    onShare = { share(context, p.url, p.title)?.let(toast) },
                    onMore = { moreOpen = true },
                )
            }
            if (moreOpen) {
                val favorite = host != null && BrowserFavorites.contains(favorites, host)
                val bookmarked = bookmarks.any { it.url.trim().substringBefore('#') == p.url.trim().substringBefore('#') }
                BrowserMoreSheet(
                    face = host?.let(face), host = host, favorite = favorite, desktop = p.desktop,
                    onDismiss = { moreOpen = false },
                    onReload = browser::reload,
                    onCopy = {
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(p.title.ifBlank { p.url }, p.url))
                        toast(tr(R.string.browser_link_copied))
                    },
                    onOpenOutside = { openOutside(context, p.url)?.let(toast) },
                    bookmarked = bookmarked,
                    onToggleBookmark = {
                        if (bookmarked) {
                            browser.bookmarks.remove(p.url)
                            toast(tr(R.string.browser_unbookmarked))
                        } else if (browser.bookmarks.add(p.url, p.title)) {
                            toast(tr(R.string.browser_bookmarked))
                        }
                    },
                    onDownloads = { downloadsOpen = true },
                    onToggleFavorite = {
                        if (host == null) return@BrowserMoreSheet
                        if (favorite) {
                            browser.favorites.remove(host)
                            toast(tr(R.string.browser_unfavorited))
                        } else {
                            browser.favorites.add(host)
                            toast(tr(R.string.browser_favorited))
                        }
                    },
                    onToggleDesktop = {
                        browser.setDesktop(!p.desktop)
                        toast(if (p.desktop) tr(R.string.browser_switched_mobile) else tr(R.string.browser_switched_desktop))
                    },
                    onTabs = { tabsOpen = true },
                    tabsCount = tabs.size,
                    onHistory = { historyOpen = true },
                    onFind = browser::startFind,
                    onClearData = { clearOpen = true },
                )
            }
        }
    }

    if (bookmarksOpen) {
        BookmarksSheet(
            bookmarks = bookmarks, face = face,
            onDismiss = { bookmarksOpen = false },
            onOpen = { b -> bookmarksOpen = false; browser.open(b.url)?.let(toast) },
            onRemove = { b -> browser.bookmarks.remove(b.url); toast(tr(R.string.browser_unbookmarked)) },
            onRename = { b, title -> browser.bookmarks.rename(b.url, title) },
        )
    }
    if (downloadsOpen) {
        DownloadsSheet(browser.downloads, onDismiss = { downloadsOpen = false })
    }
    val askingAndroid = mediaPermissionId != null || locationPermissionId != null
    pagePermission?.takeUnless { askingAndroid }?.let { req ->
        WebPermissionDialog(
            site = req.origin,
            what = mediaPermissionText(req.value.resources),
            onAllow = allow@{
                if (mediaPermissionId != null || locationPermissionId != null) return@allow
                if (browser.pagePermission.value?.id != req.id) return@allow
                val missing = mediaAndroidPermissions(req.value.resources)
                    .filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
                if (missing.isEmpty()) browser.answerPagePermission(req.id, true) else {
                    mediaPermissionId = req.id
                    askMediaPermissions.launch(missing.toTypedArray())
                }
            },
            onDeny = { browser.answerPagePermission(req.id, false) },
        )
    }
    geoPermission?.takeUnless { askingAndroid || pagePermission != null }?.let { req ->
        WebPermissionDialog(
            site = req.origin,
            what = tr(R.string.browser_permission_location),
            onAllow = allow@{
                if (mediaPermissionId != null || locationPermissionId != null) return@allow
                if (browser.geoPermission.value?.id != req.id) return@allow
                val missing = LOCATION_PERMISSIONS.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
                if (missing.isEmpty()) browser.answerGeolocation(req.id, true) else {
                    locationPermissionId = req.id
                    askLocationPermission.launch(missing.toTypedArray())
                }
            },
            onDeny = { browser.answerGeolocation(req.id, false) },
        )
    }
    if (menuOpen) {
        BrowserMenuSheet(
            tabsCount = tabs.size,
            onDismiss = { menuOpen = false },
            onTabs = { menuOpen = false; tabsOpen = true },
            onHistory = { menuOpen = false; historyOpen = true },
            onClearData = { menuOpen = false; clearOpen = true },
        )
    }
    if (tabsOpen) {
        TabsSheet(
            tabs = tabs,
            onDismiss = { tabsOpen = false },
            onSelect = { id -> tabsOpen = false; browser.selectTab(id) },
            onClose = browser::closeTab,
            onNew = { tabsOpen = false; browser.newTab() },
        )
    }
    if (historyOpen) {
        HistorySheet(
            pages = allRecent, now = System.currentTimeMillis(),
            onDismiss = { historyOpen = false },
            onOpen = { r -> historyOpen = false; browser.open(r.url)?.let(toast) },
            onRemove = { r -> browser.recent.remove(r.url) },
            onClear = browser.recent::clear,
        )
    }
    if (clearOpen) {
        ClearDataSheet(onDismiss = { clearOpen = false }) { history, siteData, cache ->
            browser.clearBrowsingData(history, siteData, cache)
            clearOpen = false
            toast(tr(R.string.browser_data_cleared))
        }
    }

    fullscreen?.let { f ->
        key(f) {
            Dialog(
                onDismissRequest = { browser.exitFullscreen() },
                properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
            ) {
                val view = LocalView.current
                val controller = remember(view) { ViewCompat.getWindowInsetsController(view) }
                DisposableEffect(view) {
                    controller?.hide(WindowInsetsCompat.Type.systemBars())
                    controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    onDispose { controller?.show(WindowInsetsCompat.Type.systemBars()) }
                }
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AndroidView(
                        factory = { ctx ->
                            FrameLayout(ctx).also {
                                (f.view.parent as? ViewGroup)?.removeView(f.view)
                                it.addView(f.view, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                        onRelease = { it.removeView(f.view) },
                    )
                }
            }
        }
    }

    dialog?.let { d -> PageDialogBox(d, browser::answerDialog) }
}

private val LOCATION_PERMISSIONS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

private fun mediaAndroidPermissions(resources: Array<String>): List<String> = buildList {
    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in resources) add(Manifest.permission.RECORD_AUDIO)
    if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in resources) add(Manifest.permission.CAMERA)
}

private fun mediaPermissionText(resources: Array<String>): String = when {
    PermissionRequest.RESOURCE_AUDIO_CAPTURE in resources && PermissionRequest.RESOURCE_VIDEO_CAPTURE in resources ->
        tr(R.string.browser_permission_camera_mic)
    PermissionRequest.RESOURCE_VIDEO_CAPTURE in resources -> tr(R.string.browser_permission_camera)
    else -> tr(R.string.browser_permission_microphone)
}

/** Change the file type given on the webpage to MIME recognized by the system selector; check the system table for the extension, if not, use all types. */
private fun chooserMimeTypes(params: WebChromeClient.FileChooserParams): Array<String> =
    ChooserMimeTypes.of(params.acceptTypes.toList()) { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }.toTypedArray()

@Composable
private fun WebPermissionDialog(site: String, what: String, onAllow: () -> Unit, onDeny: () -> Unit) {
    MaxDialog(
        onDismissRequest = onDeny,
        title = { Text(site) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tr(R.string.browser_permission_ask))
                Text(what, style = MaxType.BodyStrong)
            }
        },
        confirmButton = { TextButton(onClick = onAllow) { Text(tr(R.string.browser_permission_allow)) } },
        dismissButton = { TextButton(onClick = onDeny) { Text(tr(R.string.browser_permission_block)) } },
    )
}

/** System sharing panel: URL, title as theme. The reason is returned when it cannot be opened. */
private fun share(context: Context, url: String, title: String): String? {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
    if (title.isNotBlank()) send.putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TITLE, title)
    return try {
        context.startActivity(Intent.createChooser(send, null))
        null
    } catch (e: ActivityNotFoundException) {
        tr(R.string.browser_no_share_app)
    }
}

/** Leave it to the system's default browser to open. The reason is returned when it cannot be opened. */
private fun openOutside(context: Context, url: String): String? = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    null
} catch (e: ActivityNotFoundException) {
    tr(R.string.browser_no_other_browser)
}

/** Page pop-up box: prompt only "OK"; confirm and leave the page with "Cancel"; input box pop-up box has an input box. */
@Composable
private fun PageDialogBox(d: PageDialog, answer: (Boolean, String?) -> Unit) {
    var input by remember(d) { mutableStateOf(d.defaultText.orEmpty()) }
    val leave = d.kind == PageDialog.BEFORE_UNLOAD
    MaxDialog(
        onDismissRequest = { answer(false, null) },
        title = { Text(if (leave) tr(R.string.browser_leave_q) else tr(R.string.browser_page_says)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (d.message.isNotBlank()) Text(d.message)
                if (leave && d.message.isBlank()) Text(tr(R.string.browser_leave_body))
                if (d.kind == PageDialog.PROMPT) MaxTextField(input, { input = it }, singleLine = true)
            }
        },
        confirmButton = {
            TextButton({ answer(true, if (d.kind == PageDialog.PROMPT) input else null) }) { Text(if (leave) tr(R.string.browser_leave) else tr(R.string.ok_yes)) }
        },
        dismissButton = if (d.kind == PageDialog.ALERT) null else ({ TextButton({ answer(false, null) }) { Text(tr(R.string.cancel)) } }),
    )
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
