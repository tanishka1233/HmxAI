package com.hmx.assistant.about

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import com.hmx.assistant.R

/** The author's WeChat QR code (packaged with App, only change res/drawable-nodpi/wechat_qr.jpg when changing the code). */
object QrImage {
    val RES = R.drawable.wechat_qr
    private const val FILE_NAME = "MAX-author-wechat.jpg"

    /**
     * Pictures/MAX saved to the album. MediaStore Write your own new pictures without storage permissions (this is true from Android 10 onwards, MAX supports Android 11 at least).
     * Mark it as pending before finishing writing, otherwise App cannot see half of the picture; delete that one if it fails.
     */
    fun saveToPictures(context: Context): Boolean {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, FILE_NAME)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/MAX")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = runCatching { resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull() ?: return false
        return runCatching {
            resolver.openOutputStream(uri)!!.use { out -> context.resources.openRawResource(RES).use { it.copyTo(out) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            true
        }.getOrElse {
            runCatching { resolver.delete(uri, null, null) }
            false
        }
    }
}
