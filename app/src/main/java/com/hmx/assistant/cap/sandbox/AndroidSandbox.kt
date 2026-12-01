package com.hmx.assistant.cap.sandbox

import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import com.hmx.assistant.cap.OutputCollector
import com.hmx.assistant.chat.SharedFile
import com.hmx.assistant.core.cap.sandbox.CommandResult
import com.hmx.assistant.core.workspace.GatedFile
import com.hmx.assistant.core.workspace.WorkspaceFileGate
import com.hmx.assistant.core.workspace.SandboxError
import com.hmx.assistant.core.workspace.SandboxPaths
import com.hmx.assistant.settings.NetProxyStore
import com.hmx.assistant.core.cap.sandbox.SandboxPort
import com.hmx.assistant.core.cap.sandbox.SandboxProcess
import com.hmx.assistant.core.cap.sandbox.SandboxShell
import com.hmx.assistant.core.cap.sandbox.PhoneCommandHandler
import com.hmx.assistant.core.cap.sandbox.SandboxStatus
import com.hmx.assistant.core.learn.knowledge.ScriptEntry
import com.hmx.assistant.core.learn.knowledge.ScriptManifest
import com.hmx.assistant.core.cap.sandbox.ShareRules
import com.hmx.assistant.core.workspace.WorkspacePathCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Job
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

private const val EXIT_TIMEOUT = 124
private const val EXIT_LAUNCHER_ERROR = 125
private const val EXIT_SIGKILL = 128 + 9
/** The launcher itself has a time limit; Kotlin If you wait for so long, you will kill it before it ends. */
private const val FALLBACK_GRACE_MS = 10_000L
private const val DESTROY_GRACE_MS = 3_000L
private const val READER_GRACE_MS = 2_000L
private const val TIMEOUT_SLACK_MS = 500L
private const val SIZE_CACHE_MS = 60_000L
internal val FALLBACK_DNS = listOf("1.1.1.1", "8.8.8.8")
private const val TAG = "AndroidSandbox"
internal const val SHARE_MAX_FILES = 20
internal const val SHARE_MAX_BYTES = 500L shl 20
/** The minimum remaining space required before opening the user terminal (same as run_command). */
private const val MIN_FREE_BYTES = 500L shl 20

/**
 * The export quota of a task (a AndroidSandbox), share_file is shared with `mika share`.
 * It is reserved based on the file size before copying, and is settled based on actual bytes after copying; export failure does not account for the quota.
 */
internal class ShareQuota(private val maxFiles: Int = SHARE_MAX_FILES, private val maxBytes: Long = SHARE_MAX_BYTES) {
    private var files = 0
    private var bytes = 0L

    @Synchronized fun reserve(size: Long) {
        if (files + 1 > maxFiles || bytes + size > maxBytes) {
            throw SandboxError("share_limit", "One task can share at most $maxFiles files and ${maxBytes shr 20} MB in total.", recoverable = false)
        }
        files++
        bytes += size
    }

    @Synchronized fun settle(reserved: Long, actual: Long) { bytes += actual - reserved }

    @Synchronized fun release(reserved: Long) {
        files--
        bytes -= reserved
    }
}

/**
 * A dedicated thread that starts the sandbox process and remains active while the process is alive. The launcher is set to PR_SET_PDEATHSIG,
 * It follows the thread that fork issued it: when the thread pool recycles idle threads, the command issued by that thread will be killed as "MAX is dead".
 * The coroutine scheduler returns the exception of start() to the caller, and the thread itself will not exit due to exception.
 */
private val launcherThread = Executors.newSingleThreadExecutor { r -> Thread(r, "mika-sandbox-launcher").apply { isDaemon = true } }
    .asCoroutineDispatcher()

