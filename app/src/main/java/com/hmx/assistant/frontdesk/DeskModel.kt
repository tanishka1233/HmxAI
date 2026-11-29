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
 * 前台(聊天和通话)用的思考模型:按「通话方式」里选的自定/轻/主模型及其备援链构建。
 * 选了轻模型但没配时退回主模型(并按开关带上主模型备援链)。主模型都没配或自定模型未配时返回 null。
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
