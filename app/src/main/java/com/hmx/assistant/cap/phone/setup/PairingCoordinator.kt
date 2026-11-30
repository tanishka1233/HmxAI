package com.hmx.assistant.cap.phone.setup

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.hmx.assistant.cap.phone.a11y.ScreenAccessibility
import com.hmx.assistant.cap.phone.PhoneServices
import com.hmx.assistant.core.device.shell.BuiltinShellControl
import com.hmx.assistant.core.device.shell.PairingCode
import com.hmx.assistant.settings.MaxPause
import com.hmx.assistant.settings.ui.PhoneSetupCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The whole process of pairing: find the pairing window, read the pairing code when it is open ([PairingCodeReader]),
 * If you can't read it, pop up the notification in the input box, give the code to the built-in assistant [control], and display the result.
 * Follow the process, not the interface (when the user looks at the pairing code in the system settings, the MAX interface is no longer in the foreground): Create a copy by [com.hmx.assistant.cap.phone.PhoneServices].
 */
class PairingCoordinator(context: Context, private val control: BuiltinShellControl) {
    private val app = context.applicationContext
    /** Actions such as pairing, retrying, and unpairing are also run here: they must be completed even when the interface is closed. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watch: Job? = null
    private val deadline = SlidingDeadline(WINDOW_MS) { SystemClock.elapsedRealtime() }
    /** What is displayed on the notification at the moment; check it before reminding again. If it has been replaced by something else (for example, you just filled in the code), the old one will no longer play. */
    @Volatile private var shown: PairingNotice? = null
    private val _repairing = MutableStateFlow(false)
    /** The user clicked "Repair" and the new pairing has not yet started: the assistant has to wait for the new pairing even though it is running. */
    val repairing: StateFlow<Boolean> = _repairing
    /**
     * After filling in the code and pairing has not started yet (from [submit] until [pair] changes the status to "Pairing"): During this period, the notification will always be "Pairing".
     * The [begin] in [submit] returns the status of the search window to "Looking" on the spot. Otherwise, the notification will be counted according to the status before filling in the code.
     * (When the pairing fails, it means "Pairing failed". When you fill in the wrong code and refill it, the input box beeps again). Following status update notifications do not end at this point, see [PairingNotice.follow].
     */
    @Volatile private var submitted = false

    fun startRepair() { _repairing.value = true }

    fun cancelRepair() { _repairing.value = false }

    /** Start a pairing: Once the status changes to "pairing", end the waiting for re-pairing (to avoid being judged as completed by the old running status) and the waiting after filling in the code ([submitted]). */
    suspend fun pair(code: String, port: Int?) = coroutineScope {
        Log.i(TAG, "pairing with ${if (port != null) "port $port" else "the found port"}")
        val job = launch(start = CoroutineStart.UNDISPATCHED) { control.startPairing(code, port) }
        _repairing.value = false
        submitted = false
        job.join()
    }

    /** Start looking at matching; if you are already looking, recalculate the time limit from now [WINDOW_MS] instead of starting over (to avoid being notified and starting from the beginning). */
    @Synchronized
    fun begin() {
        if (MaxPause.get(app).paused()) {
            end()
            return
        }
        deadline.extend()
        control.startDiscovery()
        if (watch?.isActive == true) {
            Log.i(TAG, "already watching; deadline extended")
            return
        }
        Log.i(TAG, "watching for pairing (status ${control.status.value}, accessibility ${ScreenAccessibility.instance.value != null})")
        watch = scope.launch {
            val reader = launch { PairingCodeReader.run(app, control, this@PairingCoordinator) }
            val notices = launch {
                // Each of the three items is sent to combine by a coroutine, and the order of sending is not necessarily the order of modification (the "pairing" that was modified first may arrive later): each time it is calculated according to the current value.
                // Read in the reverse order of writing. When reading the value written later, the value written first will also be read: submit Write submitted first and then return the status of the search window to "Searching".
                // pair Write "pairing" first and then clear repairing and submitted
                combine(control.status, control.pairingDiscovery, _repairing) { _, _, _ ->
                    val d = control.pairingDiscovery.value
                    val pending = submitted
                    val r = _repairing.value
                    PairingNotice.follow(control.status.value, d, r, pending, paused = MaxPause.get(app).paused())
                }
                    .distinctUntilChanged()
                    .onEach { (notice, done) -> Log.i(TAG, "notice ${notice?.let { it::class.simpleName } ?: "none"} (discovery ${control.pairingDiscovery.value}, status ${control.status.value})${if (done) "; done" else ""}") }
                    .transformWhile { emit(it.first); !it.second }
                    // As soon as the status changes, the pop-ups and reminders that have not reached the point will be discarded.
                    .collectLatest { notice -> notice?.let { post(it) } }
            }
            if (!deadline.await(notices)) {
                Log.i(TAG, "stopped watching: no pairing within ${WINDOW_MS / 60_000} min")
                notices.cancel()
                cancelNotice()
            }
            reader.cancel()
            control.stopDiscovery()
        }
    }

