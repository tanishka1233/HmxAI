package com.hmx.assistant.voice.ondevice

import android.os.StatFs
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** A voice package is in the status of this machine, and the card on the settings page is displayed by clicking on it. */
enum class VoicePackStatus {
    NotInstalled,
    Installed,

    /** The directory of the current version is there, but the files are missing or the sizes do not match; you need to download it again. */
    Corrupt,

    /** Only the old version is installed: it can be used as usual ([VoicePackStore.installedAny]). The card prompts that there is a new version, and it is up to the user to decide whether to update it. */
    UpdateAvailable,
}

/**
 * The storage of voice packets on this machine: `<root>/<pack id>/<version>/<file name>`, root is `filesDir/voice-models` (the backup does not include this directory).
 * When downloading and importing, write `<root>/.staging/<pack id>-<version>/` first. After all are passed, [commit] will change the name once and take effect, and then delete the old version;
 * If it fails midway, only staging will be lost, and the installed version will not be affected.
 *
 * Only the file size is checked when loading, and the hash is not recalculated (a few hundred MB is too slow); the hash is verified when the download and import are completed.
 * [freeSpace] is replaceable only for testing. By default, [StatFs] is used to get the available space of the partition where root is located.
 *
 * Concurrency: [stagingDir], [commit], [abandon], [delete], [cleanup] Mutually exclusive in the same process (process-level lock, no matter how many instances are created),
 * They are all blocked file operations and are scheduled in the background thread. The directory given by [stagingDir] is marked as "in use" until [commit] or [abandon];
 * [cleanup] Do not move staging in use. After the process is killed, the registration will be cleared, and the residue will be cleared when [cleanup] is started next time.
 * Therefore, downloading and importing (Task 7) must be created staging, submitted or abandoned through this class, and you cannot create directories under `.staging` yourself.
 *
 * Deletion does not follow symbolic links: the link itself is deleted, and the things pointed to by the links are not moved; things that are not under root are not deleted.
 */
