package com.hmx.assistant.cap.phone.shell

import com.hmx.assistant.core.workspace.AtomicFiles
import java.io.File

/**
 * The App that was muted by MAX → the PLAY_AUDIO mode before muting, and fell into the file at the same time: the built-in helper process was killed during muting,
 * After the phone is restarted, this record will be used to restore the sound the next time it is started. When muted, it will be recorded and deleted after successful recovery; when file reading and writing fails, it will be returned and only recorded in the memory.
 * Only the packages in the record will be restored, and the values ​​set by others will not be touched. The recorded key is [AppAudioKey]: the single item in another user.
 */
class AudioMuteLedger(private val file: File?) {
    private val modes = LinkedHashMap<String, String>()

    init {
        val text = runCatching { file?.takeIf { it.isFile }?.readText() }.getOrNull().orEmpty()
        modes.putAll(parse(text))
    }

    fun contains(packageName: String): Boolean = packageName in modes
    operator fun get(packageName: String): String? = modes[packageName]
    fun packages(): List<String> = modes.keys.toList()

    fun put(packageName: String, mode: String) {
        modes[packageName] = mode
        save()
    }

    fun remove(packageName: String) {
        if (modes.remove(packageName) != null) save()
    }

    /** Restore each packet in the record to [restoreMode];[write] and return true before deleting the record. If it fails, keep it and try again next time. Return whether all are restored. */
    fun restoreAll(write: (packageName: String, mode: String) -> Boolean): Boolean {
        packages().forEach { pkg -> if (write(pkg, restoreMode(modes.getValue(pkg)))) remove(pkg) }
        return modes.isEmpty()
    }

    private fun save() {
        val f = file ?: return
        runCatching {
            if (modes.isEmpty()) {
                f.delete()
            } else {
                if (!AtomicFiles.write(f, format(modes), durable = false, move = AtomicFiles.Move.Rename)) error("rename failed")
            }
        }
    }

    companion object {
        private val LINE = Regex("""([A-Za-z0-9_.]+(?:@[0-9]+)?) ([a-z_]+)""")

        /**
         * The mode of writing back during recovery. It turns out that if it is clearly allow/ignore/deny, etc., it is written back as it is; if it is not set (parse out default), it is written allow:
         * The audio system in Android only recognizes PLAY_AUDIO as allow before playing sound. Explicit default will cause App to remain silent.
         * If it is not set, the default value taken by the outdated system is allow. After writing allow, `appops get` will return to "Not set".
         * There are only two sources for default appearing in the record: it has not been set before muting, or the old version was written down after being written down. Either way, changing it to allow will not cause accidental damage.
         */
        fun restoreMode(prior: String?): String = if (prior.isNullOrEmpty() || prior == "default") "allow" else prior

        /** Output of `appops get <pkg> PLAY_AUDIO`: "PLAY_AUDIO: ignore; time=..." → "ignore";"No operations." → null (not set). */
        fun parseSetMode(output: String): String? = Regex("""PLAY_AUDIO:\s*([a-z_]+)""").find(output)?.groupValues?.get(1)

        /** Distinguish between unset (default allow) and explicit default when reading back. */
        internal fun readMode(output: String): String? = parseSetMode(output)
            ?: Regex("""(?m)^Default mode: ([a-z_]+)$""").find(output)?.groupValues?.get(1)
            ?: "allow".takeIf { output.trim() == "No operations." }

        internal fun format(modes: Map<String, String>): String = modes.entries.joinToString("") { "${it.key} ${it.value}\n" }

        internal fun parse(text: String): Map<String, String> =
            text.lineSequence().mapNotNull { LINE.matchEntire(it.trim())?.destructured }
                .associate { (pkg, mode) -> pkg to mode }
    }
}

/**
 * A mute key. PLAY_AUDIO Open separately according to "Package + User": The original share (in the user where MAX is located) is the package name.
 * The copy (clone, work data) installed in another user is "package name@user number". The original values of the two copies are recorded and restored separately.
 */
object AppAudioKey {
    private val KEY = Regex("""([A-Za-z0-9_.]+)(?:@([0-9]+))?""")

    /** [user] is the original share if it is empty. */
    fun of(packageName: String, user: Int?): String = if (user == null) packageName else "$packageName@$user"

    /** Retrieve (package name, user); the original user is empty. The unformatted one is null. */
    fun parse(key: String): Pair<String, Int?>? =
        KEY.matchEntire(key)?.destructured?.let { (pkg, user) -> pkg to user.takeIf { it.isNotEmpty() }?.toIntOrNull() }
}
