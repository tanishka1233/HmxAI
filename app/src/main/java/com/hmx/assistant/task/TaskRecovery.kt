package com.hmx.assistant.task

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.hmx.assistant.settings.KeyCipher
import com.hmx.assistant.settings.KeystoreKeyCipher
import com.hmx.assistant.shell.IMikaShell
import com.hmx.assistant.cap.phone.shell.AppAudioKey
import com.hmx.assistant.cap.phone.shell.SharedShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** A persistent set of "original values"; a value of null means that this item did not originally exist. When there is no record [load] returns null. */
interface MarkerStore {
    fun load(): Map<String, String?>?
    fun save(values: Map<String, String?>)
    fun clear()
}

/** Exists in SharedPreferences, synchronous submission: you must first download and then change the system status. */
class PrefsMarker(private val prefs: SharedPreferences, private val name: String) : MarkerStore {
    override fun load(): Map<String, String?>? {
        val keys = prefs.getStringSet("$name.keys", null) ?: return null
        return keys.associateWith { prefs.getString("$name.v.$it", null) }
    }

    override fun save(values: Map<String, String?>) {
        val e = prefs.edit()
        clearInto(e)
        e.putStringSet("$name.keys", values.keys.toSet())
        values.forEach { (k, v) -> e.putString("$name.v.$k", v) }
        e.commit()
    }

    override fun clear() {
        prefs.edit().also { clearInto(it) }.commit()
    }

    private fun clearInto(e: SharedPreferences.Editor) {
        prefs.all.keys.filter { it.startsWith("$name.") }.forEach { e.remove(it) }
    }
}

/** shell capabilities required for muting. The parameter is the mute key (see [AppAudioKey]): the original copy is the package name, and the other copy in the user contains the user number. */
interface AudioPort {
    /** Current PLAY_AUDIO mode; cannot read and returns null. */
    fun mode(packageName: String): String?
    fun mute(packageName: String): Boolean
    fun setMode(packageName: String, mode: String): Boolean
}

class ShellAudio(private val shell: IMikaShell) : AudioPort {
    override fun mode(packageName: String): String? = runCatching {
        val (pkg, user) = AppAudioKey.parse(packageName) ?: return null
        if (user == null) shell.getAudioMode(pkg) else shell.getAudioModeInUser(pkg, user)
    }.getOrNull()

    override fun mute(packageName: String): Boolean = runCatching {
        val (pkg, user) = AppAudioKey.parse(packageName) ?: return false
        if (user == null) shell.setAudioMuted(pkg, true) else shell.setAudioMutedInUser(pkg, user, true)
    }.getOrDefault(false)

    override fun setMode(packageName: String, mode: String): Boolean = runCatching {
        // Unformatted keys are treated as recovered: they cannot be recovered even if they are left.
        val (pkg, user) = AppAudioKey.parse(packageName) ?: return true
        if (user == null) shell.setAudioMode(pkg, mode) else shell.setAudioModeInUser(pkg, user, mode)
    }.getOrDefault(false)
}

/**
 * Turn off target App's sound during the mission. Write the original mode into the persistent record before muting: shell The service ends with the MAX process,
 * The original value in its memory will be lost, and only this record can be restored at the next startup.
 */
class AudioMute(private val port: AudioPort, private val store: MarkerStore) {
    @Synchronized
    fun mute(packageName: String): Boolean {
        val saved = store.load().orEmpty()
        if (packageName !in saved) {
            val prior = port.mode(packageName) ?: return false
            store.save(saved + (packageName to prior))
        }
        return port.mute(packageName)
    }

    /** Only restore one App (make it sound when the user takes over); if it cannot be restored, it will remain in the record. Those that have not been muted are considered restored. */
    @Synchronized
    fun restore(packageName: String): Boolean {
        val saved = store.load().orEmpty()
        if (packageName !in saved) return true
        if (!port.setMode(packageName, saved[packageName] ?: "default")) return false
        val left = saved - packageName
        if (left.isEmpty()) store.clear() else store.save(left)
        return true
    }

