package com.hmx.assistant.voicecall

import android.media.MediaRecorder
import com.hmx.assistant.calls.CallInputPacer
import com.hmx.assistant.calls.CallPlaybackQueue
import com.hmx.assistant.calls.CallRealtimeSession
import com.hmx.assistant.calls.VolcRealtimeEvent
import com.hmx.assistant.calls.VolcRealtimeException
import com.hmx.assistant.calls.VolcRealtimeProtocol
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Call state machine: explicit enumeration, must be one of them at any time, no need for Boolean splicing. */
sealed interface VoiceCallState {
    data object Connecting : VoiceCallState
    data object MicCheck : VoiceCallState
    data class Active(val startedAt: Long) : VoiceCallState
    /** [idleMinutes] is only meaningful to [EndReason.Idle]: it hangs up after a few minutes of silence. */
    data class Ended(val reason: EndReason, val idleMinutes: Int = 0) : VoiceCallState
    data class Failed(val error: VoiceCallError, val attempt: Int) : VoiceCallState
}

/**
 * Whose turn is it at this moment after the connection is connected: listening (waiting for you to speak/you are talking), thinking (you have finished speaking, waiting for the answer), speaking (the voice of MAX is being played).
 * Only meaningful in [VoiceCallState.Active]; the call page will give "listening to you / thinking / MAX talking" accordingly.
 */
enum class VoiceCallTurn { Listening, Thinking, Speaking }

/** [Idle]: There was no new content in the call for a while (no one spoke, no typing, no progress on the task), and the call was automatically hung up after the set time. */
enum class EndReason { Hangup, Notification, IncomingCall, Idle, Background;

    /** The online value recorded in the call log ([com.hmx.assistant.chat.ConversationCall.endReason]). */
    val wire: String get() = when (this) {
        Idle -> com.hmx.assistant.chat.ConversationCall.END_IDLE
        Hangup -> com.hmx.assistant.chat.ConversationCall.END_HANGUP
        else -> name.lowercase()
    }
}

enum class VoiceCallError { Auth, ConnectTimeout, Disconnected, RateLimited, Provider, MicSilent, AudioFocus, Playback, Busy }

/**
 * In-app real-time voice call orchestration. The entire chain connected at once: Waiting for the front desk RESUMED → Busy call detection → Audio focus → Connect live session →
 * Open mic verification (VOICE_COMMUNICATION Initialization fails and falls back to the orchestration layer MIC) → Start broadcast → Local two-tone prompt →
 * Cloud greeting (played only once per session) → Active.
 *
 * Active The last three channels are parallel: event consumption (downstream audio is limited to 20 seconds [CallPlaybackQueue]; barge-in generation invalidation + hardware flush;
 * When the front-end tool is called with the user's original words, the user must first register and write in turn and then pass the safety gate), collect uplink (20ms frame absolute deadline pacing), and hang up silently (no upper limit on the total duration, see [idleMs]).
 * The user's interruption only interrupts what the assistant is saying and does not touch background tasks.
 * Ending is idempotent: hang up/end/failure will go to finally to release focus, collection, playback and real-time session; external cancellation does not count as failure.
 *
 * The safety gate ([requestGate] is created for each session and does not reset across retries: callId must withstand reconnection and replay at one time.
 */
