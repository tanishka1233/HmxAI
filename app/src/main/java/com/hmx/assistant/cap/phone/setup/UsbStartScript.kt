package com.hmx.assistant.cap.phone.setup

import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import android.util.Log
import com.hmx.assistant.cap.phone.shell.HelperHub
import com.hmx.assistant.core.device.shell.HelperHandoff
import com.hmx.assistant.core.workspace.AtomicFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * "Start with computer" script: The computer is debugged by USB and run `adb shell sh <external files dir>/usb-start.sh`, which starts the same assistant as wireless debugging.
 * The handover also goes through the same [HelperHub.offer](verifies shell identity, password, and signature the same way).
 * Write a script with a one-time password when the assistant is not around; change it to instructions without a password when the assistant is connected, and no usable passwords will be left on the disk.
 * The external file directory App can be written by itself without permission, and shell can also read it; other App cannot read it.
 */
class UsbStartScript(context: Context, private val hub: HelperHub) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false

    /** The location of the script on the phone; null when external storage is temporarily unavailable. */
    private fun file(): File? = app.getExternalFilesDir(null)?.let { File(it, HelperHandoff.USB_SCRIPT) }

    /** The command to be run on the computer (it is what is displayed and copied on the boot page). */
    fun command(): String =
        HelperHandoff.usbCommand(file()?.absolutePath ?: "/storage/emulated/0/Android/data/${app.packageName}/files/${HelperHandoff.USB_SCRIPT}")

    /** App Startup adjustment: Rewrite the script according to whether the assistant is present or not, and whether the password has been invalidated (unpaired). */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch { HelperHandoff.usbScriptWrites(hub.shell, hub.nonceResets).collect { write(connected = it) } }
    }

    /** Some people want to use the assistant but don't have it. When opening the boot page, call: Write it again (if the password is new, keep it, see [HelperHub.usbNonce]). */
    fun refresh() {
        scope.launch { write(connected = hub.shell.value != null) }
    }

    @Synchronized
    private fun write(connected: Boolean) {
        val f = file() ?: return
        val text = runCatching {
            HelperHandoff.usbFile(
                connected, app.applicationInfo.sourceDir, app.packageName, Process.myUid(), { ownCertPin(app) }, hub::usbNonce, f.absolutePath,
            )
        }.getOrElse {
            Log.w(TAG, "cannot build ${f.name}", it)
            return
        }
        // Write the temporary file first and then rename it: when the computer is reading, it will not read half of it
        runCatching {
            check(AtomicFiles.write(f, text, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry)) { "rename failed" }
        }.onFailure { Log.w(TAG, "cannot write ${f.name}", it) }
    }

    private companion object {
        const val TAG = "MaxUsbStart"
    }
}

/** MAX The fingerprint of the signing certificate: the assistant checks it before each handover MAX (shared by both startup methods), taken from App's own installation information. */
internal fun ownCertPin(context: Context): String {
    val signers = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        .signingInfo?.apkContentsSigners?.map { it.toByteArray() }
    return HelperHandoff.certPin(signers) ?: error("cannot read own signing certificate")
}
