package com.hmx.assistant.cap.phone.setup

import android.content.Context
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import com.hmx.assistant.cap.phone.a11y.ScreenAccessibility
import com.hmx.assistant.cap.phone.a11y.breadthFirst
import com.hmx.assistant.cap.phone.a11y.SystemPickers
import com.hmx.assistant.core.device.shell.BuiltinShellControl
import com.hmx.assistant.core.device.shell.PairingDiscovery
import com.hmx.assistant.core.device.shell.PairingScreen
import com.hmx.assistant.core.device.shell.PhoneSetupFlow
import com.hmx.assistant.core.device.shell.PairingScreenReading
import com.hmx.assistant.settings.MaxPause
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/**
 * When pairing, use the accessibility service of MAX to read the pairing code on the system pairing window. After reading it, it will be paired directly. The user does not need to fill in the notification.
 * Only run during the period when [PairingCoordinator] is open, and only look at the system settings window; the read code will not be written to the log.
 * If accessibility is not turned on, nothing will be done, and the notification will still be sent when paired.
 */
internal object PairingCodeReader {
    /** The content of the window is often brushed out several times, waiting for it to stabilize before reading. */
    private const val SETTLE_MS = 300L
    private const val MAX_NODES = 400
    private const val TAG = "MaxPairing"

    suspend fun run(context: Context, control: BuiltinShellControl, coordinator: PairingCoordinator) {
        val settings = SystemPickers.settingsPackage(context.packageManager) ?: run {
            Log.w(TAG, "no system settings app found; not reading the code")
            return
        }
        val tried = mutableSetOf<String>()
        var last: String? = null
        ScreenAccessibility.instance.collectLatest { service ->
            if (service == null) {
                Log.i(TAG, "accessibility not running; the code goes through the notification")
                return@collectLatest
            }
            Log.i(TAG, "reading the pairing window of $settings")
            service.eventsFor(Display.DEFAULT_DISPLAY)
                .filter { it.packageName?.toString() == settings }
                .map { }
                .onStart { emit(Unit) }
                .conflate()
                .collect {
                    delay(SETTLE_MS)
                    val portFound = control.pairingDiscovery.value is PairingDiscovery.Found
                    val status = PhoneSetupFlow.effectiveStatus(control.status.value, coordinator.repairing.value)
                    val readings = readings(service, settings)
                    // Only remember a sentence when what you see is different from last time; the code itself is not remembered, only whether it exists or not.
                    val seen = "${readings.size} window(s), code ${readings.any { it.code != null }}, port ${readings.firstNotNullOfOrNull { it.port }}, port found $portFound, status $status"
                    if (seen != last) {
                        Log.i(TAG, "saw $seen")
                        last = seen
                    }
                    val paused = MaxPause.get(context).paused()
                    val attempt = readings.firstNotNullOfOrNull {
                        PairingScreen.attempt(it, portFound, status, tried, paused = paused)
                    } ?: return@collect
                    Log.i(TAG, "read a code from the screen; pairing")
                    tried += attempt.code
                    coordinator.pair(attempt.code, attempt.port)
                }
        }
    }

    /** Read each system setting window once: the pairing code and port must be in the same window (the page below the pairing window also has a "IP:port"). */
    private fun readings(service: ScreenAccessibility, settings: String): List<PairingScreenReading> =
        service.windowsOn(Display.DEFAULT_DISPLAY).mapNotNull { w ->
            val root = runCatching { w.root }.getOrNull() ?: return@mapNotNull null
            if (root.packageName?.toString() != settings) return@mapNotNull null
            PairingScreen.read(texts(root))
        }

    private fun texts(root: AccessibilityNodeInfo): List<String> =
        root.breadthFirst(MAX_NODES).mapNotNull { n -> n.text?.toString()?.takeIf { it.isNotBlank() } }.toList()
}