/** Android implementation of [SandboxPort]: launcher + PRoot to run commands and file operations to directly read and write the host directory. */
class AndroidSandbox internal constructor(
    private val dirs: SandboxDirs,
    private val currentStatus: () -> SandboxStatus,
    private val dnsServers: () -> List<String>,
    /** Open a bridge session for each run; JVM There is no Android socket in the test, pass false. */
    private val bridges: Boolean = false,
    private val version: String = "",
    /** Save to "Download/MAX": (File that has passed the checkpoint verification, save name) → Exported file; cannot be exported when it is empty. */
    private val exporter: (suspend (GatedFile, String) -> SharedFile)? = null,
    /** Notify the task (file card) after the export is successful. */
    private val onShared: (SharedFile) -> Unit = {},
    /** Preparations made before each run (check the skill catalog into the packaged copy). */
    private val sync: suspend () -> Unit = {},
    /** Skill scripts packaged with App (relative path under the skills directory → content); manifests and scripts are subject to it. */
    private val skillFiles: () -> Map<String, ByteArray> = { emptyMap() },
    /** Start (or get ongoing) runtime environment preparation; no preparation is required for null. */
    private val startPreparing: () -> Job? = { null },
    /** The user's networking settings; click in the ready state when not given. */
    private val allowNetwork: (() -> Boolean)? = null,
    /** Network proxy (Settings › Network proxy, see [NetProxyStore]); the empty string is not used. Only given in commands that allow networking. */
    private val proxy: () -> String = { "" },
    /** Bridge clients in APK; existing operating environments must also be updated with APK. */
    private val clientScript: () -> ByteArray? = { null },
    override val folderFiles: com.hmx.assistant.core.cap.sandbox.FolderFiles? = null,
) : SandboxPort {
    override val tree get() = dirs.tree

    constructor(context: Context, state: SandboxState, onShared: (SharedFile) -> Unit = {}) : this(
        SandboxDirs(context), { state.status.value }, { dns(context) }, bridges = true, version = versionOf(context),
        exporter = ShareExporter(context)::export, onShared = onShared, sync = { SkillsSync.sync(SandboxDirs(context)) { state.status.value is SandboxStatus.Ready } },
        skillFiles = { SkillsSync.bundled },
        startPreparing = { RuntimePreparer.ensure(context, retryFailed = true) },
        allowNetwork = { state.networkAllowed },
        proxy = { NetProxyStore.get(context).get() },
        clientScript = { context.assets.open("sandbox/mika").use { it.readBytes() } },
        folderFiles = GrantedFolderFiles(context.applicationContext),
    )

    private val quota = ShareQuota()

    private class SizeEntry(val bytes: Long, val at: Long)
    private val sizes = ConcurrentHashMap<String, SizeEntry>()

    private fun dir(workspace: String): File = dirs.workspace(WorkspaceKey.parse(workspace))

    override fun status(): SandboxStatus = currentStatus()

    override fun networkAllowed(): Boolean = allowNetwork?.invoke() ?: super.networkAllowed()

    override suspend fun awaitReady(timeoutMs: Long): SandboxStatus {
        val s = status()
        if (s is SandboxStatus.Ready || s is SandboxStatus.Unsupported) return s
        val job = startPreparing() ?: return status()
        withTimeoutOrNull(timeoutMs) { job.join() }
        return status()
    }

    override suspend fun run(workspace: String, argv: List<String>, cwd: String?, timeoutMs: Long,
        onProgress: (String) -> Unit): CommandResult = runWithPhone(workspace, argv, cwd, timeoutMs, onProgress, null)

    override suspend fun runWithPhone(workspace: String, argv: List<String>, cwd: String?, timeoutMs: Long, onProgress: (String) -> Unit,
        phone: PhoneCommandHandler?): CommandResult {
        val network = (status() as? SandboxStatus.Ready)?.network == true
        // The cwd given by the caller is checked again: it must still be in the workspace after normalization.
        val rel = cwd?.takeIf { it.isNotEmpty() }?.let { c ->
            val n = SandboxPaths.normalize(c)?.takeIf(SandboxPaths::isWritable)
                ?: throw SandboxError("path_outside_workspace", "cwd must be a directory inside /workspace.", recoverable = true)
            n.removePrefix(SandboxPaths.WORKSPACE).trimStart('/')
        }.orEmpty()
        // Skill scripts are not synchronized and do not block commands: when the script cannot run run_bundled_script will report accordingly
        prepare()
        val timeoutSec = ((timeoutMs + 999) / 1000).coerceIn(1, 3600).toInt()
        // The permissions are in the directory from the creation of the directory to the end of the command: the command is also written to the workspace, and you have to wait until it finishes running before deleting it.
        val o = tree.shared {
            val ws = withContext(Dispatchers.IO) {
                dir(workspace).also {
                    dirs.ensureBindSources(it)
                    syncClientScript()
                    // If cwd does not exist in the workspace, build it (section by section, without following links); if it cannot be built, do not build it, and let PRoot report the error by itself
                    rel.takeIf { c -> c.isNotEmpty() }?.let { c -> runCatching { files.mkdirs(it, c) } }
                    if (network) writeResolvConf()
                }
            }
            val cmd = ProcRunner.argv(dirs, ws, rel, timeoutSec, network, standIns(), argv)
            // When the command ends (including timeout, kill, cancellation), the bridge is closed: the old name and token can no longer be used.
            val session = if (bridges) bridgeFor(workspace, network, onProgress, phone).open() else null
            try {
                launch(cmd, ProcRunner.env(dirs, session?.name, session?.token, workspace, if (network) proxy() else ""), timeoutSec * 1000L + FALLBACK_GRACE_MS)
            } finally {
                session?.close()
            }
        }
        sizes.remove(dir(workspace).name)
        val text = String(o.output, Charsets.UTF_8)
        if (o.exitCode == EXIT_LAUNCHER_ERROR) {
            val reason = text.trimEnd().lineSequence().lastOrNull().orEmpty()
            if (reason.startsWith("mikarun: network isolation unavailable")) {
                throw SandboxError("sandbox_network_isolation_unavailable",
                    "The sandbox cannot cut off the network on this device, so commands are refused while network access is off. ($reason)")
            }
        }
        val timedOut = o.timedOut || launcherTimedOut(o.exitCode, o.durationMs, timeoutSec)
        return CommandResult(
            exitCode = if (o.timedOut) EXIT_TIMEOUT else o.exitCode, timedOut = timedOut,
            killedBySystem = !timedOut && o.exitCode == EXIT_SIGKILL, durationMs = o.durationMs,
            output = text, droppedBytes = o.droppedBytes, network = network,
        )
    }

    /**
     * Start the resident stdio process in the sandbox. Just like the one-time command, first prepare the operating environment, build the workspace, and write resolv.conf; no mobile tool bridge is provided
     * (stdio server only takes its own stdin/stdout).
     *
     * While the process is alive, it holds the lease of the tree ([SandboxTree.lease]), which is not exclusive to ordinary shared: (changing the root file system, resetting, clearing the workspace)
     * Stop the process and withdraw the permission as soon as it comes, and you will not be blocked by server that is open in a task for an hour; if you adjust the process later, it will report that the connection has been disconnected.
     * Get another short shared in the period from directory creation to startup. Exclusive ones will not be deleted until it is finished. Check again after startup to see if they have been taken back.
     */
    override suspend fun openProcess(workspace: String, argv: List<String>, cwd: String?, environment: Map<String, String>): SandboxProcess {
        val network = (status() as? SandboxStatus.Ready)?.network == true
        val rel = cwd?.takeIf { it.isNotEmpty() }?.let { c ->
            val n = SandboxPaths.normalize(c)?.takeIf(SandboxPaths::isWritable)
                ?: throw SandboxError("path_outside_workspace", "cwd must be a directory inside /workspace.", recoverable = true)
            n.removePrefix(SandboxPaths.WORKSPACE).trimStart('/')
        }.orEmpty()
        prepare()
        val started = java.util.concurrent.atomic.AtomicReference<Process?>(null)
        val lease = tree.lease(onRevoke = { started.get()?.let(::stopNow) })
        try {
            val process = tree.shared {
                val ws = withContext(Dispatchers.IO) {
                    dir(workspace).also {
                        dirs.ensureBindSources(it)
                        syncClientScript()
                        rel.takeIf { c -> c.isNotEmpty() }?.let { c -> runCatching { files.mkdirs(it, c) } }
                        if (network) writeResolvConf()
                    }
                }
                val cmd = ProcRunner.argv(dirs, ws, rel, 3600, network, standIns(), argv)
                val env = ProcRunner.env(dirs, null, null, workspace, if (network) proxy() else "", extra = environment)
                val p = withContext(launcherThread + NonCancellable) {
                    sandboxProcess(cmd, env, mergeStderr = false).start()
                }
                started.set(p)
                // When the retraction falls between getting the lease and registering the process onRevoke I didn’t see it: make up for it here
                if (lease.revoked) {
                    stopNow(p)
                    throw SandboxError("sandbox_busy", "The sandbox is being reset; try again later.", recoverable = true)
                }
                p
            }
            return SandboxProcessHandle(process, lease)
        } catch (e: Throwable) {
            started.get()?.let(::stopNow)
            lease.close()
            throw e
        }
    }

    suspend fun openShell(key: WorkspaceKey, cols: Int = 80, rows: Int = 24): SandboxShell = openShell(key.wire, cols, rows)

    /**
     * The terminal opened by the user: Create a `/bin/sh` with a pseudo terminal in [workspace]. The same set of launchers as the one-time command,
     * The same workspace, the same network status; no mobile phone bridge is connected, no time limit is set, and it ends when the user turns it off or the tree lock is withdrawn.
     */
    override suspend fun openShell(workspace: String, cols: Int, rows: Int): SandboxShell {
        val ready = status() as? SandboxStatus.Ready
            ?: throw SandboxError("sandbox_unavailable", "The Linux environment is not ready yet.", recoverable = true)
        if (freeBytes() < MIN_FREE_BYTES) {
            throw SandboxError("storage_low", "The phone has less than 500 MB free, so the terminal cannot open.", recoverable = false)
        }
        val network = ready.network
        val c = cols.coerceIn(1, 1000)
        val r = rows.coerceIn(1, 1000)
        prepare()
        val sizeFile = File(dirs.tmp, "pty-${java.util.UUID.randomUUID()}.size")
        val started = java.util.concurrent.atomic.AtomicReference<Process?>(null)
        val revoked = MutableStateFlow(false)
        val exited = CompletableDeferred<Int>()
        val lease = tree.lease(onRevoke = {
            revoked.value = true
            started.get()?.let(::stopNow)
        })
        try {
            val process = tree.shared {
                val ws = withContext(Dispatchers.IO) {
                    sizeFile.parentFile?.mkdirs()
                    sizeFile.writeText("$c $r")
                    dir(workspace).also {
                        dirs.ensureBindSources(it)
                        syncClientScript()
                        if (network) writeResolvConf()
                    }
                }
                val cmd = ProcRunner.argv(
                    dirs, ws, "", 0, network, standIns(), listOf("/bin/sh"),
                    pty = true, ptyCols = c, ptyRows = r, ptySizePath = sizeFile,
                )
                val env = ProcRunner.env(dirs, null, null, workspace, if (network) proxy() else "", pty = true)
                val p = withContext(launcherThread + NonCancellable) {
                    sandboxProcess(cmd, env, mergeStderr = true).start().also(started::set)
                }
                if (lease.revoked) {
                    stopNow(p)
                    throw SandboxError("sandbox_busy", "The sandbox is being reset; try again later.", recoverable = true)
                }
                p
            }
            thread(isDaemon = true, name = "mika-terminal-wait") {
                val code = runCatching { process.waitFor() }.getOrDefault(-1)
                lease.close()
                synchronized(sizeFile) { runCatching { sizeFile.delete() } }
                exited.complete(code)
            }
            return SandboxShellHandle(process, exited, revoked.asStateFlow(), sizeFile)
        } catch (e: Throwable) {
            started.get()?.let(::stopNow)
            lease.close()
            runCatching { sizeFile.delete() }
            throw e
        }
    }

    override fun hostPath(workspace: String, sandboxPath: String, forWrite: Boolean): File? {
        val p = SandboxPaths.normalize(sandboxPath) ?: return null
        return when {
            SandboxPaths.isWritable(p) -> SandboxPaths.resolveHost(dir(workspace), p.removePrefix(SandboxPaths.WORKSPACE).trimStart('/'))
            forWrite -> null
            else -> SandboxPaths.resolveHost(dirs.skills, p.removePrefix(SandboxPaths.SKILLS).trimStart('/'))
        }
    }

    override val files: WorkspaceFileGate get() = dirs.gate

    // Only write (the caller holds SandboxTree permission) can create the workspace directory: reading and checking the path do not hold permission, and the creation will conflict with the reset deletion.
    override fun hostRoot(workspace: String, normalized: String, forWrite: Boolean): Pair<File, String>? = when {
        SandboxPaths.isWritable(normalized) -> dir(workspace).also { if (forWrite) it.mkdirs() } to normalized.removePrefix(SandboxPaths.WORKSPACE).trimStart('/')
        forWrite -> null
        else -> dirs.skills to normalized.removePrefix(SandboxPaths.SKILLS).trimStart('/')
    }

    fun uploadCheck(key: WorkspaceKey, sandboxPath: String): WorkspacePathCheck = uploadCheck(key.wire, sandboxPath)

    /** web_upload path check: only ordinary files in this workspace that pass the threshold are recognized; the skill directory and outside the workspace are considered out of bounds. */
    fun uploadCheck(workspace: String, sandboxPath: String): WorkspacePathCheck {
        hostPath(workspace, sandboxPath, forWrite = true) ?: return WorkspacePathCheck.Outside
        val n = SandboxPaths.normalize(sandboxPath) ?: return WorkspacePathCheck.Outside
        val (root, rel) = hostRoot(workspace, n, forWrite = false) ?: return WorkspacePathCheck.Outside
        return try {
            files.openRead(root, rel).close()
            WorkspacePathCheck.Ok
        } catch (e: SandboxError) {
            if (e.code == WorkspaceFileGate.OUTSIDE) WorkspacePathCheck.Outside else WorkspacePathCheck.NotFound
        }
    }

    /**
     * [file] has been checked by workspace by ShareRules; it is opened once through the gateway when exporting (the root directory is the workspace where it is located), and the amount is calculated based on the size on the handle.
     * Replication also reads from this handle. Unexpected errors are only recorded here MAX, and only the error code and a sentence are handed over, without the private path of MAX.
     */
    override suspend fun share(file: File, name: String): String {
        val export = exporter ?: throw SandboxError("share_unavailable", "Saving files to Downloads is not available in this version.")
        val (within, rel) = withContext(Dispatchers.IO) { workspaceOf(file) }
            ?: throw SandboxError("path_outside_workspace", "Only files inside /workspace can be shared.", recoverable = true)
        val opened = withContext(Dispatchers.IO) { files.openRead(within, rel) }
        return opened.use { g ->
            val reserved = g.size
            quota.reserve(reserved)
            val shared = try {
                export(g, name)
            } catch (e: Throwable) {
                quota.release(reserved)
                throw mapExportError(e)
            }
            quota.settle(reserved, shared.size)
            onShared(shared)
            shared.savedAs
        }
    }

    private fun mapExportError(e: Throwable): Throwable = when (e) {
        is CancellationException, is SandboxError -> e
        is FileTooLarge -> SandboxError("file_too_large", "At most ${ShareRules.MAX_BYTES shr 20} MB can be shared.", recoverable = true)
        is Exception -> {
            Log.w(TAG, "export to Downloads failed", e)
            SandboxError("share_failed", "Saving to Downloads failed.", recoverable = true)
        }
        else -> e
    }

    /** The relative path between the workspace directory where the file is located (the first level under work/ and the workspace; if it is not in any workspace, it is null. */
    private fun workspaceOf(file: File): Pair<File, String>? {
        val work = dirs.work.canonicalFile
        val rel = file.canonicalFile.toRelativeString(work).takeIf { !it.startsWith("..") && it.isNotEmpty() && !File(it).isAbsolute } ?: return null
        val first = rel.substringBefore(File.separatorChar)
        return if (first == rel) null else File(work, first) to rel.substringAfter(File.separatorChar).replace(File.separatorChar, '/')
    }

    override fun freeBytes(): Long = dirs.root.takeIf { it.exists() }?.usableSpace ?: dirs.root.parentFile?.usableSpace ?: 0L

    fun workspaceBytes(key: WorkspaceKey): Long = workspaceBytes(key.wire)

    /** Accumulate without following the link; cache for one minute, and become invalid after running commands in this workspace. */
    override fun workspaceBytes(workspace: String): Long {
        val ws = dir(workspace)
        val cacheKey = ws.name
        val now = System.currentTimeMillis()
        sizes[cacheKey]?.takeIf { now - it.at < SIZE_CACHE_MS }?.let { return it.bytes }
        val bytes = treeBytes(ws.toPath())
        sizes[cacheKey] = SizeEntry(bytes, now)
        return bytes
    }

    /** The pass is created in .mika/ (does not overwrite the existing one); it is thrown when .mika is replaced by a link, etc., and nothing is written. */
    @Synchronized
    override fun saveOutput(workspace: String, text: String): String {
        val root = dir(workspace).apply { mkdirs() }
        var next = (files.list(root, ".mika").mapNotNull { OUT_NAME.matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }.maxOrNull() ?: 0) + 1
        repeat(100) {
            val rel = ".mika/out-$next.txt"
            try {
                files.createNew(root, rel, under = ".mika").use { it.write(text.toByteArray(Charsets.UTF_8)) }
                return "${SandboxPaths.WORKSPACE}/$rel"
            } catch (e: SandboxError) {
                if (e.code != WorkspaceFileGate.FILE_EXISTS) throw IOException("cannot save output: ${e.code}")
                next++
            }
        }
        throw IOException("cannot save output: too many files")
    }

    /** Read the list packaged with App: The command in the sandbox can be changed, so you can’t trust it. */
    override fun scriptManifest(skillPath: String): List<ScriptEntry> {
        val bytes = skillFiles()["$skillPath/scripts/manifest.json"] ?: return emptyList()
        return ScriptManifest.parse(bytes.toString(Charsets.UTF_8))
    }

    override suspend fun prepare() {
        try { sync() } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w(TAG, "skill sync failed", e) }
    }

    private val bundledClient: ByteArray? by lazy(clientScript)

    /** The installed root file system version may not have changed, but the bridge client in APK has been updated. */
    private fun syncClientScript() {
        val expected = bundledClient ?: return
        val rel = "usr/local/bin/mika"
        val matches = runCatching {
            dirs.gate.openRead(dirs.rootfs, rel).use { it.size == expected.size.toLong() && it.read(0, expected.size).contentEquals(expected) }
        }.getOrDefault(false)
        if (!matches || !File(dirs.rootfs, rel).canExecute()) dirs.gate.replace(dirs.rootfs, rel, expected, mode = 493 /* 0755 */)
    }

    override suspend fun verifyScript(skillPath: String, file: String): Boolean {
        val rel = "$skillPath/$file"
        val expected = skillFiles()[rel] ?: return false
        if (withContext(Dispatchers.IO) { SkillsSync.matches(dirs, rel, expected) }) return true
        prepare()
        return withContext(Dispatchers.IO) { SkillsSync.matches(dirs, rel, expected) }
    }

    /** `mika share` and share_file follow the same set of path rules. */
    private fun bridgeFor(workspace: String, network: Boolean, onProgress: (String) -> Unit, phone: PhoneCommandHandler?): SandboxBridge {
        return SandboxBridge(
        onProgress = onProgress,
        onShare = { path, name ->
            val (f, n) = withContext(Dispatchers.IO) { ShareRules.check(this@AndroidSandbox, workspace, path, name) }
            share(f, n)
        },
        info = {
            buildJsonObject { put("version", version); put("network", network); put("workspace", SandboxPaths.WORKSPACE) }
        },
        onPhone = phone?.let { handler -> { tool, args -> handler.call(tool, args) } },
        )
    }

    /**
     * The launcher timeout exit code is 124, but the command itself may also exit with 124, and the launcher does not mark it otherwise.
     * Therefore, only 124 that runs out of the time limit (leaving [TIMEOUT_SLACK_MS] margin is considered a timeout; those that exit with 124 in advance will be counted as the actual exit code of the command.
     */
    internal fun launcherTimedOut(exitCode: Int, durationMs: Long, timeoutSec: Int): Boolean =
        exitCode == EXIT_TIMEOUT && durationMs >= timeoutSec * 1000L - TIMEOUT_SLACK_MS

    private fun standIns(): List<String> = dirs.procStandIns.list()?.sorted().orEmpty()

    /** When connecting to the Internet, write DNS of the current network into the root file system: replace the entire file through the gateway (the commands in the root file system can be changed, but the original links are only replaced). */
    private fun writeResolvConf() {
        val servers = runCatching(dnsServers).getOrNull().orEmpty().ifEmpty { FALLBACK_DNS }
        files.replace(dirs.rootfs, "etc/resolv.conf", servers.joinToString("") { "nameserver $it\n" }.toByteArray())
    }

    internal companion object {
        private val OUT_NAME = Regex("^out-(\\d+)\\.txt$")

        private fun versionOf(context: Context): String =
            runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()

        internal fun dns(context: Context): List<String> {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
            val lp = cm.getLinkProperties(cm.activeNetwork ?: return emptyList()) ?: return emptyList()
            return lp.dnsServers.mapNotNull { it.hostAddress }
        }

        internal fun treeBytes(root: Path): Long {
            if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) return 0
            var total = 0L
            Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (attrs.isRegularFile) total += attrs.size()
                    return FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
            })
            return total
        }

        /**
         * start() on dedicated thread, rest on IO thread: read output (upper limit 1 MB), etc. end. If [limitMs] is still not over, kill him by force.
         * When canceling the coroutine, SIGTERM first (the launcher clears the entire process tree after receiving it), [DESTROY_GRACE_MS] and then SIGKILL.
         */
        internal suspend fun launch(
            cmd: List<String>, env: Map<String, String>, limitMs: Long,
            start: (ProcessBuilder) -> Process = ProcessBuilder::start,
        ): ProcOutcome {
            val begin = System.nanoTime()
            // The startup itself cannot be canceled. withContext If the result is canceled when returning it to the original coroutine, the result will be lost.
            // So the process is written down in the block: even if the result is lost, you will know who to kill.
            var started: Process? = null
            try {
                withContext(launcherThread + NonCancellable) {
                    started = start(sandboxProcess(cmd, env, mergeStderr = true))
                }
            } catch (e: CancellationException) {
                started?.let(::abandon)
                throw e
            }
            val p = started!!
            // Use ordinary threads to read output: blocked read cannot be canceled. Putting it in a coroutine will make cancellation wait forever.
            val collector = OutputCollector(ProcRunner.OUTPUT_LIMIT)
            val reader = thread(isDaemon = true, name = "mika-sandbox-output") { runCatching { p.inputStream.use(collector::drain) } }
            try {
                // Canceled during startup: thrown here, kill the newly started process by catch below
                currentCoroutineContext().ensureActive()
                p.outputStream.close()
                val finished = runInterruptible(Dispatchers.IO) { p.waitFor(limitMs, TimeUnit.MILLISECONDS) }
                if (!finished) p.destroyForcibly()
                val code = runInterruptible(Dispatchers.IO) { p.waitFor() }
                // Normally, the entire process tree has been cleared before the launcher exits, and the pipeline is closed; in case there are still descendants occupying the pipeline, the wait will not be infinite.
                runInterruptible(Dispatchers.IO) { reader.join(READER_GRACE_MS) }
                // There are still descendants occupying the pipe: turn off our end, and the reading thread will end.
                if (reader.isAlive) runCatching { p.inputStream.close() }
                val (bytes, dropped) = collector.snapshot()
                return ProcOutcome(code, bytes, dropped, !finished, (System.nanoTime() - begin) / 1_000_000)
            } catch (e: CancellationException) {
                abandon(p)
                throw e
            }
        }

        /** First SIGTERM (the launcher clears the entire process tree after receiving it), [DESTROY_GRACE_MS] and then SIGKILL. */
        private fun abandon(p: Process) {
            p.destroy()
            reapAsync(p, "mika-sandbox-reaper")
        }
    }
}

