package com.hmx.assistant.cap.phone.setup

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.util.Log
import com.hmx.assistant.core.device.adb.AdbConnectPort
import com.hmx.assistant.core.device.adb.AdbConnection
import com.hmx.assistant.core.device.adb.ConnectCandidates
import com.hmx.assistant.core.device.adb.AdbPairing
import com.hmx.assistant.core.device.adb.AdbServiceTypes
import com.hmx.assistant.core.device.adb.AdbTls
import com.hmx.assistant.core.device.adb.LocalPortScan
import com.hmx.assistant.core.device.adb.NioPortScanner
import com.hmx.assistant.core.device.adb.PortCache
import com.hmx.assistant.core.device.shell.BuiltinShellEngine
import com.hmx.assistant.core.device.shell.BuiltinShellFailure
import com.hmx.assistant.core.device.shell.BuiltinShellPlatform
import com.hmx.assistant.core.device.shell.HelperHandoff
import com.hmx.assistant.core.device.shell.PermissionCommands
import com.hmx.assistant.core.device.shell.RecoveryCapability
import com.hmx.assistant.core.device.shell.RecoveryConsent
import com.hmx.assistant.core.device.shell.WirelessDebuggingAutoOn
import com.hmx.assistant.core.device.shell.ShellCommandRunner
import com.hmx.assistant.core.device.shell.ShellTransport
import com.hmx.assistant.core.device.shell.ShizukuPlatformState
import com.hmx.assistant.core.device.shell.SuAnswer
import com.hmx.assistant.core.device.shell.SuProbe
import com.hmx.assistant.cap.phone.shell.HelperHub
import com.hmx.assistant.cap.phone.shell.adb.AndroidAdb
import com.hmx.assistant.cap.phone.shell.adb.NsdAdbServiceFinder
import com.hmx.assistant.settings.MaxPause
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

/**
 * Real implementation of built-in assistant: pairing, starting assistant via local adbd or su, watchdog. Create a copy from [com.hmx.assistant.cap.phone.PhoneServices],
 * App starts with [start] and looks at the assistant at startup; [hub] is the landing point of Binder handed over by the assistant; [consent] is the user's choice of which capabilities (see it in "Automatically turn on wireless debugging").
 */
class BuiltinShellManager(context: Context, private val hub: HelperHub, private val consent: () -> RecoveryConsent) {
    private val app = context.applicationContext
    private var started = false

    private val _scanningPorts = MutableStateFlow(false)
    /** Scanning this machine to find the wireless debugging port (the boot page displays "Searching on this machine..."). */
    val scanningPorts: StateFlow<Boolean> = _scanningPorts.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** On the phone that has been root, there are two switches: "Use root to start the mobile assistant" and "Allow MAX to execute root commands"; if they change, let the watchdog try again according to the new situation. */
    val root = RootControl(app, scope) { engine.rootChanged() }

    /** Shizuku Official API Channel: Check installation/run/authorization and bind UserService. */
    val shizuku = ShizukuController(app, hub, scope) { engine.shizukuChanged() }

