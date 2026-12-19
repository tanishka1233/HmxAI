package com.hmx.assistant.settings

import android.content.Context
import com.hmx.assistant.core.agent.GroupWeights
import com.hmx.assistant.core.agent.ModelHealthRegistry
import com.hmx.assistant.core.agent.StickyTable
import com.hmx.assistant.core.model.chatgpt.ChatGptAuth
import com.hmx.assistant.core.model.chatgpt.ChatGptTokens
import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.ClientHeaders
import com.hmx.assistant.core.model.ModelCatalog
import com.hmx.assistant.core.model.ModelEndpoint
import com.hmx.assistant.core.model.ModelGroup
import com.hmx.assistant.core.model.ModelListResult
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.net.NetProxy
import com.hmx.assistant.core.model.oauth.AccountTokens
import com.hmx.assistant.core.model.oauth.OpenRouterAuth
import com.hmx.assistant.core.model.oauth.XaiAuth
import com.hmx.assistant.core.model.usage.ProactiveBudget
import com.hmx.assistant.core.model.usage.UsageSink
import com.hmx.assistant.core.model.usage.metered
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient

/**
 * Service provider, model configuration access and usage selection. The configuration is saved as a JSON file, API Key and [KeyCipher] is encrypted and then saved as another file, one copy for each service provider.
 *
 * There are three layers of user management: which service providers are connected, which model or model group is used for each purpose ([RoleChoices], and which models are in the model group.
 * Model configuration ([ProviderConfig]) is an internal layer: it is created on the spot when you select a model or use it in a group. If it has no purpose or group, it will be deleted.
 * (See [prune]; Key Save according to service provider, delete configuration does not change Key). When selecting a specific model, mark the corresponding ability mark as true (see [choose]).
 *
 * Old version of the file: only model configuration, Key saved by configuration id, when read in, press [ProviderConnection.keyOf] to be classified as a service provider,
 * Key Take any item in that group, and clear Key that was originally saved according to the configuration id (see [migrate]); only the explicitly specified ones are remembered for their purpose.
 * When reading, write down the allocation that is actually effective at that time (see [migrateRoles]). The migrated data will not be moved again, and repeated execution will have no side effects.
 *
 * The model to be called only goes out from [modelFor], and the measurement is applied before going out (see [metered]), and every call is recorded in [usage]:
 * Whoever calls and how many times they are called do not need to keep separate accounts.
 */
