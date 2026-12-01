package com.hmx.assistant.mcp

import com.hmx.assistant.core.cap.mcp.McpPackageSpec
import com.hmx.assistant.core.cap.sandbox.SandboxPort
import com.hmx.assistant.core.workspace.SandboxError
import com.hmx.assistant.core.workspace.SandboxPaths

/**
 * stdio Package installation and caching: install to the workspace controlled cache, return the argv prefix of the directory where the executable file is located after installation,
 * The MCP service itself is not executed. The caller combines the prefix with the preset declaration argv to form the final command.
 *
 * Security: Do not download when it is not confirmed or cached; installation is only performed at [confirmed]; after success, the success mark is written atomically, and no mark is left for interruption/failure.
 * Can be retried; the secret only enters the process through the environment variable of Task 5, and never enters the argv generated here.
 */
interface McpPackageProvisioner {
    /**
     * Ensure that [spec] is loaded into the shared package cache's [workspace] view, returning the argv prefix (single element: executable directory, e.g.
     * `/opt/mika/mcp-cache/npm-<name>-<version>/node_modules/.bin`). Thrown when not cached and [confirmed] is false
     * `mcp_package_consent`; Download/installation failure throws `mcp_package_install_failed` which can be retried.
     */
    suspend fun prepare(workspace: String, spec: McpPackageSpec, confirmed: Boolean): List<String>
}

class McpPackageManager(
    private val port: SandboxPort,
    private val networkAllowed: () -> Boolean = { port.networkAllowed() },
) : McpPackageProvisioner {

    override suspend fun prepare(workspace: String, spec: McpPackageSpec, confirmed: Boolean): List<String> {
        val cache = cacheDir(spec)
        val marker = "$cache/.ok"
        if (probe(workspace, listOf("test", "-f", marker))) return prefix(spec, cache)
        if (!confirmed) throw consentError(spec)
        requireSupported(spec)
        if (!networkAllowed()) {
            throw SandboxError("mcp_package_network", "The sandbox has no network access, so this package cannot be installed. Turn on network access and try again.", recoverable = true)
        }
        val result = port.run(workspace, installArgv(spec, cache), null, INSTALL_TIMEOUT_MS) { }
        if (result.exitCode != 0) {
            runCatching { port.run(workspace, listOf("rm", "-rf", cache), null, CLEANUP_TIMEOUT_MS) {} }
            throw SandboxError(
                "mcp_package_install_failed",
                "Installing ${spec.name} ${spec.version} failed: " + result.output.trim().takeLast(400),
                recoverable = true,
            )
        }
        port.run(workspace, listOf("mkdir", "-p", cache), null, CLEANUP_TIMEOUT_MS) {}
        port.run(workspace, listOf("touch", marker), null, CLEANUP_TIMEOUT_MS) {}
        return prefix(spec, cache)
    }

    private suspend fun probe(workspace: String, argv: List<String>): Boolean =
        port.run(workspace, argv, null, PROBE_TIMEOUT_MS) {}.exitCode == 0

    private fun prefix(spec: McpPackageSpec, cache: String): List<String> = when (spec.ecosystem) {
        "npm" -> listOf("$cache/node_modules/.bin")
        "pypi" -> listOf("$cache/bin")
        else -> emptyList()
    }

    private fun installArgv(spec: McpPackageSpec, cache: String): List<String> = when (spec.ecosystem) {
        "npm" -> listOf("npm", "install", "${spec.name}@${spec.version}", "--ignore-scripts", "--no-audit", "--no-fund", "--no-save", "--prefix", cache)
        "pypi" -> listOf("python3", "-m", "pip", "install", "${spec.name}==${spec.version}", "--only-binary=:all:", "--prefix", cache)
        else -> emptyList()
    }

    private fun requireSupported(spec: McpPackageSpec) {
        if (spec.ecosystem !in setOf("npm", "pypi")) {
            throw SandboxError("mcp_package_unsupported", "Packages from ${spec.ecosystem} are not supported for stdio servers.", recoverable = false)
        }
    }

    private fun consentError(spec: McpPackageSpec): SandboxError = SandboxError(
        "mcp_package_consent",
        "This stdio server needs to install ${spec.name} ${spec.version} from ${spec.source}. Confirm to download and install it.",
        recoverable = true,
    )

    private fun cacheDir(spec: McpPackageSpec): String {
        val safe = spec.name.map { if (it.isLetterOrDigit() || it == '.' || it == '-' || it == '_') it else '_' }.joinToString("")
        return "${SandboxPaths.MCP_CACHE}/${spec.ecosystem}-$safe-${spec.version}"
    }

    private companion object {
        const val PROBE_TIMEOUT_MS = 15_000L
        const val CLEANUP_TIMEOUT_MS = 30_000L
        const val INSTALL_TIMEOUT_MS = 5 * 60_000L
    }
}
