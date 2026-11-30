package com.hmx.assistant.core.cap.transcribe

import com.hmx.assistant.core.capability.Capability
import com.hmx.assistant.core.capability.CapabilityKey
import com.hmx.assistant.core.capability.CapabilityStatus
import com.hmx.assistant.core.capability.PromptEnv
import com.hmx.assistant.core.prompt.Prompts
import com.hmx.assistant.core.tool.AgentTool
import com.hmx.assistant.core.tool.ToolContext

/** Transcription capabilities: Convert audio files in the workspace to text; dynamic ports are filtered by directory and execution by current selection. */
const val TRANSCRIBE = "transcribe"

internal class TranscribeCapability(
    private val fixedPort: TranscribePort? = null,
    private val portProvider: (() -> TranscribePort?)? = null,
) : Capability {
    override val id = TRANSCRIBE
    override val folds = true
    override val dynamicAvailability: Boolean get() = portProvider != null

    val port: TranscribePort? get() = if (portProvider != null) portProvider.invoke() else fixedPort

    override fun status(): CapabilityStatus =
        if (port != null) CapabilityStatus.Available else CapabilityStatus.Unavailable("no transcription model")

    override fun tools(): List<AgentTool> = TranscribeGroup.tools

    override fun sections(env: PromptEnv): List<String> =
        if (env.isOpen(id) && tools().any { it.name in env.offered }) listOf(env.gate(Prompts.capability(TRANSCRIBE))) else emptyList()

    override fun onTaskStart(ctx: ToolContext) {
        ctx[KEY] = this
    }

    companion object {
        val KEY = CapabilityKey<TranscribeCapability>(TRANSCRIBE)
    }
}
