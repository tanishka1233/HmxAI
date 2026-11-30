package com.hmx.assistant.frontdesk

import android.content.Context
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.agent.FallbackChatModel
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.core.model.ModelSession
import com.hmx.assistant.settings.ModelChoice
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.fallbackChain
import com.hmx.assistant.settings.modelFor
import com.hmx.assistant.settings.modelForRoleConfig
import com.hmx.assistant.voice.model.ThinkModel
import com.hmx.assistant.voice.model.VoiceModelEnvironment
import com.hmx.assistant.voice.model.VoiceSelections

/**
 * Thinking model for front-end (chat and call): built according to the custom/light/main model selected in "Call Mode" and its backup chain.
 * If the light model is selected but not matched, return to the main model (and press the switch to bring up the main model backup chain). If the main model is not configured or the custom model is not configured, null is returned.
 */
fun deskModel(
    context: Context,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
): ChatModel? {
    val selections = VoiceModelEnvironment.get(context).catalog.state.value.selections
    val store = ProviderStore.get(context)
    return resolveDeskModel(store, selections, session, mainOverride)
}

internal fun resolveDeskModel(
    store: ProviderStore,
    selections: VoiceSelections,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
): ChatModel? {
    val models = resolveDeskModelList(store, selections, session, mainOverride)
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
): List<ChatModel> {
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
