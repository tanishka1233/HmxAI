package com.hmx.assistant.chat

import android.content.ContentValues
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider

/**
 * The content:// address used in the dialogue page attachment (see res/xml/attach_files.xml) is not exported to the outside world and is only temporarily authorized when used:
 * - camera/: Photos taken by the system camera are written here (authorize the camera App to write this file when taking pictures), and then copy it into the conversation workspace when sending;
 * - When viewing/: clicks on a sent photo or file, a copy is copied from the workspace and handed to the view page in App (or other App selected by the user) for read-only opening.
 * The workspace itself is not open. Read-only except camera/; no deletion or insertion is allowed.
 */
class AttachFilesProvider : FileProvider() {
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (mode != "r" && uri.pathSegments.firstOrNull() != CAMERA) throw SecurityException("read-only")
        return super.openFile(uri, mode)
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        /** Same as name in attach_files.xml: the first segment of the address. */
        const val CAMERA = "camera"

        fun authority(packageName: String) = "$packageName.attachfiles"
    }
}
