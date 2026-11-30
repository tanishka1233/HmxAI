package com.hmx.assistant.device

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.PowerManager
import android.os.UserManager
import android.text.InputType
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.hmx.assistant.cap.phone.a11y.ScreenAccessibility
import com.hmx.assistant.core.device.CredentialKind
import com.hmx.assistant.core.device.DeviceAccess
import com.hmx.assistant.core.device.DeviceAccessPort
import com.hmx.assistant.core.device.DeviceCredential
import com.hmx.assistant.core.device.DeviceState
import com.hmx.assistant.settings.DeviceAccessSettings
import com.hmx.assistant.settings.KeystoreKeyCipher
import com.hmx.assistant.shell.IMikaShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** App level only instance: Settings page is shared with certified MCP, not through models, screen tools or run records. */
class AndroidDeviceAccess(context: Context, helper: () -> IMikaShell?) {
    val settings = DeviceAccessSettings(File(context.filesDir, "settings"), KeystoreKeyCipher("mika-device-access"))
    val access = DeviceAccess(AndroidDeviceAccessPort(context, helper), settings)
}

internal class AndroidDeviceAccessPort(context: Context, private val helper: () -> IMikaShell?) : DeviceAccessPort {
    private val power = context.getSystemService(PowerManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val user = context.getSystemService(UserManager::class.java)

    override suspend fun state() = withContext(Dispatchers.IO) {
        DeviceState(power.isInteractive, keyguard.isKeyguardLocked, keyguard.isDeviceLocked,
            keyguard.isDeviceSecure, helper() != null, user.isUserUnlocked)
    }

    override suspend fun wake(): Boolean = withContext(Dispatchers.IO) { runCatching { helper()?.wakeDevice() == true }.getOrDefault(false) }
    override suspend fun dismiss(): Boolean = withContext(Dispatchers.IO) { runCatching { helper()?.dismissDeviceKeyguard() == true }.getOrDefault(false) }
    override suspend fun revealCredential(): Boolean = withContext(Dispatchers.IO) {
        runCatching { helper()?.revealDeviceCredential() == true }.getOrDefault(false)
    }

    /**
     * When the biometric priority page is still on after swiping up and there is no credential box, click the largest non-numeric target in SystemUI once (a large button such as "Unlock with Password").
     * Only large-area targets are recognized, and small text links such as "Cancel" and "Emergency Call" are excluded; those that do not meet the conditions will not be clicked.
     */
    override suspend fun revealCredentialFallback(): Boolean = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return@withContext false
        if (!power.isInteractive || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return@withContext false
        val service = ScreenAccessibility.instance.value ?: return@withContext false
        for (keyguardRoot in keyguardRoots(service).roots) {
            val root = keyguardRoot.root
            val windowBounds = keyguardRoot.bounds
            val candidates = mutableListOf<KeyguardReveal.Candidate>()
            fun visit(n: AccessibilityNodeInfo, depth: Int) {
                if (depth > 40) return
                val sim = "sim" in n.viewIdResourceName.orEmpty().lowercase()
                if (n.isVisibleToUser && !sim && n.isEnabled && n.isClickable) {
                    val digit = KeyguardFields.digitKey(n.text?.toString(), n.contentDescription?.toString()) != null
                    val b = Rect().also(n::getBoundsInScreen)
                    candidates += KeyguardReveal.Candidate(
                        KeyguardReveal.Bounds(b.left, b.top, b.right, b.bottom), clickable = true, digit = digit)
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1) }
            }
            visit(root, 0)
            val target = KeyguardReveal.fallbackTarget(candidates,
                KeyguardReveal.Bounds(windowBounds.left, windowBounds.top, windowBounds.right, windowBounds.bottom),
                MIN_FALLBACK_AREA_FRACTION)
            if (target != null) {
                val (cx, cy) = KeyguardReveal.center(target)
                val ok = runCatching { helper()?.revealDeviceCredentialTap(cx, cy) == true }.getOrDefault(false)
                Log.i(TAG, "keyguard: credential fallback tap at ($cx,$cy) sent=$ok")
                return@withContext ok
            }
        }
        false
    }

