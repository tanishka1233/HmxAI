package com.hmx.assistant.core.device.shell

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The convention shared by both parties when the assistant process hands Binder to MAX: the method name of provider and the Bundle key, the assistant process name, and the startup command,
 * and MAX checks to be passed before one side is closed.
 */
object HelperHandoff {
    const val SHELL_UID = 2000
    private const val PER_USER_RANGE = 100_000
    private const val FIRST_APP_UID = 10_000
    private const val LAST_APP_UID = 19_999
    const val METHOD_ATTACH = "attach"
    const val HELPER_CLASS = "com.hmx.assistant.shell.HelperMain"

    // Assistant → MAX
    const val KEY_NONCE = "nonce"
    const val KEY_BINDER = "binder"
    const val KEY_UID = "uid"
    const val KEY_PID = "pid"
    const val KEY_APK = "apk"
    /** The record of the assistant pulling up MAX (see [HelperRestoreReport]); it will not be taken when it is not pulled up. */
    const val KEY_RESTORED_AT = "restoredAt"
    const val KEY_RESTORES = "restores"
    const val KEY_GAVE_UP_AT = "restoreGaveUpAt"

    // MAX → Assistant
    const val KEY_ACCEPTED = "accepted"
    const val KEY_NEXT = "next"
    const val KEY_TOKEN = "token"
    const val KEY_REASON = "reason"

    fun authority(packageName: String) = "$packageName.helper"

    /** The helper's process name (app_process of --nice-name); also used to identify old helper instances. */
    fun processName(packageName: String) = "$packageName:helper"

    /**
     * exec via adbd: The service executes the command (adbd runs it with `sh -c`). As soon as the flow is passed, adbd will kill all the processes in the sh group.
     * So the assistant uses setsid to start a new session; sh and then `read` to wait until App receives the handover and then closes the stream.
     * To prevent setsid from exiting sh before sh takes effect, the assistant will be killed as well.
     *
     * The password does not enter the command line (the same process as shell can read /proc/<pid>/cmdline): App After opening the stream, write a line [stdinLine],
     * sh reads the variable, and then uses the built-in echo to pass it to the assistant through the pipe; the standard input of the assistant is this pipe, not the stream of adb.
     * [certPin] is MAX The fingerprint of the signing certificate is not a secret and is placed in the parameter.
     */
    fun command(apkPath: String, packageName: String, appUid: Int, certPin: String): String =
        "read n; (echo \"\$n\" | CLASSPATH=${quote(apkPath)} setsid app_process /system/bin " +
            "--nice-name=${quote(processName(packageName))} $HELPER_CLASS ${quote(packageName)} $appUid ${quote(certPin)} " +
            ">/dev/null 2>&1 &); read _"

    fun stdinLine(nonce: String): ByteArray = "$nonce\n".toByteArray(Charsets.UTF_8)

    /**
     * The command given to `su 2000 -c` when su got up as assistant: type a line first `id -u`, App and then write the password after su reads 2000 (su agrees and the shell identity is reached);
     * After that, it is the same as [command] (the password goes to the standard input, and App closes the stream after receiving the handover). su If there is no response, there will be no line, and the password will not be written.
     */
    fun rootCommand(apkPath: String, packageName: String, appUid: Int, certPin: String): String =
        "id -u; " + command(apkPath, packageName, appUid, certPin)

    /** The script file name of "Start with computer" is placed in the external file directory of App (the computer is debugged by USB to read it as shell. */
    const val USB_SCRIPT = "usb-start.sh"

    /** The main user's external storage is in shell, also called /sdcard; commands shown to the user use this shorthand. Other users write according to the actual path. */
    private const val PRIMARY_STORAGE = "/storage/emulated/0/"

    /** The command to be run on the computer. [scriptPath] is the actual path of the script on the phone. */
    fun usbCommand(scriptPath: String): String =
        "adb shell sh " + (if (scriptPath.startsWith(PRIMARY_STORAGE)) "/sdcard/" + scriptPath.removePrefix(PRIMARY_STORAGE) else scriptPath)