class VoiceCallSession(
    private val scope: CoroutineScope,
    private val audio: VoiceCallAudio,
    private val foregroundResumed: StateFlow<Boolean>,
    private val connect: suspend (attempt: Int) -> CallRealtimeSession,
    private val greeting: String,
    private val echoWindow: RingBuffer<String> = RingBuffer(ECHO_WINDOW_CAPACITY_CHARS),
    private val requestGate: VoiceCallRequest = VoiceCallRequest(echoWindow),
    /** The front-end tool for model adjustment (the one with the original words has passed the safety gate, and the original words are changed to the current-round translation that is released); after the assembly formula is executed, the same callId is used to return the result. */
    private val onDeskCall: (callId: String, name: String, args: JsonObject) -> Unit = { _, _, _ -> },
    /** When the typing session cannot be accepted (real-time sessions do not accept text), the order will be sent directly to the assembly party, and the result will be displayed locally. */
    private val onTypedText: (text: String) -> Unit = {},
    private val onUserTranscript: (text: String, isFinal: Boolean) -> Unit = { _, _ -> },
    private val onAssistantTranscript: (text: String, isFinal: Boolean) -> Unit = { _, _ -> },
    /** The assistant's text so far in this round (accumulated paragraph by paragraph) will be displayed in real time on the call page; when it is settled, go to [onAssistantTranscript]. */
    private val onAssistantDraft: (text: String) -> Unit = {},
    /**
     * Hang up when there is no new content in the call; null will not hang up automatically. New content: You speak (half-way counts), type, MAX speak, and the task makes progress ([onActivity]).
     * Before reaching the point [IDLE_WARNING_MS], let me ask if you are still there: the conversational handover that allows the model to continue to reply [idleCue] is relayed by it, and the ones that cannot be followed [idleLine];
     * This reminder is not new in itself.
     */
    private val idleMs: Long? = DEFAULT_IDLE_MS,
    private val idleCue: String = "",
    private val idleLine: String = "",
    private val resumedTimeoutMs: Long = RESUMED_TIMEOUT_MS,
    private val micCheckTimeoutMs: Long = MIC_CHECK_TIMEOUT_MS,
    private val clockNanos: () -> Long = System::nanoTime,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow<VoiceCallState>(VoiceCallState.Connecting)
    val state: StateFlow<VoiceCallState> = _state
    private val _micLevel = MutableStateFlow(0f)
    val micLevel: StateFlow<Float> = _micLevel
    private val _speakerLevel = MutableStateFlow(0f)
    val speakerLevel: StateFlow<Float> = _speakerLevel
    private val _turn = MutableStateFlow(VoiceCallTurn.Listening)
    val turn: StateFlow<VoiceCallTurn> = _turn
    private val _muted = MutableStateFlow(false)

    /** Mute: The microphone collects data as usual, changes the uplink to silent frames (maintains the rhythm, the server only treats you as not speaking), and returns the level to zero. Preserved across retries. */
    val muted: StateFlow<Boolean> = _muted

    /** The last cloud audio time that was actually written to the playback track (clockNanos); the playback stops for a while and then the cycle returns to listening. */
    @Volatile private var lastSpokeNanos = 0L

    /** The last time there was new content (clockNanos); the silent timing is calculated from here. */
    @Volatile private var lastActivityNanos = 0L

    /** I have already asked "Are you still there?" and haven't waited for any new news from you or the task: During this period MAX, what I say will not be reset (that is, I am reading a reminder). */
    @Volatile private var idleWarned = false

    private val lock = Any()
    private var runJob: Job? = null
    private var terminal = false
    private var retryScheduled = false
    private var greeted = false

    init {
        startAttempt(1)
    }

    fun hangup() = end(EndReason.Hangup)

    /** New content outside the call (the task sent out has progressed): the silent timer is restarted. */
    fun onActivity() = markActivity(fromMax = false)

    private fun markActivity(fromMax: Boolean) {
        if (fromMax && idleWarned) return
        if (!fromMax) idleWarned = false
        lastActivityNanos = clockNanos()
    }

    fun setMuted(muted: Boolean) {
        _muted.value = muted
        if (muted) _micLevel.value = 0f
    }

    /**
     * The reply has been displayed locally (the results of the typed request will only go to the transcription/panel and will not be broadcast in the cloud): there will be no more playback to bring "thinking" back to "listening".
     * Tell session after display by assembly method. Stay still while the broadcast is in progress, and then return to listening naturally after the broadcast.
     */
    fun onLocalReply() {
        _turn.compareAndSet(VoiceCallTurn.Thinking, VoiceCallTurn.Listening)
    }

    /** The session that is connected at this moment; when it is not connected, it is null. */
    @Volatile private var live: CallRealtimeSession? = null

    /**
     * Text input on the call panel: typing and speaking go the same way - registering for transcription (asking), and also registering for current-turn transcription (the model will then adjust the tool accordingly and still pass the gate).
     * If the conversation can receive text (standard mode), it will be answered as a sentence; if it cannot be received (real-time mode), the text will be recorded as the original words spoken by the user.
     * Leave it to [onTypedText] to dispatch the order directly. Only the Active state is accepted, blanks are ignored.
     */
    fun sendUserText(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (_state.value !is VoiceCallState.Active) return
        markActivity(fromMax = false)
        onUserTranscript(clean, true)
        _turn.value = VoiceCallTurn.Thinking
        requestGate.onUserTranscript(clean)
        if (live?.sendUserText(clean) == true) return
        requestGate.acceptTyped(clean)
        onTypedText(clean)
    }

    /**
     * Final state conversion: When the final state is reached, it is adjusted to no-op (ending idempotent). The only exception is Failed → Ended:
     * After the failure, the user does not try again and leaves directly. The call page is responsible for ending the call, and the front-end service ends accordingly; after Ended is dropped, retry is no longer valid.
     */
    fun end(reason: EndReason) {
        val job = synchronized(lock) {
            if (terminal) {
                if (_state.value is VoiceCallState.Failed) _state.value = endedFor(reason)
                return
            }
            terminal = true
            _state.value = endedFor(reason)
            runJob
        }
        job?.cancel()
    }

    /**
     * Wait until the end of the current attempt is completed (there is still a way to finally: to close the real-time session, stop collection and playback after hanging up).
     * When the page is destroyed, wait for it first, so that the last transcribed paragraph will not be lost; it cannot be called in the own coroutine domain of this session (it will wait for itself).
     */
    suspend fun awaitFinished() {
        val job = synchronized(lock) { runJob }
        job?.join()
    }

    /** Retry in place: only the Failed state is valid, and the entire connection process is rerun after attempt++; the safety gate and echo window are not reset. */
    fun retry() {
        val oldJob: Job?
        val attempt: Int
        synchronized(lock) {
            val failed = _state.value as? VoiceCallState.Failed ?: return
            if (!terminal || retryScheduled) return
            retryScheduled = true
            oldJob = runJob
            attempt = failed.attempt
        }
        val job = scope.launch {
            oldJob?.join() // wait for the previous attempt's cleanup to finish before reacquiring the audio device
            runAttempt(attempt + 1)
        }
        synchronized(lock) { runJob = job }
    }

    private fun startAttempt(attempt: Int) {
        val job = scope.launch { runAttempt(attempt) }
        synchronized(lock) { runJob = job }
    }

    private fun fail(error: VoiceCallError, attempt: Int) {
        val job = synchronized(lock) {
            if (terminal) return
            terminal = true
            _state.value = VoiceCallState.Failed(error, attempt)
            runJob
        }
        job?.cancel()
    }

    private suspend fun runAttempt(attempt: Int) {
        var realtime: CallRealtimeSession? = null
        try {
            synchronized(lock) {
                retryScheduled = false
                // Start racing: When the previous final state has been dropped by end/hangup, this attempt will be abandoned directly.
                if (terminal && _state.value !is VoiceCallState.Failed) return
                terminal = false
            }
            _state.value = VoiceCallState.Connecting
            _turn.value = VoiceCallTurn.Listening
            if (!awaitResumed()) {
                end(EndReason.Background)
                return
            }
            if (audio.isTelephonyBusy()) throw VoiceCallFailure(VoiceCallError.Busy)
            if (!audio.requestCallAudio()) throw VoiceCallFailure(VoiceCallError.AudioFocus)
            audio.onFocusLost = { fail(VoiceCallError.AudioFocus, attempt) }
            realtime = connect(attempt)
            _state.value = VoiceCallState.MicCheck
            startCaptureWithFallback()
            checkMic()
            if (!audio.startPlayback()) throw VoiceCallFailure(VoiceCallError.Playback)
            if (!realtime.setMuted(false)) throw VoiceCallFailure(VoiceCallError.Provider)
            playTone()
            greetOnce(realtime)
            _state.value = VoiceCallState.Active(nowMillis())
            live = realtime
            runActive(realtime)
        } catch (cancelled: CancellationException) {
            throw cancelled // external cancellation is not a failure; the canceller decides the final state
        } catch (failure: VoiceCallFailure) {
            fail(failure.error, attempt)
        } catch (error: VolcRealtimeException) {
            fail(error.kind.toVoiceCallError(), attempt)
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            fail(VoiceCallError.Provider, attempt)
        } finally {
            audio.onFocusLost = null
            live = null
            runCatching { realtime?.close() }
            audio.stopCapture()
            audio.stopPlayback()
            audio.abandonCallAudio()
            _micLevel.value = 0f
            _speakerLevel.value = 0f
        }
    }

    private suspend fun awaitResumed(): Boolean {
        if (foregroundResumed.value) return true
        return withTimeoutOrNull(resumedTimeoutMs) {
            foregroundResumed.first { it }
            true
        } ?: false
    }

    /** VOICE_COMMUNICATION Trigger platform AEC/NS; The rollback chain for initialization failure is placed in the orchestration layer and not in the collection implementation. */
    private fun startCaptureWithFallback() {
        if (audio.startCapture(MediaRecorder.AudioSource.VOICE_COMMUNICATION)) return
        if (audio.startCapture(MediaRecorder.AudioSource.MIC)) return
        throw VoiceCallFailure(VoiceCallError.MicSilent)
    }

    /**
     * Open mic verification: A piece of audio with sound must be received within a time limit and must not be muted by the system.
     * When first switching into call mode, many audio hardware will give a few all-zero blocks first (warming up), so the all-zero blocks are skipped and will only fail when there is no sound in the entire window.
     */
    private suspend fun checkMic() {
        val heard = withTimeoutOrNull(micCheckTimeoutMs) {
            var chunk: ShortArray
            do {
                chunk = audio.captureChunks.receiveCatching().getOrNull()
                    ?: throw VoiceCallFailure(VoiceCallError.MicSilent)
                if (audio.micSilenced.value) throw VoiceCallFailure(VoiceCallError.MicSilent)
            } while (chunk.all { it == 0.toShort() })
            chunk
        } ?: throw VoiceCallFailure(VoiceCallError.MicSilent)
        _micLevel.value = levelOf(heard)
    }

    /** The prompt sound is directly written to the play track, without entering the play queue and regardless of the level. */
    private suspend fun playTone() {
        val tone = VoiceCallTone.connectTonePcm()
        try {
            audio.writePlayback(tone, tone.size)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            throw VoiceCallFailure(VoiceCallError.Playback)
        }
    }

    private fun greetOnce(realtime: CallRealtimeSession) {
        if (greeted || greeting.isBlank()) return
        if (!realtime.sendGreeting(greeting)) throw VoiceCallFailure(VoiceCallError.Provider)
        echoWindow.append(greeting) // the greeting is also content the assistant has spoken, so it goes into the echo window
        greeted = true
    }

    private suspend fun runActive(realtime: CallRealtimeSession) {
        val queue = CallPlaybackQueue()
        try {
            coroutineScope {
                launch { writeLoop(queue) }
                launch { pumpMic(realtime) }
                launch { watchSpeaking() }
                idleMs?.let { limit -> launch { watchIdle(realtime, limit) } }
                // System calls (incoming/outgoing calls) will override our calls: the audio mode is polled during the call, and it will end with "incoming call" when it comes in.
                launch {
                    while (true) {
                        delay(PHONE_CALL_POLL_MS)
                        if (audio.isTelephonyBusy()) {
                            end(EndReason.IncomingCall)
                            return@launch
                        }
                    }
                }
                readEvents(realtime, queue)
            }
        } finally {
            queue.close()
        }
    }

    /** Silently hang up: ask before [IDLE_WARNING_MS], and hang up if there is no movement; reminder duration shorter than one minute will be counted as half. */
    private suspend fun watchIdle(realtime: CallRealtimeSession, limit: Long) {
        val warnAfter = (limit - IDLE_WARNING_MS).coerceAtLeast(limit / 2)
        idleWarned = false
        lastActivityNanos = clockNanos()
        while (true) {
            delay(IDLE_POLL_MS)
            val quietMs = (clockNanos() - lastActivityNanos) / 1_000_000L
            if (quietMs >= limit) {
                end(EndReason.Idle)
                return
            }
            if (quietMs >= warnAfter && !idleWarned) {
                idleWarned = true
                if (idleCue.isNotBlank() && realtime.sendCue(idleCue)) continue
                if (idleLine.isNotBlank() && realtime.sendNotice(idleLine)) echoWindow.append(idleLine)
            }
        }
    }

    private suspend fun readEvents(realtime: CallRealtimeSession, queue: CallPlaybackQueue) {
        val assistantText = StringBuilder()
        fun flushAssistantText(final: Boolean) {
            if (assistantText.isEmpty()) return
            val text = assistantText.toString()
            assistantText.clear()
            echoWindow.append(text)
            onAssistantTranscript(text, final)
        }
        fun listen() {
            _turn.value = VoiceCallTurn.Listening
        }
        realtime.events.collect { event ->
            when (event) {
                is VolcRealtimeEvent.Audio -> {
                    markActivity(fromMax = true)
                    if (queue.offer(event.pcm) == null) throw VoiceCallFailure(VoiceCallError.Playback)
                }
                VolcRealtimeEvent.UserSpeaking, VolcRealtimeEvent.AssistantInterrupted -> {
                    if (event == VolcRealtimeEvent.UserSpeaking) markActivity(fromMax = false)
                    // The user spoke again: The call authorized by the previous sentence ends here.
                    if (event == VolcRealtimeEvent.UserSpeaking) requestGate.onUserTurnStart()
                    queue.invalidate()
                    audio.interruptPlayback()
                    _speakerLevel.value = 0f
                    flushAssistantText(final = false)
                    listen()
                }
                is VolcRealtimeEvent.UserTranscript -> {
                    markActivity(fromMax = false)
                    onUserTranscript(event.text, event.isFinal)
                    if (event.isFinal && event.isCurrentTurn) _turn.value = VoiceCallTurn.Thinking
                    // Register first for the current round final+complete, then the following function_call will be eligible to pass the gate.
                    if (event.isFinal && event.isCompleteFinal && event.isCurrentTurn && !event.hasUnresolvedPriorTurn) {
                        requestGate.onUserTranscript(event.text)
                    }
                }
                is VolcRealtimeEvent.AssistantTranscript -> {
                    markActivity(fromMax = true)
                    val room = MAX_ASSISTANT_TURN_CHARS - assistantText.length
                    if (room > 0) {
                        assistantText.append(event.delta.take(room))
                        onAssistantDraft(assistantText.toString())
                    }
                }
                VolcRealtimeEvent.AssistantTextEnded -> flushAssistantText(final = true)
                VolcRealtimeEvent.UserTranscriptionEmpty, VolcRealtimeEvent.UserTranscriptionFailed -> listen()
                is VolcRealtimeEvent.FunctionCall -> handleFunctionCall(realtime, event)
                is VolcRealtimeEvent.Failed -> throw event.error
                VolcRealtimeEvent.Closed -> throw VolcRealtimeException(VolcRealtimeException.Kind.NETWORK)
                else -> Unit
            }
        }
        throw VolcRealtimeException(VolcRealtimeException.Kind.NETWORK)
    }

    /**
     * The front-end tool with the original words (words) passes through the safety gate first, and the released original words are checked and fall into the current round of transcription, and are handed over as whole sentences;
     * Those without original words will still be handed over and will be rejected by the front-end executor (all four tools must have original words).
     */
    private fun handleFunctionCall(realtime: CallRealtimeSession, event: VolcRealtimeEvent.FunctionCall) {
        if (event.name !in VolcRealtimeProtocol.deskToolNames) return
        val words = event.arguments["words"] ?: return onDeskCall(event.callId, event.name, event.arguments)
        val utterance = (words as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
        when (val decision = requestGate.offer(event.callId, utterance)) {
            is VoiceCallDecision.Accept ->
                onDeskCall(event.callId, event.name, JsonObject(event.arguments + ("words" to JsonPrimitive(decision.text))))
            VoiceCallDecision.Reject -> realtime.sendToolResult(event.callId, buildJsonObject {
                put("status", "rejected")
                put("reason", "words_not_verified")
                put("next", "Do not act on this. Only if the user says it again as a new utterance, call the tool once more with their words; the retry must use the new call_id.")
            })
        }
    }

    private suspend fun pumpMic(realtime: CallRealtimeSession) {
        val frameBytes = realtime.inputChunkBytes
        val pacer = CallInputPacer(frameBytes, realtime.inputSampleRate, nowNanos = clockNanos)
        val frame = ByteArray(frameBytes)
        var position = 0
        while (true) {
            val chunk = audio.captureChunks.receiveCatching().getOrNull()
                ?: throw VoiceCallFailure(VoiceCallError.MicSilent)
            val muted = _muted.value
            _micLevel.value = if (muted) 0f else levelOf(chunk)
            var index = 0
            while (index < chunk.size) {
                val count = minOf(chunk.size - index, (frameBytes - position) / 2)
                for (k in 0 until count) {
                    val sample = if (muted) 0 else chunk[index + k].toInt()
                    frame[position + 2 * k] = (sample and 0xFF).toByte()
                    frame[position + 2 * k + 1] = (sample shr 8 and 0xFF).toByte()
                }
                position += count * 2
                index += count
                if (position == frameBytes) {
                    if (!pacer.send { realtime.sendPcm16(frame) }) {
                        throw VolcRealtimeException(VolcRealtimeException.Kind.NETWORK)
                    }
                    position = 0
                }
            }
        }
    }

    /** barge-in After the generation is invalidated, the late old generation blocks are blocked by isCurrent before being written, which will never be heard. */
    private suspend fun writeLoop(queue: CallPlaybackQueue) {
        val pcm = ByteArray(CallPlaybackQueue.WRITE_BYTES)
        while (true) {
            val block = queue.take(pcm) ?: break
            try {
                if (queue.isCurrent(block)) {
                    audio.writePlayback(pcm, block.byteCount)
                    _speakerLevel.value = levelOf(pcm, block.byteCount)
                    lastSpokeNanos = clockNanos()
                    markActivity(fromMax = true)
                    _turn.value = VoiceCallTurn.Speaking
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                throw VoiceCallFailure(VoiceCallError.Playback)
            } finally {
                queue.release(block)
            }
        }
    }

    /** Stop playing [SPEAKING_IDLE_MS] There is no new audio yet, so just treat it as the end of the round and listen again. */
    private suspend fun watchSpeaking() {
        while (true) {
            delay(TURN_POLL_MS)
            if (_turn.value == VoiceCallTurn.Speaking && clockNanos() - lastSpokeNanos >= SPEAKING_IDLE_MS * 1_000_000L) {
                _turn.value = VoiceCallTurn.Listening
                _speakerLevel.value = 0f
            }
        }
    }

    private fun levelOf(chunk: ShortArray): Float {
        if (chunk.isEmpty()) return 0f
        var sum = 0.0
        for (sample in chunk) sum += sample.toDouble() * sample
        return (sqrt(sum / chunk.size) / LEVEL_FULL_SCALE).coerceIn(0.0, 1.0).toFloat()
    }

    private fun levelOf(pcm: ByteArray, byteCount: Int): Float {
        val samples = byteCount / 2
        if (samples <= 0) return 0f
        var sum = 0.0
        for (i in 0 until samples) {
            val sample = ((pcm[2 * i].toInt() and 0xFF) or (pcm[2 * i + 1].toInt() shl 8)).toShort()
            sum += sample.toDouble() * sample
        }
        return (sqrt(sum / samples) / LEVEL_FULL_SCALE).coerceIn(0.0, 1.0).toFloat()
    }

    private fun endedFor(reason: EndReason) = VoiceCallState.Ended(
        reason,
        idleMinutes = if (reason == EndReason.Idle) idleMs?.let { ((it + 30_000L) / 60_000L).toInt().coerceAtLeast(1) } ?: 0 else 0,
    )

    private class VoiceCallFailure(val error: VoiceCallError) : Exception()

    companion object {
        /** By default, it hangs up after 5 minutes of silence. */
        const val DEFAULT_IDLE_MS = 5 * 60_000L
        /** Before hanging up, ask if you are still there. */
        const val IDLE_WARNING_MS = 30_000L
        const val IDLE_POLL_MS = 1_000L
        const val RESUMED_TIMEOUT_MS = 3_000L
        const val MIC_CHECK_TIMEOUT_MS = 3_000L
        /** Check the system audio mode interval during a call: Incoming/outgoing calls will end as soon as possible when they steal the call audio. */
        const val PHONE_CALL_POLL_MS = 1_000L
        /** How long the playback stops is considered to be the end of the round. */
        const val SPEAKING_IDLE_MS = 700L
        const val TURN_POLL_MS = 100L
        private const val MAX_ASSISTANT_TURN_CHARS = 1_024
        private const val LEVEL_FULL_SCALE = 8_000.0
    }
}

private fun VolcRealtimeException.Kind.toVoiceCallError(): VoiceCallError = when (this) {
    VolcRealtimeException.Kind.AUTH -> VoiceCallError.Auth
    VolcRealtimeException.Kind.TIMEOUT -> VoiceCallError.ConnectTimeout
    VolcRealtimeException.Kind.RATE_LIMITED -> VoiceCallError.RateLimited
    VolcRealtimeException.Kind.NETWORK -> VoiceCallError.Disconnected
    VolcRealtimeException.Kind.PROTOCOL,
    VolcRealtimeException.Kind.PROVIDER,
    VolcRealtimeException.Kind.BACKPRESSURE,
    -> VoiceCallError.Provider
}
