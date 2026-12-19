package com.hmx.assistant.task

import com.hmx.assistant.core.agent.AssistantMode
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.core.model.ModelSession
import com.hmx.assistant.settings.ModelChoice
import com.hmx.assistant.settings.Provider
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.effectiveRoles
import com.hmx.assistant.settings.lightFallbackChain
import com.hmx.assistant.settings.mainFallbackChain
import com.hmx.assistant.settings.mainProviderId
import com.hmx.assistant.settings.modelFor
import com.hmx.assistant.settings.untestedMainProvider
import com.hmx.assistant.settings.usableMainChoice
import com.hmx.assistant.settings.visionFallbackChain

/** Immutable model routing for a task; changing settings or dialog overrides after the task starts will not change this instance. */
data class TaskModelSnapshot(
    val main: ChatModel?,
    val light: ChatModel?,
    val vision: ChatModel?,
    val mainFallbacks: List<ChatModel> = emptyList(),
    val mainProviderIds: List<String?> = emptyList(),
    val lightFallbacks: List<ChatModel> = emptyList(),
    val visionFallbacks: List<ChatModel> = emptyList(),
    val retestProvider: Provider? = null,
    val routeLightSeparately: Boolean = true,
    val conversationChoice: ModelChoice? = null,
    /** Chat/Coding mode frozen when the task started; changing the conversation mode later does not affect this run. */
    val mode: AssistantMode = AssistantMode.Chat,
    /** Explicit agent id frozen at task start, or null for automatic selection. */
    val agentId: String? = null,
) {
    companion object {
        /** Resolve the complete route once within the same ProviderStore lock to avoid setting writes spelling out a half-new, half-old snapshot. */
        fun capture(store: ProviderStore, session: ModelSession, mainOverride: ModelChoice? = null): TaskModelSnapshot =
            synchronized(store) {
                val choices = store.effectiveRoles(mainOverride)
                val (mainFallbacks, fallbackProviders) = store.mainFallbackChain(session, mainOverride)
                TaskModelSnapshot(
                    main = store.modelFor(ModelRole.Main, session, mainOverride),
                    light = store.modelFor(ModelRole.Light, session, mainOverride),
                    vision = store.modelFor(ModelRole.Vision, session, mainOverride),
                    mainFallbacks = mainFallbacks.toList(),
                    mainProviderIds = (listOf(store.mainProviderId(mainOverride)) + fallbackProviders).toList(),
                    lightFallbacks = store.lightFallbackChain(session, mainOverride).toList(),
                    visionFallbacks = store.visionFallbackChain(session, mainOverride).toList(),
                    retestProvider = store.untestedMainProvider(mainOverride),
                    routeLightSeparately = !choices.sameModel(ModelRole.Main, ModelRole.Light),
                    conversationChoice = store.usableMainChoice(mainOverride),
                )
            }
    }
}