    private val _transport = MutableStateFlow(
        ShellTransport.parse(app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TRANSPORT, null)),
    )
    val transport: StateFlow<ShellTransport> = _transport.asStateFlow()

    private val platform: AndroidPlatform by lazy {
        AndroidPlatform(
            app, hub, root, shizuku, scope,
            { _transport.value = it },
            { lastConnectCandidates = it },
            { _scanningPorts.value = it },
            { lastHelperLaunchStage = it },
        )
    }

    /** The last time I looked for a connection port, each source gave me several candidates (for diagnostic information); this time the process has not connected to null. */
    @Volatile var lastConnectCandidates: ConnectCandidates? = null
        private set

    /** The final stage of the most recent start of the assistant; does not include password, address, command line, or exception text. */
    @Volatile var lastHelperLaunchStage: String? = null
        private set

    /** Turn on wireless debugging for the user when you want to start the assistant: only App can write the system settings yourself (no other connections are available when you want to start the assistant). */
    val wirelessAutoOn: WirelessDebuggingAutoOn by lazy {
        WirelessDebuggingAutoOn(
            wants = { consent().wants(RecoveryCapability.AutoWirelessDebugging) },
            canWrite = { app.checkSelfPermission(PermissionCommands.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED },
            read = platform::wirelessDebugging,
            write = { DeveloperSettings.turnOnWirelessDebugging(app.contentResolver) },
            writeOff = { DeveloperSettings.turnOffWirelessDebugging(app.contentResolver) },
        )
    }

    /** Pairing client + watchdog. */
    val engine: BuiltinShellEngine by lazy {
        BuiltinShellEngine(
            platform, hub.shell, scope, Dispatchers.IO, autoOn = wirelessAutoOn,
            pausedFlag = MaxPause.get(app)::paused,
        )
    }

    /**
     * Recovery and authorization switches are used: the assistant can be run through it (the assistant starting from USB on the computer can also be used without a paired connection);
     * Instead of connecting the paired adbd separately for each command, it will be disconnected after running.
     */
    val commandRunner = ShellCommandRunner { command ->
        withContext(Dispatchers.IO) {
            if (hub.shell.value == null && engine.shizukuStart) {
                engine.need()
                withTimeoutOrNull(SHIZUKU_COMMAND_WAIT_MS) { hub.shell.first { it != null } }
            }
            val running = hub.shell.value
            if (running != null) {
                running.runCommand(command)?.getString("output").orEmpty()
            } else if (engine.transport == ShellTransport.Shizuku) {
                throw IOException("Shizuku helper is not running")
            } else {
                platform.connect().use { it.exec(command).readText() }
            }
        }
    }

    /** "Start with computer" script: Rewrite it according to the assistant's presence. */
    val usbScript = UsbStartScript(app, hub)

    /** Some people want to use an assistant but don't have one: a watchdog is needed (it needs to be paired), and the script is also prepared for the computer. */
    fun need() {
        engine.need()
        usbScript.refresh()
    }

    /** Refresh Shizuku status; notify the engine immediately if there are changes. */
    fun refreshShizuku(): ShizukuPlatformState {
        val before = shizuku.state.value
        val after = shizuku.refresh()
        if (after != before) engine.shizukuChanged()
        return after
    }

    /** Refresh the Shizuku status in the background thread; notify the engine immediately if there are changes. */
    fun refreshShizukuAsync() {
        scope.launch(Dispatchers.IO) { refreshShizuku() }
    }

    /** The user fills in the wireless debugging port on the boot page: bring it with you the next time you connect (only use this once, it will be recorded as cache when connected), and then try again. */
    suspend fun connectWithPort(port: Int) {
        platform.manualPort.set(port)
        engine.retry()
    }

    @Synchronized
    fun start() {
        if (started || Build.VERSION.SDK_INT < MIN_SDK) return
        started = true
        usbScript.start()
        root.refresh()
        refreshShizukuAsync()
        val e = engine
        // As soon as wireless debugging is turned on, try to connect back; when it is turned off, the status immediately changes to "Wireless debugging is turned off"
        app.contentResolver.registerContentObserver(
            DeveloperSettings.wirelessDebuggingUri, false,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = e.wirelessDebuggingChanged()
            },
        )
        // When stuck on "No Wi-Fi" or wireless debugging is turned off, connect to any Wi-Fi (do not need to be able to access the Internet) and try again
        runCatching {
            app.getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = e.wifiAvailable()
                },
            )
        }
        e.start()
        shizuku.start(refreshNow = false)
    }

    private class AndroidPlatform(
        private val app: Context,
        private val hub: HelperHub,
        private val root: RootControl,
        private val shizuku: ShizukuController,
        private val scope: CoroutineScope,
        private val onTransportChanged: (ShellTransport) -> Unit,
        private val candidates: (ConnectCandidates) -> Unit,
        private val scanning: (Boolean) -> Unit,
        private val launchStage: (String) -> Unit,
    ) : BuiltinShellPlatform {
        /** The port filled in by the user will be taken away from the next connection. */
        val manualPort = AtomicReference<Int?>(null)
        private val scan = LocalPortScan(NioPortScanner(), ::localHosts, { LocalPortScan.parseRange(portRangeText()) })
        private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        private val finder = NsdAdbServiceFinder(app)
        private val portCache = object : PortCache {
            override fun load() = prefs.getInt("port", 0).takeIf { it > 0 }
            override fun save(port: Int) { prefs.edit().putInt("port", port).apply() }
        }

        override fun paired() = Build.VERSION.SDK_INT >= MIN_SDK && prefs.getBoolean("paired", false)

        override fun setPaired(paired: Boolean) {
            prefs.edit().putBoolean("paired", paired).apply()
        }

        override fun rootStart() = root.rootStart()

        override fun setRootAnswer(answer: SuAnswer?) = root.setStartAnswer(answer)

        override fun requestRootStart(): Boolean {
            root.requestStart()
            return true
        }

        override fun transport(): ShellTransport =
            ShellTransport.parse(prefs.getString(KEY_TRANSPORT, null))

        override fun setTransport(transport: ShellTransport) {
            prefs.edit().putString(KEY_TRANSPORT, transport.name).apply()
            onTransportChanged(transport)
        }

        override fun shizukuState(): ShizukuPlatformState = shizuku.state.value

        override suspend fun launchHelperViaShizuku(): BuiltinShellFailure? = shizuku.launchHelper()

        /**
         * The same assistant as shell was created by su as shell: `su 2000 -c '<id -u; same command as wireless debugging>'`. Read 2000 first (su agreed, and also cut to shell)
         * The password is written into the standard input; the handover check is exactly the same as the wireless debugging (shell identity, APK, password, signature fingerprint).
         * When the handover is reached (or times out) and then the standard input is closed, sh will exit after reading to the end; the assistant is in a separate session setsid and will not be affected.
         */
        override suspend fun launchHelperAsRoot(): SuAnswer? {
            val su = RootShell.su() ?: return null.also { root.suGone() }
            val command = HelperHandoff.rootCommand(app.applicationInfo.sourceDir, app.packageName, Process.myUid(), ownCertPin(app))
            val p = RootShell.start(SuProbe.shellArgs(su, command))
            val before = hub.shell.value
            try {
                val uid = try {
                    runInterruptible { RootShell.readUid(p, ROOT_ASK_MS) }
                } catch (e: TimeoutException) {
                    return SuAnswer.NoAnswer
                } catch (e: ExecutionException) {
                    return SuAnswer.Denied
                }
                when (uid) {
                    null -> return SuAnswer.Denied
                    HelperHandoff.SHELL_UID -> Unit
                    else -> return SuAnswer.WrongUid
                }
                p.outputStream.apply {
                    write(HelperHandoff.stdinLine(hub.issueLaunchNonce()))
                    flush()
                }
                withTimeoutOrNull(HANDOFF_WAIT_MS) { hub.shell.first { s -> s != null && s !== before } }
                return SuAnswer.Granted
            } finally {
                runCatching { p.outputStream.close() }
                if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroy()
            }
        }

        override fun usbStarted() = prefs.getBoolean("usbStarted", false)

        override fun setUsbStarted(on: Boolean) {
            prefs.edit().putBoolean("usbStarted", on).apply()
        }

        // When this item is not written, read null: If you can’t see it clearly, don’t stop it.
        override fun wirelessDebugging(): Boolean? =
            Settings.Global.getString(app.contentResolver, DeveloperSettings.ADB_WIFI_ENABLED)?.let { it == "1" }

        override fun wifiConnected(): Boolean = runCatching {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        }.getOrDefault(true)

        override suspend fun findPairingPort(timeoutMs: Long): Int? =
            finder.findPorts(AdbServiceTypes.PAIRING, timeoutMs).firstOrNull()
                .also { Log.i(PAIRING_TAG, if (it != null) "found the pairing window on port $it" else "no pairing window within $timeoutMs ms") }

        override fun pair(port: Int, code: String) {
            AdbPairing(AndroidAdb.tls(AndroidAdb.pairingIdentity(app))).pair(LOCALHOST, port, code)
        }

        override suspend fun launchHelper() {
            launchStage("preparing")
            val tls = AndroidAdb.tls(AndroidAdb.identity(app))
            // The assistant checks MAX's signature before each handover.
            val command = HelperHandoff.command(app.applicationInfo.sourceDir, app.packageName, Process.myUid(), ownCertPin(app))
            launchStage("adb_connecting")
            val connection = connect(tls)
            launchStage("adb_connected")
            // If the stream is open sh, just wait; if it is handed over (or times out), then close it. The handover result will still be judged by the engine from HelperHub
            val before = hub.shell.value
            connection.use {
                val stream = it.exec(command)
                launchStage("exec_opened")
                stream.write(HelperHandoff.stdinLine(hub.issueLaunchNonce()))
                launchStage("launch_nonce_written")
                val handedOff = withTimeoutOrNull(HANDOFF_WAIT_MS) { hub.shell.first { s -> s != null && s !== before } }
                launchStage(if (handedOff != null) "handoff_received" else "handoff_timeout")
            }
        }

        suspend fun connect(tls: AdbTls = AndroidAdb.tls(AndroidAdb.identity(app))): AdbConnection =
            AdbConnectPort(
                ::tlsPort, finder, portCache, report = candidates, scan = scan, manual = { manualPort.getAndSet(null) }, scanning = scanning,
            ).connect { host, port -> AdbConnection.open(host, port, tls) }

        /** When scanning ports, only scan the machine itself: 127.0.0.1 and IPv4 addresses on Wi-Fi. */
        private fun localHosts(): List<String> = listOf(LOCALHOST) + runCatching {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            cm.allNetworks.filter { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
                .flatMap { cm.getLinkProperties(it)?.linkAddresses.orEmpty() }
                .mapNotNull { (it.address as? Inet4Address)?.hostAddress }
        }.getOrDefault(emptyList())

        /** The system allocates a range of temporary ports; some systems do not allow App to be read, and if they cannot be read, they scan the default section. */
        private fun portRangeText(): String? = runCatching { File(PORT_RANGE_FILE).readText() }.getOrNull()

        override fun stopHelper() {
            val remaining = hub.shell.value
            hub.detachShizuku(remaining)
            val unbind = shizuku.prepareStop()
            if (unbind || remaining != null) {
                scope.launch(Dispatchers.IO) {
                    if (unbind) shizuku.unbindService()
                    // destroy will cause the helper process to exit on the spot. This call will most likely end with DeadObjectException
                    if (remaining != null) runCatching { remaining.destroy() }
                }
            }
        }

        override fun forget() {
            root.turnOffStart()
            hub.forget()
            AndroidAdb.forget(app)
            prefs.edit().remove("port").apply()
        }

        @SuppressLint("PrivateApi")
        private fun tlsPort(): Int? = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, TLS_PORT_PROPERTY) as String?
        }.getOrNull()?.trim()?.toIntOrNull()
    }

    companion object {
        /** The built-in assistant is enabled starting with Android 12; older systems use the compatibility path without the newer screen flags. */
        const val MIN_SDK = Build.VERSION_CODES.S
        private const val PREFS = "builtin_shell"
        private const val KEY_TRANSPORT = "transport"
        private const val SHIZUKU_COMMAND_WAIT_MS = 5_000L
        /** Use the same one as the other parts of matching (PairingCoordinator, PairingCodeReader), and you can view the matching process by pressing one command. */
        private const val PAIRING_TAG = "MaxPairing"
        /** The original version of Android adbd writes the wireless debugging connection port in this system property; if it cannot be read, rely on caching, mDNS, scan the local port and the port filled in by the user. */
        private const val TLS_PORT_PROPERTY = "service.adb.tls.port"
        private const val LOCALHOST = AdbConnectPort.LOCALHOST
        private const val PORT_RANGE_FILE = "/proc/sys/net/ipv4/ip_local_port_range"
        private const val HANDOFF_WAIT_MS = 15_000L
        /** When the watchdog starts the assistant via su, wait for su to reply (reply immediately after authorization; give the user some time when the authorization box pops up). */
        private const val ROOT_ASK_MS = 45_000L
    }
}
