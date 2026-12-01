package com.hmx.assistant.core.device.shell

import com.hmx.assistant.core.device.adb.AdbConnectionException
import com.hmx.assistant.core.device.adb.AdbKeyUnreadableException
import com.hmx.assistant.core.device.adb.AdbPairingException
import com.hmx.assistant.core.device.adb.AdbServiceTypes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The platform capabilities required by the engine. Blocking calls are executed on the IO scheduler. */
interface BuiltinShellPlatform {
    fun paired(): Boolean
    fun setPaired(paired: Boolean)
    /** Wireless debugging switch; cannot be read as null (do not block going down). */
    fun wirelessDebugging(): Boolean?
    fun wifiConnected(): Boolean
    suspend fun findPairingPort(timeoutMs: Long): Int?
    /** Use pairing code to pair; failure throws [AdbPairingException]. */
    fun pair(port: Int, code: String)
    /** Connect to the local machine adbd and start the assistant (not waiting for handover); failure throws [AdbConnectionException], and the stored key cannot be read and throws [AdbKeyUnreadableException]. */
    suspend fun launchHelper()
    /** Ask the running assistant to undo the changes and exit; otherwise, do nothing. */
    fun stopHelper()
    /** Delete the pairing key and handover command; "Start with root" is also turned off (unpairing means stopping the phone operation, and the watchdog will no longer wake up the assistant through su). */
    fun forget()
    /** Accepting the assistant when not paired (caused by USB on the computer): When it stops, it will tell the user how to start it again, rather than treating it as if it has never been set up. Persistence. */
    fun usbStarted(): Boolean
    fun setUsbStarted(on: Boolean)
    /** Whether "Start with root" can be used at the moment (user's switch, whether there is su, su last reply); this path is not available by default. */
    fun rootStart(): RootStart = RootStart.Off
    /**
     * After su starts the assistant as shell (without waiting for handover), the reply of su is returned: [SuAnswer.Granted] The assistant is already started, and the handover is handled by the engine;
     * su cannot be found on the phone, instead it is null. An exception is thrown on failure (as if the reason is unknown).
     */
    suspend fun launchHelperAsRoot(): SuAnswer? = null
    /** Write down the reply of su for persistence; null is to forget the last rejection (the user clicked to try again). */
    fun setRootAnswer(answer: SuAnswer?) {}
    /** The user explicitly clicked Root to retry after failure. Returning true indicates that the platform has initiated asynchronous authorization and will notify the engine upon completion. */
    fun requestRootStart(): Boolean = false
    /** Currently selected launch channel; default [ShellTransport.Auto]. */
    fun transport(): ShellTransport = ShellTransport.Auto
    /** Persist and update the boot channel selection. */
    fun setTransport(transport: ShellTransport) {}
    /** The installation, running, and licensing status of Shizuku at this moment; not available by default. */
    fun shizukuState(): ShizukuPlatformState = ShizukuPlatformState.Unavailable
    /** Call up the assistant via Shizuku (without waiting for handover); return null if successful, and return the specific reason if failed. */
    suspend fun launchHelperViaShizuku(): BuiltinShellFailure? = BuiltinShellFailure.ShizukuNotRunning
}

/** The interval for watchdog restart assistant: wait for base·2^(n-1) after n failure, capped at [maxMs]; stop and wait for someone or switch change after [maxAttempts] consecutive failures. */
data class Backoff(val baseMs: Long = 2_000, val maxMs: Long = 60_000, val maxAttempts: Int = 5) {
    fun delayAfter(failures: Int): Long? {
        if (failures >= maxAttempts) return null
        return (baseMs shl (failures - 1).coerceIn(0, 20)).coerceAtMost(maxMs)
    }
}

object BuiltinShellFailures {
    fun ofPairing(reason: AdbPairingException.Reason) = when (reason) {
        AdbPairingException.Reason.WRONG_CODE -> BuiltinShellFailure.WrongCode
        // The pairing port cannot be connected: the pairing window has been closed (the port disappears along with the window)
        AdbPairingException.Reason.CONNECT_FAILED -> BuiltinShellFailure.PairingWindowClosed
        AdbPairingException.Reason.TLS_FAILED, AdbPairingException.Reason.PROTOCOL -> BuiltinShellFailure.Unknown
        AdbPairingException.Reason.NOT_LOCAL -> BuiltinShellFailure.NotLocal
    }

