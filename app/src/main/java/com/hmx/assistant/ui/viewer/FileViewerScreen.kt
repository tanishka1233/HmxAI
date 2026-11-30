package com.hmx.assistant.ui.viewer

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.hmx.assistant.R
import com.hmx.assistant.ui.FindHighlight
import com.hmx.assistant.ui.LocalFindHighlight
import com.hmx.assistant.ui.MarkdownBlock
import com.hmx.assistant.ui.MarkdownDocument
import com.hmx.assistant.ui.components.BarIconButton
import com.hmx.assistant.ui.components.ButtonKind
import com.hmx.assistant.ui.components.ButtonSize
import com.hmx.assistant.ui.components.MaxButton
import com.hmx.assistant.ui.components.PageBackground
import com.hmx.assistant.ui.components.TopBar
import com.hmx.assistant.ui.theme.MaxColors
import com.hmx.assistant.ui.theme.MaxIcons
import com.hmx.assistant.ui.theme.MaxShapes
import com.hmx.assistant.ui.theme.MaxTheme
import com.hmx.assistant.ui.theme.MaxType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** Text class and Markdown can read up to this many bytes, and only the first part will be displayed after more. */
private const val TEXT_CAP = 1 shl 20

/** If the longest side of the picture is decoded, it will be reduced proportionally to prevent the large picture from filling up the memory. */
private const val IMAGE_MAX_SIDE = 4096

/** The number of lines of each text paragraph: Long text is put into the lazy loading list in segments, and only the visible paragraphs are arranged. */
private const val LINES_PER_CHUNK = 200

/** When jumping to the hit point, leave a little space above it so you can see the context. */
private val FindTopMargin = 8.dp

private val MonoText = MaxType.Hint.copy(fontFamily = FontFamily.Monospace)

/** The content read in;PDF is not here, it is read and drawn page by page. */
private sealed interface Loaded {
    data class Text(val text: String, val truncated: Boolean) : Loaded
    data class Html(val html: String) : Loaded
    class Picture(val bitmap: Bitmap) : Loaded
}

/**
 * File viewing page: The top bar is return, file name and "Share" and "Open with other applications"; press [kind] below to display the content.
 * Text and Markdown can also be searched within the page and the full text can be copied with one click. The entrance is in the top bar.
 * When [kind] is null (a type not recognized here), just say one sentence and give "Open with another application".
 */
@Composable
fun FileViewerScreen(uri: Uri, name: String, kind: ViewerKind?, onBack: () -> Unit) {
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val openElsewhere = { FileViewer.openElsewhere(context, uri, name) }
    val find = remember { FindState() }
    val closeFind = {
        find.close()
        focus.clearFocus()
    }
    // When search is open, the return key first closes the search bar instead of exiting the view page.
    BackHandler(enabled = find.active, onBack = closeFind)

    // PDF Use your own loader; read other types here, search and copy in the top bar to know if there is any content available
    val loaded by produceState<Result<Loaded>?>(null, uri, kind) {
        if (kind == null || kind == ViewerKind.Pdf) return@produceState
        value = withContext(Dispatchers.IO) { runCatching { load(context, uri, kind) } }
    }
    val content = loaded?.getOrNull() as? Loaded.Text
    val text = content?.text?.takeIf { it.isNotEmpty() }
    val truncated = content?.truncated == true

    PageBackground {
        Column(Modifier.fillMaxSize().imePadding()) {
            TopBar(name, MaxIcons.Back, onBack, stringResource(R.string.back), right = {
                if (text != null) {
                    BarIconButton(MaxIcons.Search, stringResource(R.string.viewer_find), {
                        if (find.active) closeFind() else find.open()
                    })
                    BarIconButton(MaxIcons.Copy, stringResource(R.string.viewer_copy), { copyText(context, name, text, truncated) })
                }
                BarIconButton(MaxIcons.Share, stringResource(R.string.share), { FileViewer.share(context, uri, name) })
                BarIconButton(MaxIcons.External, stringResource(R.string.viewer_open_elsewhere), openElsewhere)
            })
            if (find.active && text != null) {
                ViewerFindBar(find, onQuery = find::updateQuery, onClose = closeFind)
            }
            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                val result = loaded
                when (kind) {
                    null -> Failure(stringResource(R.string.viewer_unsupported), openElsewhere, Modifier.testTag("viewer.unsupported"))
                    ViewerKind.Pdf -> PdfView(uri, openElsewhere)
                    else -> when {
                        result == null -> Loading()
                        result.isFailure -> Failure(stringResource(R.string.viewer_read_error), openElsewhere)
                        else -> when (val l = result.getOrThrow()) {
                            is Loaded.Html -> HtmlView(l.html)
                            is Loaded.Picture -> PictureView(l.bitmap)
                            is Loaded.Text -> if (kind == ViewerKind.Markdown) MarkdownView(l, find) else PlainTextView(l, find)
                        }
                    }
                }
            }
        }
    }
}

