package com.hmx.assistant.voicecall

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioTrack
import com.hmx.assistant.calls.VolcRealtimeClient
import com.hmx.assistant.voice.PcmRecorder
import com.hmx.assistant.voice.pcm16MinBuffer
import com.hmx.assistant.voice.pcm16Track
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * All abstractions for call audio equipment: capture, playback, audio focus, and call modes.
 * The orchestration layer only relies on this interface. The test is written by fake, and the production implementation is [AndroidVoiceCallAudio].
 */
interface VoiceCallAudio {
    /** Set true when the system mutes the microphone (occupied by other components, etc.). */
    val micSilenced: StateFlow<Boolean>

    /** Acquisition block stream: 16kHz mono PCM16, about 20ms block; channel closed when acquisition stops or error occurs. */
    val captureChunks: ReceiveChannel<ShortArray>

    /** Callback (any thread) when the audio focus is grabbed; the orchestration layer ends the call accordingly. */
    var onFocusLost: (() -> Unit)?

    /** Voice calls are not allowed to start when the phone function is busy (on a call or ringing). */
    fun isTelephonyBusy(): Boolean

    /** Enter call audio mode and apply for audio focus; failure returns false. */
    fun requestCallAudio(): Boolean

    /** Gives up audio focus and resumes normal audio mode; can be called repeatedly. */
    fun abandonCallAudio()

    /**
     * Start collecting with the specified audio source ([android.media.MediaRecorder.AudioSource]); initialization failure returns false,
     * Whether to change the sound source and try again is decided by the arrangement layer (the rollback chain is not placed here).
     */
    fun startCapture(inputSource: Int): Boolean

    /** Stops acquisition and releases the microphone; can be called repeatedly. */
    fun stopCapture()

    /** Create and start the 24kHz mono PCM16 playback track; return false on failure. */
    fun startPlayback(): Boolean

    /** Block writes a whole block of 24kHz mono PCM16; throws [IOException] when the track dies. */
    suspend fun writePlayback(pcm: ByteArray, byteCount: Int)

    /** barge-in:pause/flush/play, immediately discard the old audio already in the hardware buffer. */
    fun interruptPlayback()

    /** Stops and releases the track; can be recalled repeatedly. */
    fun stopPlayback()
}

/** Production implementation: direct encapsulation of AudioRecord (via [PcmRecorder]), AudioTrack and AudioManager without any strategy. */
@SuppressLint("MissingPermission") // RECORD_AUDIO is requested by the call panel before starting the session
class AndroidVoiceCallAudio(context: Context) : VoiceCallAudio {
    private val manager = context.applicationContext.getSystemService(AudioManager::class.java)
    private val _micSilenced = MutableStateFlow(false)
    override val micSilenced: StateFlow<Boolean> = _micSilenced
    private val noCapture = Channel<ShortArray>(Channel.RENDEZVOUS).also { it.close() }
    override val captureChunks: ReceiveChannel<ShortArray>
        get() = recorder?.chunks ?: noCapture
    @Volatile override var onFocusLost: (() -> Unit)? = null

    private var recorder: PcmRecorder? = null
    private var track: AudioTrack? = null
    private var focusRequest: AudioFocusRequest? = null
    private val silencedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var silencedJob: Job? = null

    override fun isTelephonyBusy(): Boolean {
        val mode = manager.mode
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_RINGTONE
    }

    override fun requestCallAudio(): Boolean {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { change ->
                if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                    onFocusLost?.invoke()
                }
            }
            .build()
        if (manager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        focusRequest = request
        manager.mode = AudioManager.MODE_IN_COMMUNICATION
        return true
    }

    override fun abandonCallAudio() {
        focusRequest?.let { manager.abandonAudioFocusRequest(it) }
        focusRequest = null
        manager.mode = AudioManager.MODE_NORMAL
    }

    override fun startCapture(inputSource: Int): Boolean {
        val next = PcmRecorder(streaming = true, unbounded = true, inputSource = inputSource, chunkMs = 20)
        if (!next.start()) return false
        recorder = next
        _micSilenced.value = false
        silencedJob = silencedScope.launch { next.silenced.collect { _micSilenced.value = it } }
        return true
    }

    override fun stopCapture() {
        silencedJob?.cancel()
        silencedJob = null
        recorder?.cancel()
        recorder = null
        _micSilenced.value = false
    }

    override fun startPlayback(): Boolean {
        val minBuffer = pcm16MinBuffer(VolcRealtimeClient.OUTPUT_SAMPLE_RATE)
        if (minBuffer <= 0) return false
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        // Builder Replace IllegalArgumentException in the constructor with UnsupportedOperationException; both are treated as "cannot get up"
        val next = try {
            pcm16Track(attributes, VolcRealtimeClient.OUTPUT_SAMPLE_RATE, maxOf(minBuffer, WRITE_BUFFER_BYTES))
        } catch (_: IllegalArgumentException) {
            return false
        } catch (_: UnsupportedOperationException) {
            return false
        }
        if (next.state != AudioTrack.STATE_INITIALIZED) {
            next.release()
            return false
        }
        return try {
            next.play()
            track = next
            true
        } catch (_: IllegalStateException) {
            next.release()
            false
        }
    }

    override suspend fun writePlayback(pcm: ByteArray, byteCount: Int) {
        val output = track ?: throw IOException("Voice call playback is not started")
        var written = 0
        while (written < byteCount) {
            currentCoroutineContext().ensureActive()
            when (val n = output.write(pcm, written, byteCount - written, AudioTrack.WRITE_NON_BLOCKING)) {
                0 -> delay(2)
                in 1..Int.MAX_VALUE -> written += n
                else -> throw IOException("Voice call playback write failed ($n)")
            }
        }
    }

    override fun interruptPlayback() {
        val output = track ?: return
        try {
            output.pause()
        } catch (_: IllegalStateException) {
            return
        }
        output.flush()
        try {
            output.play()
        } catch (_: IllegalStateException) {
            // The next time writePlayback will fail with a track status error, classified as a playback error by the arrangement layer
        }
    }

    override fun stopPlayback() {
        track?.let { output ->
            try {
                output.pause()
                output.flush()
            } catch (_: IllegalStateException) {
            }
            output.release()
        }
        track = null
    }

    private companion object {
        const val WRITE_BUFFER_BYTES = VolcRealtimeClient.OUTPUT_SAMPLE_RATE * 2 / 25 // 40ms
    }
}
