package com.hmx.assistant.settings

import com.hmx.assistant.core.model.ApiKeyText
import com.hmx.assistant.core.model.KeyPoolManager
import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.GeminiTtsModel
import com.hmx.assistant.core.model.OpenAiSpeechModel
import com.hmx.assistant.core.model.TtsCapabilities
import com.hmx.assistant.core.model.TtsModel
import com.hmx.assistant.core.model.GeminiImageModel
import com.hmx.assistant.core.model.ImageCapabilities
import com.hmx.assistant.core.model.ImageModel
import com.hmx.assistant.core.model.OpenAiImagesModel
import com.hmx.assistant.core.model.VideoEndpoint
import com.hmx.assistant.core.model.VideoModel
import com.hmx.assistant.core.model.ListFailure
import com.hmx.assistant.core.model.ListedModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelCatalog
import com.hmx.assistant.core.model.ModelEndpoint
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.ModelListResult
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.core.model.ModelSession
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.search.GoogleGroundingSearch
import com.hmx.assistant.core.search.WebSearch
import com.hmx.assistant.core.model.usage.ProactiveBudget
import com.hmx.assistant.core.proactive.ProactiveCall
import com.hmx.assistant.core.proactive.TargetedModel
import com.hmx.assistant.core.proactive.TriageTarget
import com.hmx.assistant.core.model.usage.DeepSeekPriceTable
import com.hmx.assistant.core.model.usage.UsagePurpose
import com.hmx.assistant.core.model.usage.UsageSource
import com.hmx.assistant.core.model.usage.metered
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.TimeUnit
import com.hmx.assistant.settings.ProviderStore.GroundingTarget
import com.hmx.assistant.settings.ProviderStore.Companion.http
import com.hmx.assistant.settings.ProviderStore.Companion.modelHttp
import com.hmx.assistant.settings.ProviderStore.Companion.PROBE_ID
import com.hmx.assistant.settings.ProviderStore.Companion.PROBE_SYSTEM
import com.hmx.assistant.settings.ProviderStore.Companion.PROBE_TEXT
import com.hmx.assistant.settings.ProviderStore.Companion.PROBE_TOOL
import com.hmx.assistant.settings.ProviderStore.Companion.PROBE_MAX_TOKENS
import com.hmx.assistant.settings.ProviderStore.Companion.adapterFor
import com.hmx.assistant.settings.ProviderStore.Companion.get

// Provider Storage: Active Task Measurement, Search Grounding, Speech and Image Models, Detection and Column Models
/**
 * Model used for active abilities: lightweight model, main model is used when not available; usage is recorded under the name [UsagePurpose.Proactive].
 * Before each request, only the active capability's own daily budget is checked (see [ProactiveBudget]). If not checked, it will not account for the service provider's daily budget.
 */
fun ProviderStore.proactiveModel(session: ModelSession = ModelSession.fresh(), call: ProactiveCall = ProactiveCall.Triage): ChatModel? =
    proactiveTargeted(call, session)?.model

/** [proactiveModel] The service providers and models that are actually used (also lightweight first, then the main model); do not build models or read Key. The interface asks the user to confirm accordingly. */
fun ProviderStore.proactiveTarget(): TriageTarget? = proactiveConfig()?.let { (_, cfg) -> targetOf(cfg) }

/**
 * The model of the active capability (same as [proactiveModel]), together with the service provider and model corresponding to the configuration used to build it: both come from the same read configuration.
 * Check the target for approval before sending the request. If the model is changed in the middle, the notification text will not be sent to the one that has not agreed.
 * [call] is what kind of request to send this time: the upper limit of the reply is determined by it (see [ProactiveModelSetup]). There is no default value: if you leave it out, the long reply types will secretly use the short upper limit.
 */
fun ProviderStore.proactiveTargeted(call: ProactiveCall, session: ModelSession = ModelSession.fresh()): TargetedModel? =
    proactiveConfig()?.let { (role, cfg) ->
        TargetedModel(targetOf(cfg), meteredWith(cfg, role, session, UsagePurpose.Proactive, ::checkProactiveBudget, call, ::checkProactiveRetry))
    }

/** The configuration used for the active ability and its purpose: lightweight model, use the main model when not available. Read configuration only once. */
internal fun ProviderStore.proactiveConfig(): Pair<ModelRole, ProviderConfig>? =
    configFor(ModelRole.Light)?.let { ModelRole.Light to it } ?: configFor(ModelRole.Main)?.let { ModelRole.Main to it }

internal fun ProviderStore.targetOf(cfg: ProviderConfig) = TriageTarget(cfg.providerId, provider(cfg.providerId)?.name ?: cfg.name, cfg.model)

