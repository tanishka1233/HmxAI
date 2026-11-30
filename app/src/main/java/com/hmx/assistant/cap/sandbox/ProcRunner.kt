package com.hmx.assistant.cap.sandbox

import com.hmx.assistant.cap.OutputCollector
import com.hmx.assistant.core.net.LocalHosts
import com.hmx.assistant.core.workspace.SandboxPaths
import java.io.File
import java.io.InputStream
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs

/** The original result of a process run; [timedOut] only means that the time limit on the Kotlin side has expired. */
internal class ProcOutcome(val exitCode: Int, val output: ByteArray, val droppedBytes: Long, val timedOut: Boolean, val durationMs: Long)

/** The command line and environment variables of the launcher + PRoot. */
object ProcRunner {
    const val OUTPUT_LIMIT = 1 shl 20
    const val PATH = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
    /** When using a proxy, the local machine and LAN address are still directly connected (the same as MAX's own connection, see [LocalHosts]). */
    const val NO_PROXY = LocalHosts.NO_PROXY
    /** The format of explicitly appended environment variable names (same as the env target of preset. */
    private val ENV_NAME = Regex("[A-Za-z_][A-Za-z0-9_]*")
    /** The keys filled in by MAX in the basic allowlist must not be overwritten by the parsed environment. */
    private val RESERVED_ENV = setOf(
        "PROOT_LOADER", "PROOT_TMP_DIR", "HOME", "PATH", "LANG", "TMPDIR", "TZ",
        "MIKA_BRIDGE", "MIKA_TOKEN", "MIKA_CONVERSATION", "TERM", "HISTFILE",
        "http_proxy", "https_proxy", "all_proxy", "no_proxy",
        "HTTP_PROXY", "HTTPS_PROXY", "ALL_PROXY", "NO_PROXY",
    )

    /**
     * [cwd]: The relative path under `/workspace`, the empty string is `/workspace`; [standIns]: The substitute file name under `files/sandbox/proc/`,
     * Each is tied to /proc/<name>. /dev only binds the devices listed in [ProotDevices] (does not bind the entire /dev, see instructions there).
     * When [timeoutSec] is 0, there is no time limit; when [pty] is true, a pseudo terminal is given to the command (for user terminals);
     * [ptySizePath] is a small file whose window size can be changed during operation (the content is "column row", mikarun is read every 200ms).
     */
    fun argv(
        dirs: SandboxDirs, workspace: File, cwd: String, timeoutSec: Int, network: Boolean, standIns: List<String>, command: List<String>,
        devices: List<String> = ProotDevices.bindArgs(),
        pty: Boolean = false, ptyCols: Int = 80, ptyRows: Int = 24, ptySizePath: File? = null,
    ): List<String> = buildList {
        add(dirs.lib("libmikarun.so").path)
        if (timeoutSec > 0) addAll(listOf("--timeout", timeoutSec.toString()))
        addAll(listOf("--net", if (network) "on" else "off"))
        if (pty) addAll(listOf("--pty", "--pty-cols", ptyCols.toString(), "--pty-rows", ptyRows.toString()))
        if (pty && ptySizePath != null) addAll(listOf("--pty-size", ptySizePath.path))
        add("--")
        add(dirs.lib("libproot.so").path)
        addAll(listOf("--kill-on-exit", "--link2symlink", "-0", "-r", dirs.rootfs.path))
        addAll(devices)
        addAll(listOf("-b", "/proc", "-b", "/sys"))
        for (s in standIns) addAll(listOf("-b", "${File(dirs.procStandIns, s).path}:/proc/$s"))
        addAll(
            listOf(
                "-b", "${workspace.path}:${SandboxPaths.WORKSPACE}",
                "-b", "${dirs.skills.path}:${SandboxPaths.SKILLS}",
                "-b", "${dirs.mcpCache.path}:${SandboxPaths.MCP_CACHE}",
                "-w", if (cwd.isEmpty()) SandboxPaths.WORKSPACE else "${SandboxPaths.WORKSPACE}/$cwd",
            ),
        )
        addAll(command)
    }

