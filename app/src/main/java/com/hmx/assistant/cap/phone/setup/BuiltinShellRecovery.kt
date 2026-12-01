package com.hmx.assistant.cap.phone.setup

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.NonCancellable
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import com.hmx.assistant.cap.phone.a11y.ScreenAccessibility
import com.hmx.assistant.core.device.shell.A11yLossRecord
import com.hmx.assistant.core.device.shell.A11yObservation
import com.hmx.assistant.core.device.shell.A11yStartCheck
import com.hmx.assistant.core.device.shell.AccessibilityList
import com.hmx.assistant.core.device.shell.AccessibilityRepair
import com.hmx.assistant.core.device.shell.BootRestore
import com.hmx.assistant.core.device.shell.BuiltinShellControl
import com.hmx.assistant.core.device.shell.BuiltinShellStatus
import com.hmx.assistant.core.device.shell.PermissionCommands
import com.hmx.assistant.core.device.shell.PermissionResult
import com.hmx.assistant.core.device.shell.RecoveryCapability
import com.hmx.assistant.core.device.shell.RecoveryInputs
import com.hmx.assistant.core.device.shell.RecoveryPermissions
import com.hmx.assistant.core.device.shell.RecoveryPolicy
import com.hmx.assistant.core.device.shell.RestoreOutcome
import com.hmx.assistant.core.device.shell.ShellCommandRunner
import com.hmx.assistant.core.device.shell.ShellTransport
import com.hmx.assistant.settings.MaxPause
import com.hmx.assistant.settings.FeatureFlags
import com.hmx.assistant.settings.RecoverySettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Built-in assistant's automatic recovery and several capabilities. To run the shell command use [runner](through the helper or an already paired connection; not provided when neither exists);
 * The capabilities and boot results are recorded in [settings]; [control] is the built-in assistant itself. Create a copy from [com.hmx.assistant.cap.phone.PhoneServices],
 * App Watch connections starting from [start] on startup.
 */
