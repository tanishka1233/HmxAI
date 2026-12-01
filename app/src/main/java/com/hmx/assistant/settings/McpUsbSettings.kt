package com.hmx.assistant.settings

import com.hmx.assistant.core.mcp.McpUsb
import com.hmx.assistant.core.remote.RemoteOwnership
import com.hmx.assistant.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.security.SecureRandom
import java.util.Base64

/**
 * Switches and tokens connected to a computer via USB (the kind that the computer opens with adb). Like the local area network ([McpSettings]), each has its own business, and each uses its own token.
 *
 * - A new token is generated when it is opened; if it is already opened and opened again, the original one will be used (the computer reruns the command, and the configured one will not be invalidated).
 * - After monitoring, [publish] writes the connection information to [infoFile](external file directory; on Android 11+ only MAX and the shell can read it).
 * - Forget the token when shutting down (replace it with a new one next time you open it) and delete the connection information file.
 * - No cross-reboot: The switch remembers which time it was turned on ([bootId]). It will be turned off after another boot, and the files left last time can be cleared easily.
 *
 * The token is also written in plain text in the connection information file (to be read by the computer), so App also stores plain text in its own private directory without additional encryption.
 */
class McpUsbSettings(
    private val dir: File,
    private val bootId: () -> String,
    private val infoFile: () -> File?,
    private val random: SecureRandom = SecureRandom(),
    migrateTaskOwner: (String) -> Unit = {},
) {
    private val file = File(dir, "mcp-usb.json")
    private val _enabled = MutableStateFlow(false)
    @Volatile private var token: String? = null

    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    init {
        val o = runCatching { Json.parseToJsonElement(file.readText()) as? JsonObject }.getOrNull()
        val boot = (o?.get("boot") as? JsonPrimitive)?.content
        val t = (o?.get("token") as? JsonPrimitive)?.content?.takeIf { it.length >= MIN_TOKEN }
        // The old version uses the token digest for ownership and migrates tasks from the last booted token before clearing it.
        if (t != null) migrateTaskOwner(RemoteOwnership.of(t))
        if (boot != null && boot == bootId() && t != null) {
            token = t
            _enabled.value = true
        } else {
            file.delete()
            runCatching { infoFile()?.delete() }
        }
    }

    /** Token when on; null when off. */
    fun token(): String? = token

    /** Open; if it is already open, the original token will be used. Returns the token at this moment. */
    @Synchronized fun enable(): String {
        token?.let { return it }
        val t = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
        dir.mkdirs()
        AtomicFiles.write(file, buildJsonObject { put("boot", bootId()); put("token", t) }.toString(), durable = false)
        token = t
        _enabled.value = true
        return t
    }

    /** Turn off: The token is invalidated on the spot and the connection information file is deleted. */
    @Synchronized fun disable() {
        token = null
        _enabled.value = false
        file.delete()
        unpublish()
    }

    /** The monitoring sounds: write the connection information to the computer (write the temporary file first and then rename it, so the computer will not read half of it while it is reading). Does nothing when closed. */
    @Synchronized fun publish(port: Int) {
        val t = token ?: return
        val f = infoFile() ?: return
        f.parentFile?.mkdirs()
        val ok = AtomicFiles.write(f, McpUsb.info(port, t, bootId()), durable = false,
            move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry)
        check(ok) { "rename failed" }
    }

    /** Not monitoring (not turned on, turned off): Delete the connection information file, and the script on the computer will know that it is not turned on. */
    @Synchronized fun unpublish() {
        runCatching { infoFile()?.delete() }
    }

    private companion object {
        const val MIN_TOKEN = 32
    }
}
