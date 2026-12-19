package com.hmx.assistant.settings

import com.hmx.assistant.core.agent.GroupPool
import com.hmx.assistant.core.agent.PoolMember
import com.hmx.assistant.core.model.MemberKey
import com.hmx.assistant.core.model.ModelGroup
import com.hmx.assistant.core.model.AnthropicModel
import com.hmx.assistant.core.model.KeyPoolManager
import com.hmx.assistant.core.model.BearerToken
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.ClientHeaders
import com.hmx.assistant.core.model.GeminiModel
import com.hmx.assistant.core.model.ModelEndpoint
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.core.model.ModelSession
import com.hmx.assistant.core.model.OpenAiCompatModel
import com.hmx.assistant.core.model.ResponsesModel
import com.hmx.assistant.core.model.usage.UsagePurpose
import com.hmx.assistant.core.model.usage.UsageSource
import com.hmx.assistant.core.model.usage.metered
import java.util.concurrent.TimeUnit
import com.hmx.assistant.settings.ProviderStore.Companion.http
import com.hmx.assistant.settings.ProviderStore.Companion.XAI_ACCOUNT
import com.hmx.assistant.settings.ProviderStore.Companion.adapterFor
import com.hmx.assistant.settings.ProviderStore.Companion.get

// Service provider storage: Create callable models and backup chains according to usage, configuration and model.
/**
 * The configuration actually used for this purpose; when not selected or not used, it is null. Click to view the image mark and push it out, regardless of whether the stored list data has been written:
 * The way to view pictures is always true (the user selects it to view pictures); for other purposes, press [ModelOptions.seesImages] - what the user has said on this model shall prevail.
 * I haven't mentioned that if you also use this configuration to view pictures (select the same model, or "use the main model"), you can still view it. The screenshot is directly attached to it, and there is no need to adjust the picture again.
 */
fun ProviderStore.configFor(role: ModelRole): ProviderConfig? = configFor(role, _roles.value)

/** Resolve representative configuration against a valid role selection; conversation overrides are not written back to global roles. */
internal fun ProviderStore.configFor(role: ModelRole, choices: RoleChoices): ProviderConfig? {
    // The group gives the interface a representative by "the first enabled member"; the real routing is by member in modelFor
    val id = choices.resolveConfig(role)
        ?: choices.resolveGroup(role)?.let(::group)?.enabledMembers?.firstOrNull()?.configId ?: return null
    val cfg = _configs.value.firstOrNull { it.id == id } ?: return null
    val sees = role == ModelRole.Vision || ModelOptions.seesImages(cfg.capabilities.vision,
        provider(cfg.providerId)?.visionOverrides?.get(cfg.model), usedForVision = choices.resolveConfig(ModelRole.Vision) == cfg.id)
    return if (sees == cfg.capabilities.vision) cfg else cfg.copy(capabilities = cfg.capabilities.copy(vision = sees))
}

/** Whether an override can still be used as the main model at this moment; invalid overrides are retained in the file next to the dialog and are only returned to the global during parsing. */
fun ProviderStore.usableMainChoice(choice: ModelChoice?): ModelChoice? = when (choice) {
    is ModelChoice.Model -> choice.takeIf { c ->
        _configs.value.any { it.id == c.configId && it.canUseForChat() && it.capabilities.toolCalls }
    }
    is ModelChoice.Group -> choice.takeIf { groupUsable(it.groupId, ModelRole.Main) }
    null -> null
}

/** The only coverage parsing entry shared by the main model, SameAsMain, backup and hint metadata. */
internal fun ProviderStore.effectiveRoles(mainOverride: ModelChoice? = null): RoleChoices {
    val current = _roles.value
    return when (val usable = usableMainChoice(mainOverride)) {
        is ModelChoice.Model -> current.copy(main = usable.configId, mainGroup = null)
        is ModelChoice.Group -> current.copy(main = null, mainGroup = usable.groupId)
        null -> current
    }
}

/** The main model gives the model when its test has not yet passed; using the same coverage resolution as this run. */
fun ProviderStore.untestedMainProvider(mainOverride: ModelChoice? = null): Provider? {
    val choices = effectiveRoles(mainOverride)
    val cfg = configFor(ModelRole.Main, choices) ?: return null
    val candidates = choices.resolveGroup(ModelRole.Main)?.let(::group)?.enabledMembers
        ?.mapNotNull { m -> _configs.value.firstOrNull { it.id == m.configId } } ?: listOf(cfg)
    return candidates.firstNotNullOfOrNull { c -> provider(c.providerId)?.takeIf { it.untested(c.model) } }
}