    /**
     * Only recognize the unique password box with matching type in the home screen SystemUI. SIM PIN/ Unrecognized pages are not attempted.
     * When there is no password node, a complete and consistent layout of the numeric keyboard can be used as the PIN input target; ordinary password and pattern pages are not degraded.
     * The credential button should only be cast to the SystemUI window, relying on the directional injection starting from Android 13; earlier systems reported that it is not supported before occupying the space, leaving no pause.
     * When the input box does not get focus, first ask it to focus, and then click it again; the pure numeric keyboard does not click on the container, and only accepts the focused SystemUI window.
     * When you can't recognize it, write down a reason in the log, without any on-screen text.
     */
    override suspend fun credentialReady(kind: CredentialKind): Boolean = withContext(Dispatchers.IO) {
        val fields = credentialFields().filter { it.kind == kind }
        val target = fields.singleOrNull() ?: return@withContext false.also {
            Log.i(TAG, "keyguard: ${fields.size} matching field(s) for $kind")
        }
        val (field, window) = target
        val ready = if (field == null) window.focused else field.isFocused ||
            field.performAction(AccessibilityNodeInfo.ACTION_FOCUS) ||
            field.performAction(AccessibilityNodeInfo.ACTION_CLICK) || window.focused
        if (!ready) Log.i(TAG, "keyguard: target found but its SystemUI window is not focused")
        ready
    }

    /** Read-only identification of the current unique system credential input target, no focus, no input, no inference of lock screen type based on container name. */
    override suspend fun detectedCredentialKind(): CredentialKind? = withContext(Dispatchers.IO) {
        scanCredentialFields().targets.singleOrNull()?.kind
    }

    /** MCP Limited diagnostics that can be brought back directly: only technical properties of SystemUI window, password node and numeric keypad, no node text. */
    override suspend fun credentialDiagnostics(): List<String> = withContext(Dispatchers.IO) {
        scanCredentialFields().diagnostics.also { Log.i(TAG, "keyguard diagnostics: ${it.joinToString()}") }
    }

    private data class CredentialTarget(val node: AccessibilityNodeInfo?, val window: KeyguardRoot, val kind: CredentialKind)

    /** A readable copy of SystemUI lock screen content. When you return to the root node of the active window, you may not be able to get the window object, and the scope and focus are calculated based on the root node. */
    private class KeyguardRoot(val window: AccessibilityWindowInfo?, val root: AccessibilityNodeInfo) {
        val bounds: Rect = Rect().also { if (window != null) window.getBoundsInScreen(it) else root.getBoundsInScreen(it) }
        val focused: Boolean get() = window?.isFocused ?: false
    }

    private class KeyguardRootScan(val roots: List<KeyguardRoot>, val displayWindows: List<AccessibilityWindowInfo>,
        val diagnostic: String)

