package com.hmx.assistant.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import com.hmx.assistant.core.model.StreamingTtsModel
import com.hmx.assistant.core.model.TtsAudioPart
import com.hmx.assistant.core.model.TtsModel
import com.hmx.assistant.core.model.TtsRequest
import com.hmx.assistant.core.model.TtsResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.File

/** MAX The current reading status. */
sealed interface VoicePlayback {
    data object Idle : VoicePlayback
    data object Loading : VoicePlayback
    data object Playing : VoicePlayback
    data class Error(val message: String) : VoicePlayback
}

/**
 * Read aloud by the machine. After the streaming PCM data arrives, it is sent to AudioTrack, and the synthesized audio write cache file is handed over to MediaPlayer.
 * Only one broadcast is played at the same time, and the new one replaces the old one: one generation is received each time the broadcast is started, and the callbacks of prepare on the road and the callbacks on the old player will not be implemented.
 * Apply for system audio focus (voice content, short-term exclusive), pause/lower when making a call or other App, and release when playback ends, an error occurs, or is stopped.
 */
class VoicePlayer(private val context: Context) {
    private val _state = MutableStateFlow<VoicePlayback>(VoicePlayback.Idle)
    val state: StateFlow<VoicePlayback> = _state.asStateFlow()

    private var player: MediaPlayer? = null
    private var pcmTrack: PcmAudioTrack? = null
    private var pendingPlayback: Job? = null
    private var file: File? = null
    private var focus: AudioFocusRequest? = null
    private val tickets = PlaybackTickets()
    private val audioManager by lazy { context.getSystemService(AudioManager::class.java) }
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    /** Play a piece of synthesized audio; the format ranges from [mime] to guess the extension, and MediaPlayer to decode according to the file content. */
    suspend fun play(bytes: ByteArray, mime: String) = loadAndPlay { ticket ->
        prepareFile(ticket, bytes, mime)
    }

    /** Play a piece of synthesized audio and wait until the playback is completed or an error occurs; suitable for audition tests where you need to know whether the sound is real and support stopping at any time. */
    suspend fun playAndAwait(bytes: ByteArray, mime: String, onStarted: () -> Unit = {}) = loadAndPlay { ticket ->
        val completion = CompletableDeferred<VoicePlayback>()
        prepareFile(ticket, bytes, mime, onStarted, completion)
        val result = completion.await()
        if (result is VoicePlayback.Error) error(result.message)
        if (tickets.owns(ticket)) _state.value = VoicePlayback.Idle
    }

    /** Composite and playback when the service supports it, other services or speech rates continue to use the full audio response. */
    suspend fun play(
        model: TtsModel,
        request: TtsRequest,
        streaming: Boolean,
        onStarted: () -> Unit = {},
    ) = playRequests(model, listOf(request), streaming, onStarted)

    /** Read the paragraphs of the same answer in order. */
    internal suspend fun playRequests(
        model: TtsModel,
        requests: List<TtsRequest>,
        streaming: Boolean,
        onStarted: () -> Unit = {},
    ) = loadAndPlay { ticket ->
        val fallback = if (streaming && model is StreamingTtsModel) {
            val response = playStreams(ticket, model, requests, onStarted)
            drainPcm(if (response == null) VoicePlayback.Idle else VoicePlayback.Loading)
            response ?: return@loadAndPlay
        } else {
            null
        }
        // After rewinding, it is synthesized segment by segment, and then the segment is removed after the current file is finished playing.
        for (index in (fallback?.index ?: 0)..requests.lastIndex) {
            val audio = if (fallback?.index == index) fallback.response else model.synthesize(requests[index])
            _state.value = VoicePlayback.Loading
            val completion = if (index < requests.lastIndex) CompletableDeferred<VoicePlayback>() else null
            prepareFile(ticket, audio.bytes, audio.mime, { if (index == 0) onStarted() }, completion)
            val result = completion?.await()
            if (result is VoicePlayback.Error) error(result.message)
        }
    }

    private suspend fun loadAndPlay(block: suspend (Long) -> Unit) = withContext(Dispatchers.Main.immediate) {
        stop()
        // Lead the generation first and then suspend: If a new request comes during synthesis/writing of files, this generation will be invalidated, and subsequent callbacks will not be implemented.
        val ticket = tickets.begin()
        val job = currentCoroutineContext().job
        pendingPlayback = job
        _state.value = VoicePlayback.Loading
        try {
            block(ticket)
        } catch (e: CancellationException) {
            if (pendingPlayback === job) release(VoicePlayback.Idle)
            throw e
        } catch (e: Exception) {
            if (pendingPlayback === job) release(VoicePlayback.Error(e.message ?: "cannot play audio"))
            throw e
        } finally {
            if (pendingPlayback === job) pendingPlayback = null
        }
    }

