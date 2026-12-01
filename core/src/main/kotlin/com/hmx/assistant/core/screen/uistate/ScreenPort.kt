package com.hmx.assistant.core.screen.uistate

import com.hmx.assistant.core.screen.visual.FrameGrid
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val DOUBLE_TAP_UNSUPPORTED = "double_tap_unsupported"

/** The interval between two clicks: short enough to be recognized as a double click (Android's double-click time limit is 300 milliseconds). */
const val DOUBLE_TAP_GAP_MS = 120L

/** The default duration of the swipe gesture. */
const val DEFAULT_SWIPE_MS = 400L

/** The conversion to tap is reciprocal: n = round(p*999/(size-1)), sandwiched between 0–999. */
fun normalize(p: Int, size: Int): Int {
    if (size <= 1) return 0
    return min(999, max(0, (p * 999.0 / (size - 1)).roundToInt()))
}

/**
 * An element on the screen. ref is in the shape of "@e3"; center is a pixel (used internally by the port, and is changed to 0-999 before being handed to the model); bounds is [l, t, r, b], which has been normalized to 0-999.
 * [hint]: What is displayed in the input box is the prompt/preset word (name is it), not the content that has been entered.
 * [focused]: There is input focus (carriage return and space act on it).
 * [secret]: Password box.
 * [placeholder]: The prompt of the input box itself (it is still there after typing, and has nothing to do with the [name] displayed at the moment); there is no null.
 * [searchField]: The control is a search box according to its own semantics (the web page's type=search, role=searchbox, and the Enter key is marked as search; Android's search box control).
 * [states]: The control is in the true state at the moment (the name in [UiStates]: selected, checked, expanded, pressed, unavailable); when judging the action effect, you can see it by flipping the switch.
 */
data class UiElement(
    val ref: String,
    val role: String,
    val name: String,
    val centerX: Int,
    val centerY: Int,
    val bounds: List<Int>,
    val resourceId: String?,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val hint: Boolean = false,
    val focused: Boolean = false,
    /** The shortcut keys declared for this control on the web page (aria-keyshortcuts, accesskey are replaced by Alt+keys), and the writing method is the same as web_interact and key. */
    val keyShortcuts: List<String> = emptyList(),
    val secret: Boolean = false,
    val placeholder: String? = null,
    val searchField: Boolean = false,
    val states: Set<String> = emptySet(),
) {
    /** Unnamed and non-interactive nodes have no information about the model. */
    val meaningful: Boolean get() = name.isNotBlank() || clickable || editable || scrollable
}

/** The name of the control state, shared by mobile phones and web pages. */
object UiStates {
    const val CHECKED = "checked"
    const val SELECTED = "selected"
    const val EXPANDED = "expanded"
    const val PRESSED = "pressed"
    const val DISABLED = "disabled"
    val ALL = setOf(CHECKED, SELECTED, EXPANDED, PRESSED, DISABLED)
}

/**
 * [changedDuringRead]: The interface before and after reading this list is inconsistent (the page is moving by itself), and the list may not match the screen.
 * [protected]: There is a clear basis for determining that the current page is protected by the system against screenshots and the screen cannot be seen.
 * [captureError]: The screen cannot be used as the current content, but there is no basis to assert that it is anti-screenshot; the value is a general error code.
 * At this time, the read accessibility elements can still be used, and black frames or old frames cannot be handed over to the visual model.
 * [hasWindow]: There is a App window on the screen (it doesn’t matter if the root node is readable or not); when it is false and there are no elements, the screen is truly empty.
 * [web]: Page information when reading the web page; empty when reading the screen on the mobile phone.
 * [unreadableApp]: The window content (security window, startup screen, display elsewhere) cannot be read, but when the port knows which is the foreground by pressing the focus window or the top task App,
 * Its package name; when readable or unknown, it is null. With it, "no element" does not mean "App is not opened".
 */