private fun load(context: Context, uri: Uri, kind: ViewerKind): Loaded = when (kind) {
    ViewerKind.Html -> Loaded.Html(open(context, uri).use { it.readBytes() }.toString(Charsets.UTF_8))
    ViewerKind.Image -> Loaded.Picture(
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > IMAGE_MAX_SIDE) {
                val f = IMAGE_MAX_SIDE.toFloat() / longest
                decoder.setTargetSize((info.size.width * f).roundToInt().coerceAtLeast(1), (info.size.height * f).roundToInt().coerceAtLeast(1))
            }
        },
    )
    else -> {
        // Read one more byte to determine whether it has been truncated; if it is truncated in the middle of a multi-byte character, the decoding will be replaced by a substitution character, which will not affect the previous content.
        val bytes = open(context, uri).use { input ->
            val buf = ByteArray(TEXT_CAP + 1)
            var n = 0
            while (n < buf.size) {
                val r = input.read(buf, n, buf.size - n)
                if (r < 0) break
                n += r
            }
            buf.copyOf(n)
        }
        val truncated = bytes.size > TEXT_CAP
        val text = String(bytes, 0, minOf(bytes.size, TEXT_CAP), Charsets.UTF_8).removePrefix("\uFEFF")
        Loaded.Text(text, truncated)
    }
}

private fun open(context: Context, uri: Uri) =
    context.contentResolver.openInputStream(uri) ?: error("Could not open $uri")

/** Put the text on the clipboard; say it when it's too long and don't pretend it was copied; tell the truth when you've only read part of the file. */
private fun copyText(context: Context, name: String, text: String, truncated: Boolean) {
    val copied = runCatching {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(name, text))
    }.isSuccess
    val message = when {
        !copied -> R.string.viewer_copy_failed
        truncated -> R.string.viewer_copied_part
        else -> R.string.viewer_copied
    }
    Toast.makeText(context, context.getString(message), Toast.LENGTH_SHORT).show()
}

// ---------- Search bar ----------

/** In-page search bar: Automatically search after input, display the number/total number, previous, next, close. */
@Composable
private fun ViewerFindBar(find: FindState, onQuery: (String) -> Unit, onClose: () -> Unit) {
    val c = MaxTheme.colors
    val focusManager = LocalFocusManager.current
    var text by remember { mutableStateOf(find.query) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(text) {
        delay(200)
        onQuery(text)
    }
    Row(
        Modifier.fillMaxWidth().background(c.surface).padding(horizontal = 8.dp, vertical = 6.dp).testTag("viewer-find"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            Modifier.weight(1f).height(40.dp).background(c.fill, MaxShapes.Pill).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(MaxIcons.Search, null, Modifier.size(16.dp), tint = c.ink3)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (text.isEmpty()) {
                    Text(stringResource(R.string.viewer_find_hint), style = MaxType.Body, color = c.ink3, maxLines = 1)
                }
                BasicTextField(
                    text, { text = it },
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp).focusRequester(focus).testTag("viewer-find-input"),
                    singleLine = true,
                    textStyle = MaxType.Body.copy(color = c.ink),
                    cursorBrush = SolidColor(c.accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                )
            }
        }
        val count = when {
            find.query.isEmpty() -> ""
            find.count == 0 -> stringResource(R.string.viewer_find_no_matches)
            find.more -> "${find.index + 1}/${find.count}+"
            else -> "${find.index + 1}/${find.count}"
        }
        if (count.isNotEmpty()) {
            Text(
                count, style = MaxType.Hint, color = c.ink3, maxLines = 1,
                modifier = Modifier.padding(horizontal = 2.dp).testTag("viewer-find-count"),
            )
        }
        FindAction(MaxIcons.Back, stringResource(R.string.viewer_find_prev), "viewer-find-prev", find::prev)
        FindAction(MaxIcons.Forward, stringResource(R.string.viewer_find_next), "viewer-find-next", find::next)
        FindAction(MaxIcons.Close, stringResource(R.string.viewer_find_close), "viewer-find-close", onClose)
    }
}

