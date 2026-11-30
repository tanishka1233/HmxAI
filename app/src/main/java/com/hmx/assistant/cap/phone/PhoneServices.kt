package com.hmx.assistant.cap.phone

import android.content.Context
import com.hmx.assistant.cap.phone.setup.BuiltinShellManager
import com.hmx.assistant.cap.phone.setup.BuiltinShellRecovery
import com.hmx.assistant.cap.phone.setup.PairingCoordinator
import com.hmx.assistant.cap.phone.setup.PhoneSetupPrompt
import com.hmx.assistant.cap.phone.shell.BuiltinShellConnection
import com.hmx.assistant.cap.phone.shell.HelperHub
import com.hmx.assistant.cap.phone.shell.SharedShell
import com.hmx.assistant.core.device.shell.BuiltinShellControl
import com.hmx.assistant.settings.RecoverySettings

/**
 * The services of mobile phone capabilities in the MAX process are created by App and given by [Owner]: built-in assistant (handover, pairing and watchdog,
 * The shell connection, pairing process, and "Go to Settings" prompt shared by AutoRecovery and Authorization), Tasks, and Startup Recovery.
 * The assistant processes (HelperMain, ShellService) run under the identity shell, there is no App object, and they do not pass here.
 */
class PhoneServices(context: Context) {
    private val app = context.applicationContext

    /** The assistant handed over the drop point of Binder: the assistant only recognizes one drop point in a process. */
    val hub = HelperHub(app)

    /** Opt-in incoming SMS login and process-wide single-attempt admission. */
    val smsLogin by lazy { com.hmx.assistant.cap.phone.sms.SmsLoginRuntime(app) }

    /** Pairing, assistant, watchdog via adbd. */
    val shellManager = BuiltinShellManager(app, hub) { recoverySettings.consent.value }

    /** Built-in assistant itself (status, pairing, retry, unpairing). */
    val shellControl: BuiltinShellControl get() = shellManager.engine

    /** Automatic recovery and authorization switch settings. */
    val recoverySettings: RecoverySettings by lazy { RecoverySettings(RecoverySettings.prefs(app)) }

    /** Automatic recovery and those authorization switches. */
    val recovery: BuiltinShellRecovery by lazy { BuiltinShellRecovery(app, shellManager.commandRunner, recoverySettings, shellControl) }

    /** The shell connection that the task shares with startup recovery. */
    val sharedShell = SharedShell { BuiltinShellConnection(hub) { shellManager.need() } }

    /** The entire pairing process. */
    val pairing: PairingCoordinator by lazy { PairingCoordinator(app, shellControl) }

    /** The task requires the use of mobile phones and assistants but there is no prompt when running. */
    val setupPrompt = PhoneSetupPrompt(app)

    /** Gives the process's share of Application. */
    interface Owner {
        val phone: PhoneServices
    }

    companion object {
        fun of(context: Context): PhoneServices = (context.applicationContext as? Owner)?.phone
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement PhoneServices.Owner to give the phone's shared services")
    }
}
