package com.hmx.assistant.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Press and hold the state machine to speak: press, slide up to cancel or directly send, release, end at the point, and end the conversation events to figure out what the interface should display at the moment.
 * No touching the interface or gestures, the dialogue input field and the floating capsule are shared; the session is opened by the caller and then handed in ([press]),
 * The event is received and transferred by the caller ([onEvent]), and [tick] is adjusted regularly when the caller presses and holds it (timing, ending at [maxMs]; it will not end when the session is not capped).
 * The conversation ended by itself while the hand was still pressed (the mobile phone has built-in recognition and will not reopen after a sentence is finished, or an error was made in the middle but the word has been heard): the result will be kept first,
 * Wait until the finger leaves and then press the landing point at that time - throw it away when it stops on Cancel, otherwise it will be handed over; this will not send the word when the user wants to cancel.
 * Only raised in one thread (main thread).
 */
class HoldToTalk(private val clock: () -> Long, private val maxMs: Long = 60_000, private val minMs: Long = 500) {
    sealed interface State {
        data object Idle : State

        /**
         * Press (or just release, the phone's built-in recognition is still finishing): [stable] The words that have been determined, [tail] There may be a few changed words at the end.
         * [ended]: The hand is still pressed, but the session has ended, and the results are waiting to be released.
         * [sendArmed]: When your finger is on "Release Send" (in the "Listening" card of the input box), the word will be sent directly after releasing it without entering the input box.
         * [unlimited]: This time there is no cap (see [SpeechSession.unlimited]) and no countdown.
         */
        data class Listening(
            val stable: String,
            val tail: String,
            val level: Float,
            val elapsedMs: Long,
            val cancelArmed: Boolean,
            val live: Boolean,
            val ended: Boolean = false,
            val sendArmed: Boolean = false,
            val unlimited: Boolean = false,
        ) : State

        /** Service provider: After releasing, the text will be transferred. */
        data object Converting : State

        /** Use the interface to fill in the input box (directly issued when [send], then [reset]. */
        data class Done(val text: String, val send: Boolean = false) : State

        /** null = Didn't hear clearly (didn't recognize anything, or pressed too short). */
        data class Problem(val why: SpeechFailure?) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state.asStateFlow()

    private var session: SpeechSession? = null
    private var startedAt = 0L
    /** If you have already released (or reached the point), leave it to the end of the session; if you release it later or reach the point, it will not be repeated again. */
    private var released = false
    /** While your hand is still pressed, the result of the session has been given (Done or Problem(null)), wait until you release it and then hand it over. */
    private var pending: State? = null
    /** When releasing, keep your finger on "Release Send": the final result will be sent directly. */
    private var sendOnFinal = false

    fun press(session: SpeechSession) {
        // The previous paragraph has not been completed (rarely, for example, the previous paragraph is still being transferred): the user clicks again this time and does not want the previous paragraph.
        this.session?.cancel()
        this.session = session
        startedAt = clock()
        released = false
        pending = null
        sendOnFinal = false
        _state.value = State.Listening("", "", 0f, 0, cancelArmed = false, live = session.live, unlimited = session.unlimited)
    }

    /** If the finger moves upward [upPx] from the pressed position; if it exceeds [thresholdPx], it means "release to cancel", and if it is moved back, it will resume. */
    fun drag(upPx: Float, thresholdPx: Float) = armCancel(upPx > thresholdPx)

    /** The finger is not on "Cancel" at the moment; the landing point of the suspended capsule is not the distance of the upward slide, it is directly told here. */
    fun armCancel(armed: Boolean) = aim(cancel = armed, send = false)

    /** The position of the finger at this moment: cancel, send directly, or neither (release to fill in the input box). Both will not be true at the same time, so cancellation takes precedence. */
    fun aim(cancel: Boolean, send: Boolean) {
        val s = _state.value as? State.Listening ?: return
        if (released) return
        val sending = send && !cancel
        if (cancel != s.cancelArmed || sending != s.sendArmed) _state.value = s.copy(cancelArmed = cancel, sendArmed = sending)
    }

