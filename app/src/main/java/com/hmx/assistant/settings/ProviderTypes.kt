package com.hmx.assistant.settings

import com.hmx.assistant.core.agent.ContextLimits
import com.hmx.assistant.core.model.chatgpt.ChatGptSession
import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.ClientHeaders
import com.hmx.assistant.core.model.ListedModel
import com.hmx.assistant.core.model.ModelEndpoint
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.ModelProtocol
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.core.model.OpenAiServiceTier
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * A model access: which service provider it belongs to ([providerId]), model name, and capabilities. The interface type, address and name are copied from the service provider (used when building the model);
 * Key exists on the service provider. This is a layer inside the storage: the user selects "which model to use for which purpose" or adds the model to a group, and the configuration is created as he chooses; it is deleted when no one uses it or it is not in any group.
 */
data class ProviderConfig(
    val id: String,
    val kind: Kind,
    val baseUrl: String,
    val model: String,
    val capabilities: Capabilities,
    /** The name displayed on the interface. */
    val name: String = "",
    /** If the id belonging to [Provider] is empty, [ProviderStore.save] will assign it to the corresponding service provider according to the interface type, address and name. */
    val providerId: String = "",
) {
    /**
     * Interface type. [OpenAiResponses] is used when specifying the Responses protocol for a model in the model list, defaulting to "OpenAI", and selecting it when adding a custom service provider;
     * [ChatGpt] is the one who logs in with the ChatGPT account and uses the package quota: the credential is login (see [ChatGptSession]), not API Key.
     * [Xai] It is also an account login (device code). The credentials are login and not API Key, calling xAI its own Responses interface.
     */
    enum class Kind {
        OpenAiCompat, Anthropic, Gemini, OpenAiResponses, ChatGpt, Xai;

        /**
         * Which protocol does this interface type use to send requests? Use it to filter out interfaces that indicate unsupported models, see [com.hmx.assistant.settings.ui.models.ModelSetupViewModel]
         * Trial call. The two accounts that log in (ChatGpt, Xai) both use Responses; these two do not use the trial call of that form (it has been checked when logging in).
         * So here I just want to write it correctly and it will not affect who is screened.
         */
        val protocol: ModelProtocol
            get() = when (this) {
                OpenAiCompat -> ModelProtocol.ChatCompletions
                Anthropic -> ModelProtocol.Messages
                Gemini -> ModelProtocol.GenerateContent
                OpenAiResponses, ChatGpt, Xai -> ModelProtocol.Responses
            }

        companion object {
            /** The model individually specifies which interface type adapter to use for the protocol. */
            fun of(protocol: ModelProtocol): Kind = when (protocol) {
                ModelProtocol.ChatCompletions -> OpenAiCompat
                ModelProtocol.Messages -> Anthropic
                ModelProtocol.GenerateContent -> Gemini
                ModelProtocol.Responses -> OpenAiResponses
            }

            /** Optional interface type when adding a custom service provider (fill in the address and API Key). Responses comes last, in the same order as README. */
            val withApiKey: List<Kind> = listOf(OpenAiCompat, Anthropic, Gemini, OpenAiResponses)
        }
    }
}

/**
 * A connected service provider: name, interface type, address; Key separately encrypted and saved.
 * [models] is the most recently listed model (recorded in "Test and Save" or refresh, and stored in the same file as the configuration);
 * null means it has not been listed yet, and an empty list means it has been listed but the service does not provide a list (or none).
 * [sessionHeader] is the request header in which it requires the session number (from the default, see [ProviderPreset.sessionHeader]); the one that is not required is null.
 * [verifiedModels] is the model name that has been responded to during this trial call (see [ProviderStore.probe]): a service provider that does not provide a list, and the model name is filled in by hand.
 * Those that are not here have not been verified (nothing is saved from the old version, and service providers that did not provide a list at that time did not try to call).
 * [typedModels] is the model name that was manually filled in by the user and added after passing the trial call (it is not in the list, or the model cannot be listed here): Refresh the list and mark "Hand-filled" when selecting the model.
 * [savedUntested] is a company where users skip testing and save directly (see [ProviderStore.connect]): the model has neither been listed nor tried to be called.
 * So [models] is an empty list and [verifiedModels] is empty, but the statement "this company does not provide a list" does not hold true for it.
 * After successfully listing the model once or passing it once, it will be cleared (see [ProviderStore.rememberModels], [ProviderStore.markVerified]).
 */
