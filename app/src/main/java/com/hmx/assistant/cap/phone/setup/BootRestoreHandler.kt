package com.hmx.assistant.cap.phone.setup

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.hmx.assistant.cap.phone.PhoneServices
import kotlinx.coroutines.launch

/**
 * Start broadcasting. Only if the user has turned on "Automatic recovery after restart" and MAX still has the authorization to modify system settings, do so.
 * In other cases, do nothing (judged in [BuiltinShellRecovery.restoreAfterBoot]).
 */
open class BootRestoreHandler : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pending = goAsync()
        val phone = PhoneServices.of(context)
        phone.pairing.scope.launch {
            try {
                runCatching { phone.recovery.restoreAfterBoot() }
            } finally {
                pending.finish()
            }
        }
    }
}