/** Use [cfg](the config already fetched for [role]) to build a model and set up the measurement. [effortOverride] is the thinking position of each member of the group. */
internal fun ProviderStore.meteredWith(
    cfg: ProviderConfig, role: ModelRole, session: ModelSession, purpose: UsagePurpose, beforeCall: (UsageSource) -> Unit,
    call: ProactiveCall = ProactiveCall.Triage,
    beforeRetry: (UsageSource, Int) -> Unit = { _, _ -> },
    effortOverride: String? = null,
    useRoleEffort: Boolean = true,
): ChatModel {
    val p = provider(cfg.providerId)
    val listed = listedOf(cfg)
    val source = UsageSource(cfg.providerId, p?.name ?: cfg.name, cfg.model, purpose,
        deepSeekDirect = DeepSeekPriceTable.isOfficialEndpoint(adapterFor(cfg, listed?.endpoint).second))
    val settings = p?.contextSettings?.get(cfg.model)
    val configured = if (settings == null) cfg.copy(capabilities = cfg.capabilities.copy(
        compactionEveryRounds = TEMP_COMPACTION_EVERY_ROUNDS,
    )) else cfg.copy(capabilities = cfg.capabilities.copy(
        contextTokens = settings.windowTokens ?: cfg.capabilities.contextTokens,
        compactionTriggerTokens = settings.triggerTokens,
        compactionEveryRounds = TEMP_COMPACTION_EVERY_ROUNDS,
    ))
    val roleEffort = if (useRoleEffort) effortOverride ?: _roles.value.reasoningEffort(role) else effortOverride
    // Active ability: consider taking the lowest level specified by the service provider; there are additional upper limits for the two requests with short replies (see ProactiveModelSetup)
    val (effort, cap) = if (purpose == UsagePurpose.Proactive) {
        ProactiveModelSetup.of(adapterFor(cfg, listed?.endpoint).first, ReasoningOptions.of(cfg, listed), roleEffort, call)
    } else roleEffort to null
    return modelFactory(configured, apiKey(cfg.id), listed?.endpoint, ClientSetup(
        headers(p?.sessionHeader, session), maxOutputTokens = cap, reasoningEffort = effort,
        thinkingTypes = listed?.thinkingTypes, readTimeoutSeconds = settings?.readTimeoutSeconds,
        serviceTier = p?.requestedServiceTier(cfg.model, listed?.endpoint),
    )).metered(source, usage, beforeRetry = beforeRetry, beforeCall = beforeCall)
}

/**
 * A call to an active ability only checks its own daily budget: the entire hard cap (Token cap, and the number of requests that follow it, see [ProactiveBudget.check]).
 * Only part of it is used for judgment, that is [com.hmx.assistant.proactive.TriageRunner] Stop yourself first, not here.
 */
@Suppress("UNUSED_PARAMETER")
internal fun ProviderStore.checkProactiveBudget(source: UsageSource) = ProactiveBudget.check(proactiveUsage(), proactiveLimit(), proactiveCalls())

/**
 * Before sending another request in the same call: [started] that have been sent in this call have not yet been recorded in the ledger, add them and check again.
 * Otherwise, when there is only the last quota left, compatible retries in one call will push the upper limit.
 */
@Suppress("UNUSED_PARAMETER")
internal fun ProviderStore.checkProactiveRetry(source: UsageSource, started: Int) =
    ProactiveBudget.check(proactiveUsage(), proactiveLimit(), proactiveCalls() + started)

/** Returns a stored Gemini Developer API key (`Kind.Gemini` only). */
fun ProviderStore.geminiDeveloperApiKey(): String? {
    return synchronized(this) {
        fun validKey(providerId: String): String? = providerKey(providerId)
            ?.trim()
            ?.takeIf { it.isNotBlank() && ApiKeyText.isHeaderLegal(it) && it.all { ch -> ch.code in 33..126 } }
        val mainCfg = configFor(ModelRole.Main)
        if (mainCfg?.kind == ProviderConfig.Kind.Gemini) {
            validKey(mainCfg.providerId)?.let { return it }
        }
        return _providers.value
            .asSequence()
            .filter { it.kind == ProviderConfig.Kind.Gemini }
            .firstNotNullOfOrNull { validKey(it.id) }
    }
}

