package com.hmx.assistant.cap.web

import com.hmx.assistant.core.cap.web.PageText
import com.hmx.assistant.core.cap.web.PageDigest
import com.hmx.assistant.core.cap.web.PageRead
import com.hmx.assistant.core.cap.web.WebBarrier
import com.hmx.assistant.core.cap.web.WebDialogOpen
import com.hmx.assistant.core.cap.web.WebTabCrashed
import com.hmx.assistant.core.cap.web.WebUrlPolicy
import com.hmx.assistant.core.cap.web.SettlePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.min
import com.hmx.assistant.cap.web.WebScreen.Companion.QUIET_MS
import com.hmx.assistant.cap.web.WebScreen.Companion.CAP_MS
import com.hmx.assistant.cap.web.WebScreen.Companion.CONTENT_POLL_MS
import com.hmx.assistant.cap.web.WebScreen.Companion.CONTENT_STABLE_POLLS
import com.hmx.assistant.cap.web.WebScreen.Companion.CONTENT_EMPTY_POLLS
import com.hmx.assistant.cap.web.WebScreen.Companion.CONTENT_CAP_MS
import com.hmx.assistant.cap.web.WebScreen.Companion.CONTENT_AFTER_SCROLL_CAP_MS
import com.hmx.assistant.cap.web.WebScreen.Companion.BACKGROUND_READS
import com.hmx.assistant.cap.web.WebScreen.Companion.backgroundReads
import com.hmx.assistant.cap.web.WebScreen.Companion.BACKGROUND_CRASHED
import com.hmx.assistant.cap.web.WebScreen.Companion.BACKGROUND_DOWNLOAD
import com.hmx.assistant.cap.web.WebScreen.Companion.BACKGROUND_DIALOG
import com.hmx.assistant.cap.web.WebScreen.Companion.NO_POOL
import com.hmx.assistant.cap.web.WebScreen.Companion.NAVIGATE_TIMEOUT_MS
import com.hmx.assistant.cap.web.WebScreen.Companion.CLEARTEXT

// Web screen: extract text by tab and read in the background
/**
 * Wait for the text to be stable before reading the first paragraph ([PageRead.lazy] and offset is 0), scroll a few screens to trigger lazy loading, wait again, and scroll back to the original position after reading;
 * The subsequent segments will not roll if you wait. How to spell the text, how to fold it, and how to judge the quality [PageDigest].
 */
internal suspend fun WebScreen.digestTab(tab: WebTab, req: PageRead): PageText {
    val s = script(tab)
    val first = req.lazy && req.offset == 0
    var lazy: String? = null
    try {
        if (first) {
            contentStable(tab, CONTENT_CAP_MS)
            lazy = s.startLazy()
            if (lazy != null) contentStable(tab, CONTENT_AFTER_SCROLL_CAP_MS)
        }
        val raw = s.digest()
        if (tab.crashed) throw WebTabCrashed(tab.id)
        raw ?: return PageText(url(tab).orEmpty(), title(tab), "", emptyList(), emptyList(), false, null)
        val d = PageDigest.parse(raw)
        val r = PageDigest.render(d, req.unfold)
        val status = tab.httpErrorStatus
        val pageUrl = d.url.ifEmpty { url(tab).orEmpty() }
        val check = WebBarrier.classify(PageDigest.barrierFacts(d, status, WebUrlPolicy.host(pageUrl)))
        val start = req.offset.coerceIn(0, r.text.length)
        val end = min(r.text.length, start + req.maxChars)
        return PageText(
            url = pageUrl, title = d.title, text = r.text.substring(start, end), links = r.links, images = d.images,
            truncated = end < r.text.length, nextOffset = end.takeIf { it < r.text.length },
            quality = PageDigest.quality(d, r, check, status),
        )
    } finally {
        lazy?.let { s.endLazy(it) }
    }
}

/** The text (length, abstract) is considered stable only if it remains unchanged several times in a row, at most [capMs]. */
internal suspend fun WebScreen.contentStable(tab: WebTab, capMs: Long): Boolean = SettlePolicy.contentStable(
    clock, { if (tab.crashed) null else script(tab).contentSample() }, CONTENT_POLL_MS, CONTENT_STABLE_POLLS, CONTENT_EMPTY_POLLS, capMs,
)

/**
 * Open [url] in the temporary background tag to read a paragraph and close it after reading (it will also close if an error occurs or cancels). At most [BACKGROUND_READS] at the same time (all processes).
 * If it cannot be opened, becomes a download, or crashes, it will be placed in [PageText.netError] as it is.
 */
internal suspend fun WebScreen.readInBackground(req: PageRead, url: String): PageText {
    val pool = pool ?: throw UnsupportedOperationException(NO_POOL)
    val task = taskId!!
    return backgroundReads.withPermit {
        val tab = withContext(Dispatchers.Main) { pool.openBackground(task, host.width, host.height) }
        fun failed(error: String) = PageText(url, "", "", emptyList(), emptyList(), false, null, netError = error)
        try {
            tab.load(url, NAVIGATE_TIMEOUT_MS)
            if (!tab.crashed && tab.mainFrameError?.contains(CLEARTEXT) == true && url.startsWith("http://", ignoreCase = true)) {
                tab.load("https://" + url.substring("http://".length), NAVIGATE_TIMEOUT_MS)
            }
            when {
                tab.crashed -> failed(BACKGROUND_CRASHED)
                tab.loadBecameDownload -> failed(BACKGROUND_DOWNLOAD)
                tab.mainFrameError != null -> failed(tab.mainFrameError!!)
                else -> {
                    if (tab.lastLoadFinished) awaitQuiet(tab, QUIET_MS, CAP_MS)
                    // The same level as reading the current tag: the page will not be read when the JS dialog box is playing (the page script will not respond at this time); the temporary tag will be closed immediately, truthfully
                    try { dialogGuard(tab); digestTab(tab, req) } catch (e: WebTabCrashed) { failed(BACKGROUND_CRASHED) } catch (e: WebDialogOpen) { failed(BACKGROUND_DIALOG) }
                }
            }
        } finally {
            withContext(NonCancellable + Dispatchers.Main) { pool.close(tab.id) }
        }
    }
}
