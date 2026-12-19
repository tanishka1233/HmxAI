package com.hmx.assistant.chat

import com.hmx.assistant.core.agent.AssistantMode
import com.hmx.assistant.settings.ModelChoice

/**
 * A conversation's own running settings are stored in `<id>.settings.json` in the conversation directory.
 * [main] to null means following the global main model; the dialogue settings only affect the next task.
 * [mode] and [agentId] belong to this conversation only; a running task keeps the values frozen when it started.
 * [agentId] null means MAX Assistant chooses automatically (no explicit specialist selection).
 */
data class ConversationSettings(
    val main: ModelChoice? = null,
    val mode: AssistantMode = AssistantMode.Chat,
    val agentId: String? = null,
)