@Composable
private fun FindAction(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, Modifier.size(17.dp), tint = MaxTheme.colors.ink3) }
}

/** The background color of the hit point: use solid color for the current point, and lighter colors for the rest. */
private fun findColors(c: MaxColors): Pair<Color, Color> =
    c.warnSolid.copy(alpha = if (c.isDark) 0.45f else 0.32f) to c.warnSolid

// ---------- Various contents ----------

/**
 * Markdown: Lazy loading in chunks (large files are no longer queued at once), using the same parser and chunk style as in the dialog.
 * When searching, the hit location is marked with a color, and the "next location" scrolls to the block where the hit is.
 */
@Composable
private fun MarkdownView(l: Loaded.Text, find: FindState) {
    val c = MaxTheme.colors
    val (soft, strong) = findColors(c)
    MarkdownDocument(l.text) { blocks ->
        val finds = remember(blocks, find.query) { findInBlocks(blocks, find.query) }
        LaunchedEffect(finds) { find.report(finds.hits.size, finds.more) }
        val current = finds.hits.getOrNull(find.index)
        val list = rememberLazyListState()
        LaunchedEffect(current, find.active) {
            val hit = current ?: return@LaunchedEffect
            list.scrollToItem(hit.block + if (l.truncated) 1 else 0)
        }
        val highlight = remember(find.query, current, soft, strong) {
            if (find.query.isEmpty()) null
            else FindHighlight(find.query, soft, strong, current?.text, current?.occurrence ?: 0)
        }
        CompositionLocalProvider(LocalFindHighlight provides highlight) {
            LazyColumn(
                Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).testTag("viewer.markdown"),
                state = list,
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (l.truncated) item { TruncatedNote(Modifier.padding(bottom = 4.dp)) }
                itemsIndexed(blocks) { _, block -> MarkdownBlock(block, MaxType.Body) }
            }
        }
    }
}

/**
 * Equal width, selectable; put into the lazy loading list in sections by line, and only the visible part of long files will be arranged. Long lines are automatically wrapped.
 * Find the color of the hit point; when jumping to a certain place, first scroll to the paragraph where it is located, and then move to that line according to the text layout result.
 */
@Composable
private fun PlainTextView(l: Loaded.Text, find: FindState) {
    val c = MaxTheme.colors
    val chunks = remember(l.text) { l.text.lines().chunked(LINES_PER_CHUNK).map { it.joinToString("\n") } }
    val finds = remember(chunks, find.query) { findInChunks(chunks, find.query) }
    LaunchedEffect(finds) { find.report(finds.hits.size, finds.more) }
    val current = finds.hits.getOrNull(find.index)
    val list = rememberLazyListState()
    val layouts = remember { mutableStateMapOf<Int, TextLayoutResult>() }
    // The typesetting results are only used to align the hit line during the search. They are discarded after the search. Do not let the typesetting of the entire document remain in the memory.
    LaunchedEffect(find.active) { if (!find.active) layouts.clear() }
    val density = LocalDensity.current
    val (soft, strong) = findColors(c)
    LaunchedEffect(current, find.active) {
        val hit = current ?: return@LaunchedEffect
        val item = hit.chunk + if (l.truncated) 1 else 0
        list.scrollToItem(item)
        // The paragraph may be higher than the screen (or it may be at the end of the file and cannot be scrolled to the top): wait for this paragraph to be laid out, and then move it to the hit line according to its position in the viewport.
        val layout = withTimeoutOrNull(1_000) { snapshotFlow { layouts[hit.chunk] }.filterNotNull().first() } ?: return@LaunchedEffect
        val box = runCatching { layout.getBoundingBox(hit.range.first) }.getOrNull() ?: return@LaunchedEffect
        val itemTop = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == item }?.offset ?: 0
        list.scrollBy(itemTop + box.top - with(density) { FindTopMargin.toPx() })
    }
    SelectionContainer {
        LazyColumn(
            Modifier.fillMaxSize().testTag("viewer.text"),
            state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 24.dp),
        ) {
            if (l.truncated) item { TruncatedNote(Modifier.padding(bottom = 12.dp)) }
            itemsIndexed(chunks) { index, chunk ->
                val focused = current?.takeIf { it.chunk == index }?.range
                val ranges = finds.byChunk[index].orEmpty()
                val shown = remember(chunk, ranges, focused, soft, strong) { chunk.withFind(ranges, focused, soft, strong) }
                Text(shown, style = MonoText, color = c.ink, onTextLayout = { if (find.active) layouts[index] = it })
            }
            item { Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars)) }
        }
    }
}

