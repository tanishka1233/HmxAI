package com.hmx.assistant.mcp

import com.hmx.assistant.core.mcp.McpRpc
import android.content.Context
import android.content.Intent
import android.util.Log
import com.hmx.assistant.BuildConfig
import com.hmx.assistant.core.remote.RemoteAccess
import com.hmx.assistant.core.remote.RemoteActivity
import com.hmx.assistant.core.remote.RemoteHost
import com.hmx.assistant.core.remote.RemoteEndpoints
import com.hmx.assistant.core.remote.RelayClient
import com.hmx.assistant.core.remote.RelayGateway
import com.hmx.assistant.core.workspace.AtomicFiles
import com.hmx.assistant.settings.RelaySettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import com.hmx.assistant.core.mcp.McpUsb
import com.hmx.assistant.core.device.shell.HelperHandoff
import com.hmx.assistant.device.AndroidDeviceAccess
import com.hmx.assistant.core.remote.RemoteTasks
import com.hmx.assistant.core.remote.RunExportSource
import com.hmx.assistant.record.RunStore
import com.hmx.assistant.task.RemoteRunExport
import com.hmx.assistant.task.RemoteTaskHub
import com.hmx.assistant.settings.McpSettings
import com.hmx.assistant.settings.McpUsbSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

/** The computer connection looks like at the moment: it is closed, which port it is listening on, or it cannot be opened (the port is occupied, etc.). */
sealed interface McpServerState {
    data object Off : McpServerState
    data class Listening(val port: Int) : McpServerState
    data class Failed(val message: String) : McpServerState
}

/**
 * Computer connection (MCP) switches and services: one copy of the entire process. For the monitoring range of LAN ([settings]) and USB([usb]), see [McpModes],
 * The remote gateway ([relaySettings] uses a separate outbound channel. There is a [McpService] front desk service that starts when it is turned on,
 * Local monitoring and outbound connections are determined by their respective switches; they will stop when both are turned off. Tasks in the three modes share [tasks] and the same protocol entry.
 */
