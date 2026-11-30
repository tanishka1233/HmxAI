package com.hmx.assistant.cap.phone.a11y

import com.hmx.assistant.cap.phone.display.FrameMath

/**
 * After the action, wait for the interface to stabilize before judging whether there are any changes. Just watching the event quiet is not enough: a slow-responsive page may not have started drawing when it is quiet.
 * It will be misjudged as unchanged, and the model will repeat.
 *
 * - Accessibility events are silent [QUIET_MS] and the control tree has changed: it is immediately judged as changed, without waiting for the screen to stop (video and live broadcast screens are always moving).
 * - Only the picture has changed (self-drawn interface): it must be similar between the two frames before it is judged to have changed, so as not to regard the transition in the middle of the painting as the result.
 * - To judge "no change", the event must be quiet and the picture stable. Wait until [CAP_MS].
 * - When [CAP_MS] is reached, no matter whether the event is still coming or the screen is still moving, the conclusion will be drawn based on the current state:
 * If the control tree or screen is different from before the action, it has changed. Pages with non-stop events (progress bar, timer) will not cause the action to get stuck exceeding the upper limit.
 * - When the backup action [fallback] is given: If there is still no tree or picture change by [PROBE_MS], and the event is quiet and the picture is stable (the first channel does not cause a reaction),
 * Just execute [fallback] once; if it is successfully issued, press [CAP_MS] again from now on and other changes, otherwise continue to wait for the original window to finish.
 *
 * The only difference is that when the event is quiet, sleep according to the remaining quiet time. The normal page can be returned about [QUIET_MS] after the last event.
 * Clock, wait, and frame fetching are all injected by the caller to facilitate testing on JVM.
 */
internal object ChangeWait {
    const val POLL_MS = 150L
    const val QUIET_MS = 400L
    const val PROBE_MS = 550L
    const val CAP_MS = 2_500L
    private const val MIN_SLEEP_MS = 10L

    /**
     * @param frame The brightness grid of the current preview frame, when there is no picture, it is null (at this time, only the control tree and events are quiet)
     * @param quietForMs How long has passed since the last interface event
     * @param treeChanged Whether the control tree fingerprint is different from before the action
     * @param beforeFrame Brightness grid before action
     * @param fallback A backup channel that is tried once when the first channel is still quiet and unchanged after [PROBE_MS]; returning true indicates that a backup action has been issued
     */
    suspend fun awaitStableChange(
        now: () -> Long,
        sleep: suspend (Long) -> Unit,
        frame: () -> IntArray?,
        quietForMs: () -> Long,
        treeChanged: () -> Boolean,
        beforeFrame: IntArray?,
        fallback: (suspend () -> Boolean)? = null,
    ): Boolean {
        val start = now()
        var deadline = start + CAP_MS
        val probeDeadline = start + PROBE_MS
        var probePending = fallback != null
        var prev = frame()
        var wait = POLL_MS
        while (true) {
            val wake = if (probePending) minOf(deadline, probeDeadline) else deadline
            sleep(minOf(wait, (wake - now()).coerceAtLeast(0)))
            val cur = frame()
            val quietFor = quietForMs()
            val quiet = quietFor >= QUIET_MS
            val treeDiff = treeChanged()
            if (quiet && treeDiff) return true
            val stable = if (prev == null || cur == null) prev == null && cur == null else !FrameMath.differs(prev, cur)
            val frameChanged = FrameMath.differs(beforeFrame, cur)
            if (quiet && stable && frameChanged) return true
            if (treeDiff || frameChanged) probePending = false
            if (probePending && now() >= probeDeadline) {
                probePending = false
                if (quiet && stable && fallback != null && fallback()) {
                    deadline = now() + CAP_MS
                    prev = frame()
                    wait = POLL_MS
                    continue
                }
            }
            if (now() >= deadline) return frameChanged || treeDiff
            wait = if (quiet) POLL_MS else minOf(POLL_MS, QUIET_MS - quietFor).coerceAtLeast(MIN_SLEEP_MS)
            prev = cur
        }
    }
}