    /** Send [notice]; if no one cares, play again after a while. There is an upper limit on the number of times. */
    private suspend fun post(notice: PairingNotice) {
        delay(PairingNotice.delayBefore(notice, autoRead = ScreenAccessibility.instance.value != null))
        show(notice)
        var sent = 0
        while (true) {
            delay(PairingNotice.realertAfter(notice, sent) ?: return)
            if (shown != notice) return
            show(notice)
            sent++
        }
    }

    private fun show(notice: PairingNotice) {
        Log.i(TAG, "show notification ${notice::class.simpleName}")
        shown = notice
        PairingNotifier.show(app, notice)
    }

    private fun cancelNotice() {
        shown = null
        PairingNotifier.cancel(app)
    }

    @Synchronized
    fun end() {
        if (watch?.isActive == true) Log.i(TAG, "stopped watching")
        watch?.cancel()
        watch = null
        _repairing.value = false
        control.stopDiscovery()
        cancelNotice()
    }

    /**
     * The code filled in the notification or guidance page. If the number is not 6 digits, it will prompt you to refill it in place, do not try, and return null; if it is correct, immediately change it to "pairing" to prevent the input box from spinning continuously.
     * Return this pairing (notify the other party to wait for it to finish before ending the broadcast, see [PairingCodeInput]).
     */
    fun submit(raw: String, port: Int?): Job? {
        val code = PairingCode.normalize(raw)
        if (code == null) {
            Log.i(TAG, "entered code is not 6 digits")
            show(PairingNotice.EnterCode(port, PhoneSetupCopy.NOTIFY_CODE_INVALID))
            return null
        }
        submitted = true
        begin()
        show(PairingNotice.Working)
        return scope.launch { pair(code, port) }
    }

    private companion object {
        const val TAG = "MaxPairing"
        /** The pairing window is open for a limited time; if it has not been matched for so long since the last [begin], it will not be searched again, and it will start again next time [begin]. */
        const val WINDOW_MS = 10 * 60_000L
    }
}

/**
 * Notify the placement point of the input box. The system may freeze MAX: in the background and unfreeze it first when receiving the broadcast, and may freeze it immediately as soon as the broadcast ends.
 * The pairing stopped halfway. Therefore, wait until the pairing is completed (or at most [HOLD_MS] before ending the broadcast. During this time, the process is considered to be processing the broadcast and will not be frozen in the background.
 */
open class PairingCodeInput : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(PairingNotifier.KEY_CODE)?.toString() ?: return
        val port = intent.getIntExtra(PairingNotifier.EXTRA_PORT, -1).takeIf { it > 0 }
        val pairing = PhoneServices.of(context).pairing
        val job = pairing.submit(code, port) ?: return
        val pending = goAsync()
        pairing.scope.launch {
            try {
                withTimeoutOrNull(HOLD_MS) { job.join() }
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        /** If the broadcast does not end for at least 10 seconds, it will be regarded as unresponsive, leaving a margin. It's enough to find the pairing port (5 seconds) and then pair it; the subsequent connection is frozen only a little later, and the pairing has been remembered. */
        const val HOLD_MS = 8_000L
    }
}
