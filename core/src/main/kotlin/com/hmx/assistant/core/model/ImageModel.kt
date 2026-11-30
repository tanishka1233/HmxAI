package com.hmx.assistant.core.model

import java.util.Base64

/**
 * Image generation model. Separate from the conversation model: the request of the picture model is not a conversation, and there is no tool call, context, or thought chain.
 * The returned image is handed to the upper layer according to [GeneratedImage]; [HTTP/ still uses [ModelError] if the service provider makes an error.
 * Only for pictures with their own limitations (this ratio, altered pictures, and pictures that cannot be solved) are not supported, use [ImageError].
 */
interface ImageModel {
    /** Model name, for logging only. */
    val name: String

    /** What does this model support? The upper layer rejects unsupported requests before sending requests to avoid spending money first and reporting errors later. */
    val capabilities: ImageCapabilities

    /** Throws [ModelError] or [ImageError] on failure. */
    suspend fun generate(request: ImageRequest): ImageResponse
}

/** Proportion. The service providers have different names. [wire] is the way to write Gemini, and OpenAI is used to change the size. */
enum class ImageAspect(val wire: String) {
    Square("1:1"),
    Portrait("2:3"),
    Landscape("3:2"),
    Tall("9:16"),
    Wide("16:9"),
}

/** A reference picture. The image model requires the original image, without screen reading compression of [ModelImage]. */
class ImageReference(val bytes: ByteArray, val mime: String)

/** Generate the request once. [count] How many pictures do you want? The actual number of pictures provided by the service provider will be subject to the result. */
data class ImageRequest(
    val prompt: String,
    val aspect: ImageAspect = ImageAspect.Square,
    val count: Int = 1,
    val references: List<ImageReference> = emptyList(),
)

/** A picture returned by the service provider. [width]/[height] When it cannot be read, it is 0, no guessing. */
class GeneratedImage(
    val bytes: ByteArray,
    val mime: String,
    val width: Int,
    val height: Int,
    val revisedPrompt: String? = null,
)

class ImageResponse(val images: List<GeneratedImage>, val usage: Usage? = null)

/**
 * What a picture model can do. Capabilities are written based on actual measurements, not guessed based on model names; the upper level only sends requests stated here.
 * [aspects] is the proportion that can be generated; [maxReferences] is the maximum number of reference pictures when modifying the picture; [maxCount] is the maximum number of reference pictures required at one time.
 */
data class ImageCapabilities(
    val supportsEdit: Boolean,
    val maxReferences: Int = 0,
    val maxCount: Int = 1,
    val aspects: Set<ImageAspect> = setOf(ImageAspect.Square),
)

/** The image's own limitations: HTTP error not caused by the service provider. Trying again or changing the model may be useful. */
sealed class ImageError(message: String) : Exception(message) {
    /** This model/interface does not support this request (scale, modified image, number of images, reference image). */
    class Unsupported(message: String) : ImageError(message)

    /** The returned image is not a recognized image (not PNG/JPEG/WebP/GIF, or the content is broken). */
    class BadImage(message: String) : ImageError(message)

    /** The picture is too big and cannot be written in the workspace. */
    class TooLarge(val bytes: Long) : ImageError("image is too large")
}

/** Recognize image format and size from file header; unrecognized as null. Only recognize the ones returned by the picture service provider. */
internal class ImageBytes(val mime: String, val width: Int, val height: Int)

internal fun sniffImage(bytes: ByteArray): ImageBytes? = when {
    bytes.size >= 24 && u8(bytes, 0) == 0x89 && u8(bytes, 1) == 'P'.code && u8(bytes, 2) == 'N'.code && u8(bytes, 3) == 'G'.code ->
        ImageBytes("image/png", be32(bytes, 16), be32(bytes, 20))
    bytes.size >= 3 && u8(bytes, 0) == 0xFF && u8(bytes, 1) == 0xD8 && u8(bytes, 2) == 0xFF ->
        jpeg(bytes)
    bytes.size >= 12 && ascii(bytes, 0, 4) == "RIFF" && ascii(bytes, 8, 4) == "WEBP" ->
        webp(bytes)
    bytes.size >= 10 && ascii(bytes, 0, 3) == "GIF" ->
        ImageBytes("image/gif", le16(bytes, 6), le16(bytes, 8))
    else -> null
}

