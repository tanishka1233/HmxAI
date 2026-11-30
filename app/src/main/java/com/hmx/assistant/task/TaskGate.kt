package com.hmx.assistant.task

import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.core.agent.GateReason
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.safety.gate.TargetAppRestoreFailed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/**
 * AgentLoop Call [pass] before every tool that modifies the screen. Check in order:
 * 1. The mobile operation assistant is unavailable → pause, wait for it to resume and the user clicks "Continue";
 * 2. The task is moved to the home screen (the user opens this App on the home screen) → paused, and the user clicks "Continue" before moving it back to the virtual screen;
 * MAX does not judge whether the user has finished using it, and avoid taking App away in front of the user's eyes;
 * 3. The screen turns off or locks → Scheduled tasks and separately authorized WeChat tasks try to wake up/unlock, and other tasks are waiting to be unlocked; the screen will automatically continue after the screen is turned on and unlocked.
 * These three items are only checked when a mobile phone is used in this step (phone is true): steps on the web page and sandbox do not require an assistant and will not be moved to the home screen.
 * Do not touch the home screen (the web page is on App's own private virtual screen), and start and continue as usual when the screen is turned off or locked.
 * In addition, the user touches the page that lends the task to the browser page ([onUserOnPage]) → No matter which screen is used, it stops first, and the user clicks "Continue" to continue.
 * The steps that do not touch the interface (model reasoning, screen reading) do not pass through here and proceed as usual.
 */