/**
 * For the model used for this purpose, the measurement is set; when it is not selected or not used, it is null. The usage is recorded under the name [role]: "Use the main model" for picture viewing and light call
 * It is recorded as diagram, lightweight, service provider and model are configured in the main model. This is the only entrance to build a callable model in App (active ability goes to [proactiveModel]).
 * When a model group is selected, [GroupPool] is returned: members are measured individually, and the group itself is only responsible for selection and transfer.
 * [session] is the conversation to which this call belongs (the models built in the same conversation are all given to the same one); the service provider declares the session header and brings it with every request.
 */
fun ProviderStore.modelFor(
    role: ModelRole,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
): ChatModel? {
    val choices = effectiveRoles(mainOverride)
    // Whether the group comes from a conversation override or a global setting, it must serve this purpose (e.g. Vision at least one member can view the picture).
    choices.resolveGroup(role)?.let(::group)?.let { group ->
        if (!groupUsable(group, role)) return null
        return groupModelFor(role, group, session, choices)
    }
    val cfg = configFor(role, choices) ?: return null
    val effort = choices.reasoningEffort(role)?.takeIf { ReasoningOptions.of(cfg, listedOf(cfg))?.levels?.contains(it) == true }
    return meteredWith(cfg, role, session, UsagePurpose.of(role), ::checkDailyBudget,
        effortOverride = effort, useRoleEffort = false)
}

/** Each member is created in the order of group members; the member's context settings, thinking gears, and request headers are all configured according to their respective configurations. */
internal fun ProviderStore.groupModelFor(
    role: ModelRole,
    group: ModelGroup,
    session: ModelSession,
    choices: RoleChoices = _roles.value,
): ChatModel? {
    val members = group.members.filter { it.enabled }.mapNotNull { m ->
        val cfg = _configs.value.firstOrNull { it.id == m.configId } ?: return@mapNotNull null
        val p = provider(cfg.providerId) ?: return@mapNotNull null
        val effort = memberReasoningEffort(cfg, p, m.reasoningEffort ?: choices.reasoningEffort(role))
        val model = meteredWith(cfg, role, session, UsagePurpose.of(role), ::checkDailyBudget,
            effortOverride = effort, useRoleEffort = false)
        PoolMember(
            key = MemberKey(p.id, cfg.model), model = model, priority = m.priority,
            weight = m.weight.takeIf { it > 0 } ?: 1, costRank = m.costRank, providerName = p.name,
        )
    }
    if (members.isEmpty()) return null
    return GroupPool(
        group, members, health, sticky,
        stickyKey = "${group.id}/${session.id}",
        weightedWeights = weights.forGroup(group.id),
    )
}

/** When a member does not support the character's selected gear, he or she will send null to avoid sending a value that the service provider does not recognize. */
internal fun ProviderStore.memberReasoningEffort(cfg: ProviderConfig, p: Provider, effort: String?): String? {
    if (effort == null) return null
    val levels = ReasoningOptions.of(cfg, listedOf(cfg))?.levels ?: return null
    return effort.takeIf { it in levels }
}

/** [configId] This configuration itself (not pushing the image tag according to the purpose); does not exist as null. */
fun ProviderStore.configById(configId: String): ProviderConfig? = _configs.value.firstOrNull { it.id == configId }

/** This configuration looks like when used to specify a role: Look at the image tags deduced according to the role rules. */
internal fun ProviderStore.asRole(cfg: ProviderConfig, role: ModelRole): ProviderConfig {
    val sees = role == ModelRole.Vision || ModelOptions.seesImages(cfg.capabilities.vision,
        provider(cfg.providerId)?.visionOverrides?.get(cfg.model), usedForVision = _roles.value.resolve(ModelRole.Vision) == cfg.id)
    return if (sees == cfg.capabilities.vision) cfg else cfg.copy(capabilities = cfg.capabilities.copy(vision = sees))
}

/**
 * According to the configuration id, build a model for the specified role (for backup chain): metering and daily budget checks are all on the same path as the role.
 * Configuration does not exist for null.
 */
