package com.hmx.assistant.settings.ui.models

import com.hmx.assistant.R
import com.hmx.assistant.core.model.chatgpt.signInWithChatGpt
import com.hmx.assistant.core.model.ApiKeyText
import com.hmx.assistant.core.model.ModelGroup
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.core.net.LocalHosts
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.settings.ModelOption
import com.hmx.assistant.settings.ModelOptions
import com.hmx.assistant.settings.Provider
import com.hmx.assistant.settings.ProviderConfig
import com.hmx.assistant.settings.ProviderConnection
import com.hmx.assistant.settings.ProviderPreset
import com.hmx.assistant.settings.ProviderPresets
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.RoleChoice
import com.hmx.assistant.settings.RoleChoices
import com.hmx.assistant.settings.SignInTarget
import com.hmx.assistant.settings.configFor
import com.hmx.assistant.settings.markVerified
import com.hmx.assistant.settings.openRouterAccount
import com.hmx.assistant.settings.rememberModels
import com.hmx.assistant.voice.SpeechChoice
import com.hmx.assistant.voice.SystemCapability
import com.hmx.assistant.voice.model.VoiceCatalogSnapshot

/** List the progress of a model ("Test and Save" or refresh a provider). */
sealed interface ListState {
    data object Idle : ListState
    data object Running : ListState
    data class Failed(val message: String) : ListState
}

/** Account logged in with ChatGPT: [email] comes from the verified ID token (may be empty); [signedIn] is false after logging out. */
data class ChatGptAccount(val email: String, val signedIn: Boolean)

/**
 * In addition to ChatGPT, those who log in with accounts other than ChatGPT: xAI / Grok use the device code (check the short code in the browser), OpenRouter use the official PKCE authorization (local callback for Key).
 * There is another set of logins for ChatGPT (see [ModelSetupViewModel.signInWithChatGpt]), which is side by side with them on the interface.
 */
enum class AccountProvider(val target: SignInTarget) {
    Xai(SignInTarget.Xai), OpenRouter(SignInTarget.OpenRouter);

    companion object {
        fun of(target: SignInTarget): AccountProvider? = entries.firstOrNull { it.target == target }
    }
}

/** An account to log in to with one account. [label] is the account name shown to others (email, etc., which may be empty); after logging out, [signedIn] is false. Without this service provider, it is null. */
data class SubscriptionAccount(val label: String, val signedIn: Boolean)

/**
 * An account login is in progress or has just failed. When not logging in or failing, [provider] is null.
 * When logging in with a device code, [userCode] is the short code shown to the user, [openUrl] is the verification page that has been checked against the host, and [expiresAtMs] is the time when the short code expires.
 */
data class AccountSignInUi(
    val provider: AccountProvider? = null,
    val running: Boolean = false,
    val userCode: String = "",
    val openUrl: String = "",
    val expiresAtMs: Long = 0,
    val failure: String? = null,
)

/**
 * System capabilities required to log in with an account: open the authorization page in the browser, return to MAX after logging in, and the web page displayed in the browser after the local callback is received.
 * The interface provides (requires Context); if it is not provided in the test, you will not be able to log in.
 */
interface SignInBrowser {
    fun open(url: String)
    fun returnToApp()
    /** The webpage returned to the browser after the callback is processed: [failure] If null is null, it means the login is successful, otherwise it is the reason for failure (the same sentence as on the interface). */
    fun page(failure: String?): String
}

/**
 * "Add Service Provider" form. When [noList] is true, the model was not listed in the last test. You can fill in [model] to continue configuration.
 * [manual] When true, hand-filled model names are also displayed. [name] is the name of the custom service provider (only required for customization, optional, see [providerName]).
 */