data class Provider(
    val id: String,
    val name: String,
    val kind: ProviderConfig.Kind,
    val baseUrl: String,
    val models: List<ListedModel>? = null,
    val sessionHeader: String? = null,
    val verifiedModels: Set<String> = emptySet(),
    val typedModels: Set<String> = emptySet(),
    /**
     * How Key came about: It is obtained by account authorization (currently only [ProviderStore.OPENROUTER_SIGN_IN]) as the mark of that company, and the user fills in null.
     * The marked service provider details show the account login (log out, go to the other party's page to delete Key), not "replace Key".
     */
    val signIn: String? = null,
    val savedUntested: Boolean = false,
    /** It is retained according to the model name and can be retrieved after the use is switched. */
    val contextSettings: Map<String, ModelContextSettings> = emptyMap(),
    /** Whether a certain model mentioned by the user can be viewed in pictures (according to the model name): both the ratio list and the preset initial value count, see [ModelOptions.seesImages]. */
    val visionOverrides: Map<String, Boolean> = emptyMap(),
    /** This company has a reported daily budget of Token for all models and uses combined; null without limit. */
    val dailyTokenBudget: Long? = null,
    /** OpenAI direct connection and ChatGPT registered speed gear, saved by model name. */
    val serviceTiers: Map<String, OpenAiServiceTier> = emptyMap(),
    /** The name of the model marked by the user as TTS, independent of the conversation purpose and provider model list. */
    val ttsModels: Set<String> = emptySet(),
    /**
     * The comments (such as "work" and "personal") given by the user to this account are only for display, and are written as "name (remarks)" on the interface (see ModelsCopy.providerName).
     * Do not enter [key], do not enter id, and do not participate in finding the same service provider: changing the remark will not create a new service provider, and you will not encounter Key. It did not start as null; it was saved as [cleanNickname] before it was saved.
     */
    val nickname: String? = null,
) {
    val key: String get() = ProviderConnection.keyOf(kind, baseUrl, name)

    companion object {
        /** The remark can be up to a few words (calculated according to code points). */
        const val MAX_NICKNAME = 32

        /** Remarks are organized as follows: remove control characters and leading and trailing blanks, and cut off to [MAX_NICKNAME] characters; empty spaces are not counted (null). */
        fun cleanNickname(raw: String?): String? {
            val text = raw?.filterNot { it.isISOControl() }?.trim()?.ifEmpty { null } ?: return null
            val n = text.codePointCount(0, text.length)
            return if (n <= MAX_NICKNAME) text else text.substring(0, text.offsetByCodePoints(0, MAX_NICKNAME)).trimEnd()
        }
    }

    fun supportsServiceTier(model: String, endpoint: ModelEndpoint? = models?.firstOrNull { it.id == model }?.endpoint): Boolean {
        if (kind != ProviderConfig.Kind.OpenAiResponses && kind != ProviderConfig.Kind.ChatGpt) return false
        if (endpoint != null && endpoint.protocol != ModelProtocol.Responses) return false
        val url = (endpoint?.adapterBaseUrl ?: baseUrl).toHttpUrlOrNull()
        return url?.isHttps == true && url.host == "api.openai.com"
    }

    internal fun requestedServiceTier(model: String, endpoint: ModelEndpoint?): OpenAiServiceTier? =
        serviceTiers[model]?.takeIf { supportsServiceTier(model, endpoint) }

    /**
     * [model] The test has not passed in this company: There is no available list in this company (it is not provided, or it is not listed when the test is saved), the model name is filled in by hand, and it is not in the list.
     * [verifiedModels] inside. The model names logged into the account are fixed and do not count. The service provider page "retests" such models in use.
     */
    fun untested(model: String): Boolean =
        kind != ProviderConfig.Kind.ChatGpt && kind != ProviderConfig.Kind.Xai && models?.isEmpty() == true && model !in verifiedModels
}

/** OkHttp Converts timeout to Int milliseconds. Seconds must still be saved after conversion. */
internal val MODEL_READ_TIMEOUT_SECONDS = 1..(Int.MAX_VALUE / 1_000)

/** The longest number of backup chains for each purpose. Supports up to 8 levels of waterfall cascading (Waterfall Cascade). */
internal const val MAX_MAIN_FALLBACKS = 8
internal const val MAX_FALLBACKS = 8

/**
 * Temporary: Before the real machine verifies "the task can still be completed after folding", the history of all models will be folded every 16 rounds (after exceeding keepRecent);
 * After passing the verification, change it to a setting item or adjust it according to the model, and then delete this constant.
 */
internal const val TEMP_COMPACTION_EVERY_ROUNDS = 16