fun ProviderStore.modelForRoleConfig(role: ModelRole, configId: String, session: ModelSession = ModelSession.fresh()): ChatModel? {
    val raw = configById(configId) ?: return null
    if (!raw.canUseForChat() && configId !in _roles.value.referenced) return null
    val p = provider(raw.providerId)
    val source = UsageSource(raw.providerId, p?.name ?: raw.name, raw.model, UsagePurpose.of(role))
    val listed = listedOf(raw)
    val settings = p?.contextSettings?.get(raw.model)
    val adjusted = asRole(raw, role)
    val configured = if (settings == null) adjusted.copy(capabilities = adjusted.capabilities.copy(
        compactionEveryRounds = TEMP_COMPACTION_EVERY_ROUNDS,
    )) else adjusted.copy(capabilities = adjusted.capabilities.copy(
        contextTokens = settings.windowTokens ?: adjusted.capabilities.contextTokens,
        compactionTriggerTokens = settings.triggerTokens,
        compactionEveryRounds = TEMP_COMPACTION_EVERY_ROUNDS,
    ))
    val roleEffort = _roles.value.reasoningEffort(role)
    val effort = roleEffort?.takeIf { ReasoningOptions.of(configured, listed)?.levels?.contains(it) == true }
    return modelFactory(configured, apiKey(raw.id), listed?.endpoint, ClientSetup(
        headers(p?.sessionHeader, session), reasoningEffort = effort, thinkingTypes = listed?.thinkingTypes,
        readTimeoutSeconds = settings?.readTimeoutSeconds,
        serviceTier = p?.requestedServiceTier(raw.model, listed?.endpoint),
    )).metered(source, usage, beforeCall = ::checkDailyBudget)
}

/**
 * According to the configuration id, build a model to be used as the main model (for backup chain, see [RoleChoices.mainFallbacks]): measurement and daily budget checks are all on the same path as the main model.
 * The dosage is recorded under the name of the main model. Configuration does not exist for null.
 */
fun ProviderStore.modelForConfig(configId: String, session: ModelSession = ModelSession.fresh()): ChatModel? =
    modelForRoleConfig(ModelRole.Main, configId, session)

/**
 * Return the backup model and its service provider ID in the order of the backup chain of the specified role for failover to determine budget ownership.
 * If the configuration is gone and the position that cannot be built is skipped, it can still run if the chain is shorter.
 */
fun ProviderStore.fallbackChain(
    role: ModelRole,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
): Pair<List<ChatModel>, List<String?>> {
    val models = ArrayList<ChatModel>()
    val providerIds = ArrayList<String>()
    val choices = effectiveRoles(mainOverride)
    val rolePrimaryId = choices.resolve(role)
    for (id in choices.fallbacks(role)) {
        if (id == rolePrimaryId) continue
        val cfg = configById(id) ?: continue
        val m = modelForRoleConfig(role, id, session) ?: continue
        models += m
        providerIds += cfg.providerId
    }
    return models to providerIds
}

/**
 * Return the backup model and its service provider ID in the order of [RoleChoices.mainFallbacks] for failover to determine budget ownership.
 */
fun ProviderStore.mainFallbackChain(
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
): Pair<List<ChatModel>, List<String?>> = fallbackChain(ModelRole.Main, session, mainOverride)

/** Visual model backup chain; SameAsMain Excludes the main configuration itself based on this valid main model. */
fun ProviderStore.visionFallbackChain(
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
): List<ChatModel> = fallbackChain(ModelRole.Vision, session, mainOverride).first

/** Lightweight model backup chain; SameAsMain Excludes the main configuration itself based on this valid main model. */
fun ProviderStore.lightFallbackChain(
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
): List<ChatModel> = fallbackChain(ModelRole.Light, session, mainOverride).first

fun ProviderStore.mainProviderId(mainOverride: ModelChoice? = null): String? =
    configFor(ModelRole.Main, effectiveRoles(mainOverride))?.providerId

/** Recheck the configuration and ledger before each actual request; do not send a request when the budget is reached, and do not record a false call. */
internal fun ProviderStore.checkDailyBudget(source: UsageSource) {
    val p = provider(source.providerId) ?: return
    val limit = p.dailyTokenBudget ?: return
    val used = dailyUsage(source.providerId)
    if (used >= limit) throw ModelError.DailyBudgetExceeded(p.name, limit, used, providerId = source.providerId)
}

internal fun ProviderStore.headers(sessionHeader: String?, session: ModelSession) = ClientHeaders.of(userAgent, sessionHeader, session)