    fun ofConnection(reason: AdbConnectionException.Reason) = when (reason) {
        AdbConnectionException.Reason.UNAUTHORIZED -> BuiltinShellFailure.AuthorizationRevoked
        AdbConnectionException.Reason.NOT_LOCAL -> BuiltinShellFailure.NotLocal
        AdbConnectionException.Reason.CONNECT_FAILED,
        AdbConnectionException.Reason.TLS_FAILED,
        AdbConnectionException.Reason.PROTOCOL -> BuiltinShellFailure.ConnectFailed
    }

    /** Is there any use for the watchdog to try again: the key has been revoked, the address is illegal, there is no Wi-Fi, or the Shizuku/ is missing. Authorization needs to wait for the user or switch to change. */
    fun retryable(f: BuiltinShellFailure) = f == BuiltinShellFailure.ConnectFailed ||
        f == BuiltinShellFailure.HelperStartFailed || f == BuiltinShellFailure.ShizukuBindFailed ||
        f == BuiltinShellFailure.Unknown
}

/**
 * Built-in helper status and watchdog. [helper] If the value is there, the assistant has Binder in hand (Running);
 * If not: MAX If you can get up by yourself (the user has turned on "Start with root" and it can be used, or has been paired), then wait [graceMs](a still-alive helper will hand over by itself once the MAX process starts),
 * Start another one: first go through su (see [BuiltinShellPlatform.rootStart]), if it doesn't work or it is not opened, go through adbd; if it fails, press [backoff] to try again.
 * su When you refuse or don’t reply, write it down so you don’t ask again and wait for the user to click to try again.
 * When you want to start the assistant, wireless debugging is turned off. If there is [autoOn], turn it on for the user first (for conditions and stopping rules, see [WirelessDebuggingAutoOn]).
 */
