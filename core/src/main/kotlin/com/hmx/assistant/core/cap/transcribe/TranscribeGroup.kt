package com.hmx.assistant.core.cap.transcribe

import com.hmx.assistant.core.tool.AgentTool

internal object TranscribeGroup {
    val tools: List<AgentTool> = listOf(AudioTranscribe)
}
