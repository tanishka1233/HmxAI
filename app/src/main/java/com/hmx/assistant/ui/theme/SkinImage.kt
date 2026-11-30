package com.hmx.assistant.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.settings.SkinBlur
import com.hmx.assistant.settings.SkinSpec
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Background picture: A picture selected by the user from the album, which exists in App private directory `files/skin/background.webp`.
 * When importing, reduce the size of the image and recode it according to the screen size. The EXIF (shooting location, time, etc.) of the original image will not be brought in; the main color on the image will be taken out by the way (see [SkinAccent]).
 * How to display (mask, blur, position, accent color and not follow the image) in [SkinSpec].
 */
object SkinImage {
    private const val DIR = "skin"
    private const val FILE = "background.webp"

    /** Blurring is achieved by first shrinking the image to a very small size and then enlarging it: the long side is reduced to this many pixels. Android 11 can also be used, regardless of display time. */
    private const val LIGHT_BLUR_SIDE = 120
    private const val STRONG_BLUR_SIDE = 48

    private fun file(context: Context) = File(File(context.filesDir, DIR), FILE)

    /** Read the image, shrink it to no larger than the long side of the screen, save it, and after success, update it to a new version so that the interface can be replaced on the spot. If it cannot be read, it returns false, and the original value remains unchanged. */
    suspend fun import(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val metrics = context.resources.displayMetrics
        val maxSide = max(metrics.widthPixels, metrics.heightPixels)
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val w = info.size.width
                val h = info.size.height
                val scale = minOf(1f, maxSide.toFloat() / max(w, h))
                decoder.setTargetSize((w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } catch (e: IOException) {
            return@withContext false
        } catch (e: RuntimeException) {
            return@withContext false
        }
        val hue = SkinAccent.hue(pixels(shrink(bitmap, 48)))
        val target = file(context)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "$FILE.tmp")
        val written = try {
            tmp.outputStream().use { bitmap.compress(lossyWebp(), 85, it) }
        } catch (e: IOException) {
            false
        } finally {
            bitmap.recycle()
        }
        if (!written || !tmp.renameTo(target)) {
            tmp.delete()
            return@withContext false
        }
        val flags = FeatureFlags.get(context)
        // The new image starts from the center; the mask, blur, and color selection of the image follow the last selection.
        flags.setSkin(flags.skin().copy(version = System.currentTimeMillis(), focus = 0f, hue = hue))
        true
    }

    /** Change back to a solid color background and delete the saved image. */
    fun clear(context: Context) {
        val flags = FeatureFlags.get(context)
        flags.setSkin(flags.skin().copy(version = 0L, hue = null))
        file(context).delete()
        cached = null
    }

    /** Only one copy of the decoded image (according to version and blur level) is left in the process, which is shared by all pages. */
    @Volatile private var cached: Pair<Pair<Long, SkinBlur>, ImageBitmap>? = null

    fun cachedFor(version: Long, blur: SkinBlur): ImageBitmap? = cached?.takeIf { it.first == version to blur }?.second

    fun load(context: Context, version: Long, blur: SkinBlur): ImageBitmap? {
        if (version == 0L) return null
        cachedFor(version, blur)?.let { return it }
        val full = BitmapFactory.decodeFile(file(context).path) ?: return null
        val shown = when (blur) {
            SkinBlur.Off -> full
            SkinBlur.Light -> shrink(full, LIGHT_BLUR_SIDE).also { full.recycle() }
            SkinBlur.Strong -> shrink(full, STRONG_BLUR_SIDE).also { full.recycle() }
        }
        return shown.asImageBitmap().also { cached = (version to blur) to it }
    }