class BuiltinShellRecovery(
    context: Context,
    private val runner: ShellCommandRunner,
    private val settings: RecoverySettings,
    private val control: BuiltinShellControl,
) {
    private val app = context.applicationContext

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var started = false

    val permissions: RecoveryPermissions by lazy {
        // The assistant is running (regardless of how it was started) or paired, and the command is available.
        RecoveryPermissions({ runner.takeIf { control.status.value == BuiltinShellStatus.Running || control.paired } }, settings, app.packageName,
            paused = MaxPause.get(app)::paused)
    }

    /**
     * The accessibility service does not automatically turn it on at runtime; the result([AccessibilityRepair.last]) says something to the settings page.
     * App If you have the authorization to modify the system settings (given by "Automatic recovery after restart"), you can write directly without waiting for the assistant; there is no need to go through the assistant.
     */
    val accessibilityRepair = AccessibilityRepair(
        restart = { gap -> if (canWriteSecure()) restartDirectly(gap) else permissions.restartAccessibility(gap) },
        consent = { settings.consent.value },
        direct = ::canWriteSecure,
        allowed = { !FeatureFlags.get(app).quitRequested() },
        paused = MaxPause.get(app)::paused,
    )

    private fun canWriteSecure() =
        app.checkSelfPermission(PermissionCommands.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** The same steps as [RecoveryPermissions.restartAccessibility], except that App writes the system settings himself: if it is not available, add it; if it is not bound, remove it and add it back. */
    private suspend fun restartDirectly(gapMs: Long): PermissionResult = withContext(Dispatchers.IO) {
        val cr = app.contentResolver
        val me = PermissionCommands.accessibilityService(app.packageName)
        fun read() = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        fun write(list: String) {
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list.ifEmpty { null })
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, if (list.isEmpty()) 0 else 1)
        }
        try {
            val current = read()
            if (AccessibilityList.contains(current, me)) {
                write(AccessibilityList.without(current, me))
                withContext(NonCancellable) {
                    delay(gapMs)
                    // After removing it and before adding it back, the user paused MAX: without adding it back. The pause should be disabled in the first place.
                    if (MaxPause.get(app).paused()) return@withContext
                    // When the add back fails, write back the original list (together with the main switch) to prevent MAX from disappearing from the list; this time, still press the add back failure report
                    try {
                        write(AccessibilityList.with(read(), me))
                    } catch (e: Exception) {
                        runCatching { write(current.orEmpty()) }
                        throw e
                    }
                }
            } else {
                if (MaxPause.get(app).paused()) return@withContext PermissionResult.Failed("paused")
                write(AccessibilityList.with(current, me))
            }
            if (MaxPause.get(app).paused()) PermissionResult.Failed("paused") else PermissionResult.Done
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PermissionResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * Every time the assistant becomes running (just after pairing, restarting after being disconnected, App has been paired when starting, and automatically restores the connection after booting), it will be turned on by default.
     * A few things that the user has not turned off and have not yet taken effect have been added. These roads all end up in the same state, so I only look at them here and don't adjust them separately everywhere.
     * At the same time, look at the Accessibility Service: When it is not running and there is a way to write system settings (App if you have authorization or the assistant is running), open it automatically.
     */
    @Synchronized
    fun start() {
        if (started) return
        started = true
        // Completely exit or pause the system settings during MAX. The two streams will be re-judged when resuming.
        val active = combine(FeatureFlags.get(app).quitChanges(), MaxPause.get(app).state) { quit, paused -> !quit && !paused }
        scope.launch { permissions.applyWhenRunning(control.status, active) }
        val service = accessibility
        // Take a look at startup: after being forcibly stopped, the system will remove the service from the list, or it will be in the list but not bound; write it down to provide diagnostic information.
        val initial = service.value
        val seen = settings.accessibilitySeen
        scope.launch {
            val connected = withTimeoutOrNull(A11yStartCheck.CONNECT_WAIT_MS) { service.first { it.connected } } != null
            A11yStartCheck.loss(initial, connected, seen)?.let {
                settings.recordA11yLoss(A11yLossRecord(it, System.currentTimeMillis()))
            }
        }
        scope.launch { service.collect { if (it.connected) settings.accessibilitySeen = true } }
        scope.launch { accessibilityRepair.watch(service, control.status, userUnlocked, active) }
    }

    /**
     * Has the user unlocked it after booting ([UserManager.isUserUnlocked]): When it is not unlocked, the accessibility service cannot be bound, and the automatic repair will not work for now;
     * When receiving [Intent.ACTION_USER_UNLOCKED], read it again and let it automatically repair and judge again. One copy of the entire process.
     */
    private val userUnlocked: StateFlow<Boolean> by lazy {
        fun read() = runCatching { app.getSystemService(UserManager::class.java)?.isUserUnlocked }.getOrNull() != false
        callbackFlow {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) { trySend(read()) }
            }
            val filter = IntentFilter(Intent.ACTION_USER_UNLOCKED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else app.registerReceiver(receiver, filter)
            trySend(read()) // Changes between before and after registration
            awaitClose { runCatching { app.unregisterReceiver(receiver) } }
        }.stateIn(scope, SharingStarted.Eagerly, read())
    }

    /** Whether there is MAX in the system list (follows the change of system settings) and whether the service instance is connected (follows the connection and disconnection). One copy of the entire process. */
    val accessibility: StateFlow<A11yObservation> by lazy { serviceObservations() }

    private fun serviceObservations(): StateFlow<A11yObservation> {
        val cr = app.contentResolver
        val me = PermissionCommands.accessibilityService(app.packageName)
        fun enabled() = AccessibilityList.contains(Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), me)
        val listChanges = callbackFlow {
            val observer = object : ContentObserver(null) {
                override fun onChange(selfChange: Boolean) { trySend(Unit) }
            }
            cr.registerContentObserver(Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, observer)
            send(Unit)
            awaitClose { cr.unregisterContentObserver(observer) }
        }
        return combine(listChanges, ScreenAccessibility.instance) { _, service -> A11yObservation(enabled(), service != null) }
            .stateIn(scope, SharingStarted.Eagerly, A11yObservation(enabled(), ScreenAccessibility.instance.value != null))
    }

    /** Unpairing: First withdraw authorization while the connection is still there, and then delete the pairing. */
    suspend fun unpair() {
        val a11yApplied = settings.consent.value.isApplied(RecoveryCapability.Accessibility)
        val result = permissions.revokeAll()
        // Accessibility services can at least turn themselves off when the connection is no longer available; battery whitelisting and authorization to modify system settings can only be revoked by the connection
        if (result != PermissionResult.Done && a11yApplied) {
            runCatching { ScreenAccessibility.instance.value?.disableSelf() }
        }
        control.unpair()
    }

    /** After turning on the computer, press the "Automatic recovery after restart" that has taken effect to reopen wireless debugging and restart the assistant; return to null when no need to do anything. */
    suspend fun restoreAfterBoot(): RestoreOutcome? {
        // The user paused MAX: and did not turn on wireless debugging for him or restart the assistant.
        if (MaxPause.get(app).paused()) return null
        // Not paired (the assistant is started by the computer USB): MAX I can’t get up the assistant myself and don’t use wireless debugging;
        // Do not activate wireless debugging when started with root, Shizuku mode or Shizuku ready
        if (!control.paired || control.rootStart || control.shizukuStart || control.transport == ShellTransport.Shizuku) return null
        val holds = app.checkSelfPermission(PermissionCommands.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED
        when (BootRestore.gate(Build.VERSION.SDK_INT, settings.consent.value, holds)) {
            BootRestore.Gate.Skip -> return null
            BootRestore.Gate.PermissionMissing -> return RestoreOutcome.PermissionMissing.also(settings::recordRestore)
            BootRestore.Gate.Act -> Unit
        }
        val cr = app.contentResolver
        // Capability test: Writing is rejected (throws an exception/returns false) or if the read value is not 1 after writing, it will be treated as if the phone does not support it.
        val written = DeveloperSettings.turnOnWirelessDebugging(cr) && DeveloperSettings.wirelessDebugging(cr)
        if (!written) return RestoreOutcome.SettingUnavailable.also(settings::recordRestore)

        val outcome = withTimeoutOrNull(BOOT_BUDGET_MS) {
            RecoveryPolicy.recover(
                inputs = {
                    RecoveryInputs(
                        paired = control.paired,
                        // When it is not on the trusted Wi-Fi, the system will turn the switch back: reread every round, turn it back and stop.
                        wirelessDebugging = DeveloperSettings.wirelessDebugging(cr),
                        status = control.status.value,
                    )
                },
                attempt = { control.retry() },
            )
        }
        val result = if (outcome?.recovered == true) RestoreOutcome.Restored else RestoreOutcome.NotRecovered
        return result.also(settings::recordRestore)
    }

    private companion object {
        /** There will be about one minute after the boot broadcast goAsync; leave a margin. */
        const val BOOT_BUDGET_MS = 50_000L
    }
}
