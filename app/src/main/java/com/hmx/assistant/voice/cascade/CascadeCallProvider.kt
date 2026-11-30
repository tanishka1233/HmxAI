package com.hmx.assistant.voice.cascade

import com.hmx.assistant.calls.CallRealtimeProvider
import com.hmx.assistant.calls.CallRealtimeSession
import com.hmx.assistant.calls.CallVoiceProfile
import com.hmx.assistant.calls.VolcRealtimeCredentials
import com.hmx.assistant.calls.VolcRealtimeProtocol
import com.hmx.assistant.core.frontdesk.DeskBackground
import com.hmx.assistant.core.frontdesk.LlmBrain
import com.hmx.assistant.core.model.usage.ConversationMeter
import com.hmx.assistant.voice.model.VoiceModelError
import kotlinx.serialization.json.JsonObject

/**
 * A standard call behind the realtime provider seam. The phone call's prompt becomes the thinking model's
 * instructions, and its keypad and ask-the-owner tools are offered as functions; credentials come from the voice models themselves.
 */
class CascadeCallProvider(
    private val engine: CascadeEngine,
    private val use: CallUse,
    private val language: String? = null,
    /** The trailing annotation of the phone front desk (the status of the task to which this call belongs) is taken once before each model adjustment; when there is no task to which it belongs, it is null. */
    private val background: DeskBackground? = null,
    private val meter: ConversationMeter? = null,
) : CallRealtimeProvider {
    override fun validate(profile: CallVoiceProfile, systemPrompt: String, enablePhoneDtmf: Boolean) {
        engine.blocker(use)?.let { throw VoiceModelError.IncompleteConfig("Standard call is not ready: $it") }
    }

    override suspend fun connect(
        profile: CallVoiceProfile,
        credentials: VolcRealtimeCredentials,
        systemPrompt: String,
        enablePhoneDtmf: Boolean,
        languageTag: String?,
    ): CallRealtimeSession {
        // Operator phone: dial key + telephone front desk (only the owner)
        val tools = if (enablePhoneDtmf) VolcRealtimeProtocol.phoneCallTools(languageTag).map { LlmBrain.toolSpec(it as JsonObject) } else emptyList()
        return engine.open(use, systemPrompt, tools, language, background = background, meter = meter)
    }
}