    /** Restore all App in the record; those that cannot be restored will be left in the record and try again next time. */
    @Synchronized
    fun restoreAll(setMode: (String, String) -> Boolean = port::setMode): Boolean {
        val saved = store.load() ?: return true
        val left = saved.filterNot { (pkg, mode) -> setMode(pkg, mode ?: "default") }
        if (left.isEmpty()) store.clear() else store.save(left)
        return left.isEmpty()
    }
}

/**
 * MAX The user's original clipboard text (and the text put in by MAX) is encrypted during pasting: when the shell process is killed along with MAX,
 * The original clipboard in its memory is gone, and the next time it is started, it can only rely on this to return the user's content. Use [cipher] to encrypt and save it as a piece of text, then delete it after restoring it.
 */
class ClipBackup(private val read: () -> String?, private val write: (String?) -> Unit, private val cipher: KeyCipher) {
    fun save(original: String, ours: String) {
        val plain = buildJsonObject { put("original", original); put("ours", ours) }.toString().toByteArray()
        write(Base64.getEncoder().encodeToString(cipher.encrypt(plain)))
    }

    /** (The original text, the text put in MAX; when there is no bottom left, or it cannot be solved (the key has been changed), it is null. */
    fun load(): Pair<String, String>? = runCatching {
        val data = read() ?: return null
        val o = Json.parseToJsonElement(String(cipher.decrypt(Base64.getDecoder().decode(data)))).jsonObject
        o.getValue("original").jsonPrimitive.content to o.getValue("ours").jsonPrimitive.content
    }.getOrNull()

    fun clear() = write(null)
}

/**
 * MAX The system changes left after abnormal exit (App mute and the clipboard temporarily replaced during pasting) will be restored at the next startup.
 * Silently record one copy of each task (press [TaskRun.key]). When several tasks are run at the same time, each package will be recorded.
 * Changes during the task are completed by the task itself, and restoration only processes those that no one has completed: the records of tasks that are still running ([live]) are not moved.
 * The clipboard is not restored while a task is running (it may be pasting via the clipboard at the time).
 * Create a copy from App and give it through [Owner] ([live] should be shared among tasks); when waiting for the assistant, use the one shared by the process [sharedShell].
 */
class TaskRecovery(context: Context, private val sharedShell: SharedShell) {
    private val app = context.applicationContext
    private val clipCipher by lazy { KeystoreKeyCipher(CLIP_KEY_ALIAS) }

    /** The restoration is shared with the registration when the task is started to ensure that the two are not overlapping. */
    val lock = Mutex()

    /** Tasks that are still running; after the process is killed, it will be empty, and all records will be restored. */
    private val live = ConcurrentHashMap.newKeySet<String>()

    fun audioMute(shell: IMikaShell, runKey: String) = AudioMute(ShellAudio(shell), marker(runKey))

    private fun marker(runKey: String) = PrefsMarker(prefs(), "${MUTED}_$runKey")

    /** Names of all existing silent records (including the old version). */
    private fun markerNames(): List<String> =
        prefs().all.keys.filter { it.startsWith(MUTED) && it.endsWith(".keys") }.map { it.removeSuffix(".keys") }

    private fun liveNames() = live.mapTo(HashSet()) { "${MUTED}_$it" }

    fun pending(): Boolean =
        markerNames().any { it !in liveNames() } || (live.isEmpty() && prefs().getBoolean(CLIP_HELD, false))

    /** Task start: first restore the legacy that no one has finished, and then register it as running. */
    suspend fun beginRun(shell: IMikaShell, runKey: String) = lock.withLock {
        withContext(Dispatchers.IO) { recoverWith(shell) }
        live += runKey
    }

    /** Called after the task ends (your own mute has been restored); those that have not been restored are left in the record and will be restored next time. */
    fun endRun(runKey: String) {
        live -= runKey
    }

    /** The clipboard is MAX during pasting; the process ends during this period, and the next time it is started, shell will return the user's original clipboard. */
    fun markClipHeld(held: Boolean) {
        prefs().edit().putBoolean(CLIP_HELD, held).apply { if (!held) remove(CLIP_BACKUP) }.commit()
    }