    private sealed interface StreamEvent {
        data class Pcm(val index: Int, val part: TtsAudioPart.Pcm) : StreamEvent
        data class Fallback(val index: Int, val response: TtsResponse) : StreamEvent
        data class Failed(val error: Exception) : StreamEvent
    }

    private suspend fun playStreams(
        ticket: Long,
        model: StreamingTtsModel,
        requests: List<TtsRequest>,
        onStarted: () -> Unit,
    ): StreamEvent.Fallback? {
        var playingIndex = -1
        var fallback: StreamEvent.Fallback? = null
        streamRequests(model, requests).collect { event ->
            when (event) {
                is StreamEvent.Pcm -> {
                    val part = event.part
                    val current = pcmTrack
                    if (event.index != playingIndex && current != null) {
                        if (current.sampleRate == part.sampleRate && current.channels == part.channels) {
                            current.writeSilence(SEGMENT_PAUSE_MS)
                        } else {
                            drainPcm(VoicePlayback.Loading)
                        }
                    }
                    playPcmChunk(ticket, part) { if (event.index == 0) onStarted() }
                    playingIndex = event.index
                }
                is StreamEvent.Fallback -> fallback = event
                is StreamEvent.Failed -> {
                    pcmTrack?.drain()
                    throw event.error
                }
            }
        }
        return fallback
    }

    private fun streamRequests(model: StreamingTtsModel, requests: List<TtsRequest>): Flow<StreamEvent> =
        flow<StreamEvent> {
            for ((index, request) in requests.withIndex()) {
                var complete: TtsResponse? = null
                var receivedPcm = false
                model.streamAudio(request).collect { part ->
                    check(complete == null) { "unexpected audio after a complete response" }
                    when (part) {
                        is TtsAudioPart.Pcm -> {
                            emit(StreamEvent.Pcm(index, part))
                            receivedPcm = true
                        }
                        is TtsAudioPart.Complete -> {
                            check(!receivedPcm) { "unexpected complete audio after PCM" }
                            complete = part.response
                        }
                    }
                }
                val response = complete
                check(receivedPcm || response != null) { "empty audio stream" }
                if (response != null) {
                    emit(StreamEvent.Fallback(index, response))
                    return@flow
                }
            }
        }.catch { error ->
            // After broadcasting the PCM that has been received, the subsequent synthesis failure will be reported.
            if (error is CancellationException || error !is Exception) throw error
            emit(StreamEvent.Failed(error))
        }.buffer(PCM_LOOKAHEAD_CHUNKS)

    private suspend fun drainPcm(nextState: VoicePlayback = VoicePlayback.Idle) {
        val audio = pcmTrack ?: return
        audio.drain()
        // Only PCM resources are collected: the streaming session may still be continuing (format changes/reverting to the entire segment), and the generation cannot be invalidated
        pcmTrack = null
        runCatching { audio.close() }
        focus?.let { runCatching { audioManager.abandonAudioFocusRequest(it) } }
        focus = null
        _state.value = nextState
    }

    private suspend fun playPcmChunk(ticket: Long, chunk: TtsAudioPart.Pcm, onStarted: () -> Unit) {
        val first = pcmTrack == null
        val audio = pcmTrack ?: PcmAudioTrack(attributes, chunk.sampleRate, chunk.channels).also { track ->
            pcmTrack = track
            check(requestFocus { change ->
                // After the generation is invalidated or a new track is changed, the focus callbacks on the old track will be ignored.
                if (pcmTrack === track && tickets.owns(ticket)) {
                    when (change) {
                        AudioManager.AUDIOFOCUS_LOSS -> stop()
                        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> track.pause()
                        AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> track.setVolume(0.2f)
                        AudioManager.AUDIOFOCUS_GAIN -> {
                            track.setVolume(1f)
                            track.resume()
                        }
                    }
                }
            }) { "audio focus is not available" }
            track.resume()
        }
        check(audio.sampleRate == chunk.sampleRate && audio.channels == chunk.channels) { "PCM format changed during playback" }
        audio.write(chunk.bytes)
        if (first) {
            _state.value = VoicePlayback.Playing
            onStarted()
        }
    }

