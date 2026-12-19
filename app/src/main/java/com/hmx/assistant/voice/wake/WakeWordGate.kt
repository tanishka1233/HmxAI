package com.hmx.assistant.voice.wake

/**
 * The hands-free wake-word decision, in pure Kotlin so it can be unit-tested without a microphone
 * or a native model.
 *
 * Privacy contract (Option A): before the wake phrase is heard, audio frames go to the spotter and
 * are then thrown away — nothing is recorded, saved, transcribed or sent. Only after this gate opens
 * does the caller start a real listening session. The gate starts closed, opens for one utterance
 * window after a detection, then closes again.
 *
 * The phrase itself lives in [WakeKeywords]; this class only tracks whether listening is allowed and
 * for how long, so it never needs the native engine to be tested.
 */
class WakeWordGate(
    /** How long the gate stays open after a detection, in milliseconds of audio-clock time. */
    private val openMs: Long = DEFAULT_OPEN_MS,
) {
    /** True only between a detection and the end of its window (or an explicit [close]). */
    @Volatile var open: Boolean = false
        private set

    private var openedAtMs: Long = 0L

    /** Number of detections so far (for tests and diagnostics; never persisted). */
    var detections: Int = 0
        private set

    /**
     * Record that the spotter heard the wake phrase. Opens the gate for [openMs] (audio-clock ms,
     * supplied by the caller so tests need no wall clock) and returns true. Calling it again while
     * already open extends the window from the new timestamp.
     */
    fun onDetected(nowMs: Long): Boolean {
        open = true
        openedAtMs = nowMs
        detections++
        return true
    }

    /** True when the gate is open and [nowMs] is still inside the window opened by the last detection. */
    fun isOpen(nowMs: Long): Boolean {
        if (!open) return false
        if (nowMs - openedAtMs >= openMs) {
            open = false
            return false
        }
        return true
    }

    /** Close the gate immediately (utterance finished, user cancelled, service stopping). */
    fun close() {
        open = false
    }

    /** Forget the detection (spotter stream reset); the gate closes with it. */
    fun reset() {
        open = false
        detections = 0
    }

    companion object {
        /** One utterance window: wake phrase, then the user speaks their request. */
        const val DEFAULT_OPEN_MS: Long = 15_000L
    }
}
