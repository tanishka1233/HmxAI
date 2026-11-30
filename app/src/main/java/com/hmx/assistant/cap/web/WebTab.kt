package com.hmx.assistant.cap.web

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Message
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.net.Uri
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.ValueCallback
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.hmx.assistant.core.cap.web.DialogReply
import com.hmx.assistant.core.cap.web.ExternalLink
import com.hmx.assistant.core.cap.web.PageDialogs
import com.hmx.assistant.core.screen.uistate.PageDialog
import com.hmx.assistant.core.cap.web.WebUrlPolicy
import com.hmx.assistant.cap.web.cdp.WebDevtools
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A web page tag: a WebView plus its loading status. The desktop version of the webpage opens by default, and you can switch back to the mobile version by pressing the site (see [WebDevtools]).
 * Must be created in the main thread; [assetLoaders] is only used for web pages that come with App such as local fixtures (one for each domain name).
 * When the system supports multiple configurations, an independent web page configuration named mika is used (Cookie, and the storage is separated from other WebView in the system).
 * Permission requests for the page (positioning, camera, microphone, MIDI, protected media) are silently rejected by default; the interface asks the user for tags that the user sees.
 * Links that jump to App will not jump; downloads will not be accepted yet.
 * The page pop-up box (alert/confirm/prompt, exit page confirmation) does not pop up the system dialog box, enter [dialogs] and other Agent (or the user's own browser page) to reply.
 */
@SuppressLint("SetJavaScriptEnabled")
class WebTab(
    context: Context,
    val id: String,
    ownerTaskId: String,
    private val assetLoaders: List<WebViewAssetLoader> = emptyList(),
    /** The DevTools session entry for this tag; the default is the one in the process. */
    val devtools: WebDevtools = WebDevtools.of(context),
) {
    /** The tag pool receives what happens on tags. All are called back on the main thread. */
    interface Listener {
        fun onPageFinished(tab: WebTab) {}
        fun onCrashed(tab: WebTab) {}
        fun onExternalLink(tab: WebTab, link: ExternalLink) {}
        /** The page needs to open a new window; return true to indicate that it has been accepted (pass WebView of the new label to [resultMsg]). */
        fun onCreateWindow(tab: WebTab, isUserGesture: Boolean, resultMsg: Message): Boolean = false
        /** The new tab that pops up will go to another website for the first time: the tab pool turns it off. */
        fun onPopupRefused(tab: WebTab, url: String) {}
        /** The page needs to close its own window (window.close()). */
        fun onCloseWindow(tab: WebTab) {}
        /** The page triggers downloading (only saves, does not open or install). */
        fun onDownload(tab: WebTab, url: String, userAgent: String, contentDisposition: String?, mime: String?) {}
        /** The page address, title or loading progress has changed (refresh the address bar and progress bar for visible tags). */
        fun onPageChanged(tab: WebTab) {}
        /** A box pops up on the page, please note it in [dialogs] and wait for a reply. */
        fun onDialog(tab: WebTab) {}
        /** Received the favicon for the current page. */
        fun onIcon(tab: WebTab, icon: Bitmap) {}
        /** The user needs to select files for the tags he or she sees: the system selector pops up from the interface, and [callback] receives the selected file (cancel to null). Return true to continue. */
        fun onFileChooser(tab: WebTab, callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean = false
        /** The tags that the user sees by themselves require a camera, microphone, etc.: the interface asks the user, [request] and the interface agrees or rejects. Return true to continue. */
        fun onPermissionRequest(tab: WebTab, request: PermissionRequest): Boolean = false
        fun onPermissionRequestCanceled(tab: WebTab, request: PermissionRequest) {}
        /** The tags viewed by the user themselves need to be positioned: the interface asks the user, [callback] and the interface responds. Return true to continue. */
        fun onGeolocationRequest(tab: WebTab, origin: String?, callback: GeolocationPermissions.Callback): Boolean = false
        fun onGeolocationPermissionsHidePrompt(tab: WebTab) {}
        /** If the web page wants to play the video in full screen: the interface covers [view] to the entire screen, and the callback is retained and handed over to the caller when exiting. Return true to continue. */
        fun onFullscreen(tab: WebTab, view: View, callback: WebChromeClient.CustomViewCallback): Boolean = false
        /** The web page needs to exit full screen. */
        fun onExitFullscreen(tab: WebTab) {}
    }

    /**
     * web_upload The file that is placed here first and is to be handed over to the page file selection box (content:// address of the workspace file);
     * Take it once when the selection box pops up. If there are no documents to be submitted, the selection box is directly canceled. Only read and write on the main thread.
     */
    var pendingUpload: List<Uri>? = null

    /** The number of times the selection box was popped up on the page but there were no pending documents (cancelled). */
    var choosersRefused: Int = 0
        private set

    /** Which task does this label belong to (the user's own browser page has its own number); when the user closes the page lent to the task and the task accepts it, it changes to that task. */
    var ownerTaskId: String = ownerTaskId
        internal set

    val view: WebView = WebView(context)

    /** The page popup waiting for a reply on this label. */
    val dialogs = PageDialogs()

    var listener: Listener? = null

    /** When the page pops up, it is the address of the page that opened it. The pop-up tab can only navigate within this website for life. */
    var popupOpener: String? = null

    // The pop-up tag has already been loaded on the page of the same site: if you want to go to another website later, just block that navigation and no longer close the tag.
    private var popupCommitted = false
    /** The proxy authentication retry limit of the current main document (only moved on the main thread). */
    private val proxyAuth = WebProxyAuth()

    /** Whether the main document is loading. Only read and write on the main thread. */
    var loading: Boolean = false
        private set

    /** The loading progress of the main document (0–100). Only read and write on the main thread. */
    var progress: Int = 0
        private set

    /** Did the latest [load] wait until the loading is completed (including the error page); the timeout is false. */
    var lastLoadFinished: Boolean = false
        private set

    /** The latest HTTP error status of the main document (4xx/5xx); cannot be obtained or there is no error as null. */
    var httpErrorStatus: Int? = null
        private set

    /** The error code given by the browser when the main document was not opened last time (such as net::ERR_NAME_NOT_RESOLVED); when it was opened or there was no error, it was null. */
    var mainFrameError: String? = null
        private set

    /** The page became a download during the most recent [load] period (the main document is a file). */
    var loadBecameDownload: Boolean = false
        private set

    /** The most recently blocked hop App link; [load] is cleared at the beginning. */
    var lastExternalLink: ExternalLink? = null
        private set

    /** [destroy] is followed by true. */
    @Volatile var destroyed: Boolean = false
        private set

    /** After the rendering process crashes or is recycled by the system, it becomes true. The tag can no longer be used and will be reopened by the upper layer. */
    @Volatile var crashed: Boolean = false
        private set

    /** The rendering process did not crash by itself, but was recovered by the system to free up memory ([crashed] and true at the same time. */
    @Volatile var reclaimed: Boolean = false
        private set

    private var pending: CompletableDeferred<Boolean>? = null
    // After initiating a new load, it will wait until its own onPageStarted before recognizing onPageFinished. The late completion callback of the last navigation does not count.
    private var armed = false
    private var mainFrameFailed = false
    private var mainUrl: String? = null

    init {
        // Configuration should be set before WebView does anything else
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
            ProfileStore.getInstance().getOrCreateProfile(PROFILE)
            WebViewCompat.setProfile(view, PROFILE)
        }
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            @Suppress("DEPRECATION")
            saveFormData = false
            setGeolocationEnabled(false)
            // The new window is handed to the tag pool through onCreateWindow; the script cannot open the window by itself without user operation.
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
        }
        devtools.prepare(this, context)
        // The third party Cookie is closed (adjudicated); if there are subsequent sites that need to be determined separately
        cookieManager().setAcceptThirdPartyCookies(view, false)
        view.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(v: WebView, request: WebResourceRequest): WebResourceResponse? =
                assetLoaders.firstNotNullOfOrNull { it.shouldInterceptRequest(request.url) }

            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                if (request.isForMainFrame && refusePopup(url)) return true
                // Links that jump to App (intent:, custom protocols, app stores) will not jump; only those in the main document will be told to the tag pool (silent blocking in sub-frames)
                WebUrlPolicy.external(url)?.let { link ->
                    if (request.isForMainFrame) {
                        lastExternalLink = link
                        listener?.onExternalLink(this@WebTab, link)
                    }
                    return true
                }
                return false
            }

            override fun onPageStarted(v: WebView, url: String?, favicon: Bitmap?) {
                // The first navigation of the pop-up window may not go through shouldOverrideUrlLoading: and check again here
                if (url != null && refusePopup(url)) {
                    v.stopLoading()
                    return
                }
                proxyAuth.onPageStarted()
                loading = true
                armed = true
                mainFrameFailed = false
                mainFrameError = null
                httpErrorStatus = null
                mainUrl = url
                devtools.onPageStarted(this@WebTab, url)
                listener?.onPageChanged(this@WebTab)
            }

            override fun doUpdateVisitedHistory(v: WebView, url: String?, isReload: Boolean) {
                listener?.onPageChanged(this@WebTab)
            }

            // Check the website of the pop-up window again when the page starts to display (the last step when the first two may be bypassed)
            override fun onPageCommitVisible(v: WebView, url: String?) {
                if (url != null && refusePopup(url)) v.stopLoading()
            }

            override fun onPageFinished(v: WebView, url: String?) {
                if (!armed) return
                loading = false
                finish(!mainFrameFailed)
                listener?.onPageFinished(this@WebTab)
            }

            override fun onReceivedError(v: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    mainFrameFailed = true
                    mainFrameError = error.description?.toString()?.takeIf { it.isNotBlank() } ?: "net::error ${error.errorCode}"
                }
            }

            override fun onReceivedHttpError(v: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame) {
                    httpErrorStatus = response.statusCode
                    mainFrameFailed = true
                }
            }

            // The network agent requires an account and password: only answer the HTTP agent in Settings › Network Agent. If you have answered it several times and are still asking (the account and password are incorrect), you will not answer again;
            // Don’t fill in the website’s own login box here
            override fun onReceivedHttpAuthRequest(v: WebView, handler: HttpAuthHandler, host: String?, realm: String?) {
                val credentials = proxyAuth.credentialsFor(host)
                if (credentials == null) {
                    handler.cancel()
                    return
                }
                handler.proceed(credentials.first, credentials.second)
            }

            // If there is a problem with the certificate, we will not continue.
            override fun onReceivedSslError(v: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                if (error.url == mainUrl) {
                    mainFrameFailed = true
                    mainFrameError = "certificate_error ${error.primaryError}"
                }
            }

            // Return true so that the entire App will not be killed; the tag will be invalid and destroyed by the tag pool
            override fun onRenderProcessGone(v: WebView, detail: RenderProcessGoneDetail): Boolean {
                Log.w(TAG, "renderer gone for tab $id crashed=${detail.didCrash()}")
                crashed = true
                reclaimed = !detail.didCrash()
                loading = false
                (view.parent as? ViewGroup)?.removeView(view)
                finish(false)
                listener?.onCrashed(this@WebTab)
                return true
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(v: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                if (resultMsg == null) return false
                return listener?.onCreateWindow(this@WebTab, isUserGesture, resultMsg) ?: false
            }

            override fun onCloseWindow(window: WebView) {
                listener?.onCloseWindow(this@WebTab)
            }

            override fun onProgressChanged(v: WebView, newProgress: Int) {
                progress = newProgress
                listener?.onPageChanged(this@WebTab)
            }

            override fun onReceivedTitle(v: WebView, title: String?) {
                listener?.onPageChanged(this@WebTab)
            }

            override fun onReceivedIcon(v: WebView, icon: Bitmap?) {
                if (icon != null) listener?.onIcon(this@WebTab, icon)
            }

            // Page pop-up box: write down and return (return true means handling it yourself, the system does not pop up the box), does not occupy the interface thread; the page script stops before replying
            override fun onJsAlert(v: WebView, url: String?, message: String?, result: JsResult): Boolean =
                held(PageDialog.ALERT, message, null, result)

            override fun onJsConfirm(v: WebView, url: String?, message: String?, result: JsResult): Boolean =
                held(PageDialog.CONFIRM, message, null, result)

            override fun onJsPrompt(v: WebView, url: String?, message: String?, defaultValue: String?, result: JsPromptResult): Boolean =
                held(PageDialog.PROMPT, message, defaultValue, result)

            override fun onJsBeforeUnload(v: WebView, url: String?, message: String?, result: JsResult): Boolean =
                held(PageDialog.BEFORE_UNLOAD, message, null, result)

            // The user may not be able to see this label, and the user will not be asked to agree; the label that the user sees himself will be asked by the interface.
            override fun onPermissionRequest(request: PermissionRequest) {
                if (listener?.onPermissionRequest(this@WebTab, request) == true) return
                request.deny()
            }

            override fun onPermissionRequestCanceled(request: PermissionRequest) {
                listener?.onPermissionRequestCanceled(this@WebTab, request)
            }

            override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
                if (callback != null && listener?.onGeolocationRequest(this@WebTab, origin, callback) == true) return
                callback?.invoke(origin, false, false)
            }

            override fun onGeolocationPermissionsHidePrompt() {
                listener?.onGeolocationPermissionsHidePrompt(this@WebTab)
            }

            // File selection box: agent First use web_upload to place the workspace file in advance (clear it immediately after taking it away); the user's own label interface pops up the system selector
            // Full screen video: the side of the video that is given to the visible label covers the entire screen; exit immediately if no one picks up the video
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (listener?.onFullscreen(this@WebTab, view, callback) == true) return
                callback.onCustomViewHidden()
            }

            override fun onHideCustomView() {
                listener?.onExitFullscreen(this@WebTab)
            }

            // File selection box: only hand over web_upload workspace files that have been placed in advance, and clear them immediately after taking them; cancel if there are no files left, and the system selector will not pop up
            override fun onShowFileChooser(v: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                val files = pendingUpload
                pendingUpload = null
                if (!files.isNullOrEmpty()) {
                    val picked = if (params.mode == FileChooserParams.MODE_OPEN_MULTIPLE) files else files.take(1)
                    callback.onReceiveValue(picked.toTypedArray())
                    return true
                }
                if (listener?.onFileChooser(this@WebTab, callback, params) == true) return true
                choosersRefused++
                callback.onReceiveValue(null)
                return true
            }
        }
        // The download is not accepted yet and will be taken over by the download module.
        // The download is handed over to the tag pool (dropped into the workspace); the file is not opened or installed.
        view.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            val l = listener
            if (l == null) Log.i(TAG, "download ignored on tab $id: ${url.take(80)}")
            else l.onDownload(this, url, userAgent.orEmpty(), contentDisposition, mimetype)
            // The navigation that is waiting for loading becomes a download: the page will not be loaded again and there is no need to wait for timeout.
            if (pending != null) {
                loadBecameDownload = true
                loading = false
                finish(false)
            }
        }
    }

    /** Note the page pop-up box; the reply is handed to the browser in the main thread (JsResult can only reply once). */
    private fun held(kind: String, message: String?, defaultText: String?, result: JsResult): Boolean {
        val text = message.orEmpty().take(PageDialog.MAX_MESSAGE)
        dialogs.open(PageDialog(kind, text, defaultText?.take(PageDialog.MAX_MESSAGE)), object : DialogReply {
            override fun accept(text: String?) {
                view.post { if (result is JsPromptResult && text != null) result.confirm(text) else result.confirm() }
            }
            override fun dismiss() {
                view.post { result.cancel() }
            }
        })
        Log.i(TAG, "page dialog $kind held on tab $id")
        listener?.onDialog(this)
        // Loading pop-up box: The page has stopped here, and the loading wait will no longer wait until it times out.
        if (pending != null) finish(true)
        return true
    }

    /**
     * If the pop-up tab needs to navigate to a different website than the page that opened it (except about:blank): block. The cross tag pool has not yet been loaded on the same site page and the tag pool has been turned off.
     * Then only this navigation will be blocked.
     */
    private fun refusePopup(url: String): Boolean {
        val opener = popupOpener ?: return false
        if (url == "about:blank" || WebUrlPolicy.sameSite(opener, url)) {
            if (url != "about:blank") popupCommitted = true
            return false
        }
        if (!popupCommitted) listener?.onPopupRefused(this, url)
        else Log.i(TAG, "popup tab $id kept on its site, refused ${url.take(80)}")
        return true
    }

    private fun finish(ok: Boolean) {
        pending?.complete(ok)
        pending = null
        armed = false
    }

    /** Open the URL and wait for the main document to load; timeout, main document error, or HTTP 4xx/5xx returns false. Only http/https URLs are accepted. */
    suspend fun load(url: String, timeoutMs: Long = 20_000): Boolean = withContext(Dispatchers.Main) {
        if (crashed) return@withContext false
        WebUrlPolicy.checkNavigable(url)?.let {
            Log.w(TAG, "refused to load a non-web address on tab $id: $it")
            lastLoadFinished = false
            return@withContext false
        }
        // Set up the desktop simulation before navigating for the first time (if the connection fails, wait at most for a short while and open it as usual)
        devtools.beforeLoad(this@WebTab, url)
        if (crashed || destroyed) return@withContext false
        finish(false)
        lastExternalLink = null
        lastLoadFinished = false
        mainFrameError = null
        loadBecameDownload = false
        val done = CompletableDeferred<Boolean>()
        pending = done
        loading = true
        view.loadUrl(url)
        val ok = withTimeoutOrNull(timeoutMs) { done.await() }
        lastLoadFinished = ok != null
        if (ok == null) {
            if (pending === done) finish(false)
            view.stopLoading()
            loading = false
        }
        ok ?: false
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        dialogs.close()
        devtools.release(this)
        listener = null
        finish(false)
        (view.parent as? ViewGroup)?.removeView(view)
        view.stopLoading()
        view.destroy()
    }

    companion object {
        private const val TAG = "MaxWebTab"
        private const val PROFILE = "mika"

        /**
         * The Cookie library where the web page login data is located: When supporting multiple configurations, it is configured by mika, otherwise it is the default. Called by the main thread.
         * When multiple configurations are not supported, it is shared with any other WebView in this App process: There must be no other WebView in App to handle website login, otherwise the login status will be mixed together.
         */
        fun cookieManager(): CookieManager =
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                ProfileStore.getInstance().getOrCreateProfile(PROFILE).cookieManager
            } else {
                CookieManager.getInstance()
            }

        /** Web storage with the same configuration as [cookieManager] (localStorage, IndexedDB, etc.). Called by the main thread. */
        fun webStorage(): WebStorage =
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
                ProfileStore.getInstance().getOrCreateProfile(PROFILE).webStorage
            } else {
                WebStorage.getInstance()
            }
    }
}