    private fun clipBackup() = ClipBackup(
        { prefs().getString(CLIP_BACKUP, null) },
        { v -> prefs().edit().apply { if (v == null) remove(CLIP_BACKUP) else putString(CLIP_BACKUP, v) }.commit() },
        clipCipher,
    )

    /** After successfully changing the clipboard, the bottom will be retained; if the encryption fails, it will not be retained (just without the restoration after the process is killed). */
    fun saveClip(original: String, ours: String) {
        runCatching { clipBackup().save(original, ours) }.onFailure { Log.w(TAG, "clipboard backup not saved", it) }
    }

    /** Called when [lock] is already held. */
    fun recoverWith(shell: IMikaShell) {
        val records = markerNames().associateWith { PrefsMarker(prefs(), it) }
        if (!restoreRuns(records, ShellAudio(shell), liveNames())) Log.w(TAG, "muted apps not restored yet")
        if (live.isNotEmpty()) return
        // shell Restore the original clipboard it remembers while the process is still in progress (it will not move when the clipboard has been replaced by the user);
        // If shell has also been killed, press Encrypt and leave the bottom to restore. In both steps, only change when the clipboard is still MAX.
        val inShell = runCatching { shell.restoreClip() }.getOrDefault(false)
        val fromBackup = restoreClip(clipBackup()) { o, u -> shell.restoreClipText(o, u) }
        if (inShell && fromBackup) markClipHeld(false)
    }

    /**
     * Called at startup: If there are any remaining changes, wait until the built-in assistant is connected to restore them; if not, leave them until next time.
     * Do not occupy the lock while waiting for the assistant to avoid new tasks waiting; after obtaining the lock, confirm again whether there is anything left.
     */
    suspend fun recover() {
        if (!pending()) return
        val connection = sharedShell.acquire()
        try {
            val shell = withTimeoutOrNull(SHELL_WAIT_MS) { connection.shell.filterNotNull().first() } ?: return
            lock.withLock { if (pending()) recoverWith(shell) }
        } finally {
            sharedShell.release()
        }
    }

    private fun prefs() = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Gives the process's share of Application. */
    interface Owner {
        val taskRecovery: TaskRecovery
    }

    companion object {
        private const val TAG = "MaxTask"
        private const val PREFS = "task_recovery"
        private const val SHELL_WAIT_MS = 60_000L
        private const val CLIP_HELD = "clip_held"
        private const val CLIP_BACKUP = "clip_backup"
        private const val CLIP_KEY_ALIAS = "mika-clip-backup"
        /** The silent record name of each task is muted_< task key>; there is only one copy of the old version, named muted, and it will be restored as usual. */
        private const val MUTED = "muted"

        fun of(context: Context): TaskRecovery = (context.applicationContext as? Owner)?.taskRecovery
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement TaskRecovery.Owner to give the task recovery")

        /** Restore all mutes in [records](record name → record) that do not belong to [live]; restore them all and return to true. */
        fun restoreRuns(records: Map<String, MarkerStore>, port: AudioPort, live: Set<String>): Boolean {
            // The same original value for the same package and user is only tried once. If different original values ​​are encountered, the records will still be restored in the order they were recorded.
            val attempts = HashMap<String, Pair<String, Boolean>>()
            return records.filterKeys { it !in live }.values.map { store ->
                AudioMute(port, store).restoreAll { pkg, mode ->
                    val previous = attempts[pkg]
                    if (previous?.first == mode) previous.second
                    else port.setMode(pkg, mode).also { attempts[pkg] = mode to it }
                }
            }.all { it }
        }

        /** Press Keep to return the user's original clipboard; delete the clipboard only if it has been restored, the user has copied something else, or there is no clipboard. If it cannot be read, leave it for next time. */
        fun restoreClip(backup: ClipBackup, restore: (original: String, ours: String) -> Boolean): Boolean {
            val (original, ours) = backup.load() ?: return true.also { backup.clear() }
            return runCatching { restore(original, ours) }
                .onSuccess { finished -> if (finished) backup.clear() }
                .getOrDefault(false)
        }
    }
}