data class ScreenSnapshot(
    val snapshotId: String,
    val packageName: String?,
    val elements: List<UiElement>,
    val width: Int,
    val height: Int,
    val changedDuringRead: Boolean = false,
    val protected: Boolean = false,
    val hasWindow: Boolean = true,
    val web: WebInfo? = null,
    val unreadableApp: String? = null,
    /** The full visibility level of mobile accessibility windows; web and test ports may not be provided. */
    val windows: List<UiWindowTree> = emptyList(),
    /** App (see [OpenedElsewhere]) that is opened to the user's home screen after the previous action and moved back just before reading this screen; there is no null. */
    val opened: OpenedElsewhere? = null,
    /** Screen unavailable but not confirmed anti-screenshot; see [captureError] note above. */
    val captureError: String? = null,
)

/**
 * The action causes a App to open outside the MAX screen and onto the user's home screen (App does not open it from its own page on the MAX screen, so the system puts it on the home screen.
 * [packageName] That App (when the system asks which one to open, it asks about the package where the window is located), [app] its display name.
 * [pulledBack]: It has been moved to the screen of MAX and is at the top; when it is false, it remains on the user's home screen (the App that the user is currently using, or the system is asking the user).
 * [inProfile]: When this App installed two copies (clone, work information), which one was opened, [MAIN_PROFILE] the original one, [OTHER_PROFILE] the other one; only one copy is installed or it cannot be seen as null.
 * [picker]: What opens is a window where the system asks "which one to open with" (the same App is installed twice, several App can be opened, etc.). It never moves: it’s left to the user to choose on their own screen,
 * Wait until the task is selected; [app] is the name of the App you asked (if you recognize it).
 * [closed]: The user closed that question and opened nothing. [byUser]: The selected App needs to be processed by the user. After the user has finished processing it on his own screen, he clicks to continue.
 * [needsUser]: The pop-up windows that appear on the home screen require users to handle them personally (login verification, account confirmation, payment confirmation, etc.), and leave them on the home screen for them to click.
 */
data class OpenedElsewhere(
    val packageName: String, val app: String?, val pulledBack: Boolean, val inProfile: String? = null, val picker: Boolean = false,
    val closed: Boolean = false, val byUser: Boolean = false, val needsUser: Boolean = false,
) {
    /** It is still on the user's home screen at this moment (the user is using it, or the system is asking the user). */
    val onUserScreen: Boolean get() = !pulledBack && !closed && !byUser

    fun toJson(): JsonObject = buildJsonObject {
        put("package", packageName)
        app?.let { put("app", it) }
        put("pulledBack", pulledBack)
        if (onUserScreen) put("onUserScreen", true)
        if (needsUser) put("needsUser", true)
        inProfile?.let { put("inProfile", it) }
        if (picker) put("picker", true)
        if (closed) put("closed", true)
        if (byUser) put("byUser", true)
    }

    companion object {
        const val MAIN_PROFILE = "main"
        const val OTHER_PROFILE = "other"
    }
}

/** Interface events received from the virtual screen of the current task; notification events can come from the entire device. */
data class ScreenEvent(val type: String, val packageName: String?, val text: String?)

/** Directional search results of "skip" when opening the screen (see [ScreenPort.skipScan]): the package of the top App window, a few controls hit by text/control id; [width]/[[height] are screen pixels. */
data class SkipScan(val packageName: String?, val nodes: List<SkipNode>, val width: Int, val height: Int)

/** A hit control: [bounds] 0–999,[centerX]/[centerY] pixels; [key] returns [ScreenPort.clickSkip]. */
data class SkipNode(val key: Int, val text: String, val id: String?, val bounds: List<Int>, val centerX: Int, val centerY: Int)

/**
 * Remember every App clicked "skip" button control id (complete `packageName:id/name`), click it to check next time you open it, and you will hit it once.
 * It is just a small table used by the program, and does not include App knowledge and prompt words; the nearest point is ranked first.
 */
interface SplashMemory {
    fun ids(pkg: String): List<String>
    fun remember(pkg: String, id: String)

    object None : SplashMemory {
        override fun ids(pkg: String) = emptyList<String>()
        override fun remember(pkg: String, id: String) {}
    }
}