internal fun ProviderStore.resolveGrounding(): GroundingTarget? {
    val cfg = configFor(ModelRole.Main) ?: return null
    val p = provider(cfg.providerId)
    val providerName = p?.name?.ifBlank { null } ?: ProviderConnection.displayName(cfg)
    val endpoint = listedOf(cfg)?.endpoint
    val (kind, baseUrl) = adapterFor(cfg, endpoint)
    return when (kind) {
        ProviderConfig.Kind.Gemini -> {
            val key = apiKey(cfg.id)?.trim().orEmpty()
            val cleanModel = cfg.model.trim().removePrefix("models/").trim()
            val cleanBase = baseUrl.trim()
            val validUrl = cleanBase.isNotEmpty() &&
                cleanModel.isNotEmpty() &&
                (cleanBase.trimEnd('/') + "/v1beta/models/$cleanModel:generateContent").toHttpUrlOrNull() != null
            if (key.isBlank() || !ApiKeyText.isHeaderLegal(key) || !validUrl) {
                GroundingTarget.Unsupported(providerName)
            } else {
                GroundingTarget.Gemini(providerName, cleanBase, key, cfg.model, p?.sessionHeader)
            }
        }
        else -> GroundingTarget.Unsupported(providerName)
    }
}

/** Whether Google Search grounding is available for the active main model. */
fun ProviderStore.groundingStatus(): GroundingStatus = when (val target = resolveGrounding()) {
    null -> GroundingStatus(available = false, providerName = null)
    is GroundingTarget.Unsupported -> GroundingStatus(available = false, providerName = target.providerName)
    is GroundingTarget.Gemini -> GroundingStatus(available = true, providerName = target.providerName)
}

/** Builds a Google Search grounding client for the main model, or null when unsupported/unconfigured. */
fun ProviderStore.googleGroundingSearch(session: ModelSession = ModelSession.fresh()): WebSearch? =
    when (val target = resolveGrounding()) {
        null, is GroundingTarget.Unsupported -> null
        is GroundingTarget.Gemini -> GoogleGroundingSearch.forGemini(
            baseUrl = target.baseUrl,
            apiKey = target.apiKey,
            model = target.model,
            client = http,
            headers = headers(target.sessionHeader, session),
        )
    }

/**
 * Sound model: The address, Key, and request header are taken from this service provider; the measurement of the conversation model is not included (the reading usage is recorded separately by the caller).
 * When the service provider does not exist or the address is illegal, it is null. Synthesis is slower than a sentence, and the read timeout is set to 120 seconds.
 */
fun ProviderStore.ttsModel(choice: VoiceChoice, capabilities: TtsCapabilities): TtsModel? {
    val p = provider(choice.providerId) ?: return null
    val model = choice.model.trim()
    if (p.baseUrl.trim().toHttpUrlOrNull() == null) return null
    val client = modelHttp.newBuilder().readTimeout(120, TimeUnit.SECONDS).build()
    val header = headers(p.sessionHeader, ModelSession.fresh())
    val key = activeApiKey(p.id) ?: providerKey(p.id)?.let { KeyPoolManager.shared.parseKeys(it).firstOrNull() }
    return when (choice.protocol) {
        TtsProtocol.OpenAiSpeech -> OpenAiSpeechModel(p.baseUrl, key, model, capabilities, client, header)
        TtsProtocol.GeminiTts -> GeminiTtsModel(p.baseUrl, key.orEmpty(), model, capabilities, client, header)
        TtsProtocol.AndroidSystem -> null
    }
}

/**
 * The model used for image generation: address, Key, and request header are all taken from this service provider; the measurement of the conversation model is not included (the image usage is recorded separately by the caller).
 * null when provider, model or protocol is missing. The image is slower than a sentence, and the read timeout is set to 180 seconds.
 */
fun ProviderStore.imageModel(choice: ImageChoice, capabilities: ImageCapabilities): ImageModel? {
    val p = provider(choice.providerId) ?: return null
    if (choice.model.isBlank()) return null
    val client = modelHttp.newBuilder().readTimeout(180, TimeUnit.SECONDS).build()
    val header = headers(p.sessionHeader, ModelSession.fresh())
    val key = providerKey(p.id)
    return when (choice.protocol) {
        ImageProtocol.OpenAiImages -> OpenAiImagesModel(p.baseUrl, key, choice.model, capabilities, client, header)
        ImageProtocol.GeminiImage -> GeminiImageModel(p.baseUrl, key.orEmpty(), choice.model, capabilities, client, header)
    }
}

/**
 * Model for video generation: Only build if you choose a service provider that can generate videos ([VideoProviders.resolve] is Ready);
 * Address, Key, request header to get this service provider, protocol and model capabilities are determined by its [com.hmx.assistant.core.model.VideoBackend].
 * Econometrics without conversational models. When there is no Key or Key contains characters that cannot be put into the request header, it is null. Submission and polling are both short requests, and the results are downloaded separately.
 */
