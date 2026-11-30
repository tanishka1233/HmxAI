package com.hmx.assistant.core.device

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The main screen status has nothing to do with the virtual screen of Agent. When the status cannot be read, an error is reported by the port and it is not presumed to be unlocked. */
data class DeviceState(val interactive: Boolean, val keyguardShowing: Boolean, val deviceLocked: Boolean,
    val secure: Boolean, val helperAvailable: Boolean, val userUnlocked: Boolean) {
    val ready: Boolean get() = interactive && !keyguardShowing && !deviceLocked && userUnlocked
}

enum class CredentialKind { Pin, Password }

/** Credentials exist only briefly within the native deterministic process; toString with original text is not provided. Erase when finished. */
class DeviceCredential(val kind: CredentialKind, val value: CharArray, val revision: String = "") : AutoCloseable {
    override fun close() { value.fill('\u0000') }
    override fun toString() = "DeviceCredential($kind, redacted)"

    companion object {
        fun valid(kind: CredentialKind, value: CharArray): Boolean = when (kind) {
            CredentialKind.Pin -> value.size in 4..16 && value.all { it in '0'..'9' }
            CredentialKind.Password -> value.size in 4..64 && value.all { it in ' '..'~' }
        }
    }
}

/** Platform adaptation: wake up, display system credentials page, confirm input target, input. Never change system lock screen credentials. */
interface DeviceAccessPort {
    suspend fun state(): DeviceState
    suspend fun wake(): Boolean
    suspend fun dismiss(): Boolean
    /** When the security lock screen is still stuck on the notification/fingerprint page, try a general system navigation to expose the credentials page; the text is not recognized and the credentials are not entered. */
    suspend fun revealCredential(): Boolean = false
    /** When the biometric priority page is still on after swiping up and there is no credentials box, make a general back click (click on the largest clickable target); if you cannot find the target, do not move. */
    suspend fun revealCredentialFallback(): Boolean = false
    suspend fun credentialReady(kind: CredentialKind): Boolean
    /** Read-only identifies the currently unique system credentials box; returns null when unknown, ambiguous, or not supported by the platform, without focus or input. */
    suspend fun detectedCredentialKind(): CredentialKind? = null
    /** When the credential page is not recognized, a limited diagnosis without on-screen text and credentials is given to facilitate locating gaps in general recognition rules. */
    suspend fun credentialDiagnostics(): List<String> = emptyList()
    suspend fun enter(credential: DeviceCredential): Boolean
}

/** Permissions and credentials come from phone settings and cannot be modified on a computer. The placeholder is persisted before input and will no longer be automatically retried after failure/cancellation/crash. */
interface DeviceAccessStore {
    val enabled: Boolean
    /** An independent switch for local tasks, and [enabled] does not affect each other; the default is off. */
    val localEnabled: Boolean get() = false
    val credentialConfigured: Boolean
    val attemptBlocked: Boolean
    fun credential(): DeviceCredential?
    fun beginAttempt(credential: DeviceCredential): Boolean
    /** The local task returns its own placeholder before entering credentials; returns false when the switch is off or paused. */
    fun beginLocalAttempt(): Boolean = false
    fun completeAttempt(credential: DeviceCredential)
}

data class DeviceAccessResult(val status: String, val state: DeviceState?, val enabled: Boolean,
    val credentialConfigured: Boolean, val attemptBlocked: Boolean,
    val storedKind: CredentialKind? = null, val detectedKind: CredentialKind? = null,
    val keyguardDiagnostics: List<String> = emptyList(),
    /** This process really takes the phone from screen off/locked to usable (waking it up, swiping up, or injecting credentials); it does not count if the user unlocks it by himself midway. */
    val performedUnlock: Boolean = false)

