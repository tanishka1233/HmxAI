package com.hmx.assistant.voice.model

import com.hmx.assistant.core.agent.FailoverPolicy
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.settings.movedFallbacks
import kotlinx.coroutines.CancellationException

/**
 * How to change the voice backup chain ([VoiceSelections.sttFallbacks] / [VoiceSelections.ttsFallbacks]). pure function,
 * [VoiceCatalogStore] and the interface are counted according to it; the rules are the same as the backup chain of the dialogue model ([com.hmx.assistant.settings.setFallback]).
 */
object VoiceFallbacks {
    /** A chain can have up to several backups. The voice is spoken while waiting. If the chain is too long, it will take a long time at worst. */
    const val MAX = 3

    /**
     * Only the entire uploaded and recognized model will be collected: after letting go, hand over the entire recording for transcription. If it fails, the same recording can be handed over to the next one.
     * The flow recognition (and system recognition) of speaking and speaking is connected to the service during the speaking process. It cannot be changed in the middle, and it is not the link head if it is not entered into the chain.
     */
    val UTTERANCE_STT_PROTOCOLS: Set<SttProtocol> = setOf(
        SttProtocol.AudioTranscriptions,
        SttProtocol.ChatInputAudio,
        SttProtocol.GeminiInline,
        SttProtocol.ElevenLabsUpload,
        SttProtocol.DeepgramUpload,
        SttProtocol.AzureShortAudio,
        SttProtocol.TencentSentence,
        SttProtocol.XfyunDictation,
        // The native voice package is also transcribed in its entirety after being released: it can be used as a link head or as a backup for cloud models.
        SttProtocol.OnDevice,
    )

    /** Can [model] enter the backup chain of [capability] (also can this chain hang behind it). There is no fallback chain for live calls. */
    fun eligible(model: VoiceModel, capability: VoiceCapability): Boolean = when (capability) {
        VoiceCapability.STT -> model.stt?.protocol in UTTERANCE_STT_PROTOCOLS
        VoiceCapability.TTS -> model.tts != null
        VoiceCapability.REALTIME -> false
    }

    /**
     * Changing the [slot] bit: [ref] to null is to remove this bit (the following bits are added to the front); the bits already in the chain are moved to the target bit (no repeated occupancy);
     * The new one is replaced when the target position is occupied, and is connected to the end when the chain is not full. Returns null when out of bounds or when the chain is full.
     */
    fun set(chain: List<VoiceModelRef>, slot: Int, ref: VoiceModelRef?): List<VoiceModelRef>? {
        if (slot < 0 || slot >= MAX) return null
        return when {
            ref == null -> if (slot in chain.indices) chain.toMutableList().apply { removeAt(slot) } else chain
            ref in chain -> {
                val rest = chain.filter { it != ref }
                rest.toMutableList().apply { add(minOf(slot, rest.size), ref) }
            }
            slot in chain.indices -> chain.toMutableList().apply { this[slot] = ref }
            chain.size < MAX -> chain + ref
            else -> null
        }
    }

    /** The [from] position is moved to the [to] position; the same algorithm as the dialogue backup chain. Out of bounds is null. */
    fun moved(chain: List<VoiceModelRef>, from: Int, to: Int): List<VoiceModelRef>? = movedFallbacks(chain, from, to)

    /**
     * Clean it up before saving: remove duplicates, remove the link header [primary] If you are not capable, [usable] say it is no longer in the directory or cannot enter the link, cut it to [MAX].
     */
    fun normalized(
        chain: List<VoiceModelRef>,
        primary: VoiceModelRef?,
        capability: VoiceCapability,
        usable: (VoiceModelRef) -> Boolean,
    ): List<VoiceModelRef> = chain
        .asSequence()
        .distinct()
        .filter { it.capability == capability && it != primary && usable(it) }
        .take(MAX)
        .toList()
}

/**
 * After the voice step fails, should you change to the next one in the chain? This is the only place to judge. Error returned by the service provider ([ModelError], may be wrapped by the voice layer)
 * Give the same judgment to the dialogue model chain [FailoverPolicy.canFailover] (current limit, 5xx, network, authentication, quota, model is not... change;
 * The content is rejected, the request is incorrect, and the reply cannot be parsed and will not be changed). In the voice category: timeout, network, current limiting, authentication, this model is not configured properly.
 * (Missing credentials, missing address), the engine on the device is not there, it is all a matter of this model/account, change it; if the cancellation or reply cannot be parsed, do not change it.
 */
object VoiceFailover {
    fun canTryNext(error: Throwable): Boolean {
        if (error is CancellationException || error is VoiceModelError.Cancelled) return false
        val modelError = generateSequence(error) { it.cause }.take(8).firstOrNull { it is ModelError }
        if (modelError != null) return FailoverPolicy.canFailover(modelError)
        return when (VoiceModelError.from(error).category) {
            VoiceErrorCategory.TIMEOUT,
            VoiceErrorCategory.NETWORK,
            VoiceErrorCategory.RATE_LIMITED,
            VoiceErrorCategory.AUTH_FAILED,
            VoiceErrorCategory.MISSING_CREDENTIALS,
            VoiceErrorCategory.INCOMPLETE_CONFIG,
            VoiceErrorCategory.SYSTEM_UNAVAILABLE -> true
            VoiceErrorCategory.UNSUPPORTED,
            VoiceErrorCategory.PROTOCOL_ERROR,
            VoiceErrorCategory.CANCELLED -> false
        }
    }

    /**
     * Try in the order of [candidates]: first [resolve](reads the account; backups that are not configured are skipped directly, while an unconfigured chain head throws as usual), then [attempt].
     * If it fails [canTryNext], please change, and [mayContinue] is still allowed (for example, the streaming reading has not handed over the voice) before trying the next one;
     * It will not throw the error of the last request actually sent, and the configuration error will be thrown if it has not been sent.
     */
    suspend fun <C, M, T> run(
        candidates: List<C>,
        resolve: (C) -> M,
        mayContinue: () -> Boolean = { true },
        attempt: suspend (model: M, index: Int) -> T,
    ): T {
        require(candidates.isNotEmpty())
        var lastAttemptError: Throwable? = null
        var lastConfigError: Throwable? = null
        for ((index, candidate) in candidates.withIndex()) {
            val model = try {
                resolve(candidate)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (index == 0) throw e
                lastConfigError = e
                continue
            }
            try {
                return attempt(model, index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastAttemptError = e
                if (!canTryNext(e) || !mayContinue()) throw e
            }
        }
        throw lastAttemptError ?: lastConfigError!!
    }
}