fun ProviderStore.videoModel(choice: VideoChoice?): VideoModel? {
    val ready = VideoProviders.resolve(choice, providers.value) as? VideoSelection.Ready ?: return null
    val p = ready.target.provider
    val key = (activeApiKey(p.id) ?: providerKey(p.id)?.let { KeyPoolManager.shared.parseKeys(it).firstOrNull() })
        ?.trim()?.takeIf { it.isNotEmpty() && ApiKeyText.isHeaderLegal(it) } ?: return null
    val client = modelHttp.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()
    val header = headers(p.sessionHeader, ModelSession.fresh())
    return ready.target.backend.create(VideoEndpoint(p.baseUrl.trim(), key, ready.model, client, header))
}

/**
 * After the user confirms the specified model for testing, [model] is built according to the adapter and request header of the real task,
 * Call it with a parameterless tool ([PROBE_TOOL]); the reply is limited to short (protocol permitting, see [buildModel]).
 * The tool call returned is [ProbeResult.ToolCalled], and the only response is [ProbeResult.NoToolCall]. The request fails and is returned with the error reported by the server as it is.
 * Not measured: These token do not belong to any purpose. Use a new session number that does not belong to any conversation. Timeouts are managed by the caller.
 */
suspend fun ProviderStore.probe(
    kind: ProviderConfig.Kind, baseUrl: String, apiKey: String?, sessionHeader: String?,
    model: String, endpoint: ModelEndpoint?, caps: Capabilities,
    providerId: String = "",
): ProbeResult {
    val probeKey = apiKey?.let { KeyPoolManager.shared.parseKeys(it).firstOrNull() ?: it }
    val cfg = ProviderConfig(PROBE_ID, kind, baseUrl, model, caps.copy(toolCalls = true), providerId = providerId)
    val m = modelFactory(cfg, probeKey, endpoint, ClientSetup(headers(sessionHeader, ModelSession.fresh()), PROBE_MAX_TOKENS))
    return try {
        val reply = m.complete(PROBE_SYSTEM, listOf(Message(Role.User, listOf(Part.Text(PROBE_TEXT)), Author.MAX)), listOf(PROBE_TOOL))
        if (reply.parts.any { it is Part.ToolCall }) ProbeResult.ToolCalled else ProbeResult.NoToolCall
    } catch (e: ModelError) {
        ProbeResult.Failed(e)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ProbeResult.Failed(ModelError.BadResponse(e.message.orEmpty(), e))
    }
}

/** The model last listed by the service provider (individually specified interfaces, stated thinking methods, etc.); check it every time you build a model, and use the new one if it is re-listed. */
internal fun ProviderStore.listedOf(cfg: ProviderConfig): ListedModel? =
    provider(cfg.providerId)?.models?.firstOrNull { it.id == cfg.model }

/** Lists the available models for this provider (see [ModelCatalog]); does not belong to any conversation, declares the session header with a new session number. */
suspend fun ProviderStore.listModels(kind: ProviderConfig.Kind, baseUrl: String, apiKey: String?, sessionHeader: String? = null): ModelListResult {
    val probeKey = apiKey?.let { KeyPoolManager.shared.parseKeys(it).firstOrNull() ?: it }
    return modelLister(kind, baseUrl, probeKey, headers(sessionHeader, ModelSession.fresh()))
}

/** Re-list a model of the connected service provider: use the saved Key; use the access token for subscription login (replace with a new one if it is about to expire). */
suspend fun ProviderStore.listModels(p: Provider): ModelListResult {
    if (p.kind != ProviderConfig.Kind.ChatGpt && p.kind != ProviderConfig.Kind.Xai) {
        val key = activeApiKey(p.id) ?: providerKey(p.id)?.let { KeyPoolManager.shared.parseKeys(it).firstOrNull() }
        return listModels(p.kind, p.baseUrl, key, p.sessionHeader)
    }
    val token = try {
        if (p.kind == ProviderConfig.Kind.ChatGpt) tokensFor(p.id).get(fresh = false) else accountTokensFor(p.id).get(fresh = false)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: ModelError.SignInExpired) {
        return ModelListResult.Failed(ListFailure.Auth)
    } catch (e: ModelError) {
        return ModelListResult.Failed(if (e is ModelError.Network || e is ModelError.Proxy) ListFailure.of(e) else ListFailure.Server)
    }
    val base = provider(p.id)?.baseUrl ?: p.baseUrl
    return listModels(p.kind, base, token, p.sessionHeader)
}