    /**
     * The startup script run by the computer after being debugged by USB starts with the same assistant and the same parameters as [command], and the password is changed to [nonce](written in the script, see [HandoffNonces.usbNonce]).
     * As soon as the session of adb shell ends (the command is run and the connection is unplugged), adbd kills its group of processes: the assistant uses nohup to ignore the hang-up signal, and then uses setsid to start a new session, and put it in the background child shell
     * (After the child shell exits, it will be managed by init), the standard output and error are lost, and the stream of adb is no longer connected; the script waits for a while for setsid to take effect,
     * If the assistant process is still there, say "Starting". If it is not there (mostly because the password has expired or MAX does not recognize it), ask the user to open MAX and run it again.
     * Most mobile phones can continue to use the assistant after unplugging it after starting the assistant in this way; some systems will stop the assistant when unplugging the cable. At this time, plug the data cable back and run this command again to restore it. The script does not guarantee that it will be able to be used after unplugging the cable.
     * Only use the commands available in sh and toybox in the Android version. If you are not shell (have not been run by adb), you can't afford it: MAX only accepts assistants handed over by shell.
     */
    fun usbScript(apkPath: String, packageName: String, appUid: Int, certPin: String, nonce: String, scriptPath: String): String {
        val name = quote(processName(packageName))
        val again = usbCommand(scriptPath)
        return """
            |#!/system/bin/sh
            |# Written by MAX. Starts MAX's phone helper from a computer: $again
            |if [ "${'$'}(id -u)" != "$SHELL_UID" ]; then
            |  echo "Run this from a computer over USB: $again"
            |  exit 1
            |fi
            |if [ ! -f ${quote(apkPath)} ]; then
            |  echo "MAX was updated or reinstalled. Open MAX once, then run this command again."
            |  exit 1
            |fi
            |n=${quote(nonce)}
            |(echo "${'$'}n" | CLASSPATH=${quote(apkPath)} nohup setsid app_process /system/bin --nice-name=$name $HELPER_CLASS ${quote(packageName)} $appUid ${quote(certPin)} >/dev/null 2>&1 &)
            |sleep 2
            |if pidof $name >/dev/null 2>&1; then
            |  echo "MAX helper starting... Open MAX to confirm phone control is ready."
            |  echo "On most phones it keeps running after you unplug the cable. After a phone restart, or if phone control stopped after unplugging, plug in and run this command again."
            |else
            |  echo "MAX helper did not start. Open MAX once, then run this command again."
            |  exit 1
            |fi
            |""".trimMargin()
    }

    /**
     * When to rewrite the "Start with Computer" script: when the assistant comes or leaves, and when the password is completely invalidated ([HandoffNonces.resets], such as unpairing);
     * The value emitted is whether the assistant is present at the moment. The latter assistant may not be there all the time. If you don't rewrite it, the script will be left with invalid passwords.
     */
    fun usbScriptWrites(helper: Flow<Any?>, resets: Flow<Int>): Flow<Boolean> = combine(helper, resets) { h, _ -> h != null }

    /**
     * The script to be written at this moment: the assistant writes [usbStub] without a password and does not ask for a password; otherwise, it writes [usbScript] with a new password.
     * [certPin], [nonce] are only taken when writing a script with a password.
     */
    fun usbFile(
        connected: Boolean, apkPath: String, packageName: String, appUid: Int, certPin: () -> String, nonce: () -> String, scriptPath: String,
    ): String =
        if (connected) usbStub(packageName, scriptPath)
        else usbScript(apkPath, packageName, appUid, certPin(), nonce(), scriptPath)

    /** The script that is replaced when the assistant is connected: no password, just say one sentence. If the process is no longer there (for example, the phone has been restarted and MAX has not been opened yet), please open MAX first. */
    fun usbStub(packageName: String, scriptPath: String): String {
        val name = quote(processName(packageName))
        return """
            |#!/system/bin/sh
            |# Written by MAX. The phone helper is connected, so this file holds no start code.
            |if pidof $name >/dev/null 2>&1; then
            |  echo "MAX helper is already running. Nothing to do."
            |else
            |  echo "MAX helper is not running. Open MAX once, then run this command again: ${usbCommand(scriptPath)}"
            |  exit 1
            |fi
            |""".trimMargin()
    }

    /** SHA-256 fingerprint of the signing certificate (DER); if there are multiple signers, sort them and connect them with commas. No certificate returned null. */
    fun certPin(certs: List<ByteArray>?): String? {
        if (certs.isNullOrEmpty()) return null
        return certs.map { c -> MessageDigest.getInstance("SHA-256").digest(c).joinToString("") { "%02x".format(it) } }
            .sorted().joinToString(",")
    }

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    enum class CallerClass { Root, Shell, ShellOtherUser, OrdinaryApp, Other }

    /** Only the caller categories required for troubleshooting handover are retained, and the specific UID are not written into the diagnosis. */
    fun callerClass(uid: Int): CallerClass {
        val appId = uid % PER_USER_RANGE
        return when {
            uid == 0 -> CallerClass.Root
            uid == SHELL_UID -> CallerClass.Shell
            appId == SHELL_UID -> CallerClass.ShellOtherUser
            appId in FIRST_APP_UID..LAST_APP_UID -> CallerClass.OrdinaryApp
            else -> CallerClass.Other
        }
    }

    enum class Reject {
        /** The caller is not shell(uid 2000). */
        NotShell,
        /** The uid/pid reported by the assistant does not match the caller seen by Binder. */
        IdMismatch,
        /** The assistant is not running the currently installed one APK (MAX updated): let it exit and start a new one. */
        StaleApk,
        NoBinder,
        BadNonce,
        /** The process in which Binder is located is not the one to be handed over. */
        BinderElsewhere,
        /** The user has suspended MAX: and does not accept any assistants (including handovers started before the suspension and late arrivals). The assistant will exit after being rejected. */
        Paused,
    }

