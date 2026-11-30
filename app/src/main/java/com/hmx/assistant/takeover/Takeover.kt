package com.hmx.assistant.takeover

import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.safety.gate.TargetAppRestoreFailed
import com.hmx.assistant.core.tool.HandBack
import com.hmx.assistant.core.tool.HandBackOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Take over the device capabilities and Agent actions to be used; implemented by the task service according to the current task. -1 when the task number is invalid. */
interface TakeoverPort {
    /** Agent The top task on the virtual screen. */
    suspend fun agentTopTask(): Int
    /** launch_app The task and package opened. */
    suspend fun targetTask(): Int
    fun targetPackage(): String?
    suspend fun packageOf(taskId: Int): String?
    /** The screen where the task is located; the task is no longer there (the page is closed after completing it) is -1. */
    suspend fun displayOf(taskId: Int): Int
    suspend fun moveToMain(taskId: Int): Boolean
    suspend fun moveBack(taskId: Int): Boolean
    /** Move back to target App. When the old task has disappeared, press the same App to restore it. If it cannot be restored, throw [TargetAppRestoreFailed]. */
    suspend fun restoreTarget(): Boolean
    /** Turns the App sound on or off. */
    fun setSound(packageName: String, on: Boolean)
    /** The user explicitly restores sound; the implementation is updated along with the auto-mute rules for this task. */
    fun unmute(packageName: String) = setSound(packageName, true)
    /** The user explicitly mutes again; the judgment of automatic muting is realized (explicit intention takes precedence), and the automatic muting rules of this task are updated together. */
    fun muteAgain(packageName: String) = setSound(packageName, false)
    /** Start counting the user's operations on the package on the home screen; App is called when it is handed over to the user. */
    fun watchInput(packageName: String)
    /** The operation and page being counted at this moment; when not counting, it is null. */
    suspend fun handoverActivity(): HandoverActivity?
    fun stopWatching()
    /** Return the takeover ending to the Agent loop. */
    suspend fun resume(result: HandBack)
    fun cancel()

    /**
     * When the current interface is a web page, take the current tab (the same page) to the home screen and give it to the user: success true, failure false; instead of the web page interface being null, follow the old path of moving tasks.
     * [key] is the waiting number, and the button on the web page takeover interface carries it.
     */
    suspend fun showWeb(reason: String, key: Int): Boolean? = null

    /** Put the web page tag back into the background, return the number of operations and page title during the takeover; [loggedIn], record the current website as "the user has logged in". */
    suspend fun returnWeb(loggedIn: Boolean): HandoverActivity? = null

    /** The web interface on the home screen is currently occupied (the login page of the settings page is open): [showWeb] When it fails, the user will be told to "finish that side first" instead of "the move failed". */
    fun webBusy(): Boolean = false
}

/**
 * The main screen only delivers one App to the user at a time: when several tasks are requested to be taken over at the same time, they are queued in order, and only the one at the top can be "handled by me".
 * What is queued is the [Takeover];[changes] of each task, which changes every time it enters and exits the queue, and the task service redraws the notification accordingly.
 * Those at the back of the queue will not count the waiting time limit, and the waiting time will only start when the queue reaches the front (see [Takeover.reachedFront]).
 */
class TakeoverQueue {
    private val waiting = mutableListOf<Takeover>()
    private val _changes = MutableStateFlow(0)
    val changes: StateFlow<Int> = _changes.asStateFlow()

    @Synchronized fun join(owner: Takeover) {
        if (waiting.none { it === owner }) { waiting += owner; _changes.value++ }
    }

    fun leave(owner: Takeover) {
        val front = synchronized(this) {
            val wasFirst = waiting.firstOrNull() === owner
            if (!waiting.removeAll { it === owner }) return
            _changes.value++
            waiting.firstOrNull()?.takeIf { wasFirst }
        }
        front?.reachedFront()
    }

    /** Those that are not in the team (not waiting to take over) are also considered the front: they will not block others, nor will they be blocked by others. */
    @Synchronized fun isFirst(owner: Any): Boolean = waiting.indexOfFirst { it === owner } <= 0

    /** [owner] There are still several tasks waiting for the user to process; not in the queue is -1. */
    @Synchronized fun ahead(owner: Any): Int = waiting.indexOfFirst { it === owner }

    /** There are several tasks waiting for the user to process after [owner]. */
    @Synchronized fun behind(owner: Any): Int {
        val i = waiting.indexOfFirst { it === owner }
        return if (i < 0) 0 else waiting.size - 1 - i
    }
}

/**
 * Takeover state machine: Agent Request to take over → Wait → "I will handle it" Move the top task of the virtual screen to the main screen →
 * "It's done"/"I've done it myself" Move it back and hand it back Agent; "Skip" hand it back without processing it (App Move it back first on the home screen);
 * You can "cancel the task" at any time, and App will stay where you are when canceling.
 * When no one clicks "I'll handle it", the task and site will be retained and reminded every [TAKEOVER_WAIT_TIMEOUT_MS], so that waiting will not turn into failure;
 * There is no timer after taking over. The timing runs on [scope], [now] measures the takeover time; the test is replaced by virtual time.
 * When [queue] is given and other tasks are queued for takeover, those at the back cannot be "handled by me".
 */
