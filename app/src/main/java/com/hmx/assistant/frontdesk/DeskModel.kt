package com.hmx.assistant.frontdesk

import android.content.Context
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.agent.FallbackChatModel
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.core.model.ModelSession
import com.hmx.assistant.settings.ModelChoice
import com.hmx.assistant.settings.ModelRouteTrace
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.RouteEntry
import com.hmx.assistant.settings.fallbackChain
import com.hmx.assistant.settings.modelFor
import com.hmx.assistant.settings.modelForRoleConfig
import com.hmx.assistant.voice.model.ThinkModel
import com.hmx.assistant.voice.model.VoiceModelEnvironment
import com.hmx.assistant.voice.model.VoiceSelections

/**
 * Which surface is asking for the front-desk brain.
 *
 * [VoiceCall] uses the "Call Mode › Think model" selection (Light by default), because that
 * selection is described to the user as the model for voice and AI phone calls.
 * [Chat] must use the same routing as a task started from that conversation: the main model plus
 * the conversation's own choice when it has one. The chat page shows that model in its picker and
 * the capsule/task path already invokes it, so a different model here makes one sentence get a
 * reply from a provider the user did not select.
 */
enum class DeskModelSource { Chat, VoiceCall }

/**
 * Thinking model for the front desk.
 * [DeskModelSource.VoiceCall] follows the custom/light/main model selected in "Call Mode" and its backup chain.
 * [DeskModelSource.Chat] follows the chat model selection (main role + [mainOverride]) and the main backup chain.
 * If the light model is selected but not matched, return to the main model (and press the switch to bring up the main model backup chain). If the main model is not configured or the custom model is not configured, null is returned.
 */
fun deskModel(
    context: Context,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    source: DeskModelSource = DeskModelSource.VoiceCall,
): ChatModel? {
    val selections = VoiceModelEnvironment.get(context).catalog.state.value.selections
    val store = ProviderStore.get(context)
    if (source == DeskModelSource.Chat) {
        // The same route a task from this conversation takes; recorded so a capsule/chat difference is visible in diagnostics.
        ModelRouteTrace.selection(store, RouteEntry.InternalChat, ModelRole.Main, mainOverride)
    }
    return resolveDeskModel(store, selections, session, mainOverride, source)
}

internal fun resolveDeskModel(
    store: ProviderStore,
    selections: VoiceSelections,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    source: DeskModelSource = DeskModelSource.VoiceCall,
): ChatModel? {
    val models = resolveDeskModelList(store, selections, session, mainOverride, source)
    return when {
        models.isEmpty() -> null
        models.size == 1 -> models.first()
        else -> FallbackChatModel(models)
    }
}

internal fun resolveDeskModelList(
    store: ProviderStore,
    selections: VoiceSelections,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    source: DeskModelSource = DeskModelSource.VoiceCall,
): List<ChatModel> {
    if (source == DeskModelSource.Chat) return chatModels(store, session, mainOverride)
    val useChain = selections.thinkUseFallbackChain
    return when (selections.think) {
        ThinkModel.Own -> {
            val primaryId = selections.thinkOwnConfigId ?: return emptyList()
            val primary = store.modelForRoleConfig(ModelRole.Main, primaryId, session) ?: return emptyList()
            if (!useChain) return listOf(primary)
            val backups = selections.thinkOwnFallbacks
                .asSequence()
                .filter { it != primaryId }
                .distinct()
                .mapNotNull { store.modelForRoleConfig(ModelRole.Main, it, session) }
                .toList()
            listOf(primary) + backups
        }
        ThinkModel.Main -> {
            val primary = store.modelFor(ModelRole.Main, session, mainOverride) ?: return emptyList()
            if (!useChain) return listOf(primary)
            listOf(primary) + store.fallbackChain(ModelRole.Main, session, mainOverride).first
        }
        ThinkModel.Light -> {
            val light = store.modelFor(ModelRole.Light, session, mainOverride)
            if (light != null) {
                if (!useChain) return listOf(light)
                listOf(light) + store.fallbackChain(ModelRole.Light, session, mainOverride).first
            } else {
                val main = store.modelFor(ModelRole.Main, session, mainOverride) ?: return emptyList()
                if (!useChain) return listOf(main)
                listOf(main) + store.fallbackChain(ModelRole.Main, session, mainOverride).first
            }
        }
    }
}

/**
 * Chat: exactly the route a task from this conversation takes (main model + its failover chain).
 * The conversation override is honoured; an unusable override falls back to the global main model,
 * the same rule [com.hmx.assistant.settings.effectiveRoles] applies to tasks.
 */
private fun chatModels(store: ProviderStore, session: ModelSession, mainOverride: ModelChoice?): List<ChatModel> {
    val primary = store.modelFor(ModelRole.Main, session, mainOverride) ?: return emptyList()
    return listOf(primary) + store.fallbackChain(ModelRole.Main, session, mainOverride).first
}