    /** The environment is cleared first and only these are given; when the bridge is not open, MIKA_BRIDGE / MIKA_TOKEN will not be given. [pty] and empty history files for the terminal. */
    fun env(
        dirs: SandboxDirs, bridgeName: String?, token: String?, conversationId: String,
        /** The network proxy of the container; an empty string means not using it (see NetProxyStore). The caller is not allowed to give an empty string when connected to the Internet. */
        proxy: String = "",
        pty: Boolean = false,
        /** The parsed explicit environment (stdio secret is processed here); only appends, does not overwrite the basic items, and the key/value is verified. */
        extra: Map<String, String> = emptyMap(),
    ): Map<String, String> = buildMap {
        put("PROOT_LOADER", dirs.lib("libproot_loader.so").path)
        put("PROOT_TMP_DIR", dirs.tmp.path)
        put("HOME", "/root")
        put("PATH", PATH)
        put("LANG", "C.UTF-8")
        put("TMPDIR", "/tmp")
        // The current time zone of the phone is read every time it is started; libc of Alpine will not read the system time zone of Android.
        put("TZ", timezone())
        bridgeName?.let { put("MIKA_BRIDGE", it) }
        token?.let { put("MIKA_TOKEN", it) }
        put("MIKA_CONVERSATION", conversationId)
        if (pty) {
            put("TERM", "xterm-256color")
            // The history of shell is managed in memory by App; do not write entered commands (which may have keys) into rootfs.
            put("HISTFILE", "/dev/null")
        }
        // The proxy is only used for commands in the container: common tools recognize these variables (some only recognize uppercase letters); the local address does not use the proxy
        if (proxy.isNotBlank()) {
            for (name in listOf("http_proxy", "https_proxy", "all_proxy")) {
                put(name, proxy)
                put(name.uppercase(), proxy)
            }
            put("no_proxy", NO_PROXY)
            put("NO_PROXY", NO_PROXY)
        }
        // The parsed explicit environment is only appended to allowlist and does not cover any basic items; the secret value is not entered into argv and is not logged.
        extra.forEach { (name, value) ->
            require(ENV_NAME.matches(name) && name !in RESERVED_ENV) { "Invalid environment variable name" }
            require(!value.contains('\u0000')) { "Environment values cannot contain NUL" }
            put(name, value)
        }
    }

    /**
     * The mobile phone time zone is written as TZ in the sandbox. The region name (such as Asia/Shanghai) is given as it is, and is parsed by the tzdata that comes with the running environment, retaining historical offsets and daylight saving time;
     * The fixed offset (GMT+08:00 and the like) cannot be given as it is: the sign in TZ of POSIX is opposite to it. Replace the whole point with Etc/GMT-8 this type of tzdata name,
     * The rest is written in the form POSIX `<+0545>-05:45`; use UTC when the time zone cannot be read.
     */
    internal fun timezone(zone: () -> ZoneId = ZoneId::systemDefault): String {
        val z = runCatching(zone).getOrNull() ?: return "UTC"
        val fixed = z as? ZoneOffset ?: z.id.takeIf { it.startsWith("GMT") || it.startsWith("UT") }?.let { z.normalized() as? ZoneOffset }
        val s = fixed?.totalSeconds ?: return z.id
        if (s == 0) return "UTC"
        if (s % 3600 == 0 && s / 3600 in -12..14) return "Etc/GMT" + (if (s > 0) "-" else "+") + abs(s / 3600)
        val a = abs(s)
        val hm = String.format(Locale.ROOT, "%02d%02d", a / 3600, a / 60 % 60)
        val posix = String.format(Locale.ROOT, "%02d:%02d", a / 3600, a / 60 % 60) +
            (if (a % 60 != 0) String.format(Locale.ROOT, ":%02d", a % 60) else "")
        return if (s > 0) "<+$hm>-$posix" else "<-$hm>$posix"
    }

    /** Read the end of the stream and see [OutputCollector] for the result. */
    internal fun collect(input: InputStream, limit: Int = OUTPUT_LIMIT): Pair<ByteArray, Long> =
        OutputCollector(limit).apply { drain(input) }.snapshot()
}