/** The window left blank will inherit the selected model configuration, the trigger point left blank will be automatically calculated by the core, and the read timeout left blank will use the global default (120 seconds). */
data class ModelContextSettings(val windowTokens: Int? = null, val triggerTokens: Int? = null, val readTimeoutSeconds: Int? = null) {
    fun limits(modelWindow: Int): ContextLimits = ContextLimits.of(windowTokens ?: modelWindow, triggerTokens)

    fun validFor(modelWindow: Int): Boolean = (windowTokens == null || windowTokens > 0) &&
        (triggerTokens == null || (triggerTokens > 0 && triggerTokens == limits(modelWindow).trigger)) &&
        (readTimeoutSeconds == null || readTimeoutSeconds in MODEL_READ_TIMEOUT_SECONDS)
}

/** Coverage of the main model in the dialogue: a specific model or a model group; null means following the global situation. */
sealed interface ModelChoice {
    data class Model(val configId: String) : ModelChoice
    data class Group(val groupId: String) : ModelChoice
}

/** What to choose for a purpose: a specific model, a model group, use the main model, or not (you can only use it if you look at the picture). */
sealed interface RoleChoice {
    /** Use [configId] to configure this model. */
    data class Model(val configId: String) : RoleChoice
    /** Use [groupId] to model groups (by group membership and policy routing). */
    data class Group(val groupId: String) : RoleChoice
    data object SameAsMain : RoleChoice
    data object Off : RoleChoice
}

/**
 * What is selected for each of the three uses is clearly stated by the user, and there is no default allocation based on capabilities.
 * [main] is the configuration of the main model id, [mainGroup] is the id of the main model group, at most one is non-empty; both are null which means it has not been selected yet.
 * It is not used by default for viewing pictures, and the main model is used by default for lightweight. All characters (Main, Vision, Light) have independent backup chains (Waterfall Chain).
 */
