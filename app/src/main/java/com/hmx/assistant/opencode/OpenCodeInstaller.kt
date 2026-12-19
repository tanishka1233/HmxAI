package com.hmx.assistant.opencode

import com.hmx.assistant.cap.sandbox.SandboxDirs
import com.hmx.assistant.core.cap.sandbox.RootfsExtractor
import com.hmx.assistant.core.cap.sandbox.SandboxPort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.Properties
import kotlin.coroutines.coroutineContext

class OpenCodeInstallException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** What the phone has on disk right now. [version] is the version that was installed last. */
data class OpenCodeInstallState(val installed: Boolean, val version: String?, val installedAt: Long)

/**
 * Installs the OpenCode CLI into the sandbox root file system, the same way the official installer does:
 * `latest` → npm registry → platform tarball → sha512 check → `package/bin/opencode` → `/root/.opencode/bin/opencode`.
 *
 * The download happens in the app process (its proxy settings apply), then the one binary is streamed through
 * [com.hmx.assistant.core.workspace.WorkspaceFileGate] into the rootfs while holding the sandbox tree exclusively, so a
 * sandbox reset cannot race the write. Nothing else from the tarball is extracted.
 */
class OpenCodeInstaller(
    private val dirs: SandboxDirs,
    private val sandbox: SandboxPort,
    private val http: OkHttpClient,
    private val stateFile: File,
    private val abis: List<String>,
    private val workspace: String = WORKSPACE,
) {
    fun state(): OpenCodeInstallState {
        val props = readProps()
        val version = props.getProperty("version")?.takeIf { it.isNotBlank() }
        val installed = version != null && binaryPresent()
        return OpenCodeInstallState(installed, version, props.getProperty("installedAt")?.toLongOrNull() ?: 0L)
    }

    suspend fun install(onLog: (String) -> Unit = {}): OpenCodeInstallState = withContext(Dispatchers.IO) {
        val target = OpenCodeReleases.target(abis)
            ?: throw OpenCodeInstallException("This phone's processor (${abis.joinToString()}) has no OpenCode build.")
        onLog("Platform: $target")
        val release = OpenCodeReleases.parseLatest(get(OpenCodeReleases.LATEST_URL))
        onLog("Latest version: ${release.version}")
        val artifact = OpenCodeReleases.parseArtifact(
            get(OpenCodeReleases.registryUrl(release.packageName, target, release.version)),
            release.version,
        )
        // Android can clear the cache directory (or never create it), so both download and rootfs folders are made here.
        if (!dirs.tmp.isDirectory && !dirs.tmp.mkdirs() && !dirs.tmp.isDirectory) {
            throw OpenCodeInstallException("Could not create the OpenCode download folder.")
        }
        if (!dirs.rootfs.isDirectory && !dirs.rootfs.mkdirs() && !dirs.rootfs.isDirectory) {
            throw OpenCodeInstallException("Could not create the sandbox root folder.")
        }
        val tarball = File(dirs.tmp, "opencode-${release.version}-${target}.tgz")
        try {
            onLog("Downloading ${release.version} (${(artifact.size / (1024 * 1024)).coerceAtLeast(1)} MB unpacked)")
            download(artifact.url, tarball, onLog)
            OpenCodeIntegrity.verify(tarball, artifact.integrity)
            onLog("Checksum OK")
            coroutineContext.ensureActive()
            dirs.tree.exclusive {
                tarball.inputStream().buffered().use { input ->
                    dirs.gate.writeStream(dirs.rootfs, BINARY_REL, 0x1ed /* 0755 */) { out ->
                        RootfsExtractor.extractEntry(input, "package/bin/opencode", out)
                    }
                }
            }
            onLog("Installed to $BINARY_PATH")
            val check = sandbox.run(workspace, listOf(BINARY_PATH, "--version"), null, VERIFY_TIMEOUT_MS) {}
            val reported = check.output.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            if (check.exitCode != 0) {
                throw OpenCodeInstallException("OpenCode was downloaded but does not start: " + check.output.trim().takeLast(300))
            }
            onLog("OpenCode answers: ${reported ?: release.version}")
            writeProps(release.version, System.currentTimeMillis())
            state()
        } catch (e: OpenCodeInstallException) {
            throw e
        } catch (e: Exception) {
            throw OpenCodeInstallException("Install failed: ${e.message ?: e.javaClass.simpleName}", e)
        } finally {
            runCatching { tarball.delete() }
        }
    }

    suspend fun uninstall() = withContext(Dispatchers.IO) {
        dirs.tree.exclusive { dirs.gate.deleteTree(dirs.rootfs, "root/.opencode") }
        runCatching { stateFile.delete() }
        Unit
    }

    private fun binaryPresent(): Boolean = runCatching {
        dirs.gate.list(dirs.rootfs, "root/.opencode/bin").contains("opencode")
    }.getOrDefault(false)

    private fun readProps(): Properties = Properties().apply {
        runCatching { stateFile.takeIf { it.isFile }?.inputStream()?.use { load(it) } }
    }

    private fun writeProps(version: String, at: Long) {
        stateFile.parentFile?.mkdirs()
        val tmp = File(stateFile.parentFile, stateFile.name + ".tmp")
        Properties().apply {
            setProperty("version", version)
            setProperty("installedAt", at.toString())
        }.store(tmp.outputStream(), null)
        if (!tmp.renameTo(stateFile)) {
            stateFile.delete()
            if (!tmp.renameTo(stateFile)) throw OpenCodeInstallException("Could not save the OpenCode install state.")
        }
    }

    private suspend fun get(url: String): String = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url(url).header("Accept", "application/json").build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw OpenCodeInstallException("OpenCode download metadata failed (HTTP ${response.code}).")
            body
        }
    }

    private suspend fun download(url: String, target: File, onLog: (String) -> Unit) {
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).header("Accept", "application/octet-stream").build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw OpenCodeInstallException("OpenCode download failed (HTTP ${response.code}).")
                val body = response.body ?: throw OpenCodeInstallException("OpenCode download was empty.")
                val length = body.contentLength()
                if (length > MAX_DOWNLOAD_BYTES) throw OpenCodeInstallException("The OpenCode download is unexpectedly large.")
                val parent = target.parentFile
                if (parent != null && !parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
                    throw OpenCodeInstallException("Could not create the OpenCode download folder.")
                }
                target.outputStream().buffered().use { out ->
                    body.byteStream().use { input ->
                        val buf = ByteArray(256 * 1024)
                        var total = 0L
                        var lastReport = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_DOWNLOAD_BYTES) throw OpenCodeInstallException("The OpenCode download is unexpectedly large.")
                            out.write(buf, 0, n)
                            if (total - lastReport > 16L * 1024 * 1024) {
                                lastReport = total
                                onLog("Downloaded ${total / (1024 * 1024)} MB")
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val BINARY_PATH = "/root/.opencode/bin/opencode"
        const val BINARY_REL = "root/.opencode/bin/opencode"
        const val WORKSPACE = "opencode-agent"
        private const val VERIFY_TIMEOUT_MS = 120_000L
        /** Compressed tarball of the ~263 MB binary; 400 MB leaves room for a release growing, without allowing a runaway. */
        private const val MAX_DOWNLOAD_BYTES = 400L * 1024 * 1024
    }
}