/** Native OCR Lines of text read from the current screen image, bounded by the same 0–999 coordinates as accessible elements; [confidence] is the 0–1 confidence given by recognition, not null. */
data class VisibleTextLine(val text: String, val bounds: List<Int>, val confidence: Float? = null)

/** The result of a built-in helper executing a command as Android shell. */
data class SystemCommandResult(val exitCode: Int, val output: String)

/** Read back the verification result of the input box after input; the result that cannot be read back (password box, unreadable node) is UNKNOWN. */
enum class Verification(val wire: String) { MATCH("match"), MISMATCH("mismatch"), UNKNOWN("unknown") }

sealed interface ActionResult {
    /**
     * The action has been issued. The remaining fields are facts verified by the port afterwards, null/false means not verified or not applicable:
     * [changed] Whether the interface changes before and after the action; [appSwitched] The current package name when the foreground is no longer the target App;
     * [relocated] The number has expired and will be executed after retrieval in the new interface according to the characteristics of the original element. [relocatedTo] is the current name of the retrieved element;
     * [switchedByTarget] The new front desk is opened by the target App in its own task (such as sharing to another App), and is not interrupted by external interference; [verification] enters the readback result;
     * [hint] The port’s additional explanation of this result (for example, why it cannot be verified) will be forwarded to the model as is;
     * [secret] The input target is the password box (the original text will not be recorded in the running record accordingly);
     * [settled] When the web page has DevTools, the action will be true when the network is idle and the page is quiet. If the page is still quiet after reaching the upper limit, it will be false, and the rest will be null;
     * [coveredBy] The opened App is already on top, but the window of another package covers it (permission pop-up window, account selector);
     * [chooser] After opening App, the system first asks "Which one to open" (the same App has two copies installed, etc.). Before selecting, App has not reached the front desk;
     * [opened] This action causes a App to open on the user's home screen (see [OpenedElsewhere]);
     * [inProfile] App who just arrived at the front desk, which one was opened when two copies were installed (see [OpenedElsewhere.inProfile]): After the system asked which one to open,
     * And the target App is reported every time when there is another copy listed, or what you want is another copy; [profileUser] is the user number that belongs to the copy on the screen at the moment,
     * [requestedUser] is the user's copy requested when opening (the original copy is null).
     */
    data class Ok(
        val changed: Boolean? = null,
        val appSwitched: String? = null,
        val relocated: Boolean = false,
        val relocatedTo: String? = null,
        val switchedByTarget: Boolean = false,
        val verification: Verification? = null,
        val hint: String? = null,
        val secret: Boolean = false,
        val settled: Boolean? = null,
        val coveredBy: String? = null,
        val chooser: LaunchChoice? = null,
        val opened: OpenedElsewhere? = null,
        val inProfile: String? = null,
        val profileUser: Int? = null,
        val requestedUser: Int? = null,
    ) : ActionResult

    /** reason is "ref_expired" when the reference has expired. [hint] is a supplementary description of the port (such as what is covering the target), appended as it is to the error description. */
    data class Failed(val reason: String, val hint: String? = null) : ActionResult
}

/** When App is opened, this App is being used by another task (the same App can only be on one screen at the same time). */
const val APP_IN_USE_BY_OTHER_TASK = "app_in_use_by_other_task"

/** The result of [ScreenPort.awaitAppFree]. */
enum class AppWait {
    /** Let go, you can open it. */
    Free,
    /** The time limit is still occupied. */
    TimedOut,
    /** The task occupying it is waiting for App: in the hand of this task. No one can wait if it waits. There is no waiting. */
    WouldDeadlock,
    /** This port does not compete with other tasks App, there is nothing to wait for. */
    Unsupported,
}

/** Agent is the only entrance to observe and operate the mobile phone screen, implemented by the Android module. */
interface ScreenPort {
    val appAccess: com.hmx.assistant.core.device.access.AppAccessPolicy get() = com.hmx.assistant.core.device.access.AppAccessPolicy.ALLOW

    /** Only checks the window ownership and does not read the screen content. Available if the screen is empty; rejected if there is a window but its ownership is unknown. */
    suspend fun checkAppAccess() {}