/** The ProcessBuilder: environment variable of the sandbox process only uses [env](does not inherit MAX's); when [mergeStderr] is true, the standard error is merged into the standard output. */
private fun sandboxProcess(cmd: List<String>, env: Map<String, String>, mergeStderr: Boolean): ProcessBuilder =
    ProcessBuilder(cmd).redirectErrorStream(mergeStderr).apply {
        environment().clear()
        environment().putAll(env)
    }

/**
 * Create a new daemon thread [name]. The bottom line is: [DESTROY_GRACE_MS] [p] before retreating SIGKILL, then (regardless of success or failure) adjust [after].
 * If SIGTERM: is not sent, the caller decides on his own (the terminal must first set up the cover and then destroy).
 */
private fun reapAsync(p: Process, name: String, after: () -> Unit = {}) {
    thread(isDaemon = true, name = name) {
        try {
            if (!p.waitFor(DESTROY_GRACE_MS, TimeUnit.MILLISECONDS)) p.destroyForcibly()
        } finally {
            after()
        }
    }
}

/** First SIGTERM launcher (it will clear the entire process tree), then SIGKILL if it does not exit within [DESTROY_GRACE_MS]; block until the process is gone. */
private fun stopNow(p: Process) {
    runCatching { p.outputStream.close() }
    p.destroy()
    if (!p.waitFor(DESTROY_GRACE_MS, TimeUnit.MILLISECONDS)) {
        p.destroyForcibly()
        p.waitFor(DESTROY_GRACE_MS, TimeUnit.MILLISECONDS)
    }
}