class McpRuntime(
    private val context: Context, val settings: McpSettings, val usb: McpUsbSettings, private val tasks: RemoteTasks,
    val device: AndroidDeviceAccess,
    val relaySettings: RelaySettings,
    private val history: com.hmx.assistant.core.remote.RemoteHistory? = null,
    calls: com.hmx.assistant.core.calls.PhoneCallPort? = null,
    companion: com.hmx.assistant.core.remote.RemoteCompanion? = null,
) {
    private val _state = MutableStateFlow<McpServerState>(McpServerState.Off)
    val state: StateFlow<McpServerState> = _state.asStateFlow()
    @Volatile private var host: RemoteHost? = null
    private var hostListen = McpModes.Listen.Off
    private val records: RunExportSource? = (tasks as? RemoteTaskHub)?.let { hub -> RemoteRunExport(hub) { RunStore(context) } }
    private val endpoints = RemoteEndpoints(tasks, BuildConfig.VERSION_NAME, device = device.access, history = history, records = records, calls = calls, companion = companion,
        paused = com.hmx.assistant.settings.MaxPause.get(context))
    private val relayAccess = RemoteAccess(token = { if (relaySettings.config.value.enabled) settings.token() else null })
    // For requests coming through the gateway, you need to turn on "Allow wake-up and unlocking through the gateway" to see the screen capabilities; the remote screen brightening and unlocking permissions on the phone still need to be turned on.
    private val relay = RelayClient(CoroutineScope(SupervisorJob() + Dispatchers.IO), { req ->
        relayAccess.handle(req) { endpoints.handle(it, deviceAccess = relaySettings.config.value.deviceAccess, historyAccess = false) }
    })
    private val relayNetwork = RelayNetwork(context, relay::networkChanged)
    val relayState get() = relay.state
    private val active get() = listen() != McpModes.Listen.Off || relaySettings.config.value.enabled

    /** The most recently connected client and the last request; empty when not listening. */
    val activity: RemoteActivity get() = if (active) endpoints.activity.value else RemoteActivity()

    /** Pairing only saves credentials and the user must enable remote access separately. */
    suspend fun pairRelay(gateway: String, code: String) {
        check(!relaySettings.config.value.paired) { "Unpair the previous gateway first" }
        val remote = RelayGateway(RelayGateway.parse(gateway), RelayGateway.http())
        val paired = remote.pair(code)
        try { relaySettings.save(paired) }
        catch (e: Exception) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { remote.unpair(paired.deviceToken) } }
            throw e
        }
    }

    fun setRelayDeviceAccess(on: Boolean) = relaySettings.setDeviceAccess(on)

    fun setRelayEnabled(on: Boolean) {
        if (!on) { relayNetwork.stop(); relay.stop() }
        try { relaySettings.setEnabled(on) } finally { if (!on) apply() }
        if (on) apply()
    }

    suspend fun unpairRelay() {
        setRelayEnabled(false)
        relaySettings.pairing()?.let { RelayGateway(RelayGateway.parse(it.gateway), RelayGateway.http()).unpair(it.deviceToken) }
        relaySettings.clear()
    }

    fun listen(): McpModes.Listen = McpModes.listen(settings.enabled.value, usb.enabled.value)

    /** The LAN switch on the settings page. */
    fun setEnabled(on: Boolean) {
        settings.setEnabled(on)
        apply()
    }

    /** The switch like USB on the settings page (the computer moves [McpService] through the adb switch, the same set). */
    fun setUsbEnabled(on: Boolean) {
        if (on) usb.enable() else usb.disable()
        apply()
    }

    /** Change the listening port: save and rewrite the script running on the computer according to the new port; if there is a connection open, restart the service according to the new port to rebind and resend the connection information. */
    fun setPort(port: Int) {
        settings.setPort(port)
        writeUsbScript()
        apply()
    }

    /** The switch has changed: There is also a method that allows the service to re-monitor by pressing the new switch when it is turned on, and stops the service when it is turned off. */
    private fun apply() {
        if (active) ensureRunning() else {
            context.stopService(Intent(context, McpService::class.java))
            _state.value = McpServerState.Off
        }
    }

    /**
     * There is one method that starts the service when it is turned on (if it is already running, just press the switch to readjust it). The foreground service may be rejected by the system from the background, and then it will be recorded as not started.
     * Wait until the MAX interface is opened next time to start again.
     */
    fun ensureRunning() {
        if (!active || com.hmx.assistant.settings.FeatureFlags.get(context).quitRequested()) return
        runCatching { context.startForegroundService(Intent(context, McpService::class.java)) }
            .onFailure { e ->
                Log.w(TAG, "could not start computer access service", e)
                _state.value = McpServerState.Failed(e.message ?: e::class.simpleName.orEmpty())
            }
    }

    /**
     * Adjusted by [McpService]: Synchronize local monitoring and remote channels. Reuse the service when the listening range does not change, and publish connection information when USB is open.
     * Returns false when neither local listening nor remote channels are enabled or failed to start.
     */
    @Synchronized internal fun sync(): Boolean {
        if (com.hmx.assistant.settings.FeatureFlags.get(context).quitRequested()) return false
        val want = listen()
        // If the port is changed, it must be re-bound (RemoteHost binds the exact port, boundPort is the actual listening port)
        if (host != null && (hostListen != want || host!!.boundPort != settings.port)) stopListener()
        if (want == McpModes.Listen.Off) _state.value = McpServerState.Off
        val ok = want != McpModes.Listen.Off && (host != null || startServer(want))
        if (ok && usb.enabled.value) runCatching { usb.publish(host!!.boundPort) }.onFailure { Log.w(TAG, "cannot write USB connection info", it) }
        else usb.unpublish()
        val remoteOn = relaySettings.config.value.enabled
        if (remoteOn) {
            val pairing = relaySettings.pairing()
            if (pairing != null) { relayNetwork.start(); relay.start(pairing) }
            else { relayNetwork.stop(); relay.stop(); relaySettings.setEnabled(false) }
        } else { relayNetwork.stop(); relay.stop() }
        return ok || remoteOn && relaySettings.config.value.enabled
    }

    private fun startServer(want: McpModes.Listen): Boolean {
        val network = want == McpModes.Listen.PrivateNetworks
        val h = RemoteHost(tasks, { if (settings.enabled.value) settings.token() else null }, settings.port, allowAllInterfaces = network,
            serverVersion = BuildConfig.VERSION_NAME, onError = { Log.w(TAG, "computer access server error", it) },
            loopbackToken = usb::token, device = device.access, endpoints = endpoints)
        return try {
            h.start()
            host = h
            hostListen = want
            _state.value = McpServerState.Listening(h.boundPort)
            true
        } catch (e: Exception) {
            Log.w(TAG, "could not listen on port ${settings.port}", e)
            _state.value = McpServerState.Failed(e.message ?: e::class.simpleName.orEmpty())
            false
        }
    }

    @Synchronized internal fun stopServer() {
        relayNetwork.stop()
        relay.stop()
        stopListener()
    }

    private fun stopListener() {
        host?.stop()
        host = null
        hostListen = McpModes.Listen.Off
        if (_state.value is McpServerState.Listening) _state.value = McpServerState.Off
    }

    /** "Connect via USB script for the computer: without secret, App is written once at startup (skip if external storage is not available). */
    fun writeUsbScript() {
        val dir = context.getExternalFilesDir(null) ?: return
        val f = File(dir, McpUsb.SCRIPT)
        val text = McpUsb.script(
            scriptPath = shortPath(f.absolutePath),
            helperScript = File(dir, HelperHandoff.USB_SCRIPT).absolutePath,
            infoPath = File(dir, McpUsb.INFO_FILE).absolutePath,
            component = "${context.packageName}/${McpService::class.java.name}",
            onAction = McpModes.ACTION_USB_ON, offAction = McpModes.ACTION_USB_OFF, port = settings.port,
        )
        if (runCatching { f.readText() }.getOrNull() == text) return
        check(AtomicFiles.write(f, text, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry)) { "rename failed" }
    }

    /** The command to be run on the computer (it is what is displayed on the settings page). */
    fun usbCommand(): String {
        val path = context.getExternalFilesDir(null)?.let { File(it, McpUsb.SCRIPT).absolutePath }
            ?: "/storage/emulated/0/Android/data/${context.packageName}/files/${McpUsb.SCRIPT}"
        return "adb shell sh " + shortPath(path)
    }

    /** Change the token: the old one becomes invalid on the spot. */
    fun regenerateToken(): String = settings.regenerate()

    companion object {
        private const val TAG = "MaxMcp"

        /** The master user's external storage is in shell, also called /sdcard; the commands shown to humans are shorthand (the same as the "start with computer" script). */
        private fun shortPath(path: String) = HelperHandoff.usbCommand(path).removePrefix("adb shell sh ")

        /** Addresses that the computer can connect to: LAN and private network IPv4 addresses on the enabled network card. */
        fun addresses(): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress && RemoteAccess.privateAddress(it) }
                .mapNotNull { it.hostAddress }
                .distinct()
        }.getOrDefault(emptyList())

        fun url(address: String, port: Int) = "http://$address:$port${McpRpc.PATH}"

        /** Configuration fragment for the MCP client on the computer: address plus Authorization header. */
        fun clientConfig(url: String, token: String): String = """
            {
              "mcpServers": {
                "mika": {
                  "type": "http",
                  "url": "$url",
                  "headers": { "Authorization": "Bearer $token" }
                }
              }
            }
        """.trimIndent()
    }
}
