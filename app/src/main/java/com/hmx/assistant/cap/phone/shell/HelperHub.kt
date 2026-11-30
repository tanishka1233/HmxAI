package com.hmx.assistant.cap.phone.shell

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import com.hmx.assistant.cap.phone.PhoneServices
import com.hmx.assistant.core.device.shell.HandoffDiagnostics
import com.hmx.assistant.core.device.shell.HandoffNonces
import com.hmx.assistant.core.device.shell.HelperHandoff
import com.hmx.assistant.core.device.shell.HelperRestoreReport
import com.hmx.assistant.core.device.shell.NonceSlots
import com.hmx.assistant.core.device.shell.NonceStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import android.os.ParcelFileDescriptor
import java.io.IOException
import com.hmx.assistant.shell.IMikaShell

/**
 * MAX The location of the built-in assistant Binder in the process. The assistant handed it over to Binder via [HandoffProvider], check it here and accept it;
 * Create a copy from [com.hmx.assistant.cap.phone.PhoneServices] (the assistant only recognizes one drop point in one process),
 * [BuiltinShellConnection] and the watchdog both look at its [shell].
 */
class HelperHub internal constructor(
    context: Context,
    private val directoryStore: com.hmx.assistant.settings.DeviceDirectoryStore = com.hmx.assistant.settings.DeviceDirectoryStore.get(context),
    initialShell: IMikaShell? = null,
) {
    private val app = context.applicationContext
    /** If the user pauses MAX:, the handover will be rejected, see [offer], [attachShizuku]. Read the persistent pause mark and read it at each handover. */
    private val pause = com.hmx.assistant.settings.MaxPause.get(app)

    private val _shell = MutableStateFlow<IMikaShell?>(initialShell)
    /** The assistant interface in hand now; when the assistant process dies, it will return to null. */
    val shell: StateFlow<IMikaShell?> = _shell.asStateFlow()

    private val _restores = MutableStateFlow<HelperRestoreReport?>(null)
    /** The record of "MAX was pulled up by it after being killed" when the assistant handed it over (for diagnostic information); if it was not pulled up, it is null. */
    val restores: StateFlow<HelperRestoreReport?> = _restores.asStateFlow()

    private val handoffDiagnostics = HandoffDiagnostics()

    /** Handover rejection for this boot attempt; does not contain password, Binder, package path, or specific UID. */
    val lastHandoffRejection: String? get() = handoffDiagnostics.lastRejection

    /** The WebView debugging socket of this process is connected through the assistant; IOException is thrown when the assistant is not available, and null is thrown when the assistant refuses or cannot connect. */
    fun openDevtoolsSocket(endpoint: String): ParcelFileDescriptor? {
        val sh = shell.value ?: throw IOException("phone helper is not running")
        return sh.openDevtoolsSocket(endpoint)
    }

    private val deviceFilesLock = Any()
    private val deviceFilesSession = java.util.UUID.randomUUID().toString()
    private val detachScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /** Synchronize on every call, including after helper reconnection; never fall back to an old policy. */
    fun syncDeviceFiles(): Boolean = synchronized(deviceFilesLock) {
        val sh = shell.value ?: run { directoryStore.clearSync(); return@synchronized false }
        val snapshot = try { directoryStore.authorizationSnapshot() } catch (_: Exception) {
            directoryStore.clearSync(); return@synchronized false
        }
        syncDeviceFilesLocked(sh, snapshot)
    }

    private fun syncDeviceFilesLocked(sh: IMikaShell, snapshot: com.hmx.assistant.settings.DeviceDirectoryAuthorizationSnapshot): Boolean {
        return try {
            val result = sh.setDeviceFilePolicy(1, deviceFilesSession, snapshot.revision, snapshot.directories.map { it.path }.toTypedArray(),
                snapshot.directories.map { it.includeSubdirectories }.toBooleanArray())
            val ok = result?.getString("status") == "ok" && result.getInt("protocol") == 1 &&
                result.getString("session") == deviceFilesSession && result.getLong("revision", -1) == snapshot.revision &&
                shell.value === sh && directoryStore.acknowledgeSynced(snapshot.revision)
            if (!ok) directoryStore.clearSync()
            ok
        } catch (_: Exception) { directoryStore.clearSync(); false }
    }

    private inline fun deviceFileCall(block: (IMikaShell) -> Bundle): Bundle = synchronized(deviceFilesLock) {
        val sh = shell.value ?: return@synchronized Bundle().apply { putString("status", "policy_unsynced") }
        val snapshot = try { directoryStore.authorizationSnapshot() } catch (_: Exception) {
            directoryStore.clearSync(); return@synchronized Bundle().apply { putString("status", "policy_unsynced") }
        }
        if (!syncDeviceFilesLocked(sh, snapshot)) return@synchronized Bundle().apply { putString("status", "policy_unsynced") }
        val response = block(sh)
        val revision = try { directoryStore.authorizationSnapshot().revision } catch (_: Exception) { null }
        if (shell.value !== sh || revision != snapshot.revision) {
            response.getParcelable<ParcelFileDescriptor>("fd")?.close()
            directoryStore.clearSync()
            Bundle().apply { putString("status", "policy_changed") }
        } else response
    }

    /** List directories with the assistant's shell permissions; see IMikaShell.listFiles for fields and errors. */
    fun listFiles(path: String, afterName: String?, limit: Int): Bundle = deviceFileCall { it.listFiles(path, afterName, limit) }

    fun searchFiles(path: String, name: String?, extension: String?, after: Long, before: Long, depth: Int, entries: Int, timeout: Int): Bundle =
        deviceFileCall { it.searchFiles(path, name, extension, after, before, depth, entries, timeout) }

    /** The caller must close the returned fd on success. */
    fun openFile(path: String): Bundle = deviceFileCall { it.openFile(path) }

    /** The process token given to the assistant: MAX As soon as the process dies, the assistant learns from its death notification and undoes the changes left by MAX. */
    private val token = Binder()
    private val nonces: HandoffNonces by lazy { HandoffNonces(PrefsNonceStore(app), SystemClock::elapsedRealtime, System::currentTimeMillis) }

    /** New assistant prefix via adbd: This one-time password is given to the assistant via the standard input of the exec stream. */
    fun issueLaunchNonce(): String {
        handoffDiagnostics.launchStarted()
        return nonces.issueLaunch()
    }

    /** The one-time password written into the "Start with Computer" script (see [HandoffNonces.usbNonce]); the handover is the same [offer]. */
    fun usbNonce(): String = nonces.usbNonce()

    /** The number of times the password has been invalidated as a whole (see [HandoffNonces.resets]): the "Start with Computer" script is rewritten accordingly. */
    val nonceResets: StateFlow<Int> get() = nonces.resets

    /** Unpairing: All passwords are invalidated (the assistant who is still alive will be rejected and exit next time), and the interface in hand is also released. */
    fun forget() {
        nonces.clear()
        handoffDiagnostics.clear()
        synchronized(deviceFilesLock) {
            _shell.value = null
            directoryStore.clearSync()
        }
    }

    /**
     * The assistant will hand over. Only accept shell(uid 2000), self-report uid/pid consistent with the caller, running the current APK, and the password is correct;
     * Call Binder again to confirm that it is indeed in the process to be handed over, and finally use the password and change it to the next one.
     */
    @Synchronized
    fun offer(extras: Bundle?, callingUid: Int, callingPid: Int): Bundle {
        val binder = extras?.getBinder(HelperHandoff.KEY_BINDER)
        HelperHandoff.check(
            callingUid, callingPid,
            reportedUid = extras?.getInt(HelperHandoff.KEY_UID, -1) ?: -1,
            reportedPid = extras?.getInt(HelperHandoff.KEY_PID, -1) ?: -1,
            helperApk = extras?.getString(HelperHandoff.KEY_APK),
            appApk = app.applicationInfo.sourceDir,
            hasBinder = binder != null,
        )?.let { return reject(callingUid, it) }
        // When paused, neither the password nor the Binder: assistant will be touched. After being rejected, the assistant will exit by itself. After recovery, the watchdog will restart according to the paired connection.
        if (pause.paused()) return reject(callingUid, HelperHandoff.Reject.Paused)
        val gate = nonces
        val nonce = extras?.getString(HelperHandoff.KEY_NONCE)
        // If the password is incorrect, don’t touch the one given by the other party Binder
        if (!gate.matches(nonce)) return reject(callingUid, HelperHandoff.Reject.BadNonce)
        val shell = IMikaShell.Stub.asInterface(binder!!)
        val ids = runCatching { shell.identity() }.getOrNull()
        if (ids == null || ids.size < 2 || ids[0] != callingUid || ids[1] != callingPid) {
            return reject(callingUid, HelperHandoff.Reject.BinderElsewhere)
        }
        val next = gate.accept(nonce) ?: return reject(callingUid, HelperHandoff.Reject.BadNonce)
        try {
            binder.linkToDeath({ synchronized(deviceFilesLock) { if (_shell.compareAndSet(shell, null)) directoryStore.clearSync() } }, 0)
        } catch (e: Exception) {
            return reject(callingUid, HelperHandoff.Reject.NoBinder)
        }
        // A new assistant is replaced: the old one will be ended by the new one, and its death notification will be ignored because it is not the current one.
        handoffDiagnostics.clear()
        synchronized(deviceFilesLock) {
            directoryStore.clearSync()
            _shell.value = shell
        }
        if (extras?.containsKey(HelperHandoff.KEY_RESTORED_AT) == true) {
            _restores.value = HelperRestoreReport(
                extras.getLong(HelperHandoff.KEY_RESTORED_AT), extras.getInt(HelperHandoff.KEY_RESTORES), extras.getLong(HelperHandoff.KEY_GAVE_UP_AT),
            )
        }
        Log.i(TAG, "helper pid $callingPid handed off")
        return Bundle().apply {
            putBoolean(HelperHandoff.KEY_ACCEPTED, true)
            putString(HelperHandoff.KEY_NEXT, next)
            putBinder(HelperHandoff.KEY_TOKEN, token)
        }
    }

    /**
     * Attach a helper binder obtained from Shizuku's UserService.
     * Verifies the remote identity runs as shell (2000) or root (0) and links death cleanup.
     */
    @Synchronized
    fun attachShizuku(binder: IBinder): IMikaShell? {
        // The pause was checked before starting, and Binder arrived after the pause: not received, the caller will see null and will be unbound.
        if (pause.paused()) {
            Log.w(TAG, "shizuku helper refused: MAX is paused")
            return null
        }
        val shell = IMikaShell.Stub.asInterface(binder) ?: return null
        val ids = runCatching { shell.identity() }.getOrNull()
        if (ids == null || ids.size < 2 || (ids[0] != HelperHandoff.SHELL_UID && ids[0] != 0)) {
            Log.w(TAG, "shizuku helper identity rejected: ${ids?.contentToString()}")
            return null
        }
        try {
            binder.linkToDeath(
                {
                    synchronized(deviceFilesLock) {
                        if (_shell.compareAndSet(shell, null)) directoryStore.clearSync()
                    }
                },
                0,
            )
        } catch (_: Exception) {
            return null
        }
        handoffDiagnostics.clear()
        synchronized(deviceFilesLock) {
            directoryStore.clearSync()
            _shell.value = shell
        }
        Log.i(TAG, "shizuku helper pid ${ids[1]} uid ${ids[0]} attached")
        return shell
    }

    /** Detach the Shizuku-backed helper and release any resources it held for MAX. */
    fun detachShizuku(shell: IMikaShell? = null) {
        val target = synchronized(deviceFilesLock) {
            val current = _shell.value
            if (shell == null || current === shell) {
                _shell.value = null
                directoryStore.clearSync()
                current
            } else {
                null
            }
        }
        if (target != null) {
            detachScope.launch { runCatching { target.releaseAll() } }
        }
    }

    private fun reject(callingUid: Int, why: HelperHandoff.Reject): Bundle {
        handoffDiagnostics.reject(why, callingUid)
        Log.w(TAG, "helper handoff rejected: ${handoffDiagnostics.lastRejection}")
        return Bundle().apply {
            putBoolean(HelperHandoff.KEY_ACCEPTED, false)
            putString(HelperHandoff.KEY_REASON, why.name)
        }
    }

    private companion object {
        const val TAG = "MaxHelperHub"
        const val PREFS = "builtin_helper"
    }

    private class PrefsNonceStore(context: Context) : NonceStore {
        private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        override fun load() = NonceSlots(
            prefs.getString("resume", null), prefs.getString("launch", null), prefs.getLong("launchAt", 0),
            prefs.getString("usb", null), prefs.getLong("usbAt", 0),
        )
        // Synchronous writing: MAX may be killed immediately after the assistant gets the new password, and the new process must recognize it
        override fun save(slots: NonceSlots) {
            prefs.edit().putString("resume", slots.resume).putString("launch", slots.launch).putLong("launchAt", slots.launchAt)
                .putString("usb", slots.usb).putLong("usbAt", slots.usbAt).commit()
        }
    }
}

/**
 * Entrance to the built-in helper handover Binder. To be open to shell, it is exported, and the list also requires INTERACT_ACROSS_USERS_FULL
 * (shell yes, normal App no), normal App can't even get provider; the real check is [HelperHub.offer].
 * The drop point is the share of App ([PhoneServices.of]): The App object is constructed before provider, but the handover call may arrive earlier than or at the same time as Application.onCreate;
 * It is safe to rely on the fact that the passwords in MaxApp.phone and [HelperHub] are synchronized lazy (whoever arrives first builds it, only builds it once), [HelperHub.offer] itself is also locked, and does not rely on onCreate to run first.
 */
open class HandoffProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != HelperHandoff.METHOD_ATTACH) return null
        val ctx = context ?: return null
        return PhoneServices.of(ctx).hub.offer(extras, Binder.getCallingUid(), Binder.getCallingPid())
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}