class Takeover(
    private val port: TakeoverPort,
    private val scope: CoroutineScope,
    private val queue: TakeoverQueue? = null,
    private val remind: () -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    enum class Stage { None, Waiting, HandedOver }
    enum class Problem { MoveToMainFailed, MoveBackFailed, WebBusy }

    private val _stage = MutableStateFlow(Stage.None)
    val stage: StateFlow<Stage> = _stage.asStateFlow()
    private val _problem = MutableStateFlow<Problem?>(null)
    /** The reason for the failure of the latest move. It will be cleared after the next success. */
    val problem: StateFlow<Problem?> = _problem.asStateFlow()

    /** App In the user's hand (home screen): At this time, it is not on the virtual screen intentionally and does not count as "taken away by the user". */
    val handedOver: Boolean get() = _stage.value == Stage.HandedOver

    private val mutex = Mutex()
    /** The current wait, and the one that has been handed back; the same state cannot be re-entered when it is released again before the cycle goes down. */
    @Volatile private var current: TaskState.WaitingTakeover? = null
    @Volatile private var answered: TaskState.WaitingTakeover? = null
    /** How many times have you waited; the notification button carries it, and if the click is left over from the last wait, it will not count. */
    @Volatile var waitKey = 0
        private set
    /** What is handed over to the user is the web page tab (not the task of moving it to the home screen). */
    private var handedWeb = false
    /** Move the task and its package to the home screen. */
    private var handed = -1
    private var handedPackage: String? = null
    private var handedAt = 0L
    private var timer: Job? = null

    fun onState(state: TaskState) {
        when (state) {
            is TaskState.WaitingTakeover -> if (state !== answered && _stage.value == Stage.None) {
                current = state
                queue?.join(this)
                waitKey++
                _problem.value = null
                _stage.value = Stage.Waiting
                // Do not time it when it is queued behind the takeover of other tasks: the user has not had time to look at it yet
                if (queue == null || queue.isFirst(this)) armTimer(state)
            }
            // When waiting for takeover, the loop stops there and no other status will be released; if other status is released, it will be returned and then go down, or the task will end.
            else -> {
                stopTimer()
                if (_stage.value == Stage.HandedOver) port.stopWatching()
                current = null
                answered = null
                handedWeb = false
                queue?.leave(this)
                handed = -1
                handedPackage = null
                _stage.value = Stage.None
                _problem.value = null
            }
        }
    }

    /** "I'll handle it." */
    suspend fun handOver(key: Int? = null): Boolean = mutex.withLock {
        if (_stage.value != Stage.Waiting || !keyMatches(key)) return false
        if (queue != null && !queue.isFirst(this)) return false
        // Mark first, then move: Monitors polling for "moved" may see this as soon as the move is completed.
        _stage.value = Stage.HandedOver
        // Web interface: hold the same tab in front of your eyes without moving tasks or sound
        when (port.showWeb(current?.reason ?: "other", waitKey)) {
            true -> {
                handedWeb = true
                stopTimer()
                handedAt = now()
                _problem.value = null
                return true
            }
            false -> {
                _stage.value = Stage.Waiting
                _problem.value = if (port.webBusy()) Problem.WebBusy else Problem.MoveToMainFailed
                return false
            }
            null -> Unit
        }
        // Move the task at the top of the virtual screen: App Often open the login and payment pages in another task
        val id = port.agentTopTask().takeIf { it >= 0 } ?: port.targetTask()
        if (id >= 0) {
            if (!port.moveToMain(id)) {
                _stage.value = Stage.Waiting
                _problem.value = Problem.MoveToMainFailed
                return false
            }
            handed = id
            handedPackage = port.packageOf(id) ?: port.targetPackage()
        }
        stopTimer()
        handedAt = now()
        _problem.value = null
        handedPackage?.let {
            port.setSound(it, true)
            port.watchInput(it)
        }
        true
    }

    /** "Processed": Agent Read the screen to verify before continuing. */
    suspend fun handBack(key: Int? = null): Boolean = giveBack(HandBack(HandBackOutcome.complete), key)

    /** "I finished it myself": Agent No more operations, just verify the results and end. */
    suspend fun finishedMyself(key: Int? = null): Boolean = giveBack(HandBack(HandBackOutcome.complete, userFinished = true), key)

    /**
     * The floating layer recovery sound only takes over App that is actually handed over to the user; waiting for takeover, web page takeover or no target package will return false,
     * Let the caller take the normal mobile audio path. Returning true indicates that this takeover path has been processed, but does not mean that the shell write operation must be successful.
     */
    @Synchronized
    fun unmute(): Boolean {
        if (_stage.value != Stage.HandedOver || handedWeb) return false
        val packageName = handedPackage ?: return false
        port.unmute(packageName)
        return true
    }

    /** The floating layer silences the sound; the conditions are the same as routing [unmute]. */
    @Synchronized
    fun muteBack(): Boolean {
        if (_stage.value != Stage.HandedOver || handedWeb) return false
        val packageName = handedPackage ?: return false
        port.muteAgain(packageName)
        return true
    }

    /** The package handed over to the user (not the web page); the rest of the status is null. The sound switch of the floating layer is keyed accordingly. */
    val handedOverPackage: String? get() = handedPackage.takeIf { _stage.value == Stage.HandedOver && !handedWeb }

    /** "Skip": Do not process, tell Agent that no return has occurred; App If you move it back on the home screen first, if you cannot move it back, it will remain as it is. */
    suspend fun skip(key: Int? = null): Boolean = giveBack(HandBack(HandBackOutcome.skipped), key)

    /**
     * Press the system return key on the web page takeover interface = "Leave it first": the label is put back to the background, and the task is returned to waiting for takeover (the notification is still there, you can click "I will handle it" again),
     * Waiting will reset the interval reminder. Only valid if already taken over.
     */
    suspend fun putAside(key: Int? = null): Boolean = mutex.withLock {
        if (_stage.value != Stage.HandedOver || !handedWeb || !keyMatches(key)) return false
        port.returnWeb(loggedIn = false)
        handedWeb = false
        _stage.value = Stage.Waiting
        current?.let(::armTimer)
        true
    }

    /** "Cancel task": App If it is on the home screen, it will stay on the home screen and will not be taken away from the user's eyes; the web page label will be returned to the background (the task label will then be closed). */
    suspend fun cancel() = mutex.withLock {
        stopTimer()
        if (handedWeb) {
            port.returnWeb(loggedIn = false)
            handedWeb = false
        }
        if (_stage.value == Stage.HandedOver) port.stopWatching()
        handed = -1
        handedPackage = null
        _stage.value = Stage.None
        _problem.value = null
        queue?.leave(this)
        port.cancel()
    }

    /** If key (in-app button) is not provided, it is always recognized; if it is provided, it must be the current waiting time. */
    private fun keyMatches(key: Int?) = key == null || key == waitKey

    private suspend fun giveBack(result: HandBack, key: Int?): Boolean = mutex.withLock {
        if (!keyMatches(key)) false else giveBackLocked(result)
    }

    private suspend fun giveBackLocked(given: HandBack): Boolean {
        val from = _stage.value
        if (from == Stage.None) return false
        var result = given
        if (from == Stage.HandedOver && handedWeb) {
            // Submitting (completed or done by myself) will be counted as the user has logged in to this website; skipping will not be counted.
            val done = result.outcome == HandBackOutcome.complete
            val activity = port.returnWeb(loggedIn = done)
            if (done) result = result.copy(durationMs = now() - handedAt, inputCount = activity?.inputCount, stoppedAt = activity?.stoppedAt, url = activity?.url)
            handedWeb = false
        } else if (from == Stage.HandedOver) {
            // You should check which page you are on before moving back: it will no longer be on the home screen after moving back.
            if (result.outcome == HandBackOutcome.complete) {
                val activity = port.handoverActivity()
                result = result.copy(durationMs = now() - handedAt, inputCount = activity?.inputCount, stoppedAt = activity?.stoppedAt)
            }
            // Other pages handed over may be closed after completion; the target of launch_app must be restored even if the task number is changed.
            val target = port.targetTask()
            if (handed >= 0 && handed != target && port.displayOf(handed) == MAIN_DISPLAY && !port.moveBack(handed)) {
                _problem.value = Problem.MoveBackFailed
                return false
            }
            try {
                if (target >= 0 && !port.restoreTarget()) {
                    _problem.value = Problem.MoveBackFailed
                    return false
                }
            } catch (e: TargetAppRestoreFailed) {
                result = result.copy(appReturnFailure = e.message)
            }
            port.stopWatching()
            setOfNotNull(handedPackage, port.targetPackage()).forEach { port.setSound(it, false) }
            handed = -1
            handedPackage = null
        }
        stopTimer()
        _problem.value = null
        _stage.value = Stage.None
        answered = current
        queue?.leave(this)
        port.resume(result)
        return true
    }

    /** After the previous takeover is processed, it’s this one’s turn: reminder at intervals from now on. */
    internal fun reachedFront() {
        val waiting = current
        if (_stage.value == Stage.Waiting && waiting != null && timer == null) armTimer(waiting)
    }

    private fun armTimer(state: TaskState.WaitingTakeover) {
        timer?.cancel()
        timer = scope.launch {
            while (true) {
                delay(TAKEOVER_WAIT_TIMEOUT_MS)
                val waiting = mutex.withLock {
                    // You will not be reminded again when you have taken over, handed over or changed to wait for the next time.
                    _stage.value == Stage.Waiting && current === state
                }
                if (!waiting) break
                remind()
            }
        }
    }

    private fun stopTimer() {
        timer?.cancel()
        timer = null
    }

    companion object {
        private const val MAIN_DISPLAY = 0
        /** The interval of repeated reminders before clicking "I will handle it"; if you do not remind after taking over, the task will not fail due to waiting. */
        const val TAKEOVER_WAIT_TIMEOUT_MS = 15 * 60_000L
    }
}