    /** A check that can be done without touching Binder; by returning null. The password will be checked by [HandoffNonces]. */
    fun check(
        callingUid: Int, callingPid: Int, reportedUid: Int, reportedPid: Int,
        helperApk: String?, appApk: String, hasBinder: Boolean,
    ): Reject? = when {
        callingUid != SHELL_UID -> Reject.NotShell
        reportedUid != callingUid || reportedPid != callingPid -> Reject.IdMismatch
        helperApk != appApk -> Reject.StaleApk
        !hasBinder -> Reject.NoBinder
        else -> null
    }
}

/** Handover rejection for the current boot attempt; the last reason is no longer displayed after a new boot, successful handover, or unpairing. */
class HandoffDiagnostics {
    @Volatile var lastRejection: String? = null
        private set

    @Synchronized fun launchStarted() { lastRejection = null }

    @Synchronized fun clear() { lastRejection = null }

    @Synchronized fun reject(why: HelperHandoff.Reject, callingUid: Int) {
        lastRejection = if (why == HelperHandoff.Reject.NotShell) {
            "${why.name}(caller=${HelperHandoff.callerClass(callingUid).name})"
        } else why.name
    }
}

/**
 * Several persistent passwords: [resume] are used for the next handover of the running assistant, [launch] are used for the new assistant who just started from adbd,
 * [launchAt] is the issuance time of [launch] (the number of milliseconds since booting); [usb] is written in the script of "Start with computer",
 * [usbAt] is its issuance time (number of milliseconds on the wall clock: the script will still work across reboots).
 */
data class NonceSlots(
    val resume: String? = null, val launch: String? = null, val launchAt: Long = 0,
    val usb: String? = null, val usbAt: Long = 0,
)

interface NonceStore {
    fun load(): NonceSlots
    fun save(slots: NonceSlots)
}

/**
 * MAX Generate a valid communication command once. If any one is used, several coins will be invalidated and a new one [NonceSlots.resume] will be issued to the assistant who accepted it;
 * It is saved so that after the MAX process is killed, the surviving assistant will recognize it when it is handed over again.
 * [clock] measures the age of the startup password (since booting), [wallClock] measures the age of the "Start with Computer" password.
 */
class HandoffNonces(
    private val store: NonceStore,
    private val clock: () -> Long,
    private val wallClock: () -> Long = clock,
    private val random: () -> String = ::randomNonce,
) {
    @Synchronized
    fun issueLaunch(): String = random().also { store.save(store.load().copy(launch = it, launchAt = clock())) }

    /**
     * The password written into the "Start with Computer" script. Keep using the one you have while it is still new (more than half of its remaining validity), so as not to replace it while the computer is running the script;
     * Otherwise, get another one. Like other passwords, they become invalid after being used once (see [accept]).
     */
    @Synchronized
    fun usbNonce(): String {
        val s = store.load()
        val age = wallClock() - s.usbAt
        if (s.usb != null && age in 0..USB_TTL_MS / 2) return s.usb
        return random().also { store.save(s.copy(usb = it, usbAt = wallClock())) }
    }

    @Synchronized
    fun matches(nonce: String?): Boolean {
        if (nonce == null) return false
        val s = store.load()
        val age = clock() - s.launchAt
        // The startup password is only valid during the handover waiting period; if it is not used, it will become invalid after expiration.
        val launch = s.launch?.takeIf { age in 0..LAUNCH_TTL_MS }
        // The password in the script is waiting for the user to plug in and run the command. The password should be longer; it will not be recognized if it expires or the clock goes back.
        val usb = s.usb?.takeIf { wallClock() - s.usbAt in 0..USB_TTL_MS }
        return same(nonce, s.resume) or same(nonce, launch) or same(nonce, usb)
    }

    /** If the password is correct, use it and return the new password. If not, return null. */
    @Synchronized
    fun accept(nonce: String?): String? {
        if (!matches(nonce)) return null
        return random().also { store.save(NonceSlots(resume = it)) }
    }

    private val _resets = MutableStateFlow(0)
    /** The number of times the password has been invalidated as a whole ([clear]): If it changes, it means that the written password (such as the one in the script) cannot be used. */
    val resets: StateFlow<Int> = _resets.asStateFlow()

    @Synchronized
    fun clear() {
        store.save(NonceSlots())
        _resets.value++
    }

    private fun same(a: String, b: String?) =
        b != null && MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    companion object {
        /** Coverage App The total time the stream is open and waiting for handover, and the engine waits for another round of handover. */
        const val LAUNCH_TTL_MS = 30_000L
        /**
         * The aging of the "Start with computer" password: After the script is written, it may take a while for the user to plug in and run the command (or run it again after restarting).
         * MAX The script will be rewritten every time it is opened, the assistant cannot be seen, and the boot page is opened, and it will be replaced with a new one after half use.
         */
        const val USB_TTL_MS = 24 * 60 * 60_000L
        private val rng = SecureRandom()
        fun randomNonce(): String = ByteArray(32).also(rng::nextBytes).joinToString("") { "%02x".format(it) }
    }
}