/** Requests that do not belong to any conversation (such as voice transcription) bring a header to this company: client ID, and declare the session header with a new session number. */
fun ProviderStore.clientHeaders(p: Provider): Map<String, String> = headers(p.sessionHeader, ModelSession.fresh())

/** If the model specifies the interface separately, select the adapter according to its protocol and use its address; otherwise, use the configured interface type and address. Key All use service providers. */
/**
 * The first four protocols are requested to be the same. The upper limit of reply ([ClientSetup.maxOutputTokens] is only for Messages (required) and generateContent;
 * Chat Completions will not be given (some models only recognize `max_tokens`, and some only recognize `max_completion_tokens`. If the error is given, the entire request will be rejected.
 * The connection test will give false positives), Responses will not be given (ChatGPT the package route will not be charged `max_output_tokens`).
 * The read timeout ([ClientSetup.readTimeoutSeconds] configured is derived from client (shared connection pool and proxy), and slow local inference can be adjusted to a large value (#295);
 * If not configured, use the global default (120 seconds). Derivation only occurs once when building a model and does not affect other models.
 */
internal fun ProviderStore.buildModel(cfg: ProviderConfig, apiKey: String?, endpoint: ModelEndpoint?, setup: ClientSetup): ChatModel {
    if (OpenCodeZen.isBridgeModel(cfg, endpoint, listedOf(cfg))) {
        openCodeChatFactory?.invoke(cfg, apiKey, endpoint, setup)?.let { return it }
    }
    val (kind, adapterBase) = adapterFor(cfg, endpoint)
    // Use the current address of the service provider to subscribe and log in (it may have been changed when logging in), and the configuration is stored in the address when adding.
    val baseUrl = if (cfg.kind == ProviderConfig.Kind.Xai) {
        provider(cfg.providerId)?.baseUrl?.takeIf { it.isNotBlank() } ?: adapterBase
    } else adapterBase
    val defaultHttp = http
    val http = setup.readTimeoutSeconds
        ?.takeIf { it in MODEL_READ_TIMEOUT_SECONDS }
        ?.let { seconds -> defaultHttp.newBuilder().readTimeout(seconds.toLong(), TimeUnit.SECONDS).build() }
        ?: defaultHttp
    return when (kind) {
        ProviderConfig.Kind.OpenAiCompat ->
            OpenAiCompatModel(
                baseUrl, apiKey, cfg.model, cfg.capabilities, http, endpoint?.reasoningField, setup.headers,
                reasoningEffort = setup.reasoningEffort,
                keySupplier = { activeApiKey(cfg.providerId) },
                onKeyRejected = { key, retryMs, status ->
                    KeyPoolManager.shared.markRejected(cfg.providerId, key, status, retryMs)
                }
            )
        ProviderConfig.Kind.Anthropic -> AnthropicModel(
            baseUrl, apiKey.orEmpty(), cfg.model, cfg.capabilities, http,
            maxTokens = setup.maxOutputTokens,
            headers = setup.headers, reasoningEffort = setup.reasoningEffort, thinkingTypes = setup.thinkingTypes,
        )
        ProviderConfig.Kind.Gemini ->
            GeminiModel(
                baseUrl, apiKey.orEmpty(), cfg.model, cfg.capabilities, http, setup.headers, setup.maxOutputTokens,
                reasoningEffort = setup.reasoningEffort,
                keySupplier = { activeApiKey(cfg.providerId) },
                onKeyRejected = { key, retryMs, status ->
                    KeyPoolManager.shared.markRejected(cfg.providerId, key, status, retryMs)
                }
            )
        ProviderConfig.Kind.OpenAiResponses ->
            ResponsesModel(baseUrl, BearerToken.fixed(apiKey), cfg.model, cfg.capabilities, http, headers = setup.headers,
                reasoningEffort = setup.reasoningEffort, serviceTier = setup.serviceTier)
        ProviderConfig.Kind.ChatGpt ->
            ResponsesModel(baseUrl, tokensFor(cfg.providerId), cfg.model, cfg.capabilities, http, chatGptPlan = true, headers = setup.headers,
                reasoningEffort = setup.reasoningEffort, serviceTier = setup.serviceTier)
        ProviderConfig.Kind.Xai ->
            ResponsesModel(baseUrl, accountTokensFor(cfg.providerId), cfg.model, cfg.capabilities, http, headers = setup.headers,
                reasoningEffort = setup.reasoningEffort, accountLogin = XAI_ACCOUNT)
    }
}