class ProviderStore(
    dir: File,
    internal val cipher: KeyCipher,
    internal val usage: UsageSink = UsageSink { _, _ -> },
    /** Query the reported Token of this company for the current local day in real time before each request; daily limits are not enabled by default. */
    internal val dailyUsage: (String) -> Long = { 0L },
    internal val newId: () -> String = { UUID.randomUUID().toString() },
    /** User-Agent to the model service; App to `MAX/<version>`. */
    internal val userAgent: String = "MAX",
    /** Column model: interface type, address, Key, header carried by each request. */
    internal val modelLister: suspend (ProviderConfig.Kind, String, String?, Map<String, String>) -> ModelListResult = ::listAvailable,
    /** "Log in with ChatGPT" authorization service (token exchange, refresh, logout). */
    val chatGptAuth: ChatGptAuth = defaultChatGptAuth,
    /** xAI Subscription login (device code, refresh). */
    val xaiAuth: XaiAuth = defaultXaiAuth,
    /** OpenRouter account authorization (replace Key). */
    val openRouterAuth: OpenRouterAuth = defaultOpenRouterAuth,
    /** Active capabilities have reported Token today (total of all service providers), its daily budget, and the number of requests issued today; read in real time before each request. */
    internal val proactiveUsage: () -> Long = { 0L },
    internal val proactiveLimit: () -> Long = { ProactiveBudget.DEFAULT_DAILY_LIMIT },
    internal val proactiveCalls: () -> Long = { 0L },
    /** You still have external references to configuration outside of roles and groups; the composition root only provides the id set, not letting the settings layer depend on the chat or interface. */
    internal val externalConfigReferences: () -> Set<String> = { emptySet() },
    /**
     * Optional adapter for free OpenCode Zen models. Those cannot be called directly (the public gateway requires the
     * OpenCode client), so when this returns a model it overrides the normal adapter for exactly those configurations.
     */
    internal val openCodeChatFactory: ((ProviderConfig, String?, ModelEndpoint?, ClientSetup) -> ChatModel?)? = null,
    /**
     * Create a callable model: configuration, Key, interface specified separately for this model in the service provider list (if not null, according to the configured interface type and address), request header, etc.
     * When null, use the built-in adapter (replace it with a fake one in the test).
     */
    modelFactory: ((ProviderConfig, String?, ModelEndpoint?, ClientSetup) -> ChatModel)? = null,
) {
    internal val modelFactory: (ProviderConfig, String?, ModelEndpoint?, ClientSetup) -> ChatModel = modelFactory ?: ::buildModel
    /** One copy for each ChatGPT service provider: only one is exchanging tokens at the same time. */
    internal val chatGptTokens = mutableMapOf<String, ChatGptTokens>()
    /** One copy for each subscription account, just like ChatGPT, only one is exchanging tokens at the same time. */
    internal val accountTokens = mutableMapOf<String, AccountTokens>()
    internal val configFile = File(dir, CONFIG_FILE)
    internal val keyFile = File(dir, KEY_FILE)
    internal val chatGptHostFile = File(dir, CHATGPT_HOST_FILE)
    internal val json = Json { ignoreUnknownKeys = true }

    internal val _providers = MutableStateFlow<List<Provider>>(emptyList())
    /** Connected service providers, in order of connection. */
    val providers: StateFlow<List<Provider>> = _providers.asStateFlow()

    // The service provider list may not change when changing Key, and the version number on the quota page will invalidate the old results.
    internal val _providerKeyRevisions = MutableStateFlow<Map<String, Long>>(emptyMap())
    internal val providerKeyRevisions = _providerKeyRevisions.asStateFlow()

    internal val _configs = MutableStateFlow<List<ProviderConfig>>(emptyList())
    val configs: StateFlow<List<ProviderConfig>> = _configs.asStateFlow()

    internal val _roles = MutableStateFlow(RoleChoices())
    /** What is selected for each of the three purposes; the pointed configurations are all in [configs]. */
    val roles: StateFlow<RoleChoices> = _roles.asStateFlow()

    internal val _groups = MutableStateFlow<List<ModelGroup>>(emptyList())
    /** Model groups, in order of creation/save. */
    val groups: StateFlow<List<ModelGroup>> = _groups.asStateFlow()

    /** The health status of group members is shared within the process: cooling the same model of the same service provider once is enough. */
    internal val health = ModelHealthRegistry()
    /** Fixed members of the same conversation, within the process; cleared after restart. */
    internal val sticky = StickyTable()
    /** The cumulative value of weighted polling is shared by group; it is used when each task creates a new pool. */
    internal val weights = GroupWeights()

    /** Service provider id → encrypted Key. */
    internal var keys: Map<String, String> = emptyMap()

    init {
        dir.mkdirs()
        load()
    }

    fun list(): List<ProviderConfig> = _configs.value

    fun provider(id: String): Provider? = _providers.value.firstOrNull { it.id == id }

    internal fun ProviderConfig.canUseForChat(): Boolean = model.isNotBlank()

    internal sealed interface GroundingTarget {
        val providerName: String

        class Gemini(
            override val providerName: String,
            val baseUrl: String,
            val apiKey: String,
            val model: String,
            val sessionHeader: String?,
        ) : GroundingTarget

        class Unsupported(override val providerName: String) : GroundingTarget
    }

    internal fun JsonObject.str(k: String) = this[k]!!.jsonPrimitive.content
    internal fun JsonObject.positiveInt(k: String) = (this[k] as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }
    internal fun JsonObject.positiveLong(k: String) = (this[k] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 }

    /** Gives the process's share of Application. */
    interface Owner {
        val providers: ProviderStore
    }

    /**
     * Save user-selected model usage.
     */
    @Synchronized
    fun use(role: ModelRole, providerId: String, model: String, caps: Capabilities): Boolean {
        val p = provider(providerId) ?: return false
        val name = model.trim()
        if (name.isEmpty()) return false
        val existing = _configs.value.firstOrNull { it.providerId == p.id && it.model == name }
        val config = existing ?: ProviderConfig(newId(), p.kind, p.baseUrl, name, caps, p.name, p.id)
        val selected = if (role == ModelRole.Main) config.copy(capabilities = config.capabilities.copy(toolCalls = true)) else config
        var roles = _roles.value.with(role, RoleChoice.Model(config.id)) ?: return false
        roles.main?.let { roles = roles.copy(mainFallbacks = roles.mainFallbacks - it) }
        val configs = if (existing == null) _configs.value + selected else _configs.value.map {
            if (it.id == existing.id) selected else it
        }
        // Configurations without usage, group or conversation references are deleted (same as [prune]
        val used = roles.referenced + _groups.value.flatMap { g -> g.members.map { it.configId } } + externalConfigReferences()
        return saveRoleSelection(_providers.value, configs.filter { it.id in used }, roles)
    }

    companion object {
        internal const val CONFIG_FILE = "providers.json"
        internal const val KEY_FILE = "provider-keys.json"
        internal const val CHATGPT_HOST_FILE = "chatgpt-host.json"

        /** The old context default value used by each default is used; after the default is changed, the configuration that holds this value is followed by [repairStaleContextDefaults]. */
        internal const val LEGACY_DEFAULT_CONTEXT_TOKENS = 64_000

        /** `use` for each purpose in `uses`: specific model (also recorded as `config`), model group (also recorded as `group`), main model used, or not used. Older versions of the file only have `roles`. */
        internal const val USE_MODEL = "model"
        internal const val USE_GROUP = "group"
        internal const val USE_MAIN = "main"
        internal const val USE_NONE = "none"

        // Even the service provider's client has been NetProxy built: Go to Settings › Network proxy, local machine, LAN address (local model) direct connection
        internal val http by lazy { NetProxy.shared.client(OkHttpClient.Builder().readTimeout(120, TimeUnit.SECONDS)) }

        /** A connection pool shared with the conversation model; other requests from the same service provider (such as speech transcription) also use it. */
        val modelHttp: OkHttpClient get() = http

        /** Column model, account login and token exchange are used: the read timeout is shorter, and the network proxy is also used. */
        internal val shortHttp by lazy { NetProxy.shared.client(OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS)) }

        internal val catalog by lazy { ModelCatalog(shortHttp) }

        internal val defaultChatGptAuth by lazy { ChatGptAuth(shortHttp) }
        internal val defaultOpenRouterAuth by lazy { OpenRouterAuth(shortHttp) }
        internal val defaultXaiAuth by lazy { XaiAuth(shortHttp) }

        /** ChatGPT The name of the service provider (brand name, does not change with the interface language). */
        const val CHATGPT_NAME = "ChatGPT"
        /** The name of the service provider logged in with the xAI account (brand name, does not change with the interface language). It is not the same company as the default "xAI" filled in Key. */
        const val XAI_NAME = "xAI / Grok"
        /** Service providers authorized with OpenRouter account: The name is the same as the default, [Provider.signIn] is marked as this. */
        const val OPENROUTER_NAME = "OpenRouter"
        const val OPENROUTER_SIGN_IN = "openrouter"
        /** What is the name of this login in the error message? */
        internal const val XAI_ACCOUNT = "xAI"

        /**
         * Trial call: temporarily configured id, system prompt, that sentence, trial tool, and upper limit of reply.
         * The upper limit leaves enough for one tool call, along with the thought of the model that must be thought about first (Messages, generateContent include thinking in the upper limit).
         */
        internal const val PROBE_ID = "probe"
        internal const val PROBE_SYSTEM = "This is a connection test. Call the get_time tool now. Do not answer with text."
        internal const val PROBE_TEXT = "What time is it? Use the get_time tool."
        internal val PROBE_TOOL = ToolSpec("get_time", "Returns the current time.", """{"type":"object","properties":{}}""")
        internal const val PROBE_MAX_TOKENS = 1024

        /**
         * Column model interface: OpenAI compatible, Responses, ChatGPT and xAI are all `GET {base}/models` (Bearer; [apiKey] for subscription login is the access token).
         * [headers] with every request (see [ClientHeaders]).
         */
        suspend fun listAvailable(kind: ProviderConfig.Kind, baseUrl: String, apiKey: String?, headers: Map<String, String>): ModelListResult =
            when (kind) {
                ProviderConfig.Kind.OpenAiCompat, ProviderConfig.Kind.OpenAiResponses, ProviderConfig.Kind.ChatGpt, ProviderConfig.Kind.Xai ->
                    catalog.openAiCompat(baseUrl, apiKey, headers)
                ProviderConfig.Kind.Anthropic -> catalog.anthropic(baseUrl, apiKey.orEmpty(), headers)
                ProviderConfig.Kind.Gemini -> catalog.gemini(baseUrl, apiKey.orEmpty(), headers)
            }

        /**
         * Which adapter to use to call this model and what to give it Base URL. Click it both to build a model ([buildModel]) and to set a thinking gear ([ReasoningOptions]).
         * Subscription login (xAI) always uses this interface and does not follow other protocols written in the model list to avoid transferring the subscription to another interface.
         */
        internal fun adapterFor(cfg: ProviderConfig, endpoint: ModelEndpoint?): Pair<ProviderConfig.Kind, String> =
            if (endpoint == null || cfg.kind == ProviderConfig.Kind.Xai) cfg.kind to cfg.baseUrl
            else ProviderConfig.Kind.of(endpoint.protocol) to endpoint.adapterBaseUrl

        /** The copy in the product (App built): configured under files/settings, Key is encrypted with Android keystore, and the usage is recorded to [usage]. */
        fun create(
            context: Context, usage: UsageSink, userAgent: String, dailyUsage: (String) -> Long = { 0L },
            proactiveUsage: () -> Long = { 0L }, proactiveLimit: () -> Long = { ProactiveBudget.DEFAULT_DAILY_LIMIT },
            proactiveCalls: () -> Long = { 0L }, externalConfigReferences: () -> Set<String> = { emptySet() },
            openCodeChatFactory: ((ProviderConfig, String?, ModelEndpoint?, ClientSetup) -> ChatModel?)? = null,
        ): ProviderStore =
            ProviderStore(File(context.applicationContext.filesDir, "settings"), KeystoreKeyCipher(), usage,
                dailyUsage = dailyUsage, userAgent = userAgent, proactiveUsage = proactiveUsage, proactiveLimit = proactiveLimit,
                proactiveCalls = proactiveCalls, externalConfigReferences = externalConfigReferences,
                openCodeChatFactory = openCodeChatFactory)

        /** The share shared among App (given by [Owner]. */
        fun get(context: Context): ProviderStore = (context.applicationContext as? Owner)?.providers
            ?: error("the Application (${context.applicationContext.javaClass.name}) must implement ProviderStore.Owner to give the model settings")
    }
}