    suspend fun snapshot(): ScreenSnapshot

    /** Read one screen but do not register the number (ref in the model's hand is not affected); used for irreversible determination. */
    suspend fun peek(): ScreenSnapshot = snapshot()
    suspend fun screenshotPng(): ByteArray?
    /** Optional native text recognition; null means the current screen is unreadable or the port does not have OCR. */
    suspend fun readVisibleText(): List<VisibleTextLine>? = null
    suspend fun tapRef(ref: String, snapshotId: String): ActionResult
    suspend fun tapXY(x: Int, y: Int): ActionResult
    /** Double-click (the interval between two clicks is within the time limit for the system to recognize double-click); unsupported port reports double_tap_unsupported. */
    suspend fun doubleTapRef(ref: String, snapshotId: String): ActionResult = ActionResult.Failed(DOUBLE_TAP_UNSUPPORTED)
    suspend fun doubleTapXY(x: Int, y: Int): ActionResult = ActionResult.Failed(DOUBLE_TAP_UNSUPPORTED)
    suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult
    suspend fun clearText(ref: String?, snapshotId: String?): ActionResult

    /**
     * Type into the input box at this point ([x], [y] is the pixel): click it first, then click on the input box with focus and then type as usual. If the input box cannot be seen in the tree, paste it through the clipboard.
     * Check the words on the screen before and after typing; after pasting, the front and back points have not changed to point_not_typed (that point is probably not an input box, or it has not been focused).
     * By default, you click first and then press the focus to type, without checking that point.
     */
    suspend fun typeAt(x: Int, y: Int, text: String): ActionResult =
        tapXY(x, y).let { if (it is ActionResult.Ok) typeText(null, null, text) else it }