/** Mark [ranges] with a background color; use a dark color for [focused] so that you can easily see where you are currently parked. */
private fun String.withFind(ranges: List<IntRange>, focused: IntRange?, soft: Color, strong: Color): AnnotatedString =
    if (ranges.isEmpty()) AnnotatedString(this) else buildAnnotatedString {
        append(this@withFind)
        ranges.forEach { addStyle(SpanStyle(background = if (it == focused) strong else soft), it.first, it.last + 1) }
    }

/** Web page: A new WebView, the script is opened, can be zoomed in and out with two fingers, and typeset according to the wide viewport; click the link and let the system process it. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun HtmlView(html: String) {
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                setBackgroundColor(android.graphics.Color.WHITE)
                loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
            }
        },
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).testTag("viewer.html"),
        onRelease = { it.destroy() },
    )
}

/** Picture: Fill the visible area (proportionally), zoom with two fingers, drag with one finger after zooming in, double-click to enlarge or restore. */
@Composable
private fun PictureView(bitmap: Bitmap) {
    val zoom = remember { Zoom() }
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    Image(
        image, null,
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).testTag("viewer.image")
            .pointerInput(zoom) { detectTapGestures(onDoubleTap = { zoom.toggle() }) }
            .zoomable(zoom, panWithOneFinger = true),
        contentScale = ContentScale.Fit,
    )
}

// ---------- PDF ----------

/** The original size of each opened PDF: page should be read first (used for typesetting), and the pages should be drawn one by one (the renderer can only open one page at the same time). */
private class PdfDoc(private val fd: ParcelFileDescriptor) {
    private val renderer = PdfRenderer(fd)
    private val lock = Mutex()
    val sizes: List<IntSize> = (0 until renderer.pageCount).map { i -> renderer.openPage(i).use { IntSize(it.width, it.height) } }

