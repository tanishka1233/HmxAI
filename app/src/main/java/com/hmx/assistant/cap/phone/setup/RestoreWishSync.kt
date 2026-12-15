package com.hmx.assistant.cap.phone.setup

import android.util.Log
import com.hmx.assistant.cap.phone.shell.HelperHub
import com.hmx.assistant.capsule.CapsuleMode
import com.hmx.assistant.core.device.shell.A11yObservation
import com.hmx.assistant.core.device.shell.RecoveryCapability
import com.hmx.assistant.core.device.shell.RecoveryConsent
import com.hmx.assistant.core.device.shell.RestoreWish
import com.hmx.assistant.core.device.shell.RestoreWishSender
import com.hmx.assistant.shell.IMikaShell
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch

/**
 * Leave "MAX Do you want to pull yourself up after being killed?" ([RestoreWish]) to the built-in assistant: capsule mode, whether there are any tasks running, "turn on accessibility for me",
 * Whether there is MAX accessibility service in the system list, whether the user clicked to completely exit, if anything has changed, or if the assistant has been changed, just submit it again through [IMikaShell.setRestoreWish].
 * The assistant cannot read the settings of MAX, and MAX will only act according to the last one handed in after death.
 */
class RestoreWishSync(
    private val hub: HelperHub,
    private val capsuleMode: Flow<CapsuleMode>,
    private val taskRunning: Flow<Boolean>,
    private val wakeWord: Flow<Boolean>,
    private val consent: Flow<RecoveryConsent>,
    private val accessibility: Flow<A11yObservation>,
    /** The user clicked "Complete Exit": Even if the capsule is "always displayed" and even if there are tasks running, the assistant will not be allowed to pull up MAX. */
    private val quit: Flow<Boolean>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sender = RestoreWishSender<IMikaShell> { shell, wish ->
        runCatching { shell.setRestoreWish(wish.flags) }
            .onFailure { Log.w(TAG, "cannot hand the restore wish to the helper", it) }
            .isSuccess
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        var lastOn: Boolean? = null
        // The service MAX that is no longer in the list will take a while to be handed over: when the process is forcibly stopped, the system will remove it first, and the wish cannot be changed at this time;
        // I never wrote back for him (the user turned it off in the system settings).
        val accessibilityOn = accessibility.map { it.enabled }.distinctUntilChanged().mapLatest { on ->
            if (!on && lastOn == true) delay(OFF_SETTLE_MS)
            lastOn = on
            on
        }
        val tail = combine(consent, accessibilityOn, quit) { c, on, quit -> Triple(c, on, quit) }
        val wishes = combine(capsuleMode, taskRunning, wakeWord, tail) { mode, busy, wake, (c, on, quit) ->
            RestoreWish.of(
                capsuleAlways = mode == CapsuleMode.Always && !quit,
                taskRunning = busy && !quit,
                accessibilityWanted = c.wants(RecoveryCapability.Accessibility),
                accessibilityOn = on,
                userExited = quit,
                wakeWord = wake && !quit,
            )
        }.distinctUntilChanged()
        scope.launch { combine(hub.shell, wishes, ::Pair).collect { (shell, wish) -> sender.update(shell, wish) } }
    }

    private companion object {
        const val TAG = "MaxRestoreWish"
        const val OFF_SETTLE_MS = 3_000L
    }
}