/** [AndroidSandbox.openProcess]'s resident process: When shutting down, first SIGTERM the launcher (it will clear the entire process tree), then SIGKILL, and return the lease. */
private class SandboxProcessHandle(
    private val process: Process,
    private val lease: com.hmx.assistant.core.workspace.SandboxTree.Lease,
) : SandboxProcess {
    override val stdin: java.io.OutputStream get() = process.outputStream
    override val stdout: java.io.InputStream get() = process.inputStream
    override val stderr: java.io.InputStream get() = process.errorStream

    override fun close() {
        runCatching { process.outputStream.close() }
        runCatching { process.destroy() }
        // The lease must be returned only after the process tree is cleared: processes that are still writing the workspace should not collide with the reset (the reset will be taken back first and the process will be stopped by itself, without waiting here)
        reapAsync(process, "mika-sandbox-stdio-reaper") { lease.close() }
        runCatching { process.inputStream.close() }
        runCatching { process.errorStream.close() }
    }
}

/** When closing, first SIGTERM launcher, then SIGKILL. The waiting thread hands back the lease after the process exits. */
private class SandboxShellHandle(
    private val process: Process,
    override val exited: Deferred<Int>,
    override val revoked: StateFlow<Boolean>,
    private val sizeFile: File,
) : SandboxShell {
    override val input: java.io.OutputStream get() = process.outputStream
    override val output: java.io.InputStream get() = process.inputStream

    override fun resize(cols: Int, rows: Int) {
        if (cols !in 1..1000 || rows !in 1..1000) return
        synchronized(sizeFile) {
            if (process.isAlive) runCatching { sizeFile.writeText("$cols $rows") }
        }
    }

    override fun close() {
        // Android's destroy() signals the process before closing its pipes, but it can
        // still wait on a writer during stream cleanup. Arm the watchdog before calling it.
        reapAsync(process, "mika-terminal-reaper")
        runCatching { process.destroy() }
        runCatching { process.outputStream.close() }
        runCatching { process.inputStream.close() }
    }
}