data class AddForm(
    val preset: String,
    val kind: ProviderConfig.Kind,
    val baseUrl: String,
    val apiKey: String,
    /**
     * Tips for the latest change to Key: the zero width has been removed, or there are still characters that cannot fit into the request header (including newlines).
     * [ApiKeyText.Notice.IllegalCharacters] cannot be tested or saved.
     */
    val keyNotice: ApiKeyText.Notice = ApiKeyText.Notice.None,
    val test: ListState = ListState.Idle,
    val model: String = "",
    val noList: Boolean = false,
    val name: String = "",
    val manual: Boolean = false,
    val nickname: String = "",
) {
    /** Display the "Model Name" column: No model is listed, or the user needs to fill it in manually. */
    val showModel: Boolean get() = noList || manual

    /** The model name is filled in; it does not count when that column is not displayed. */
    val typedModel: String get() = if (showModel) model.trim() else ""

    val isCloudflare: Boolean get() = preset == "Cloudflare Workers AI"

    val accountId: String
        get() = if (baseUrl.contains("/accounts/") && !baseUrl.contains("{account_id}")) {
            baseUrl.substringAfter("/accounts/").substringBefore("/").trim()
        } else ""

    val isCustom: Boolean get() = preset == ProviderPresets.custom.label

    /** Services running on the user's own machine (see [ProviderPreset.selfHosted]): The address is pre-filled with the default port of the machine and must be able to be changed to that machine. */
    val isSelfHosted: Boolean get() = presetFor(preset).selfHosted

    /** The address needs to be filled in or changed by the user: customized, a service run by oneself, or a preset address with parameters. Cloudflare Displays Account ID inputs individually. */
    val urlEditable: Boolean get() = (isCustom || isSelfHosted || presetFor(preset).urlEditable) && !isCloudflare

    val urlProblem: String?
        get() = when {
            baseUrl.isBlank() -> tr(R.string.model_need_url)
            !baseUrl.trim().startsWith("http://") && !baseUrl.trim().startsWith("https://") -> tr(R.string.model_url_scheme)
            baseUrl.contains("{account_id}") -> tr(R.string.model_url_account_id)
            else -> null
        }

    /** The plain text http is not the address of this machine or the LAN: a reminder, don’t block it (see [LocalHosts]). */
    val unencryptedWarning: String?
        get() = if (urlProblem == null && LocalHosts.unencryptedRemote(baseUrl)) tr(R.string.model_url_unencrypted) else null

    /** For services you run and customized OpenAI compatible interfaces (mostly local services), you don’t need to fill in Key, and the rest are required. */
    val keyRequired: Boolean get() = !isSelfHosted && !(isCustom && kind == ProviderConfig.Kind.OpenAiCompat)

    /** There are characters in Key that cannot be placed in the request header: neither the two save actions can send a request, nor can Key be saved. */
    val keyRejected: Boolean get() = keyNotice == ApiKeyText.Notice.IllegalCharacters

    val canTest: Boolean get() =
        urlProblem == null && !keyRejected && (!keyRequired || apiKey.isNotBlank()) && test != ListState.Running && (!noList || model.isNotBlank())

    /** It can be saved without testing: the address format pair, Key should be Key, and Key should be put into the request header. Different from [canTest], the test progress is not checked and the model name is not required. */
    val canSaveUntested: Boolean get() =
        urlProblem == null && !keyRejected && (!keyRequired || apiKey.isNotBlank()) && test != ListState.Running

    /** The custom address is the official address of a certain service provider (the host name matches, see [ProviderPresets.forHost]): It is recommended to use that default instead. */
    val suggestedPreset: ProviderPreset? get() = if (isCustom && urlProblem == null) ProviderPresets.forHost(baseUrl) else null

    /** The address is the address of [suggestedPreset], but the selected interface type is different from it: it will definitely not work like this. */
    val presetKindMismatch: Boolean
        get() = suggestedPreset?.let { s -> ProviderPresets.forBaseUrl(baseUrl.trim()) == s && kind != s.kind } == true

    /** Take the example of model name, which type of interface to press: if the address matches a certain preset, press that preset, otherwise press the selected interface type. */
    val exampleKind: ProviderConfig.Kind get() = suggestedPreset?.kind ?: kind

    val defaultName: String
        get() = when {
            isCloudflare && accountId.isNotBlank() -> {
                val shortId = if (accountId.length >= 8) "${accountId.take(4)}…${accountId.takeLast(4)}" else accountId
                "$preset ($shortId)"
            }
            else -> ProviderConnection.nameForUrl(baseUrl)
        }

    /**
     * The name used when saving as a service provider: Use the default name for default, use the filled-in name for customization, and use [defaultName] if not filled in.
     * Service providers are grouped according to interface type, address and name. If the same address has different names, there are two service providers (for example, two Key for the same transfer station).
     */
    val providerName: String
        get() = when {
            isCustom -> name.trim().ifEmpty { defaultName }
            isCloudflare -> name.trim().ifEmpty { defaultName }
            else -> preset
        }

    /** This company needs to put the session number in the request header: use it if the selected default is declared; if the customized address matches a certain default, use that default. */
    val sessionHeader: String? get() = presetFor(preset).sessionHeader ?: ProviderPresets.forBaseUrl(baseUrl.trim())?.sessionHeader

    /** The word in this company's own model name (see [ProviderPreset.familyTokens]): Use it if the selected preset is given, otherwise the preset with the matching address will be used. */
    val familyTokens: List<String> get() = presetFor(preset).familyTokens.ifEmpty { ModelOptions.familyOf(baseUrl) }

    companion object {
        fun of(p: ProviderPreset) = AddForm(p.label, p.kind, p.baseUrl, "")
        fun presetFor(label: String): ProviderPreset = ProviderPresets.all.firstOrNull { it.label == label } ?: ProviderPresets.custom
    }
}