/** The entire process shares one copy. Concurrent calls are serialized, and success is based on system status, not on keystrokes or command return codes. */
class DeviceAccess(private val port: DeviceAccessPort, private val store: DeviceAccessStore,
    private val pollMs: Long = 150, private val waitMs: Long = 5_000) {
    private val mutex = Mutex()

    suspend fun state(): DeviceAccessResult {
        val s = read()
        return result(if (s == null) "device_unavailable" else "state", s)
    }

    suspend fun wake(): DeviceAccessResult = mutex.withLock {
        prepare(local = false) { true }?.let { return@withLock it }
        val before = read() ?: return@withLock result("device_unavailable")
        if (before.interactive) return@withLock result("awake", before)
        if (!port.wake()) return@withLock result("wake_failed", read())
        val after = await { it.interactive }
        result(if (after?.interactive == true) "awake" else "wake_failed", after)
    }

    /** Unlocking from remote source (connected to computer): only remote switch is recognized. */
    suspend fun unlock(authorized: () -> Boolean = { true }): DeviceAccessResult = unlockUsing(local = false, authorized)

    /** Unlocking of local tasks (interface initiated/scheduled): only recognizes the local switch and does not affect each other with the remote switch. */
    suspend fun unlockLocal(authorized: () -> Boolean = { true }): DeviceAccessResult = unlockUsing(local = true, authorized)

    /** Source authorization can only further narrow the corresponding switch; wait for the lock and system interface, and recheck before each operation. */
    private suspend fun unlockUsing(local: Boolean, authorized: () -> Boolean): DeviceAccessResult = mutex.withLock {
        fun allowed() = (if (local) store.localEnabled else store.enabled) && authorized()
        prepare(local, authorized)?.let { return@withLock it }
        var now = read() ?: return@withLock result("device_unavailable")
        if (now.ready) return@withLock result("unlocked", now)
        var woke = false
        if (!now.interactive) {
            if (!allowed()) return@withLock result("disabled", now)
            if (!port.wake()) return@withLock result("wake_failed", read())
            woke = true
            now = await { !allowed() || it.interactive } ?: return@withLock result("device_unavailable")
            if (!allowed()) return@withLock result("disabled", now)
            if (!now.interactive) return@withLock result("wake_failed", now)
        }
        if (!allowed()) return@withLock result("disabled", now)
        val wasSecure = now.secure
        // When the process just wakes up the screen, the lock screen may not be ready to accept dismiss:. Try again in the same bounded wait ([waitMs], and review the authorization before each time.
        if (!retrying(enabled = woke, ::allowed) { port.dismiss() }) {
            return@withLock result(if (allowed()) "dismiss_failed" else "disabled", read())
        }
        now = await { !allowed() || it.ready || it.secure && it.keyguardShowing } ?: return@withLock result("device_unavailable")
        if (!allowed()) return@withLock result("disabled", now)
        // If the non-security lock screen is unlocked by swiping up during this process, or if the screen is turned off after being awakened by this process, it is counted as solved this time; if the secure lock screen is unlocked without entering credentials, it is solved by the user at the same time.
        if (now.ready) return@withLock result("unlocked", now, performedUnlock = woke || !wasSecure)
        if (!now.secure) return@withLock result("unlock_failed", now)
        // Remote offloading looks at the placeholder before loading credentials, saving one decryption; the independent placeholder on local offloading is checked by beginLocalAttempt atomically before input
        if (!local && store.attemptBlocked) return@withLock result("attempt_blocked", now)
        val credential = store.credential() ?: return@withLock result("credential_required", now)
        credential.use {
            if (!DeviceCredential.valid(it.kind, it.value)) return@withLock result("credential_unavailable", now)
            var targetReady = false
            var revealed = false
            var fallbackTried = false
            var waited = 0L
            while (!targetReady && waited < waitMs) {
                val current = read() ?: return@withLock result("device_unavailable")
                if (current.ready) return@withLock result("unlocked", current)
                if (!allowed()) return@withLock result("disabled", current)
                if (!current.helperAvailable) return@withLock result("helper_unavailable", current)
                targetReady = port.credentialReady(it.kind)
                // dismiss and then give the system credentials page a polling cycle; if it is still unrecognizable, do a navigation to avoid unnecessary sliding on the already available PIN page.
                if (!targetReady) {
                    if (!revealed && waited >= pollMs) {
                        if (!allowed()) return@withLock result("disabled", current)
                        revealed = true
                        port.revealCredential()
                    } else if (revealed && !fallbackTried && waited >= pollMs * 2) {
                        // When the biometric priority page is still on after sliding up (without the credentials box), you will be given another chance to click back.
                        if (!allowed()) return@withLock result("disabled", current)
                        fallbackTried = true
                        port.revealCredentialFallback()
                    }
                    delay(pollMs); waited += pollMs
                }
            }
            if (!targetReady) {
                val current = read() ?: return@withLock result("device_unavailable")
                if (current.ready) return@withLock result("unlocked", current)
                if (!allowed()) return@withLock result("disabled", current)
                if (!current.helperAvailable) return@withLock result("helper_unavailable", current)
                val detected = port.detectedCredentialKind()
                val diagnostics = port.credentialDiagnostics()
                if (detected != null && detected != it.kind) {
                    return@withLock result("credential_kind_mismatch", current, it.kind, detected, diagnostics)
                }
                return@withLock result("unsupported_keyguard", current, keyguardDiagnostics = diagnostics)
            }
            if (!allowed()) return@withLock result("disabled", read())
            val reserved = if (local) store.beginLocalAttempt() else store.beginAttempt(it)
            if (!reserved) return@withLock result("attempt_blocked", read())
            // From now on, the interrupt will also retain the placeholder and will not be entered repeatedly. It can only be cleared if the system is unlocked.
            if (!allowed()) return@withLock result("disabled", read())
            if (!port.enter(it)) {
                val after = read()
                if (after?.ready == true) { store.completeAttempt(it); return@withLock result("unlocked", after) }
                return@withLock result("input_failed", after)
            }
            now = await { s -> s.ready } ?: return@withLock result("device_unavailable")
            if (now.ready) { store.completeAttempt(it); result("unlocked", now, performedUnlock = true) }
            else result("unlock_failed", now)
        }
    }

    private suspend fun prepare(local: Boolean, authorized: () -> Boolean): DeviceAccessResult? {
        val on = if (local) store.localEnabled else store.enabled
        if (!on || !authorized()) return result("disabled", read())
        val s = read() ?: return result("device_unavailable")
        if (!s.userUnlocked) return result("first_unlock_required", s)
        if (!s.helperAvailable) return result("helper_unavailable", s)
        return null
    }

    private suspend fun read(): DeviceState? = try { port.state() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
    private suspend fun await(done: (DeviceState) -> Boolean): DeviceState? {
        var waited = 0L
        var s = read()
        while (s != null && !done(s) && waited < waitMs) { delay(pollMs); waited += pollMs; s = read() }
        return s
    }
    /** [action] If successful, it will return true; if [enabled] fails, try again every [pollMs]. The total will not exceed [waitMs], and [[allowed] will stop as soon as it is retracted. */
    private suspend fun retrying(enabled: Boolean, allowed: () -> Boolean, action: suspend () -> Boolean): Boolean {
        var waited = 0L
        while (true) {
            if (action()) return true
            if (!enabled || waited >= waitMs || !allowed()) return false
            delay(pollMs); waited += pollMs
        }
    }
    private fun result(status: String, s: DeviceState? = null, storedKind: CredentialKind? = null, detectedKind: CredentialKind? = null,
        keyguardDiagnostics: List<String> = emptyList(), performedUnlock: Boolean = false) =
        DeviceAccessResult(status, s, store.enabled, store.credentialConfigured, store.attemptBlocked, storedKind, detectedKind,
            keyguardDiagnostics, performedUnlock)
}