/** The size of JPEG is in the SOF0/SOF1/SOF2 section; jump to each section to find it. */
private fun jpeg(b: ByteArray): ImageBytes? {
    var i = 2
    while (i + 9 < b.size) {
        if (u8(b, i) != 0xFF) { i++; continue }
        val marker = u8(b, i + 1)
        if (marker == 0xD8 || marker == 0xD9) { i += 2; continue }
        if (marker in 0xD0..0xD7 || marker == 0x01) { i += 2; continue }
        if (i + 4 > b.size) return null
        val length = be16(b, i + 2)
        if (length < 2) return null
        if (marker in 0xC0..0xC2 || marker in 0xC5..0xC7 || marker in 0xC9..0xCB || marker in 0xCD..0xCF) {
            if (i + 9 > b.size) return null
            return ImageBytes("image/jpeg", be16(b, i + 7), be16(b, i + 5))
        }
        i += 2 + length
    }
    return ImageBytes("image/jpeg", 0, 0)
}

/** WebP: VP8X has extended size, VP8 (lossy) and VP8L (lossless) are read according to their own heads. */
private fun webp(b: ByteArray): ImageBytes? {
    var i = 12
    while (i + 8 <= b.size) {
        val fourcc = ascii(b, i, 4)
        val size = le32(b, i + 4).coerceAtLeast(0)
        val data = i + 8
        when (fourcc) {
            "VP8X" -> if (data + 10 <= b.size) {
                val w = 1 + (u8(b, data + 4) or (u8(b, data + 5) shl 8) or (u8(b, data + 6) shl 16))
                val h = 1 + (u8(b, data + 7) or (u8(b, data + 8) shl 8) or (u8(b, data + 9) shl 16))
                return ImageBytes("image/webp", w, h)
            }
            "VP8 " -> if (data + 10 <= b.size) {
                val w = le16(b, data + 6) and 0x3FFF
                val h = le16(b, data + 8) and 0x3FFF
                return ImageBytes("image/webp", w, h)
            }
            "VP8L" -> if (data + 5 <= b.size) {
                val bits = le32(b, data + 1)
                val w = 1 + (bits and 0x3FFF)
                val h = 1 + ((bits ushr 14) and 0x3FFF)
                return ImageBytes("image/webp", w, h)
            }
        }
        i = data + size + (size and 1)
    }
    return ImageBytes("image/webp", 0, 0)
}

private fun u8(b: ByteArray, at: Int): Int = b[at].toInt() and 0xFF
private fun be16(b: ByteArray, at: Int): Int = (u8(b, at) shl 8) or u8(b, at + 1)
private fun be32(b: ByteArray, at: Int): Int = (u8(b, at) shl 24) or (u8(b, at + 1) shl 16) or (u8(b, at + 2) shl 8) or u8(b, at + 3)
private fun le16(b: ByteArray, at: Int): Int = u8(b, at) or (u8(b, at + 1) shl 8)
private fun le32(b: ByteArray, at: Int): Int = u8(b, at) or (u8(b, at + 1) shl 8) or (u8(b, at + 2) shl 16) or (u8(b, at + 3) shl 24)
private fun ascii(b: ByteArray, at: Int, n: Int): String = String(b, at, n, Charsets.ISO_8859_1)

/** The image returned by the service provider is formatted according to the content; b64 and URL are shared. */
internal fun decodeImage(bytes: ByteArray, revisedPrompt: String? = null): GeneratedImage {
    if (bytes.size > MAX_IMAGE_BYTES) throw ImageError.TooLarge(bytes.size.toLong())
    val info = sniffImage(bytes) ?: throw ImageError.BadImage("response is not a PNG, JPEG, WebP or GIF image")
    return GeneratedImage(bytes, info.mime, info.width, info.height, revisedPrompt)
}

internal fun decodeBase64Image(text: String, revisedPrompt: String? = null): GeneratedImage {
    val bytes = try { Base64.getDecoder().decode(text) } catch (e: IllegalArgumentException) {
        throw ImageError.BadImage("response is not valid base64")
    }
    return decodeImage(bytes, revisedPrompt)
}

/** The maximum number of bytes for a generated graph; exceeding the number will not be written to the workspace. */
internal const val MAX_IMAGE_BYTES = 20 * 1024 * 1024

/** Choose an extension for the image at multipart; press png if you don’t know it. */
internal fun extensionOf(mime: String): String = when (mime.substringAfter('/', "").lowercase()) {
    "jpeg", "jpg" -> "jpg"
    "webp" -> "webp"
    "gif" -> "gif"
    else -> "png"
}
