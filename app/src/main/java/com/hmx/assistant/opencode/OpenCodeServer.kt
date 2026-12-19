package com.hmx.assistant.opencode

import com.hmx.assistant.cap.sandbox.SandboxDirs
import com.hmx.assistant.core.cap.sandbox.SandboxPort
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.concurrent.TimeUnit

class OpenCodeServerException(message: String) : Exception(message)

/** A running loopback server: [baseUrl] plus the Basic-auth password it was started with. */
data class OpenCodeEndpoint(val baseUrl: String, val password: String)

sealed interface OpenCodeServerState {
    data object Stopped : OpenCodeServerState
    data object Starting : OpenCodeServerState
    data class Running(val version: String?) : OpenCodeServerState
    data class Failed(val message: String) : OpenCodeServerState
}

/**
 * One `opencode serve` process for the whole app, bound to loopback with a random Basic-auth password.
 *
 * OpenCode is started with our own `OPENCODE_CONFIG` (never the user's own config) and with auto-update disabled; the
 * app talks to it over the v2 HTTP API. The free Zen models only work inside OpenCode's client, which is exactly why
 * this server exists: MAX never needs an OpenCode API key of its own for the free tier.
 *
 * The sandbox launcher gives resident processes an hour; [ensure] notices a dead server and starts it again.
 */
class OpenCodeServer(
    private val dirs: SandboxDirs,
    private val sandbox: SandboxPort,
    private val health: OkHttpClient,
    scope: CoroutineScope? = null,
) {
    private val ownScope = scope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val _state = MutableStateFlow<OpenCodeServerState>(OpenCodeServerState.Stopped)
    val state: StateFlow<OpenCodeServerState> = _state.asStateFlow()
    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private var process: com.hmx.assistant.core.cap.sandbox.SandboxProcess? = null
    private var endpoint: OpenCodeEndpoint? = null

    /** Start if needed and return the endpoint; [onLog] sees the start-up log lines. */
    suspend fun ensure(onLog: (String) -> Unit = {}): OpenCodeEndpoint = withContext(Dispatchers.IO) {
        lock.withLock {
            val existing = endpoint
            if (existing != null && alive(existing)) return@withLock existing
            closeProcess()
            _state.value = OpenCodeServerState.Starting
            val port = freePort()
            val password = randomPassword()
            val configError = runCatching { writeConfig() }.exceptionOrNull()
            if (configError != null) fail("Could not write the OpenCode config: ${configError.message}")

            val argv = listOf(OpenCodeInstaller.BINARY_PATH, "serve", "--hostname", "127.0.0.1", "--port", port.toString())
            val env = mapOf(
                "OPENCODE_SERVER_PASSWORD" to password,
                "OPENCODE_CONFIG" to CONFIG_PATH,
                "OPENCODE_DISABLE_AUTOUPDATE" to "1",
            )
            log("Starting OpenCode on 127.0.0.1:$port")
            val started = try {
                sandbox.openProcess(OpenCodeInstaller.WORKSPACE, argv, null, env)
            } catch (e: Exception) {
                fail("Could not start OpenCode: ${e.message ?: e.javaClass.simpleName}")
            }
            process = started
            endpoint = OpenCodeEndpoint("http://127.0.0.1:$port", password)
            ownScope.launch(Dispatchers.IO) { readLines(started) }
            val info = pollInfo(port, password)
            if (info == null) {
                val tail = _log.value.takeLast(6).joinToString(" | ")
                closeProcess()
                fail("OpenCode did not start in time." + if (tail.isBlank()) "" else " Recent output: $tail")
            }
            log("OpenCode ready: $info")
            onLog("OpenCode ready")
            _state.value = OpenCodeServerState.Running(info)
            endpoint!!
        }
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        lock.withLock {
            closeProcess()
            _state.value = OpenCodeServerState.Stopped
        }
    }

    fun close() {
        closeProcess()
        ownScope.cancel()
    }

    private suspend fun fail(message: String): Nothing {
        _state.value = OpenCodeServerState.Failed(message)
        log(message)
        throw OpenCodeServerException(message)
    }

    private fun alive(e: OpenCodeEndpoint): Boolean = process?.let { true } == true && info(e, 1_500) != null

    private fun pollInfo(port: Int, password: String): String? {
        val e = OpenCodeEndpoint("http://127.0.0.1:$port", password)
        val deadline = System.currentTimeMillis() + START_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val info = info(e, 1_500)
            if (info != null) return info
            if (process == null) return null
            Thread.sleep(500)
        }
        return null
    }

    /** `GET /api/info` with Basic auth; returns the OpenCode version when it answers 200. */
    private fun info(e: OpenCodeEndpoint, timeoutMs: Long): String? {
        val client = health.newBuilder()
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()
        val request = Request.Builder().url(e.baseUrl + "/api/info")
            .header("Authorization", Credentials.basic("opencode", e.password))
            .build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) return null
                Regex("\"version\"\\s*:\\s*\"([^\"]+)\"").find(body)?.groupValues?.getOrNull(1)
                    ?: body.take(120).ifBlank { "running" }
            }
        }.getOrNull()
    }

    private suspend fun writeConfig() = dirs.exclusiveWrite {
        if (!dirs.rootfs.isDirectory) dirs.rootfs.mkdirs()
        dirs.gate.writeStream(dirs.rootfs, CONFIG_REL, 0x180 /* 0600 */) { out ->
            out.write(CONFIG.toByteArray())
        }
    }

    private fun readLines(p: com.hmx.assistant.core.cap.sandbox.SandboxProcess) {
        for (stream in listOf(p.stdout, p.stderr)) {
            ownScope.launch(Dispatchers.IO) {
                runCatching {
                    stream.bufferedReader().useLines { lines ->
                        for (line in lines) {
                            if (line.isNotBlank()) log(line.take(500))
                        }
                    }
                }
            }
        }
    }

    private fun log(line: String) {
        // The password is printed on start-up; it never leaves the server object.
        if (line.contains("password", ignoreCase = true)) return
        _log.value = (_log.value + line).takeLast(MAX_LOG_LINES)
    }

    private fun closeProcess() {
        runCatching { process?.close() }
        process = null
        endpoint = null
    }

    private fun freePort(): Int = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    private fun randomPassword(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val CONFIG_PATH = "/root/.opencode/max/opencode.json"
        const val CONFIG_REL = "root/.opencode/max/opencode.json"
        const val START_TIMEOUT_MS = 90_000L
        const val MAX_LOG_LINES = 200
        /** Hidden agent used by the main-chat bridge: no OpenCode tools of its own, only MAX's text protocol. */
        const val CHAT_AGENT = "max-chat"

        /**
         * Ask before changing files or running shell commands, so MAX can show the same approval cards AntiGem-style.
         * The v2 config format takes a ruleset; providers are not declared, the built-in `opencode` provider and its
         * free Zen models are what the CLI already has. `max-chat` is the bridge agent used by the main chat: its
         * permissions deny every built-in tool and MAX injects its own system prompt, tools and transcript through
         * session instruction entries.
         */
        const val CONFIG = """{
  "${'$'}schema": "https://opencode.ai/config.json",
  "permissions": [
    {"action": "edit", "resource": "*", "effect": "ask"},
    {"action": "bash", "resource": "*", "effect": "ask"}
  ],
  "agents": {
    "max-chat": {
      "mode": "primary",
      "hidden": true,
      "system": "You are the language model inside MAX's agent loop. Follow the instructions and tool protocol in the context blocks exactly. Do not use tools of your own.",
      "permissions": [
        {"action": "*", "resource": "*", "effect": "deny"}
      ]
    }
  }
}
"""
    }
}
