package com.hmx.assistant.chat

import com.hmx.assistant.settings.ModelChoice

/**
 * A conversation's own running settings are stored in `<id>.settings.json` in the conversation directory.
 * [main] to null means following the global main model; the dialogue settings only affect the next task.
 */
data class ConversationSettings(
    val main: ModelChoice? = null,
)