class VoicePackStore(
    private val root: File,
    private val freeSpace: (File) -> Long = { StatFs(it.path).availableBytes },
) {
    private val staging get() = File(root, STAGING)

    /** It is returned when the current version is fully installed (every file is in, size and manifest), otherwise null. */
    fun installed(entry: VoicePackEntry): InstalledVoicePack? {
        val dir = versionDir(entry.id, entry.version)
        return if (complete(entry, dir)) InstalledVoicePack(entry, dir) else null
    }

    /**
     * The one that can be used: if the current version is fully installed, it is it; otherwise, it is the latest one among the old versions that have been installed.
     * There is no size list in the old version, only the files (according to the file names in the current list) are there.
     */
    fun installedAny(entry: VoicePackEntry): InstalledVoicePack? =
        installed(entry) ?: olderVersions(entry).firstOrNull { (_, dir) -> filesPresent(entry, dir) }
            ?.let { (_, dir) -> InstalledVoicePack(entry, dir) }

    fun status(entry: VoicePackEntry): VoicePackStatus = when {
        installed(entry) != null -> VoicePackStatus.Installed
        versionDir(entry.id, entry.version).exists() -> VoicePackStatus.Corrupt
        installedAny(entry) != null -> VoicePackStatus.UpdateAvailable
        else -> VoicePackStatus.NotInstalled
    }

    /** The staging directory of this version of this package is a newly created empty directory every time (remnants that were not downloaded last time are cleared), and is registered as being in use. */
    fun stagingDir(entry: VoicePackEntry): File = synchronized(lock) {
        val dir = stagingFor(entry)
        deleteInside(dir)
        if (!dir.mkdirs()) throw IOException("cannot create $dir")
        active += dir.canonicalPath
        dir
    }

    /** [stagingDir] will give the path; only the path is calculated, no directory is created or registered. Used when downloading, you need to spell out the target path of each file in advance. */
    fun stagingPath(entry: VoicePackEntry): File = stagingFor(entry)

    /** Download or import failed, canceled: delete staging of this version of this package, and cancel the registration in use. */
    fun abandon(entry: VoicePackEntry) = synchronized(lock) {
        val dir = stagingFor(entry)
        active -= dir.canonicalPath
        deleteInside(dir)
    }

    /**
     * Rename the downloaded [stagingDir] to `<id>/<version>/` to take effect, and then delete other versions of this package.
     * If the file in staging is incomplete or the size is wrong, throw [IOException] and nothing will happen. If the name change fails, throw [IOException] and keep the original version.
     *
     * When re-downloading the same version, move the installed copy to `<id>/<version>.previous` first, and then delete the new one after the rename is successful. Move it to the package directory instead of
     * staging: Whichever step of the process is killed, a usable copy can be found next time [cleanup] (the old one will be moved back before the new one comes in).
     */
    fun commit(entry: VoicePackEntry, stagingDir: File): InstalledVoicePack = synchronized(lock) {
        if (!complete(entry, stagingDir)) throw IOException("voice pack ${entry.id} staging is incomplete")
        val target = versionDir(entry.id, entry.version)
        target.parentFile?.mkdirs()
        val previous = asideFor(target)
        deleteInside(previous)
        if (target.exists() && !target.renameTo(previous)) throw IOException("cannot move aside $target")
        if (!stagingDir.renameTo(target)) {
            if (previous.exists()) previous.renameTo(target)
            throw IOException("cannot move $stagingDir to $target")
        }
        active -= stagingDir.canonicalPath
        target.parentFile?.listFiles()?.filter { it != target }?.forEach { deleteInside(it) }
        InstalledVoicePack(entry, target)
    }

    /** Delete all versions of this package. */
    fun delete(id: String) = synchronized(lock) {
        deleteInside(File(root, safeId(id)))
    }

    /**
     * App Call once at startup (background thread): clear out unused staging residues, packages that are no longer in the list, and versions of each package other than the "usable copy".
     * First move [commit], which was left behind by [commit], back to its original place (if there is a new one in the original place, don't use it).
     * When there is no usable version, keep the current version directory (the status shows "corrupted" and prompts you to re-download it), and delete the rest.
     *
     * [keep] lists package ids that this catalog cannot describe but that are still ours: the
     * wake-word pack is filtered out of the recognition catalog by family, and without this it would
     * be deleted on the next start. Only the id is kept; nothing is installed or trusted by it.
     */
    fun cleanup(catalog: VoicePackCatalog, keep: Set<String> = emptySet()) = synchronized(lock) {
        if (!root.isDirectory) return@synchronized
        staging.listFiles()?.filter { it.canonicalPath !in active }?.forEach { deleteInside(it) }
        if (staging.list()?.isEmpty() == true) staging.delete()
        root.listFiles()?.forEach { idDir ->
            if (idDir.name == STAGING) return@forEach
            val entry = catalog.entry(idDir.name)
            if (isLink(idDir) || !idDir.isDirectory) {
                deleteInside(idDir)
                return@forEach
            }
            if (entry == null) {
                // A kept package has no entry here, so only staging leftovers can be cleaned for it.
                if (idDir.name !in keep) deleteInside(idDir)
                return@forEach
            }
            restoreAside(idDir)
            val keep = installedAny(entry)?.dir ?: versionDir(entry.id, entry.version)
            idDir.listFiles()?.filter { it != keep }?.forEach { deleteInside(it) }
        }
    }

    /** The number of available bytes in the partition where root is located; before downloading and importing, at least the package size plus [SPACE_MARGIN] is required. */
    fun freeBytes(): Long {
        root.mkdirs()
        return freeSpace(root)
    }

    private fun stagingFor(entry: VoicePackEntry) = File(staging, "${safeId(entry.id)}-${entry.version}")

    private fun versionDir(id: String, version: Int) = File(File(root, safeId(id)), version.toString())

    private fun asideFor(target: File) = File(target.parentFile, target.name + ASIDE)

    /** The original place of `<version>.previous` is gone (commit was killed after moving the old one): Move it back. */
    private fun restoreAside(idDir: File) {
        idDir.listFiles()?.filter { it.name.endsWith(ASIDE) && !isLink(it) }?.forEach { aside ->
            val target = File(idDir, aside.name.removeSuffix(ASIDE))
            if (!target.exists() && !isLink(target)) aside.renameTo(target)
        }
    }

    /** Version directories older than the current version, newer first. Names that are not pure numbers, such as `.previous`, do not count. */
    private fun olderVersions(entry: VoicePackEntry): List<Pair<Int, File>> =
        File(root, safeId(entry.id)).listFiles().orEmpty()
            .mapNotNull { dir -> dir.name.toIntOrNull()?.takeIf { it < entry.version && dir.isDirectory }?.let { it to dir } }
            .sortedByDescending { it.first }

    private fun complete(entry: VoicePackEntry, dir: File): Boolean =
        dir.isDirectory && entry.files.all { f -> File(dir, f.name).let { it.isFile && it.length() == f.size } }

    private fun filesPresent(entry: VoicePackEntry, dir: File): Boolean =
        dir.isDirectory && entry.files.all { File(dir, it.name).isFile }

    private fun isLink(f: File) = Files.isSymbolicLink(f.toPath())

    /**
     * Delete [f]: If it is a symbolic link, only the link itself will be deleted; if it is not under root, it will not move; the directory will be deleted layer by layer without following the link.
     * (`File.deleteRecursively` will be deleted along the link pointing to the directory).
     */
    private fun deleteInside(f: File) {
        val path = f.toPath()
        if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) return
        if (Files.isSymbolicLink(path)) {
            Files.deleteIfExists(path)
            return
        }
        val base = root.canonicalPath + File.separator
        if (!f.canonicalPath.startsWith(base)) return
        // walkFileTree does not follow links by default: the link is given to visitFile as an ordinary entry, and the link itself is deleted.
        Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                Files.deleteIfExists(file)
                return FileVisitResult.CONTINUE
            }

            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                Files.deleteIfExists(dir)
                return FileVisitResult.CONTINUE
            }
        })
    }

    /** Package id is used as a directory name: the rules are the same as [VoicePackCatalog.isSafeName], and it cannot have the same name as the staging directory. */
    private fun safeId(id: String): String {
        require(VoicePackCatalog.isSafeName(id) && id != STAGING) { "invalid voice pack id '$id'" }
        return id
    }

    companion object {
        /** The remaining space is the excess of the package size. */
        const val SPACE_MARGIN = 50L * 1024 * 1024
        private const val STAGING = ".staging"
        private const val ASIDE = ".previous"

        /** Process level: App The started cleanup and download instances are also mutually exclusive. */
        private val lock = Any()

        /** The staging directory in use (canonical path), [stagingDir] registration, [commit]/[[abandon] deletion. Only read and write in [lock]. */
        private val active = HashSet<String>()
    }
}