data class RoleChoices(
    val main: String? = null,
    val mainGroup: String? = null,
    val vision: RoleChoice = RoleChoice.Off,
    val light: RoleChoice = RoleChoice.SameAsMain,
    /** The backup configuration of the main model id (project 3), in order of takeover; whether to replace the main model when it fails is determined by the decision table of Failover. */
    val mainFallbacks: List<String> = emptyList(),
    /** The backup configuration of the visual model id, in order of takeover. */
    val visionFallbacks: List<String> = emptyList(),
    /** Redundant configuration of lightweight model id, in order of takeover. */
    val lightFallbacks: List<String> = emptyList(),
    /** Save according to usage, the same model can be used in different gears for different purposes; "Use the main model" will follow along with its gears. */
    val reasoningEfforts: Map<ModelRole, String> = emptyMap(),
) {
    /** Get the backup configuration list of the specified role */
    fun fallbacks(role: ModelRole): List<String> = when (role) {
        ModelRole.Main -> mainFallbacks
        ModelRole.Vision -> visionFallbacks
        ModelRole.Light -> lightFallbacks
    }

    /** Update the backup configuration list of the specified role */
    fun withFallbacks(role: ModelRole, list: List<String>): RoleChoices = when (role) {
        ModelRole.Main -> copy(mainFallbacks = list)
        ModelRole.Vision -> copy(visionFallbacks = list)
        ModelRole.Light -> copy(lightFallbacks = list)
    }

    /** Whether the main model is selected: specific models or model groups are counted. */
    val hasMain: Boolean get() = main != null || mainGroup != null

    /** The selection for this purpose; when the main model is not selected, it is null. */
    operator fun get(role: ModelRole): RoleChoice? = when (role) {
        ModelRole.Main -> mainGroup?.let(RoleChoice::Group) ?: main?.let(RoleChoice::Model)
        ModelRole.Vision -> vision
        ModelRole.Light -> light
    }

    /** The configuration actually used for this purpose id: "Use main model" takes the main model; when the group, not used, or the main model has not been selected, it is null. */
    fun resolveConfig(role: ModelRole): String? = when (val c = get(role)) {
        is RoleChoice.Model -> c.configId
        RoleChoice.SameAsMain -> resolveConfig(ModelRole.Main)
        is RoleChoice.Group, RoleChoice.Off, null -> null
    }

    /** Whether the two purposes resolve to the same configuration or the same model group; if either purpose is not configured, they are not considered the same. */
    fun sameModel(first: ModelRole, second: ModelRole): Boolean {
        resolveConfig(first)?.let { return it == resolveConfig(second) }
        val g = resolveGroup(first) ?: return false
        return g == resolveGroup(second)
    }

    /** The group actually used for this purpose id: "Use main model" takes the main model; when the specific model, not used, or the main model has not been selected, it is null. */
    fun resolveGroup(role: ModelRole): String? = when (val c = get(role)) {
        is RoleChoice.Group -> c.groupId
        RoleChoice.SameAsMain -> resolveGroup(ModelRole.Main)
        is RoleChoice.Model, RoleChoice.Off, null -> null
    }

    /** Configurations that are in use id; the remaining configurations are not in use and will be deleted. */
    val referenced: Set<String> get() = ModelRole.entries.mapNotNull(::resolve).toSet() + mainFallbacks + visionFallbacks + lightFallbacks

    /** Compatible with older callers: The actual configuration used for this purpose is id. */
    fun resolve(role: ModelRole): String? = resolveConfig(role)

    /** Change a purpose; this purpose does not accept selections (the main model can only be a specific model or group, lightweight cannot be used) and returns null. */
    fun with(role: ModelRole, choice: RoleChoice): RoleChoices? = (when (role) {
        ModelRole.Main -> when (choice) {
            is RoleChoice.Model -> copy(main = choice.configId, mainGroup = null)
            is RoleChoice.Group -> copy(main = null, mainGroup = choice.groupId)
            RoleChoice.SameAsMain, RoleChoice.Off -> null
        }
        ModelRole.Vision -> copy(vision = choice)
        ModelRole.Light -> if (choice == RoleChoice.Off) null else copy(light = choice)
    })?.let { next ->
        if (get(role) == choice) next else next.copy(reasoningEfforts = reasoningEfforts - role)
    }

    fun reasoningEffort(role: ModelRole): String? = when (get(role)) {
        is RoleChoice.Model, is RoleChoice.Group -> reasoningEfforts[role]
        RoleChoice.SameAsMain -> reasoningEfforts[ModelRole.Main]
        else -> null
    }

    /**
     * Selections other than [validConfigs] / [validGroups] return to the default: the main model becomes unselected, and is not used for viewing pictures. Use the main model lightly.
     * When the group is empty or there are no available members in the group, the caller removes it from [validGroups].
     */
    fun keepOnly(validConfigs: Set<String>, validGroups: Set<String> = emptySet()): RoleChoices {
        fun RoleChoice.gone() = when (this) {
            is RoleChoice.Model -> configId !in validConfigs
            is RoleChoice.Group -> groupId !in validGroups
            else -> false
        }
        val mainModel = main?.takeIf { it in validConfigs }
        val mainGroupId = mainGroup?.takeIf { it in validGroups }
        return RoleChoices(
            main = mainModel,
            mainGroup = if (mainModel == null) mainGroupId else null,
            vision = if (vision.gone()) RoleChoice.Off else vision,
            light = if (light.gone()) RoleChoice.SameAsMain else light,
            mainFallbacks = mainFallbacks.filter { it in validConfigs },
            visionFallbacks = visionFallbacks.filter { it in validConfigs },
            lightFallbacks = lightFallbacks.filter { it in validConfigs },
            reasoningEfforts = reasoningEfforts.filterKeys { role ->
                when (val c = get(role)) {
                    is RoleChoice.Model -> c.configId in validConfigs
                    is RoleChoice.Group -> c.groupId in validGroups
                    else -> false
                }
            },
        )
    }
}

/**
 * When building a model client, additionally provide: [headers] Each request will bring (client ID, session number, see [ClientHeaders]);
 * [maxOutputTokens] Limit the reply length (for connection testing), null is the default by the adapter; [reasoningEffort] is the thinking intensity selected for this purpose;
 * [thinkingTypes] is a model list indicating the way of thinking accepted by this model (see [ListedModel.thinkingTypes]), not null;
 * [readTimeoutSeconds] is a separate read timeout for this configuration. Slow local inference (#295) can be adjusted to a larger value. null uses the global default (120 seconds).
 */
data class ClientSetup(
    val headers: Map<String, String> = emptyMap(),
    val maxOutputTokens: Int? = null,
    val reasoningEffort: String? = null,
    val thinkingTypes: List<String>? = null,
    val readTimeoutSeconds: Int? = null,
    val serviceTier: OpenAiServiceTier? = null,
)

/** The results of the "Test and Save" test call (see [ProviderStore.probe]). */
sealed interface ProbeResult {
    /** The model calls the trial tools: if the interface is passed, the tools will also be called. */
    data object ToolCalled : ProbeResult
    /** The interface works, but the model only replies and does not call the tool: MAX Work depends on tools, and this model cannot be used as the main model. */
    data object NoToolCall : ProbeResult
    /** The request failed; [error] with an error from the server. */
    data class Failed(val error: ModelError) : ProbeResult
}