/**
 * Configuring the model (when getting started) and setting › All states shared by the model: connected providers, add provider form, three uses.
 * [providers], [configs], [roles] are snapshots of [ProviderStore], [keyed] is the service provider id that has stored Key;
 * [listing] is the progress of each service provider refreshing the list (by service provider id).
 */
data class ModelSetupUi(
    val form: AddForm,
    val formOpen: Boolean = false,
    val providers: List<Provider> = emptyList(),
    val configs: List<ProviderConfig> = emptyList(),
    val roles: RoleChoices = RoleChoices(),
    val groups: List<ModelGroup> = emptyList(),
    val keyed: Set<String> = emptySet(),
    val providerKeyMap: Map<String, List<String>> = emptyMap(),
    val listing: Map<String, ListState> = emptyMap(),
    /** ChatGPT The account number of the service provider; if there is no such service provider, it is null. */
    val chatGptAccount: ChatGptAccount? = null,
    /** Progress of logging in with ChatGPT. */
    val chatGptSignIn: ListState = ListState.Idle,
    /** After successfully logging in for the first time, state once "I am using your ChatGPT package" and click "Got it" to close it. */
    val chatGptWelcome: Boolean = false,
    /** When logging out, ChatGPT did not confirm the logout (the local token has been cleared). */
    val chatGptRevokeUnconfirmed: Boolean = false,
    /** Grok subscription connected; null if not available. */
    val xaiAccount: SubscriptionAccount? = null,
    /** Use the OpenRouter account to authorize the company to connect to; if not, it will be null. */
    val openRouterAccount: SubscriptionAccount? = null,
    /** Login progress of xAI, OpenRouter. */
    val accountSignIn: AccountSignInUi = AccountSignInUi(),
    /** Open the details page of the service provider that you just successfully logged in with your account id: (see account and model, set master model), open it and clear it. */
    val signedInProvider: String? = null,
    /**
     * Instructions when saving the service provider: There is no main model yet, and the recommended one has not been tried and passed (see [ModelSetupViewModel.testAndSave]),
     * Or this company skipped the test and saved it (see [ModelSetupViewModel.saveWithoutTest]). Cleared when the main model is selected.
     */
    val probeNote: String? = null,
    /** The id: interface of the service provider that just saved and recommended the model that failed to pass gives the entrance to "select the main model"; after selecting, clear it. */
    val pickToProbe: String? = null,
    /**
     * Select the page, "Use" panel to save the progress of the model, and click the service provider id. When setting up the main model, try calling it first (see [ModelSetupViewModel.pick]),
     * At this time, it is [ListState.Running]; if it fails, it is [ListState.Failed].
     */
    val manualPick: Map<String, ListState> = emptyMap(),
    /** Test progress of the service provider page, by service provider id and model name. */
    val retest: Map<Pair<String, String>, ListState> = emptyMap(),
    /** Speech-to-text is now an option, and this phone has built-in recognition capabilities (for usage cards and selection pages). */
    val speech: SpeechChoice = SpeechChoice.Auto,
    val systemSpeech: SystemCapability = SystemCapability(available = false, onDevice = false),
    /** Migrated voice directory; null means the old settings are still used. */
    val sttCatalog: VoiceCatalogSnapshot? = null,
    /** The service provider that is taking a short recording for trial transfer is id; if not available, it is null. */
    val speechTesting: String? = null,
) {
    /** The form is always expanded when there is no service provider yet. */
    val showForm: Boolean get() = formOpen || providers.isEmpty()

    /** Once you have selected the main model, you can "next step". */
    val canNext: Boolean get() = roles.hasMain

    /** The configuration actually used for this purpose (when "using the main model", it is the main model; when it is a group, it is the first activated member). */
    fun configFor(role: ModelRole): ProviderConfig? =
        (roles.resolveConfig(role) ?: groups.firstOrNull { it.id == roles.resolveGroup(role) }?.enabledMembers?.firstOrNull()?.configId)
            ?.let { id -> configs.firstOrNull { it.id == id } }

    /** Configuration id corresponds to the configuration; members in the group and selection pages use it. */
    fun configOf(id: String): ProviderConfig? = configs.firstOrNull { it.id == id }

    /** Can the group be used for this purpose (the main model requires all members to support the tool, and to view pictures requires at least one person to be able to read pictures). */
    fun usable(group: ModelGroup, role: ModelRole): Boolean =
        group.usableFor(role) { id -> configOf(id)?.capabilities }

    fun providerOf(cfg: ProviderConfig): Provider? = providers.firstOrNull { it.id == cfg.providerId }

    /** Optional model for conversational purposes. The service provider details also display the TTS model. */
    fun options(p: Provider): List<ModelOption> = ModelOptions.ofProvider(p, configs)

    /** All models of a service provider are arranged first, and the others remain in their original order. */
    fun sortedOptions(p: Provider): List<ModelOption> = ModelOptions.ofProvider(p, configs, includeTts = true)
        .sortedBy { if (rolesOf(p.id, it.id).isNotEmpty()) 0 else 1 }

    /** The actual purpose of using this model (including "using the main model") is in the order of main model, viewing pictures, and lightweight. */
    fun rolesOf(providerId: String, model: String): List<ModelRole> =
        ModelRole.entries.filter { role -> configFor(role)?.let { it.providerId == providerId && it.model == model } == true }

    /** What are the actual uses of this service provider? */
    fun rolesOf(p: Provider): List<ModelRole> = ModelRole.entries.filter { configFor(it)?.providerId == p.id }

    /** This is using a conversational model that includes fallback for each purpose. */
    fun usedChatModels(p: Provider): List<String> =
        roles.referenced.mapNotNull { id -> configs.firstOrNull { it.id == id && it.providerId == p.id }?.model }
            .distinct().filter { it.isNotBlank() }

    /** A hand-filled model that is in use, has no model list, and has not been validated. */
    fun unverified(p: Provider): List<String> = usedChatModels(p).filter(p::untested)

    /**
     * This company skipped the test and saved it directly (see [ModelSetupViewModel.saveWithoutTest]): no models were listed, and none of the models passed the test.
     * The service provider's page accordingly says "it hasn't been tested yet", rather than the general "no model list is provided" - the latter is wrong about it.
     * After that, it will not be counted if the model is listed once or passed once (see [ProviderStore.rememberModels], [ProviderStore.markVerified]).
     */
    fun untested(p: Provider): Boolean = p.savedUntested

    /** The company that logged in with the account has logged out (the tokens of ChatGPT and xAI have been cleared, and the Key of OpenRouter have been deleted). */
    fun signedOut(p: Provider): Boolean = when {
        p.kind == ProviderConfig.Kind.ChatGpt -> chatGptAccount?.signedIn != true
        p.kind == ProviderConfig.Kind.Xai -> xaiAccount?.signedIn != true
        p.signIn != null -> p.id !in keyed
        else -> false
    }

    /** This purpose clearly selects whether this model is used ("use the main model" does not count). */
    fun picked(role: ModelRole, providerId: String, model: String): Boolean {
        val id = (roles[role] as? RoleChoice.Model)?.configId ?: return false
        return configs.firstOrNull { it.id == id }?.let { it.providerId == providerId && it.model == model } == true
    }
}