    /** Shrunk in half and half until the long side does not exceed [side], which is smoother than shrinking in one step. Zooming back in will result in a soft blur. */
    private fun shrink(src: Bitmap, side: Int): Bitmap {
        var b = src
        while (max(b.width, b.height) > side) {
            val f = max(0.5f, side.toFloat() / max(b.width, b.height))
            val next = Bitmap.createScaledBitmap(b, (b.width * f).roundToInt().coerceAtLeast(1), (b.height * f).roundToInt().coerceAtLeast(1), true)
            if (b !== src) b.recycle()
            b = next
        }
        return if (b === src) src.copy(Bitmap.Config.ARGB_8888, false) else b
    }

    private fun pixels(b: Bitmap): IntArray = IntArray(b.width * b.height).also {
        b.getPixels(it, 0, b.width, 0, 0, b.width, b.height)
        b.recycle()
    }
}

/**
 * Page background (image + mask). Draw it at the bottom of the page ([com.hmx.assistant.ui.components.PageBackground];
 * For the top bar and the fade under the input field that are to block the scrolling content, draw it again at the same position so that it looks like it is connected to the bottom of the page.
 */
@Stable
class SkinBackdrop(image: ImageBitmap) {
    // When dragging the slider, only change these values and do not rebuild the object: the page position is retained and the screen does not flicker.
    var image by mutableStateOf(image)
    var focus by mutableStateOf(0f)
    var scrim by mutableStateOf(Color.Transparent)

    /** The position and size of the page bottom in the window are determined by the page bottom. */
    var pageOrigin by mutableStateOf(Offset.Zero)
    var pageSize by mutableStateOf(IntSize.Zero)

    /** Draw the piece corresponding to the page background in [scope]; [origin] is the position of this piece in the window. */
    fun draw(scope: DrawScope, origin: Offset) = with(scope) {
        val pw = pageSize.width.toFloat()
        val ph = pageSize.height.toFloat()
        clipRect {
            if (pw > 0f && ph > 0f) {
                // In the same position as the picture covering the page (cut off the excess part), center left and right, press up and down focus
                val scale = max(pw / image.width, ph / image.height)
                val dw = image.width * scale
                val dh = image.height * scale
                val left = (pw - dw) / 2f - (origin.x - pageOrigin.x)
                val top = (ph - dh) * (focus + 1f) / 2f - (origin.y - pageOrigin.y)
                drawImage(
                    image, IntOffset.Zero, IntSize(image.width, image.height),
                    IntOffset(left.roundToInt(), top.roundToInt()), IntSize(dw.roundToInt(), dh.roundToInt()),
                    filterQuality = FilterQuality.High,
                )
            }
            drawRect(scrim)
        }
    }
}

/** When there is a background image at the bottom of the page, it will be used; the top bar and fade will decide whether to draw a solid color or a background based on this. */
val LocalSkinBackdrop = staticCompositionLocalOf<SkinBackdrop?> { null }

/** How to display the background image in settings. Change it on the spot without rebuilding the interface. */
@Composable
fun appearanceSkin(): SkinSpec {
    val context = LocalContext.current
    val flags = remember(context) { FeatureFlags.get(context) }
    val spec by remember(flags) { flags.skinChanges() }.collectAsState(flags.skin())
    return spec
}

/** The current page background; when there is no background image (or the image cannot be read), it is null. */
@Composable
fun rememberSkinBackdrop(): SkinBackdrop? {
    val context = LocalContext.current
    val spec = appearanceSkin()
    val image by produceState(SkinImage.cachedFor(spec.version, spec.blur), spec.version, spec.blur) {
        value = withContext(Dispatchers.IO) { SkinImage.load(context, spec.version, spec.blur) }
    }
    val bg = MaxTheme.colors.bg
    val img = image ?: return null
    val backdrop = remember { SkinBackdrop(img) }
    // These values are only read when drawing and replaced directly when combining.
    backdrop.image = img
    backdrop.focus = spec.focus
    backdrop.scrim = bg.copy(alpha = spec.scrim / 100f)
    return backdrop
}

// WEBP_LOSSY Only available since Android 11; the old WEBP in earlier systems is lossy compression at quality below 100
private fun lossyWebp(): Bitmap.CompressFormat =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY
    else @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
