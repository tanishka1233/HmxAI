package com.hmx.assistant.media

import android.graphics.Bitmap
import java.nio.ByteBuffer

/**
 * Copy a frame of ImageReader (RGBA_8888) into a bitmap [target] allocated by line span (rowStride / pixelStride).
 * The last line may not have alignment padding, and the buffer is shorter than the entire bitmap: in this case, first pad a buffer of equal length and then copy it to prevent copyPixelsFromBuffer from throwing an exception.
 * [scratch] is the buffer used last time; return the buffer used this time (may be new), and the caller will save it and return it in the next frame.
 */
fun copyStridedFrame(target: Bitmap, src: ByteBuffer, scratch: ByteBuffer?): ByteBuffer? {
    src.rewind()
    val needed = target.byteCount
    if (src.remaining() >= needed) {
        target.copyPixelsFromBuffer(src)
        return scratch
    }
    val s = scratch?.takeIf { it.capacity() == needed } ?: ByteBuffer.allocateDirect(needed)
    s.clear()
    s.put(src)
    s.rewind()
    target.copyPixelsFromBuffer(s)
    return s
}