class TaskGate(
    private val locked: StateFlow<Boolean>,
    private val shellAvailable: StateFlow<Boolean>,
    /** Synchronously re-read the system lock screen status before writing operations to avoid releasing the screen-off broadcast before it is processed. */
    private val refreshLocked: (() -> Unit)? = null,
    /** Called when an unattended task encounters a locked screen; returns to the unlocked state, and must be refreshed according to the system status [locked] before returning. */
    private val unattendedUnlock: (suspend () -> String)? = null,
    private val unlockFailureMessage: () -> String = { tr(R.string.trigger_unlock_failed) },
    /** The task of local authorization (unlock authorization stored on the local machine): after the unlock fails, it is allowed to wait for the user to manually unlock, instead of ending the failure. */
    private val recoverUnlockFailure: () -> Boolean = { false },
    /** Instead, notify the user (with a status code without credentials) when waiting for the user to manually unlock, so that a reminder can be sent. */
    private val onRecoveryFailure: (String) -> Unit = {},
    private val moveBack: suspend () -> Boolean,
) {
    private val movedAway = MutableStateFlow(false)
    private val userOnPage = MutableStateFlow(false)
    private val resumes = MutableStateFlow(0)
    /** Whether the task has been completed at least once (the level is passed once): The unlock at the beginning does not count as "locking the screen midway". */
    private var hasPassed = false
    /** The click count at the moment when it is discovered that it has been moved: any "Continue" clicked after that counts, even if Agent has not reached gate. */
    @Volatile private var resumesAtMove = 0

    fun onTaskMovedAway() {
        if (!movedAway.value) resumesAtMove = resumes.value
        movedAway.value = true
    }

    /** It has been found that it has been moved but has not been moved back: the task service is immediately suspended accordingly, without waiting for the next tool to change the screen. */
    val movedAwayPending: Boolean get() = movedAway.value

    /**
     * The user touches the page assigned to the task on the browser page (he is operating, MAX cannot move at the same time): Stop before the next tool that will change the screen,
     * Wait for the user to click "Continue"; the task service will immediately display the pause accordingly.
     */
    fun onUserOnPage() { userOnPage.value = true }

    /** The user is operating on the lending page and has not clicked "Continue". */
    val userOnPagePending: Boolean get() = userOnPage.value

    /** The user clicked "Continue". It is only valid for pauses that started after clicking or are in progress; pauses that the user operates on the page are released on the spot. */
    fun resume() {
        resumes.update { it + 1 }
        userOnPage.value = false
    }

    /**
     * Returning true indicates that a lock screen cycle occurred during this waiting period (after the task has started): the caller accordingly cancels the action prepared by pressing the old screen.
     * Start by rereading the current screen. The first unlock at the start does not count.
     */
    suspend fun pass(phone: () -> Boolean = { true }, setWaiting: (TaskState?) -> Unit): Boolean {
        var recoveredMidRun = false
        while (true) {
            refreshLocked?.invoke()
            val onPhone = phone()
            when {
                userOnPage.value -> {
                    setWaiting(TaskState.Held(paused(USER_ON_PAGE)))
                    userOnPage.first { !it }
                }
                onPhone && !shellAvailable.value -> {
                    pauseUntilResume(SHELL_DOWN, setWaiting)
                }
                onPhone && movedAway.value -> {
                    pauseUntilResume(MOVED_AWAY, setWaiting, seen = resumesAtMove)
                    try {
                        while (shellAvailable.value && !moveBack()) pauseUntilResume(MOVE_BACK_FAILED, setWaiting)
                    } catch (e: TargetAppRestoreFailed) {
                        movedAway.value = false
                        setWaiting(null)
                        throw e
                    }
                    if (shellAvailable.value) movedAway.value = false
                }
                onPhone && locked.value -> {
                    recoveredMidRun = recoveredMidRun || hasPassed
                    setWaiting(TaskState.Held(LOCKED))
                    if (unattendedUnlock == null) {
                        locked.first { !it }
                    } else {
                        val status = try { unattendedUnlock.invoke() }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { refreshLocked?.invoke(); "internal_error" }
                        // When unattended, you cannot wait indefinitely for the user to unlock; it only recognizes the refreshed system status and does not recognize the process as successful.
                        if (locked.value) {
                            // The local authorization task that has been started will not be killed or the credentials will be repeatedly injected: instead it will wait for the user to manually unlock it.
                            if (!hasPassed || !recoverUnlockFailure()) throw UnattendedLockException(unlockFailureMessage(), status)
                            onRecoveryFailure(status)
                            locked.first { !it }
                        }
                    }
                }
                else -> {
                    hasPassed = true
                    setWaiting(null)
                    return recoveredMidRun
                }
            }
        }
    }

    /** The user is required to handle one step manually on the mobile phone, and click "Continue" when the process is completed (the interface counts as "I want you to handle it"). */
    suspend fun pauseForUser(why: String, setWaiting: (TaskState?) -> Unit) {
        val seen = resumes.value
        setWaiting(TaskState.Held(GateReason("paused", why, resumable = true, needsYou = true)))
        resumes.first { it != seen }
    }

    /** [seen]: "Continue" after this click count is counted; the default value is the current value (write it down first and then display the pause, and click immediately after displaying it). */
    private suspend fun pauseUntilResume(why: String, setWaiting: (TaskState?) -> Unit, seen: Int = resumes.value) {
        setWaiting(TaskState.Held(paused(why)))
        resumes.first { it != seen }
    }

    companion object {
        /** Lock or turn off the screen: Automatically continue after unlocking (recorded as waiting_unlock in the running record). */
        val LOCKED = GateReason("waiting_unlock")

        /** Pause, the user clicks "Continue" before continuing (recorded as paused in the running record, with the reason). */
        fun paused(why: String) = GateReason("paused", why, resumable = true)

        /** Wait for the user to move their hands on the phone (for example, select one in the system selection box), and then automatically continue after the movement (recorded as waiting_user in the running record). */
        fun userStep(why: String) = GateReason("waiting_user", why, needsYou = true)

        /** The system asks the user to choose which one of [app] to open on the user screen; it does not say the name when the name cannot be read. */
        fun pickCopy(app: String?) = app?.let { tr(R.string.gate_pick_app, it) } ?: tr(R.string.gate_pick_system)

        /** The sentence when the selected [app] needs to be handled by the user. */
        fun finishCopy(app: String?) = app?.let { tr(R.string.gate_finish_app, it) } ?: tr(R.string.gate_finish_unknown)

        val MOVED_AWAY: String get() = tr(R.string.gate_moved_away)
        val MOVE_BACK_FAILED: String get() = tr(R.string.gate_move_back_failed)
        val SHELL_DOWN: String get() = tr(R.string.gate_shell_down)
        /** The reason why the user paused while manually working on the page lent to the task on the browser page (how the interface recognizes this pause). */
        val USER_ON_PAGE: String get() = tr(R.string.gate_user_on_page)
    }
}

/** Unattended tasks cannot pass the system lock screen; the status code without credentials is retained, and the task service converts it to a failed final state with result notification. */
internal class UnattendedLockException(message: String, val status: String) : Exception("$message [$status]")