    /** Clear the input box at this point, the same as [typeAt]. */
    suspend fun clearAt(x: Int, y: Int): ActionResult =
        tapXY(x, y).let { if (it is ActionResult.Ok) clearText(null, null) else it }
    suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean): ActionResult
    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = DEFAULT_SWIPE_MS): ActionResult

    /**
     * When staying, scroll gently ([fraction] screen or viewport height, which means going down) without clicking anything. The same native input as scrolling down the web page, without moving the pointer;
     * The phone slowly draws a small section on the scrollable content that takes up half of the screen. Do not scroll when it is inconvenient to scroll (there is a pop-up box, the input method is open, the input box has the focus, and no scrollable content is visible).
     * Returns false; rolled to true. The default is not to roll.
     */
    suspend fun idleScroll(fraction: Double): Boolean = false
    /** Multi-point gestures; each path is a sequence of pixels arranged in time, with all fingers moving simultaneously. */
    suspend fun gesture(paths: List<List<Pair<Int, Int>>>, durationMs: Long): ActionResult = ActionResult.Failed("unsupported")
    suspend fun back(): ActionResult
    suspend fun pressKey(keyCode: Int): ActionResult
    suspend fun openApp(packageName: String, cold: Boolean = false): ActionResult

    /**
     * Open the copy [packageName](clone or work profile, see [appCopies]) installed in another user's [userId]; the rest is the same as [openApp].
     * It fails copy_not_found when the user cannot use it or it is not installed there App. Unsupported ports return unsupported.
     */
    suspend fun openAppCopy(packageName: String, userId: Int, cold: Boolean = false): ActionResult = ActionResult.Failed("unsupported")

    /**
     * When [packageName](the copy in the other user [userId]; null means the original copy) is being used by another task ([APP_IN_USE_BY_OTHER_TASK]),
     * Wait at most [timeoutMs] until it lets go. Just wait, don't open: wait until the caller arrives and open it again. Occupying its task, I am waiting for this task in my hand
     * App (wait for each other, no one can wait). If no time comes, return [AppWait.WouldDeadlock] on the spot. Return [AppWait.Unsupported] for ports that do not compete with other tasks App.
     */
    suspend fun awaitAppFree(packageName: String, userId: Int?, timeoutMs: Long): AppWait = AppWait.Unsupported

    /**
     * Open a link or Android settings page on the Agent screen (press VIEW to open [uri] when [action] is null; [packageName] limits which App opens it.
     * Reason for failure: link_unresolved (no App can be opened), invalid_link, app_in_use_by_user. Unsupported ports return unsupported.
     */
    suspend fun openLink(action: String?, uri: String?, packageName: String?): ActionResult = ActionResult.Failed("unsupported")

    /**
     * Share a piece of text to [packageName](ACTION_SEND text/plain) and open its sharing page on the screen of Agent; it will only be opened but not sent.
     * This App fails when there is no text sharing page cannot_share; the rest is the same as [openApp] (screen creation, the user is using it, and the system asks which one to open). Unsupported ports return unsupported.
     */
    suspend fun shareText(packageName: String, text: String): ActionResult = ActionResult.Failed("unsupported")

    /** Whether this port can share audio; if not, the mobile tool does not provide phone_share_audio. */
    val canShareAudio: Boolean get() = false

    /**
     * Share an audio piece in the workspace to [packageName](ACTION_SEND + EXTRA_STREAM; content URI readable by the recipient) and open its sharing page on the screen of Agent;
     * Only open, not emitted. This App fails when there is no audio sharing page cannot_share; the unsupported port returns unsupported.
     */
    suspend fun shareAudio(packageName: String, path: String, text: String?): ActionResult = ActionResult.Failed("unsupported")
    /** Whether this port can share pictures (ACTION_SEND + EXTRA_STREAM); if not, the mobile tool does not provide phone_share_image. */
    val canShareImage: Boolean get() = false

    /**
     * Share a picture in the workspace to [packageName](ACTION_SEND + EXTRA_STREAM; content URI readable by the recipient) and open its sharing page on the screen of Agent;
     * Only open, not emitted. This App fails when there is no page for image sharing cannot_share; the unsupported port returns unsupported.
     */
    suspend fun shareImage(packageName: String, path: String, text: String?): ActionResult = ActionResult.Failed("unsupported")

    /** Can this port share videos? If not, the mobile tool does not provide phone_share_video. */
    val canShareVideo: Boolean get() = false

    /**
     * Share a video in the workspace to [packageName](ACTION_SEND + EXTRA_STREAM; content URI readable by the recipient) and open the sharing page on the screen of Agent;
     * Only open, not emitted. This App fails when there is no video sharing page cannot_share; the unsupported port returns unsupported.
     */
    suspend fun shareVideo(packageName: String, path: String, text: String?): ActionResult = ActionResult.Failed("unsupported")

    /**
     * Perform a system action through the Android standard interface (see [SystemAction]): first check whether App is accepted, if not, not_supported is reported; if yes, hand it over to it on the screen of Agent
     * (The screen is created when used for the first time, and it will not be opened when the user is using App on the home screen). Unsupported ports return unsupported.
     */
    suspend fun systemAction(action: SystemAction): SystemActionResult = SystemActionResult(ActionResult.Failed("unsupported"))

    /**
     * Write a batch of schedules at once through the Android calendar provider without opening the calendar interface. The caller has completely verified all events;
     * If the permissions are insufficient, there is no writable calendar, or the writing result is uncertain, the corresponding failure reason will be returned, and the path will not be automatically rewritten.
     */
    suspend fun bulkCalendarInsert(events: List<SystemAction.AddCalendarEvent>): SystemActionResult =
        SystemActionResult(ActionResult.Failed(SystemActionResult.NOT_SUPPORTED))

    /**
     * Turn the scroll wheel (or an item in the scroll wheel) numbered [ref] to display [value]: Complete it in the port at once (enter if you can, scroll one grid at a time if you can scroll without any problems,
     * If it doesn't work, just drag it one grid higher) and read it back every few times. Unsupported port reports unsupported.
     */
    suspend fun setWheel(ref: String, snapshotId: String, value: String): WheelOutcome =
        WheelOutcome(false, null, null, 0, "none", error = "unsupported")
    suspend fun waitStable(timeoutMs: Long): Boolean
    /**
     * Wait for the next interface change of this screen, up to [timeoutMs]; wait until it returns true. The event-driven port wakes up when there are interface events (accessibility events, page changes),
     * Unsupported ports will return false when the timeout expires, and will be reread by the caller at intervals.
     */
    suspend fun awaitChange(timeoutMs: Long): Boolean { delay(timeoutMs.coerceAtLeast(0)); return false }
    /** Wait for event-driven interface conditions; condition: appear/disappear/activity/stable. */
    suspend fun waitFor(condition: String, value: String?, timeoutMs: Long): Boolean = false
    /** Listen to interface events of the virtual screen, or global notifications; subscribe only during the call. */
    suspend fun nextEvent(kind: String, packageName: String?, timeoutMs: Long): ScreenEvent? = null
    /** Collect events continuously over a period of time; a single subscription will not miss changes between events. */
    suspend fun watchEvents(kind: String, packageName: String?, durationMs: Long, maxEvents: Int): List<ScreenEvent> =
        listOfNotNull(nextEvent(kind, packageName, durationMs))
    /** Execute commands directly via the shell helper held by the task. */
    suspend fun systemCommand(command: String): SystemCommandResult? = null
    suspend fun listApps(): List<Pair<String, String>> // package name, display name

    /** App: package names that are also installed in other users of this phone (avatar, work information, etc.) → the names of those users. Empty if not found or not supported. */
    suspend fun otherProfiles(): Map<String, List<String>> = emptyMap()

    /** Another copy App that can be opened (installed in another user such as clones and work materials, see [AppCopies] for rules); empty when it cannot be found or is not supported. */
    suspend fun appCopies(): List<AppCopy> = emptyList()

    /**
     * What to do with this App at the end of the mission (see [AfterTaskMarks]): Just note that nothing is moving at the moment. Unsupported ports (no removal at the end of the task) are null.
     */
    val afterTask: AfterTaskMarks? get() = null

    /** Screen diagnosis; when the port does not support it, it is null, which is roughly judged by the caller based on the element list. */
    suspend fun checkScreen(): ScreenCheck? = null

    /** Whether the current page is protected by the system's anti-screenshot protection. */
    suspend fun isProtected(): Boolean = false

    /**
     * Targeted search for open-screen ads: Let the system search for "skip / skip" and common ad controls id in the App process, and only return a few hits without reading the entire tree (large pages are also faster).
     * When [thorough] is false, only the most common words are searched (App is required for each search, and it is busy when it is first started).
     * [ids] is the memorized button id (see [SplashMemory]). It is checked first in each round. If it is hit in this round, it will no longer be checked. Unsupported ports are null.
     */
    suspend fun skipScan(thorough: Boolean = true, ids: List<String> = emptyList()): SkipScan? = null

    /** Each App skip button is remembered on this phone; nothing is remembered for unsupported ports. */
    val splashMemory: SplashMemory get() = SplashMemory.None

    /** The top App shows the number of words or clickable controls in the window. Stop when counting to [cap]: divided into "open screen page/normal page". For large pages, you need to fetch nodes one by one, which is slow (on the order of seconds). Don't put them on the path that needs to be fast. */
    suspend fun pageContent(cap: Int): Int? = null

    /** Click [skipScan] The most recently given [key]: Make a barrier-free click on the control (or the upper layer that can be clicked), and you can no longer make gestures in the center. */
    suspend fun clickSkip(key: Int): Boolean = false

    /** Click quickly on ([x],[y]) without waiting for the effect to be checked (skip the button for the second time, be quick); the default is [tapXY]. */
    suspend fun tapSkip(x: Int, y: Int): Boolean = tapXY(x, y) is ActionResult.Ok

    /** This signal that the on-screen interface has changed (content, page, window) is just a reminder, without content; there is no signal for unsupported ports. */
    fun uiChanges(): kotlinx.coroutines.flow.Flow<Unit> = kotlinx.coroutines.flow.emptyFlow()

    /** The brightness grid that the screen is reduced to at this moment (used to determine the action effect, see [FrameGrid.sample]); when there is no screen or the port does not support it, it is null. Be cheaper: don't encode images. */
    suspend fun frameGrid(): FrameGrid? = null
}