    private suspend fun prepareFile(
        ticket: Long,
        bytes: ByteArray,
        mime: String,
        onStarted: () -> Unit = {},
        completion: CompletableDeferred<VoicePlayback>? = null,
    ) {
        fun finishSegment(result: VoicePlayback) {
            release(if (completion != null && result == VoicePlayback.Idle) VoicePlayback.Loading else result)
            completion?.complete(result)
        }

        val dir = File(context.cacheDir, "voice")
        val f = File(dir, "tts-${System.nanoTime()}.${extensionOf(mime)}")
        try {
            withContext(Dispatchers.IO) {
                dir.mkdirs()
                f.writeBytes(bytes)
            }
            // A new request came during file writing: this generation is invalid, the player is not built, and the status is not touched (the file is cleared by finally)
            if (!tickets.owns(ticket)) return
            file = f
            val mp = MediaPlayer()
            // When an exception is thrown when setting the data source, mp has not been handed over to player. If it is not released here, the native player will be missed.
            try {
                mp.apply {
                    setAudioAttributes(attributes)
                    setDataSource(f.absolutePath)
                    setOnPreparedListener { prepared ->
                        if (!tickets.owns(ticket) || player !== prepared) return@setOnPreparedListener
                        if (requestFocus(ticket, prepared)) {
                            _state.value = VoicePlayback.Playing
                            onStarted()
                            prepared.start()
                        } else {
                            finishSegment(VoicePlayback.Error("audio focus is not available"))
                        }
                    }
                    setOnCompletionListener { if (tickets.owns(ticket) && player === it) finishSegment(VoicePlayback.Idle) }
                    setOnErrorListener { failed, what, extra ->
                        if (tickets.owns(ticket) && player === failed) finishSegment(VoicePlayback.Error("player error $what/$extra"))
                        true
                    }
                }
            } catch (e: Throwable) {
                mp.release()
                throw e
            }
            player = mp
            mp.prepareAsync()
        } catch (e: CancellationException) {
            if (tickets.owns(ticket)) release(VoicePlayback.Idle)
            throw e
        } catch (e: Exception) {
            // Old requests whose generations have been invalidated will be silently ended when an error occurs, and the status of new requests will not be overwritten.
            if (tickets.owns(ticket)) finishSegment(VoicePlayback.Error(e.message ?: "cannot play audio"))
        } finally {
            // Temporary files that have not been implemented (replaced by new requests, canceled midway) are not left on the disk.
            if (file !== f) f.delete()
        }
    }

    /** Stop and release. */
    fun stop() = finish(VoicePlayback.Idle)

    fun fail(message: String) = finish(VoicePlayback.Error(message))

    private fun requestFocus(ticket: Long, mp: MediaPlayer): Boolean {
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { change ->
                // When the focus callback is hung on the old player, the generation and instance are not consistent and are ignored directly.
                if (!tickets.owns(ticket) || player !== mp) return@setOnAudioFocusChangeListener
                when (change) {
                    AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (mp.isPlaying) mp.pause()
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> mp.setVolume(0.2f, 0.2f)
                    AudioManager.AUDIOFOCUS_GAIN -> {
                        mp.setVolume(1f, 1f)
                        if (!mp.isPlaying) runCatching { mp.start() }
                    }
                }
            }
            .build()
        focus = req
        return audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun requestFocus(onFocusChange: (Int) -> Unit): Boolean {
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener { onFocusChange(it) }
            .build()
        focus = req
        return audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun finish(state: VoicePlayback) {
        val job = pendingPlayback
        pendingPlayback = null
        job?.cancel()
        release(state)
    }

    private fun release(state: VoicePlayback) {
        // Invalidate the current generation: prepare Callbacks on the road and callbacks on the old player will be discarded thereafter.
        tickets.invalidate()
        val oldPlayer = player
        player = null
        runCatching { oldPlayer?.release() }
        runCatching { pcmTrack?.close() }
        pcmTrack = null
        focus?.let { runCatching { audioManager.abandonAudioFocusRequest(it) } }
        focus = null
        file?.delete()
        file = null
        _state.value = state
    }

    private fun extensionOf(mime: String): String = when (mime.substringAfter('/', "").lowercase()) {
        "mpeg", "mp3" -> "mp3"
        "ogg", "opus" -> "ogg"
        "aac" -> "aac"
        "flac" -> "flac"
        "wav", "x-wav" -> "wav"
        else -> "wav"
    }

    private companion object {
        // Maximum of 8 KiB per block, 44.1 kHz mono for approximately 2.2 seconds of read-ahead.
        const val PCM_LOOKAHEAD_CHUNKS = 24
        const val SEGMENT_PAUSE_MS = 90
    }
}