    fun release() {
        val s = _state.value as? State.Listening ?: return
        if (released) return
        val early = pending
        val current = session
        if (current == null && early == null) return
        when {
            s.cancelArmed -> {
                current?.cancel()
                session = null
                pending = null
                _state.value = State.Idle
            }
            // Pressing too short is probably an accidental touch: it will not be transferred (the service provider will also charge a credit), and it will be treated as if you did not hear clearly.
            clock() - startedAt < minMs -> {
                current?.cancel()
                session = null
                pending = null
                _state.value = State.Problem(null)
            }
            // The session has ended while the hand is still pressed: only now will the retained results be handed over.
            early != null -> {
                pending = null
                _state.value = if (early is State.Done) early.copy(send = s.sendArmed) else early
            }
            current != null -> {
                released = true
                sendOnFinal = s.sendArmed
                current.release()
                // From the service provider: it takes a while for the recorder to stop for the Converting event to arrive; it will be displayed as soon as you release it, preventing the input box from flashing back to occupy the space first.
                if (!s.live) _state.value = State.Converting
            }
        }
    }

    /** Press and hold to adjust the time: update the time; release it when [maxMs] - the recording will stop automatically without further notification, and the last word will be lost if it is not finished. */
    fun tick() {
        val s = _state.value as? State.Listening ?: return
        if (released || (session == null && pending == null)) return
        val elapsed = clock() - startedAt
        if (!s.unlimited && elapsed >= maxMs) {
            _state.value = s.copy(elapsedMs = maxMs)
            release()
        } else if (elapsed != s.elapsedMs) {
            _state.value = s.copy(elapsedMs = elapsed)
        }
    }

    fun onEvent(e: SpeechEvent) {
        if (session == null) return
        val now = _state.value
        when (e) {
            // After converting text, the service provider's engine may be delayed by a certain volume: it will only be recognized when listening.
            is SpeechEvent.Level -> if (now is State.Listening) _state.value = now.copy(level = e.value)
            is SpeechEvent.Partial -> if (now is State.Listening) _state.value = now.copy(stable = e.stable, tail = e.tail)
            SpeechEvent.Converting -> _state.value = State.Converting
            is SpeechEvent.Final -> {
                session = null
                val text = e.text.trim()
                val result = if (text.isEmpty()) State.Problem(null) else State.Done(text, send = released && sendOnFinal)
                if (released || now !is State.Listening) {
                    _state.value = result
                } else {
                    // The hand is still pressed: keep it first, the interface will still display the word you heard; when you release it, stop on Cancel and throw it away, otherwise you will hand it over.
                    pending = result
                    _state.value = now.copy(stable = text, tail = "", level = 0f, ended = true)
                }
            }
            is SpeechEvent.Failed -> {
                session = null
                val result = State.Problem(e.why)
                // If you make a mistake, you don’t have to wait until you release it (there will be no words if you press it again); just keep it when your hand stops on Cancel, and no longer prompt when you release it on Cancel.
                if (!released && now is State.Listening && now.cancelArmed) {
                    pending = result
                    _state.value = now.copy(level = 0f, ended = true)
                } else {
                    _state.value = result
                }
            }
        }
    }

    /** Leave the page, turn the screen, App to the background: discard this paragraph and return to normal. Can be adjusted repeatedly. */
    fun dispose() {
        session?.cancel()
        session = null
        released = false
        pending = null
        sendOnFinal = false
        _state.value = State.Idle
    }

    /** After the interface is used up [State.Done]/[[State.Problem], it returns to normal; it is still listening and spinning. */
    fun reset() {
        val s = _state.value
        if (s is State.Done || s is State.Problem) _state.value = State.Idle
    }

    companion object {
        /**
         * The words you say are connected to the existing words in the input box: if the words on both sides are Chinese, Japanese and Korean characters or full-width punctuation, connect directly.
         * Otherwise, add a space in the middle (no more if the existing word ends in a space).
         */
        fun join(existing: String, spoken: String): String {
            if (existing.isEmpty()) return spoken
            if (spoken.isEmpty()) return existing
            val left = existing.last()
            if (left.isWhitespace()) return existing + spoken
            return if (isCjk(left) && isCjk(spoken.first())) existing + spoken else "$existing $spoken"
        }

        private fun isCjk(ch: Char): Boolean {
            val block = Character.UnicodeBlock.of(ch)
            if (block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION ||
                block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS
            ) return true
            return when (Character.UnicodeScript.of(ch.code)) {
                Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA,
                Character.UnicodeScript.HANGUL, Character.UnicodeScript.BOPOMOFO -> true
                else -> false
            }
        }
    }
}