class BuiltinShellEngine(
    private val platform: BuiltinShellPlatform,
    private val helper: StateFlow<Any?>,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val backoff: Backoff = Backoff(),
    private val graceMs: Long = 3_000,
    private val handoffTimeoutMs: Long = 15_000,
    private val discoveryTimeoutMs: Long = 10 * 60_000L,
    private val pairingPortTimeoutMs: Long = 5_000,
    private val autoOn: WirelessDebuggingAutoOn? = null,
    /**
     * Whether the user paused MAX: reads the persistent pause mark. This is the only source of truth and the engine does not save a copy.
     * Each asynchronous handover point (before and after starting the assistant, watchdog retry, handover incoming Binder) is read again.
     */
    private val pausedFlag: () -> Boolean = { false },
) : BuiltinShellControl {
    private val _status = MutableStateFlow(initialStatus())
    override val status: StateFlow<BuiltinShellStatus> = _status.asStateFlow()
    private val _discovery = MutableStateFlow<PairingDiscovery>(PairingDiscovery.Idle)
    override val pairingDiscovery: StateFlow<PairingDiscovery> = _discovery.asStateFlow()

    /** The exception category and description of the latest pairing or connection failure (for diagnostic information, the original text is not desensitized); cleared after connection. */
    @Volatile var lastError: String? = null
        private set

    private val launchLock = Mutex()
    /** The time when the assistant is being started (holding [launchLock]); canceled when paused. */
    @Volatile private var launchJob: Job? = null
    /** This time, the assistant has turned on wireless debugging for the user; it can only read and write when holding [launchLock]. */
    private var turnedOnThisLaunch = false
    private var failures = 0
    private var retryJob: Job? = null
    private var discoveryJob: Job? = null
    private var pendingImmediate = false
    private var started = false

    override val paused: Boolean get() = pausedFlag()

    /**
     * The pause mark has changed, press it to reproject the state.
     * Pause: Cancel scheduled retries and pairing discovery, stop the running assistant, and the watchdog will no longer pick it up;
     * [BuiltinShellPlatform.forget] is not called - the pairing key, port cache and "paired" flag are retained.
     * Recovery: Reconnect according to the existing pairing (the assistant is still in your hand and it is running directly); if it has not been paired and cannot be woken up, it will return to the unset state, and the interface will guide the pairing.
     */
    override fun pauseChanged() {
        if (pausedFlag()) {
            synchronized(this) {
                retryJob?.cancel()
                retryJob = null
                pendingImmediate = false
                discoveryJob?.cancel()
                discoveryJob = null
            }
            // Also cancel the current one: it may be waiting for wireless debugging to be turned on or handed over, and at the end it turns off the wireless debugging turned on for the user.
            launchJob?.cancel()
            _discovery.value = PairingDiscovery.Idle
            runCatching { platform.stopHelper() }
            _status.value = BuiltinShellStatus.Paused
            return
        }
        if (_status.value != BuiltinShellStatus.Paused) return
        synchronized(this) { failures = 0 }
        when {
            helper.value != null -> _status.value = BuiltinShellStatus.Running
            selfStart() -> {
                _status.value = BuiltinShellStatus.Connecting
                schedule(0)
            }
            else -> _status.value = idleStatus()
        }
    }

    override val paired: Boolean get() = platform.paired()

    override val transport: ShellTransport get() = platform.transport()

    override val shizukuStart: Boolean
        get() = platform.transport() != ShellTransport.WirelessDebugging && platform.shizukuState().ready

    override val restart: HelperRestart get() = when {
        platform.transport() == ShellTransport.Shizuku ||
            (platform.transport() == ShellTransport.Auto &&
                (platform.shizukuState().ready || (!platform.paired() && platform.shizukuState().installed))) -> HelperRestart.Shizuku
        platform.paired() -> HelperRestart.Wireless
        platform.usbStarted() -> HelperRestart.UsbCommand
        else -> HelperRestart.None
    }

    override val rootStart: Boolean get() = platform.rootStart() == RootStart.Ready

    /** MAX Get up by yourself Assistant: Press the current channel to view Shizuku, su or paired wireless debugging. */
    private fun selfStart(): Boolean = when (platform.transport()) {
        ShellTransport.Shizuku -> platform.shizukuState().ready
        ShellTransport.WirelessDebugging -> rootStart || platform.paired()
        ShellTransport.Auto -> platform.shizukuState().ready || rootStart || platform.paired()
    }

    private fun initialStatus(): BuiltinShellStatus = when {
        pausedFlag() -> BuiltinShellStatus.Paused
        helper.value != null -> BuiltinShellStatus.Running
        selfStart() -> BuiltinShellStatus.Connecting
        // The assistant created by the computer may still be alive, waiting for it to take over
        platform.transport() != ShellTransport.Shizuku && platform.usbStarted() -> BuiltinShellStatus.Connecting
        else -> idleStatus()
    }

    /**
     * MAX The state when you can't get up by yourself and don't have an assistant in your hand: Shizuku mode reports Shizuku which step is missing;
     * In automatic mode, if it is not paired and installed Shizuku, it will be prompted accordingly; otherwise, see root, computer startup or not paired.
     */
    private fun idleStatus(): BuiltinShellStatus =
        if (pausedFlag()) BuiltinShellStatus.Paused
        else when (platform.transport()) {
            ShellTransport.Shizuku -> BuiltinShellStatus.Failed(platform.shizukuState().failure())
            ShellTransport.WirelessDebugging -> wirelessOrRootIdleStatus()
            ShellTransport.Auto -> {
                if (!platform.paired() && platform.rootStart() == RootStart.Off && !platform.usbStarted() && platform.shizukuState().installed) {
                    BuiltinShellStatus.Failed(platform.shizukuState().failure())
                } else {
                    wirelessOrRootIdleStatus()
                }
            }
        }

    private fun wirelessOrRootIdleStatus(): BuiltinShellStatus {
        platform.rootStart().failure?.let { return BuiltinShellStatus.Failed(it) }
        return if (platform.usbStarted()) BuiltinShellStatus.Failed(BuiltinShellFailure.UsbHelperStopped) else BuiltinShellStatus.NotPaired
    }

    /** I started to look at the assistant: if it goes offline, it will restart. Only called when the function is on. */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        var first = true
        scope.launch {
            helper.collect { h ->
                // Paused: The assistant is disconnected at the user's request and will not be restarted; if there is a late handover, the assistant will be stopped immediately.
                if (pausedFlag()) {
                    if (h != null) runCatching { platform.stopHelper() }
                    _status.value = BuiltinShellStatus.Paused
                    return@collect
                }
                if (h != null) {
                    synchronized(this@BuiltinShellEngine) { failures = 0; retryJob?.cancel(); pendingImmediate = false }
                    lastError = null
                    autoOn?.reset()
                    // No pairing, no use root or Shizuku came: it was caused by the computer USB. Write it down, you won’t know how to prompt until it stops
                    if (!platform.paired() && platform.rootStart() == RootStart.Off && !shizukuStart && platform.transport() != ShellTransport.Shizuku) {
                        platform.setUsbStarted(true)
                    }
                    _status.value = BuiltinShellStatus.Running
                } else if (!selfStart()) {
                    // App The assistant that was still alive when it first woke up will hand it over by itself; if it breaks after using it, it may be replaced by a new one:
                    // Wait for a while before saying it has stopped, lest the interface flashes "stopped"
                    if (platform.transport() != ShellTransport.Shizuku && platform.usbStarted()) {
                        _status.value = BuiltinShellStatus.Connecting
                        schedule(graceMs)
                    } else {
                        _status.value = idleStatus()
                    }
                } else {
                    if (_status.value == BuiltinShellStatus.Running) _status.value = BuiltinShellStatus.Connecting
                    val alreadyImmediate = synchronized(this@BuiltinShellEngine) { pendingImmediate && retryJob?.isActive == true }
                    if (!alreadyImmediate) {
                        schedule(if (first) (if (shizukuStart) 0L else graceMs) else backoff.baseMs)
                    }
                }
                first = false
            }
        }
    }

    /** Some people want to use the assistant but don't have it: they start it immediately without starting it or queuing to try again. */
    fun need() {
        if (pausedFlag()) return
        if (helper.value != null || !selfStart()) return
        synchronized(this) { if (retryJob?.isActive == true) return }
        if (launchLock.isLocked) return
        schedule(0)
    }

    /**
     * The switch of "Start with root" or the reply of su has changed (the user turns it on, off, and re-authorizes it in the settings and boot page): If the assistant is not available, try again according to the new situation;
     * MAX If you can't get up, change the status accordingly.
     */
    fun rootChanged() {
        if (pausedFlag()) return
        if (platform.transport() == ShellTransport.Shizuku) return
        if (helper.value != null) return
        synchronized(this) {
            failures = 0
            retryJob?.cancel()
            retryJob = null
            pendingImmediate = false
        }
        if (selfStart()) schedule(0) else _status.value = idleStatus()
    }

    /** Switch startup channels: Stop the assistant on the old channel and press the new channel to reconnect or update status. */
    override fun selectTransport(transport: ShellTransport) {
        if (platform.transport() == transport) return
        platform.setTransport(transport)
        runCatching { platform.stopHelper() }
        synchronized(this) {
            failures = 0
            retryJob?.cancel()
            retryJob = null
            pendingImmediate = false
        }
        if (pausedFlag()) {
            _status.value = BuiltinShellStatus.Paused
            return
        }
        if (selfStart()) {
            _status.value = BuiltinShellStatus.Connecting
            schedule(0)
        } else {
            _status.value = idleStatus()
        }
    }

    /** Shizuku The status or authorization has changed: only the wireless debugging mode does not move; keep running if there is an assistant; otherwise, try the new status immediately or change the status as it is. */
    fun shizukuChanged() {
        if (pausedFlag()) {
            _status.value = BuiltinShellStatus.Paused
            return
        }
        if (platform.transport() == ShellTransport.WirelessDebugging) return
        synchronized(this) {
            failures = 0
            retryJob?.cancel()
            retryJob = null
            pendingImmediate = false
        }
        if (helper.value != null) return
        if (selfStart()) schedule(0) else _status.value = idleStatus()
    }

    /**
     * The wireless debugging switch has changed: Just turn it on and try again from the beginning. When it is turned off, it only changes the status, and does not turn it on for the user immediately (the user may turn it off by himself), but wait until he wants to use the assistant.
     * MAX If you don't move the switch when you are writing it: the system may turn it back immediately, and it will be judged by the writing side.
     */
    fun wirelessDebuggingChanged() {
        if (pausedFlag()) return
        // The assistant does not look at wireless debugging via su or purely Shizuku
        if (helper.value != null || !platform.paired() || rootStart || platform.transport() == ShellTransport.Shizuku) return
        if (autoOn?.writing == true) return
        if (platform.wirelessDebugging() == false) {
            if (!shizukuStart) _status.value = offStatus()
            return
        }
        autoOn?.reset()
        synchronized(this) { failures = 0 }
        schedule(0)
    }

    /**
     * When connected to Wi-Fi:, if it was stuck at "No Wi-Fi" before, try again immediately (you don't need to be able to access the Internet); when wireless debugging can be turned on for the user,
     * If the wireless debugging is turned off (including the previous network is not allowed), try again immediately. If you change networks, rejections on the previous network no longer count.
     */
    fun wifiAvailable() {
        if (pausedFlag()) return
        if (platform.transport() == ShellTransport.Shizuku) return
        autoOn?.reset()
        val s = _status.value
        val off = s == BuiltinShellStatus.WirelessDebuggingOff || s == BuiltinShellStatus.Failed(BuiltinShellFailure.WifiNotAllowed)
        if (s != BuiltinShellStatus.Failed(BuiltinShellFailure.NoWifi) && !(autoOn != null && off)) return
        synchronized(this) { failures = 0 }
        schedule(0)
    }

    /** The status displayed when wireless debugging is turned off: If this Wi-Fi has just been dialed back by the system, tell the truth, otherwise it is turned off. */
    private fun offStatus(): BuiltinShellStatus =
        if (autoOn?.blocked?.value == AutoOnBlock.NotAllowedHere) BuiltinShellStatus.Failed(BuiltinShellFailure.WifiNotAllowed)
        else BuiltinShellStatus.WirelessDebuggingOff

    /** Wireless debugging is turned off: if it can be turned on for the user, it will be turned on. If it is turned back on, it will return true and then connect; otherwise, it will return false after writing the status. */
    private suspend fun turnOnWirelessDebugging(): Boolean {
        val auto = autoOn ?: return false.also { _status.value = offStatus() }
        when (val g = auto.gate(platform.wifiConnected())) {
            AutoOnGate.Act -> {
                _status.value = BuiltinShellStatus.Connecting
                // Make a note of this before writing: it will be paused and canceled while waiting for the system to process it for a few seconds, and it will be shut down when finishing.
                turnedOnThisLaunch = true
                if (withContext(io) { auto.turnOn() }) return true
            }
            // It’s too close to the last time I wrote: I’ll do it again then
            is AutoOnGate.Wait -> synchronized(this) {
                retryJob = scope.launch {
                    delay(g.ms)
                    launchOnce()
                }
            }
            is AutoOnGate.Skip -> Unit
        }
        _status.value = offStatus()
        return false
    }

    @Synchronized
    private fun schedule(delayMs: Long) {
        if (pausedFlag()) {
            _status.value = BuiltinShellStatus.Paused
            return
        }
        pendingImmediate = delayMs == 0L
        retryJob?.cancel()
        retryJob = scope.launch {
            delay(delayMs)
            launchOnce()
        }
    }

    /**
     * Get an assistant. The entire section holds [launchLock]; the current time it is being played is recorded as [launchJob], and when the user pauses, [pauseChanged] cancels it.
     * The pause mark is reread before each connection step (Shizuku, root, root, paired connection); this time, wireless debugging is turned on for the user for the connection,
     * But because the pause was not connected, I finally turned off the wireless debugging (the pause originally required it to be turned off).
     */
    private suspend fun launchOnce(): Unit = launchLock.withLock {
        turnedOnThisLaunch = false
        // Starting in its own sub-coroutine: the pause is only canceled this time, not the caller.
        coroutineScope {
            val job = launch {
                try {
                    launchSteps()
                } finally {
                    if (turnedOnThisLaunch && pausedFlag()) withContext(NonCancellable + io) { runCatching { autoOn?.turnOff() } }
                    turnedOnThisLaunch = false
                    if (pausedFlag()) _status.value = BuiltinShellStatus.Paused
                }
            }
            launchJob = job
            job.join()
            launchJob = null
        }
    }

    /** When paused, stop at Paused and return to true; stop the assistant halfway through. */
    private fun stoppedByPause(): Boolean {
        if (!pausedFlag()) return false
        if (helper.value != null) runCatching { platform.stopHelper() }
        _status.value = BuiltinShellStatus.Paused
        return true
    }

    private suspend fun launchSteps() {
        synchronized(this) { pendingImmediate = false }
        if (stoppedByPause()) return
        if (helper.value != null) return
        when (platform.transport()) {
            ShellTransport.Shizuku -> {
                val shizuku = platform.shizukuState()
                if (!shizuku.ready) {
                    failed(shizuku.failure())
                    return
                }
                if (stoppedByPause()) return
                _status.value = BuiltinShellStatus.Connecting
                val failure = attemptShizuku()
                if (stoppedByPause()) return
                if (failure == null) {
                    lastError = null
                    _status.value = BuiltinShellStatus.Running
                } else {
                    failed(failure)
                }
                return
            }
            ShellTransport.Auto -> {
                if (platform.shizukuState().ready) {
                    if (stoppedByPause()) return
                    _status.value = BuiltinShellStatus.Connecting
                    val failure = attemptShizuku()
                    if (stoppedByPause()) return
                    if (failure == null) {
                        lastError = null
                        _status.value = BuiltinShellStatus.Running
                        return
                    }
                    if (!rootStart && !platform.paired()) {
                        failed(failure)
                        return
                    }
                }
            }
            ShellTransport.WirelessDebugging -> Unit
        }
        // Go to root: first without pairing, without Wi-Fi; if that doesn't work, continue with wireless debugging after pairing.
        if (rootStart) {
            if (stoppedByPause()) return
            _status.value = BuiltinShellStatus.Connecting
            val failure = attemptRoot()
            if (stoppedByPause()) return
            if (failure == null) {
                lastError = null
                _status.value = BuiltinShellStatus.Running
                return
            }
            if (!platform.paired()) {
                failed(failure)
                return
            }
        }
        if (!platform.paired()) {
            _status.value = idleStatus()
            return
        }
        if (stoppedByPause()) return
        if (platform.wirelessDebugging() == false && !turnOnWirelessDebugging()) return
        // When turning on wireless debugging, you have to wait for a few seconds for the system to process: during this period, the user will no longer be connected if paused.
        if (stoppedByPause()) return
        _status.value = BuiltinShellStatus.Connecting
        val failure = attempt()
        if (stoppedByPause()) return
        if (failure == null) {
            lastError = null
            _status.value = BuiltinShellStatus.Running
            return
        }
        failed(failure)
    }

    /** Report failure; the watchdog will try again by itself. If useful, press [backoff] to schedule the next time. */
    private fun failed(failure: BuiltinShellFailure) {
        if (pausedFlag()) {
            _status.value = BuiltinShellStatus.Paused
            return
        }
        _status.value = BuiltinShellStatus.Failed(failure)
        val next = synchronized(this) { ++failures }
        if (BuiltinShellFailures.retryable(failure)) backoff.delayAfter(next)?.let { d ->
            synchronized(this) {
                retryJob = scope.launch {
                    delay(d)
                    launchOnce()
                }
            }
        }
    }

    /** Started an assistant via Shizuku and waited for handover. */
    private suspend fun attemptShizuku(): BuiltinShellFailure? {
        val failure = try {
            withContext(io) { platform.launchHelperViaShizuku() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = describe(e)
            return BuiltinShellFailure.ShizukuBindFailed
        }
        if (failure != null) {
            lastError = "shizuku: ${failure.name}"
            return failure
        }
        if (withTimeoutOrNull(handoffTimeoutMs) { helper.first { it != null } } != null) return null
        runCatching { platform.stopHelper() }
        lastError = "helper handoff timed out (shizuku)"
        return BuiltinShellFailure.ShizukuBindFailed
    }

    /** After su asked an assistant once and waited for the handover; write down su's reply (if you refuse or don't reply, you won't ask again yourself). */
    private suspend fun attemptRoot(): BuiltinShellFailure? {
        val answer = try {
            withContext(io) { platform.launchHelperAsRoot() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = describe(e)
            return BuiltinShellFailure.Unknown
        } ?: return BuiltinShellFailure.RootUnavailable.also { lastError = "su not found" }
        platform.setRootAnswer(answer)
        return when (answer) {
            SuAnswer.Granted ->
                if (withTimeoutOrNull(handoffTimeoutMs) { helper.first { it != null } } != null) null
                else BuiltinShellFailure.HelperStartFailed.also { lastError = "helper handoff timed out (root)" }
            SuAnswer.Denied -> BuiltinShellFailure.RootDenied.also { lastError = "su denied" }
            SuAnswer.NoAnswer -> BuiltinShellFailure.RootNoAnswer.also { lastError = "su did not answer" }
            SuAnswer.WrongUid -> BuiltinShellFailure.RootNoShellUid.also { lastError = "su cannot switch to the shell uid" }
        }
    }

    private suspend fun attempt(): BuiltinShellFailure? = try {
        withContext(io) { platform.launchHelper() }
        if (withTimeoutOrNull(handoffTimeoutMs) { helper.first { it != null } } != null) null
        else BuiltinShellFailure.HelperStartFailed.also { lastError = "helper handoff timed out" }
    } catch (e: CancellationException) {
        throw e
    } catch (e: AdbConnectionException) {
        lastError = describe(e)
        val f = BuiltinShellFailures.ofConnection(e.reason)
        if (f == BuiltinShellFailure.ConnectFailed && !platform.wifiConnected()) BuiltinShellFailure.NoWifi else f
    } catch (e: AdbKeyUnreadableException) {
        lastError = describe(e)
        BuiltinShellFailure.KeyUnreadable
    } catch (e: Exception) {
        lastError = describe(e)
        BuiltinShellFailure.Unknown
    }

    private fun describe(e: Exception): String =
        e.javaClass.simpleName + ((e as? AdbConnectionException)?.reason?.let { "($it)" } ?: (e as? AdbPairingException)?.reason?.let { "($it)" } ?: "") +
            (e.message?.let { ": " + it.take(200) } ?: "")

    override fun startDiscovery() {
        if (pausedFlag()) return
        synchronized(this) {
            // If you are still looking, start again: The user is back to the matter of matching, and the time limit for searching is calculated from now on.
            discoveryJob?.cancel()
            _discovery.value = PairingDiscovery.Searching
            discoveryJob = scope.launch {
                val port = withContext(io) { platform.findPairingPort(discoveryTimeoutMs) }
                _discovery.value = port?.let { PairingDiscovery.Found(it) } ?: PairingDiscovery.Idle
            }
        }
    }

    override fun stopDiscovery() {
        synchronized(this) {
            discoveryJob?.cancel()
            discoveryJob = null
        }
        _discovery.value = PairingDiscovery.Idle
    }

    override suspend fun startPairing(code: String, port: Int?) {
        if (pausedFlag()) {
            _status.value = BuiltinShellStatus.Paused
            return
        }
        _status.value = BuiltinShellStatus.Connecting
        val target = port ?: (_discovery.value as? PairingDiscovery.Found)?.port
            ?: withContext(io) { platform.findPairingPort(pairingPortTimeoutMs) }
        if (target == null) {
            lastError = "pairing port not found"
            _status.value = BuiltinShellStatus.Failed(BuiltinShellFailure.PairingWindowClosed)
            return
        }
        val failure = try {
            withContext(io) { platform.pair(target, code) }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: AdbPairingException) {
            lastError = describe(e)
            BuiltinShellFailures.ofPairing(e.reason)
        } catch (e: Exception) {
            lastError = describe(e)
            BuiltinShellFailure.Unknown
        }
        if (failure != null) {
            _status.value = BuiltinShellStatus.Failed(failure)
            return
        }
        platform.setPaired(true)
        stopDiscovery()
        retry()
    }

    override suspend fun retry() {
        if (pausedFlag()) {
            _status.value = BuiltinShellStatus.Paused
            return
        }
        synchronized(this) {
            failures = 0
            retryJob?.cancel()
            retryJob = null
            pendingImmediate = false
        }
        // The user looked at the su rejection and no reply prompt and clicked Retry: the platform will explicitly request another time, and the unauthorized status will not automatically ask su
        val s = _status.value
        if (platform.transport() != ShellTransport.Shizuku && s is BuiltinShellStatus.Failed && s.reason in ROOT_ASKABLE) {
            if (platform.requestRootStart()) {
                _status.value = BuiltinShellStatus.Connecting
                return
            }
            platform.setRootAnswer(null)
        }
        // The user clicks Retry: The previous rejection when turning on wireless debugging for the user no longer counts (the system will ask again on a network that is not allowed)
        autoOn?.reset()
        if (helper.value != null) {
            _status.value = BuiltinShellStatus.Running
            return
        }
        launchOnce()
    }

    override suspend fun unpair() {
        synchronized(this) {
            retryJob?.cancel()
            retryJob = null
            pendingImmediate = false
        }
        launchLock.withLock {
            withContext(io) {
                // Forget about "starting the computer" first: when the assistant is stopped, the status is that there is no setting, and there is no prompt to run the command again.
                platform.setUsbStarted(false)
                runCatching { platform.stopHelper() }
                platform.forget()
            }
            platform.setPaired(false)
            _status.value = BuiltinShellStatus.NotPaired
        }
    }

    private companion object {
        /** Click Retry and you will be asked again su for several types of failures. */
        val ROOT_ASKABLE = setOf(BuiltinShellFailure.RootDenied, BuiltinShellFailure.RootNoAnswer, BuiltinShellFailure.RootNoShellUid)
    }
}
