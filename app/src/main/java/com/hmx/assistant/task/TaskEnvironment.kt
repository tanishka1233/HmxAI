package com.hmx.assistant.task

import android.content.Context
import com.hmx.assistant.core.model.decision.DecisionModel
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.core.model.ModelSession
import com.hmx.assistant.settings.DecisionSettings
import com.hmx.assistant.settings.ModelChoice
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.lightFallbackChain
import com.hmx.assistant.settings.modelFor
import com.hmx.assistant.settings.visionFallbackChain
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine

/**
 * The task is taken from App: where the model comes from, the evaluation hook, and whether the task being displayed has a screen at the moment. One copy of the entire process is given by App;
 * Test to replace the model sources and hooks inside.
 */
class TaskEnvironment {
    /** The virtual screen number of the task being displayed; it is -1 when there is no task, or the screen has not been built yet (it was built when using system commands, event tools, or opening App for the first time). */
    val agentDisplayId = MutableStateFlow(-1)
    /** The task being displayed has already been opened on the virtual screen App (it does not count after the screen is built: the screen is empty when only system commands are run). */
    val agentAppShown = MutableStateFlow(false)
    /** The task being displayed is using the built-in browser (picture-in-picture displays web pages). */
    val webScreenOpen = MutableStateFlow(false)
    /** There is a picture to view in picture-in-picture: App has been opened on the virtual screen, or the built-in browser is in use. Tasks that only create a blank screen are not counted. */
    val previewOpen: Flow<Boolean> = combine(agentAppShown, webScreenOpen) { app, web -> app || web }

    // The ModelSession of the three factories is the conversation to which this call belongs (ModelSession.of(Dialogue id)): the models built in the same conversation are all given to the same one,
    // If the service provider wants a session number, just route it and reuse the cache.

    /** The main model comes from the model configuration in the settings; the test can be replaced by a script model. */
    @Volatile var modelFactory: (Context, ModelSession) -> ChatModel? = defaultModelFactory
    /** Lightweight model (lists success criteria, etc.); when empty, the main model takes over. When testing the main model, replace it together to avoid adjusting to the real model in the settings. */
    @Volatile var lightModelFactory: (Context, ModelSession) -> ChatModel? = defaultLightModelFactory
    /** Visual model (see screenshot when checking); it is empty when there is no model that can be viewed in the settings. */
    @Volatile var visionModelFactory: (Context, ModelSession) -> ChatModel? = defaultVisionModelFactory
    /** Visual model backup chain */
    @Volatile var visionFallbackFactory: (Context, ModelSession) -> List<ChatModel> = defaultVisionFallbackFactory
    /** Lightweight model backup chain */
    @Volatile var lightFallbackFactory: (Context, ModelSession) -> List<ChatModel> = defaultLightFallbackFactory
    /** An independent decision-making interface that does not occupy main/visual/lightweight purposes. Tests are injectable; real decision services are not implicitly called when replacing the main model. */
    @Volatile var decisionModelFactory: (Context) -> DecisionModel? = defaultDecisionModelFactory

    fun decisionModel(context: Context): DecisionModel? =
        if (modelFactory !== defaultModelFactory && decisionModelFactory === defaultDecisionModelFactory) null
        else decisionModelFactory(context)

    /**
     * The task starts with a snapshot of the model only. The default source is parsed by conversation coverage; the test/evaluation of the replacement main model is completely unrealistic ProviderStore,
     * Only use other explicitly injected factories to avoid the default factory secretly calling back the service provider in the settings.
     */
    fun modelSnapshot(context: Context, session: ModelSession, mainOverride: ModelChoice? = null): TaskModelSnapshot {
        if (modelFactory !== defaultModelFactory) {
            return TaskModelSnapshot(
                main = modelFactory(context, session),
                light = if (lightModelFactory !== defaultLightModelFactory) lightModelFactory(context, session) else null,
                vision = if (visionModelFactory !== defaultVisionModelFactory) visionModelFactory(context, session) else null,
                lightFallbacks = if (lightFallbackFactory !== defaultLightFallbackFactory) lightFallbackFactory(context, session).toList() else emptyList(),
                visionFallbacks = if (visionFallbackFactory !== defaultVisionFallbackFactory) visionFallbackFactory(context, session).toList() else emptyList(),
                routeLightSeparately = true,
                conversationChoice = mainOverride,
            )
        }
        val captured = TaskModelSnapshot.capture(ProviderStore.get(context), session, mainOverride)
        return captured.copy(
            light = if (lightModelFactory !== defaultLightModelFactory) lightModelFactory(context, session) else captured.light,
            vision = if (visionModelFactory !== defaultVisionModelFactory) visionModelFactory(context, session) else captured.vision,
            lightFallbacks = if (lightFallbackFactory !== defaultLightFallbackFactory) lightFallbackFactory(context, session).toList() else captured.lightFallbacks,
            visionFallbacks = if (visionFallbackFactory !== defaultVisionFallbackFactory) visionFallbackFactory(context, session).toList() else captured.visionFallbacks,
        )
    }

    /** Hook used to evaluate running machines; all products have default values. */
    val evalHooks = EvalHooks()

    /** Gives the process's share of Application. */
    interface Owner {
        val tasks: TaskEnvironment
    }

    companion object {
        val defaultModelFactory: (Context, ModelSession) -> ChatModel? = { c, s -> ProviderStore.get(c).modelFor(ModelRole.Main, s) }
        val defaultLightModelFactory: (Context, ModelSession) -> ChatModel? = { c, s -> ProviderStore.get(c).modelFor(ModelRole.Light, s) }
        val defaultVisionModelFactory: (Context, ModelSession) -> ChatModel? = { c, s -> ProviderStore.get(c).modelFor(ModelRole.Vision, s) }
        val defaultVisionFallbackFactory: (Context, ModelSession) -> List<ChatModel> = { c, s -> ProviderStore.get(c).visionFallbackChain(s) }
        val defaultLightFallbackFactory: (Context, ModelSession) -> List<ChatModel> = { c, s -> ProviderStore.get(c).lightFallbackChain(s) }
        val defaultDecisionModelFactory: (Context) -> DecisionModel? = { c -> DecisionSettings.get(c).createModel() }

        fun of(context: Context): TaskEnvironment = (context.applicationContext as Owner).tasks
    }
}