    /** See [KeyguardRoots]: When there is no SystemUI in the main screen window list, try the old window list and the root node of the active window in sequence. */
    private fun keyguardRoots(service: ScreenAccessibility): KeyguardRootScan {
        val displayWindows = service.windowsOn(Display.DEFAULT_DISPLAY)
        val displayIds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { service.windowsOnAllDisplays.let { all -> (0 until all.size()).map(all::keyAt) } }.getOrDefault(emptyList())
        } else listOf(Display.DEFAULT_DISPLAY)
        var legacyCount = 0
        var activePackage: CharSequence? = null
        fun rootsOf(windows: List<AccessibilityWindowInfo>) = windows.mapNotNull { w -> w.root?.let { KeyguardRoot(w, it) } }
        val pick = KeyguardRoots.pick(
            display = rootsOf(displayWindows),
            legacy = {
                @Suppress("DEPRECATION")
                val legacy = runCatching { service.windows.orEmpty() }.getOrDefault(emptyList())
                legacyCount = legacy.size
                rootsOf(legacy)
            },
            activeRoot = {
                runCatching { service.rootInActiveWindow }.getOrNull()?.let { root ->
                    activePackage = root.packageName
                    KeyguardRoot(runCatching { root.window }.getOrNull(), root)
                }
            },
            systemUi = { it.root.packageName?.toString() == SYSTEM_UI },
        )
        val diagnostic = KeyguardDiagnostics.source(pick.source.tag, displayIds, legacyCount, activePackage)
        if (pick.source != KeyguardRoots.Source.Display) Log.i(TAG, "keyguard: $diagnostic")
        return KeyguardRootScan(pick.roots, displayWindows, diagnostic)
    }
    private data class CredentialScan(val targets: List<CredentialTarget>, val diagnostics: List<String>)

    private fun credentialFields(): List<CredentialTarget> = scanCredentialFields().targets

    private fun scanCredentialFields(): CredentialScan {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return CredentialScan(emptyList(), listOf("api_below_33"))
        }
        if (!power.isInteractive || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) {
            return CredentialScan(emptyList(), listOf("keyguard_not_active"))
        }
        val service = ScreenAccessibility.instance.value
            ?: return CredentialScan(emptyList(), listOf("accessibility_unavailable")).also {
                Log.i(TAG, "keyguard: accessibility off")
            }
        val fields = mutableListOf<CredentialTarget>()
        val pinPads = mutableListOf<CredentialTarget>()
        val diagnostics = mutableListOf<String>()
        var passwordNodes = 0
        val scan = keyguardRoots(service)
        val windows = scan.displayWindows
        diagnostics += "display_windows=${windows.size}"
        windows.take(MAX_WINDOW_DIAGNOSTICS).forEachIndexed { index, window ->
            diagnostics += KeyguardDiagnostics.windowInfo(index, window.type, window.root?.packageName,
                window.isFocused, window.isActive)
        }
        val systemUi = scan.roots
        diagnostics += "systemui_windows=${systemUi.size}"
        diagnostics += scan.diagnostic
        for ((windowIndex, window) in systemUi.withIndex()) {
            val root = window.root
            val digits = mutableSetOf<Char>()
            val candidates = mutableListOf<AccessibilityNodeInfo>()
            val padKeys = mutableListOf<KeyguardPinPad.DigitKey>()
            fun visit(n: AccessibilityNodeInfo, depth: Int, sim: Boolean = false) {
                if (depth > 40) return
                val id = n.viewIdResourceName.orEmpty()
                val simChallenge = sim || "sim" in id.lowercase()
                if (n.isVisibleToUser && !simChallenge) {
                    if (n.isPassword) candidates += n
                    else KeyguardFields.digitKey(n.text?.toString(), n.contentDescription?.toString())?.let { digit ->
                        digits += digit
                        if (n.isEnabled && (n.isClickable || n.isFocusable)) {
                            val bounds = Rect().also(n::getBoundsInScreen)
                            padKeys += KeyguardPinPad.DigitKey(digit,
                                KeyguardPinPad.Bounds(bounds.left, bounds.top, bounds.right, bounds.bottom))
                        }
                    }
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1, simChallenge) }
            }
            visit(root, 0)
            passwordNodes += candidates.size
            val pad = KeyguardFields.isDigitPad(digits)
            val bounds = window.bounds
            val pinLayout = KeyguardPinPad.matches(padKeys,
                KeyguardPinPad.Bounds(bounds.left, bounds.top, bounds.right, bounds.bottom))
            diagnostics += KeyguardDiagnostics.window(windowIndex, window.focused, candidates.size,
                digits.size, padKeys.size, pinLayout)
            for (n in candidates) {
                val cls = n.inputType and InputType.TYPE_MASK_CLASS
                val numeric = cls == InputType.TYPE_CLASS_NUMBER
                val untyped = n.inputType == InputType.TYPE_NULL
                val kind = CredentialKind.entries.singleOrNull { kind ->
                    KeyguardFields.matches(kind, n.viewIdResourceName.orEmpty(), n.className?.toString().orEmpty(), n.isPassword,
                        n.isEditable, numeric = numeric, untyped = untyped, digitPad = pad)
                }
                if (diagnostics.count { it.startsWith("field[") } < MAX_FIELD_DIAGNOSTICS) {
                    diagnostics += KeyguardDiagnostics.field(n.viewIdResourceName, n.className, n.isEditable,
                        numeric, untyped, pad, n.isFocused, kind)
                }
                if (kind != null) fields += CredentialTarget(n, window, kind)
            }
            if (pinLayout) pinPads += CredentialTarget(null, window, CredentialKind.Pin)
        }
        // When there is a password node, the original path is used, even if it cannot be recognized, no guessing is performed; only when there is no password node, the pure numeric PIN page is considered.
        val targets = if (passwordNodes == 0) pinPads else fields
        return CredentialScan(targets, diagnostics.take(MAX_DIAGNOSTICS))
    }

    override suspend fun enter(credential: DeviceCredential): Boolean {
        if (!credentialReady(credential.kind)) return false
        return withContext(Dispatchers.IO) {
            val clear = residualClear(credential.kind)
            val bytes = ByteArray(credential.value.size) { credential.value[it].code.toByte() }
            try { runCatching { helper()?.enterDeviceCredential(credential.kind.ordinal, bytes, clear) == true }.getOrDefault(false) }
            finally { bytes.fill(0) }
        }
    }

    /** When the credentials box has been entered, it will be deleted according to the existing length; the empty box (the most common, and also the biometric priority page) will not be deleted, and the empty box DEL will be avoided to close the password page. */
    private fun residualClear(kind: CredentialKind): Int {
        val target = credentialFields().singleOrNull { it.kind == kind } ?: return 0
        val node = target.node ?: return 0
        val length = runCatching { node.text?.length ?: 0 }.getOrDefault(0)
        return length.coerceIn(0, MAX_CLEAR)
    }

    private companion object {
        const val TAG = "MaxDeviceAccess"
        const val SYSTEM_UI = "com.android.systemui"
        const val MAX_WINDOW_DIAGNOSTICS = 6
        const val MAX_FIELD_DIAGNOSTICS = 8
        const val MAX_DIAGNOSTICS = 20
        const val MAX_CLEAR = 16
        const val MIN_FALLBACK_AREA_FRACTION = 0.08f
    }
}
