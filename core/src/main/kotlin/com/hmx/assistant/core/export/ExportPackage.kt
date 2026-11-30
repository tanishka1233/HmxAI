package com.hmx.assistant.core.export

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** The step between the staging directory and the final package: manifest, checksum, zip. */
object ExportPackage {
    const val MANIFEST = "manifest.json"

    /** Entries in the temporary directory other than lists are sorted by path; links do not follow. */
    fun contentEntries(root: File): List<ManifestEntry> = files(root)
        .filter { it.relativeTo(root).invariantSeparatorsPath != MANIFEST }
        .map { file ->
            val path = file.relativeTo(root).invariantSeparatorsPath
            ManifestEntry(ExportNames.entryPath(path), file.length(), sha256(file))
        }

    fun writeManifest(root: File, manifest: ExportManifest) {
        root.mkdirs()
        File(root, MANIFEST).writeText(ExportManifestJson.encode(manifest))
    }

    /** The entire temporary storage directory is typed as zip; the list must have been written. */
    fun zip(root: File, out: File) {
        out.parentFile?.mkdirs()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(out))).use { zip ->
            for (file in files(root)) {
                val path = ExportNames.entryPath(file.relativeTo(root).invariantSeparatorsPath)
                zip.putNextEntry(ZipEntry(path))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }

    /** Single file output: When there is only one file in the temporary storage besides the list, copy it. */
    fun copySingle(root: File, out: File): Boolean {
        val single = files(root).filter { it.relativeTo(root).invariantSeparatorsPath != MANIFEST }
        if (single.size != 1) return false
        out.parentFile?.mkdirs()
        single.single().copyTo(out, overwrite = true)
        return true
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Only ordinary files are collected; symbolic links are not followed, and directories are not recursively entered and then returned. */
    private fun files(root: File): List<File> {
        if (!root.isDirectory) return emptyList()
        return root.walkTopDown()
            .onEnter { it == root || !Files.isSymbolicLink(it.toPath()) }
            .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }
            .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
            .toList()
    }
}