    suspend fun render(index: Int, widthPx: Int): Bitmap = lock.withLock {
        withContext(Dispatchers.IO) {
            renderer.openPage(index).use { page ->
                val height = (widthPx.toFloat() * page.height / page.width).roundToInt().coerceAtLeast(1)
                Bitmap.createBitmap(widthPx, height, Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(android.graphics.Color.WHITE)
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
    }

    /** Wait until you finish drawing the page on hand before closing it. */
    fun close() {
        CoroutineScope(Dispatchers.IO).launch {
            lock.withLock {
                runCatching { renderer.close() }
                runCatching { fd.close() }
            }
        }
    }
}

/** PDF:The pages are arranged in a column according to the screen width, and only the visible pages are drawn (the sliding page recycling bitmap); pinch to zoom the entire column; "3 / 12" at the bottom. */
@Composable
private fun PdfView(uri: Uri, openElsewhere: () -> Unit) {
    val context = LocalContext.current
    val doc by produceState<Result<PdfDoc>?>(null, uri) {
        val opened = withContext(Dispatchers.IO) {
            runCatching { PdfDoc(context.contentResolver.openFileDescriptor(uri, "r") ?: error("Could not open $uri")) }
        }
        value = opened
        try { awaitCancellation() } finally { opened.getOrNull()?.close() }
    }
    val d = doc
    when {
        d == null -> Loading()
        d.isFailure -> Failure(stringResource(R.string.viewer_read_error), openElsewhere)
        else -> PdfPages(d.getOrThrow())
    }
}

@Composable
private fun PdfPages(doc: PdfDoc) {
    val c = MaxTheme.colors
    val list = rememberLazyListState()
    val zoom = remember { Zoom() }
    val current by remember(list) { derivedStateOf { currentPage(list) } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize().testTag("viewer.pdf").zoomable(zoom, panWithOneFinger = false),
            state = list,
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 64.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            itemsIndexed(doc.sizes) { index, size -> PdfPage(doc, index, size) }
        }
        if (doc.sizes.isNotEmpty()) {
            Text(
                "${current + 1} / ${doc.sizes.size}",
                Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 12.dp)
                    .background(c.ink.copy(alpha = 0.72f), MaxShapes.Pill).padding(horizontal = 12.dp, vertical = 4.dp),
                style = MaxType.Label, color = c.bg,
            )
        }
    }
}

/** The page where the center line of the viewport is located. */
private fun currentPage(list: LazyListState): Int {
    val info = list.layoutInfo
    val middle = (info.viewportStartOffset + info.viewportEndOffset) / 2
    return info.visibleItemsInfo.lastOrNull { it.offset <= middle }?.index ?: list.firstVisibleItemIndex
}

@Composable
private fun PdfPage(doc: PdfDoc, index: Int, size: IntSize) {
    val c = MaxTheme.colors
    BoxWithConstraints(
        Modifier.fillMaxWidth().aspectRatio(size.width.toFloat() / size.height.coerceAtLeast(1))
            .background(Color.White).border(0.5.dp, c.edge),
    ) {
        val widthPx = constraints.maxWidth
        val bitmap by produceState<Bitmap?>(null, doc, index, widthPx) {
            if (widthPx <= 0) return@produceState
            val b = runCatching { doc.render(index, widthPx) }.getOrNull() ?: return@produceState
            value = b
            // Slide out of the list or the size has changed: remove it first and then recycle it, do not let the interface draw the recycled bitmap
            try { awaitCancellation() } finally { value = null; b.recycle() }
        }
        bitmap?.let { b ->
            val image = remember(b) { b.asImageBitmap() }
            Image(image, stringResource(R.string.viewer_page, index + 1), Modifier.fillMaxSize())
        }
    }
}

// ---------- Zoom ----------

/** Zoom and pan status: 1 to 5 times, pan does not exceed the magnified side. */
private class Zoom {
    var scale by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)

    fun apply(factor: Float, pan: Offset, size: IntSize) {
        scale = (scale * factor).coerceIn(1f, 5f)
        val maxX = (scale - 1f) * size.width / 2f
        val maxY = (scale - 1f) * size.height / 2f
        offset = Offset((offset.x + pan.x).coerceIn(-maxX, maxX), (offset.y + pan.y).coerceIn(-maxY, maxY))
    }

    fun toggle() {
        scale = if (scale > 1f) 1f else 2.5f
        offset = Offset.Zero
    }
}

/**
 * Two-finger zoom and pan; when [panWithOneFinger] is true, you can also drag with one finger after zooming in.
 * If you get it first in the first round of the event, you won't be able to get it when scrolling the list with two fingers. You can still scroll with one finger.
 */
private fun Modifier.zoomable(zoom: Zoom, panWithOneFinger: Boolean): Modifier = this
    .pointerInput(zoom) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val fingers = event.changes.count { it.pressed }
                if (fingers >= 2 || (panWithOneFinger && zoom.scale > 1f)) {
                    zoom.apply(event.calculateZoom(), event.calculatePan(), size)
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                }
            } while (event.changes.any { it.pressed })
        }
    }
    .graphicsLayer {
        scaleX = zoom.scale
        scaleY = zoom.scale
        translationX = zoom.offset.x
        translationY = zoom.offset.y
    }

// ---------- state ----------

@Composable
private fun Loading() {
    Box(Modifier.fillMaxSize().testTag("viewer.loading"), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp), color = MaxTheme.colors.accent, strokeWidth = 2.5.dp)
    }
}

@Composable
private fun Failure(message: String, openElsewhere: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxSize().padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message, style = MaxType.Body, color = MaxTheme.colors.ink2, textAlign = TextAlign.Center)
        MaxButton(stringResource(R.string.viewer_open_elsewhere), openElsewhere, kind = ButtonKind.Secondary, size = ButtonSize.Medium)
    }
}

@Composable
private fun TruncatedNote(modifier: Modifier = Modifier) {
    Text(stringResource(R.string.viewer_truncated), modifier, style = MaxType.Caption, color = MaxTheme.colors.ink3)
}
