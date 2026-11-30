package com.hmx.assistant.settings.ui.models

import com.hmx.assistant.R
import com.hmx.assistant.core.model.chatgpt.ChatGptAuth
import com.hmx.assistant.core.model.chatgpt.SignInException
import com.hmx.assistant.core.model.chatgpt.SignInFailure
import com.hmx.assistant.core.model.chatgpt.signInWithChatGpt
import com.hmx.assistant.core.model.ModelListResult
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.core.model.oauth.AccountSignInException
import com.hmx.assistant.core.model.oauth.AccountSignInFailure
import com.hmx.assistant.core.model.oauth.DeviceChallenge
import com.hmx.assistant.core.model.oauth.OpenRouterAuth
import com.hmx.assistant.core.model.oauth.XaiAuth
import com.hmx.assistant.core.model.oauth.signInWithOpenRouter
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.settings.AccountOutcome
import com.hmx.assistant.settings.DevicePrompt
import com.hmx.assistant.settings.ModelOptions
import com.hmx.assistant.settings.Provider
import com.hmx.assistant.settings.ProviderConfig
import com.hmx.assistant.settings.chatGptProvider
import com.hmx.assistant.settings.chatGptRegistration
import com.hmx.assistant.settings.chatGptSession
import com.hmx.assistant.settings.connectAccount
import com.hmx.assistant.settings.connectChatGpt
import com.hmx.assistant.settings.connectOpenRouter
import com.hmx.assistant.settings.listModels
import com.hmx.assistant.settings.openRouterAccount
import com.hmx.assistant.settings.rememberChatGptClient
import com.hmx.assistant.settings.signOutAccount
import com.hmx.assistant.settings.signOutChatGpt
import com.hmx.assistant.settings.signOutOpenRouter
import com.hmx.assistant.settings.xaiProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Model settings: ChatGPT Log in and out with account
/**
 * Open the browser to log in ChatGPT, change the token after the callback, check, list the model, save (or update) the ChatGPT service provider, return to MAX.
 * If there is no main model yet, select one of its models as the main model. After successful registration for the first time, the amount of the package currently used will be indicated. If it fails, state the reason (and write it down for diagnostic information).
 * Running in [signIns]: When the user logs in in the browser, MAX is in the background and cannot follow the interface.
 */
fun ModelSetupViewModel.signInWithChatGpt() {
    val browser = browser ?: return
    if (_state.value.chatGptSignIn == ListState.Running || signIns.running.value) return
    _state.update { it.copy(chatGptSignIn = ListState.Running, chatGptRevokeUnconfirmed = false) }
    signIns.start {
        val (listProblem, first) = try {
            withContext(io) {
                val (hostId, clientId) = store.chatGptRegistration()
                val existing = store.chatGptProvider()
                val session = signInWithChatGpt(
                    store.chatGptAuth, hostId, clientId, existing?.let { store.chatGptSession(it.id) },
                    openBrowser = browser::open, onRegistered = store::rememberChatGptClient,
                    page = { e -> browser.page(e?.let { ModelsCopy.chatGptFailure(it.reason, it.code) }) },
                )
                val listed = store.listModels(ProviderConfig.Kind.ChatGpt, ChatGptAuth.API_BASE, session.accessToken)
                val p = store.connectChatGpt(session, (listed as? ModelListResult.Ok)?.models ?: existing?.models.orEmpty())
                if (!store.roles.value.hasMain) {
                    val options = ModelOptions.ofProvider(p, store.list())
                    (ModelOptions.defaultMain(options) ?: options.firstOrNull()?.id)?.let { m -> use(ModelRole.Main, p, m, options) }
                }
                (listed as? ModelListResult.Failed)?.let(ModelsCopy::listFailure) to (clientId == null)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val failure = e as? SignInException ?: SignInException(SignInFailure.Network, e.message.orEmpty(), e)
            signIns.recordFailure(failure)
            browser.returnToApp()
            _state.update { it.copy(chatGptSignIn = ListState.Failed(ModelsCopy.chatGptFailure(failure.reason, failure.code))) }
            return@start
        }
        browser.returnToApp()
        val id = store.chatGptProvider()?.id
        _state.update {
            snapshot(it.copy(
                chatGptSignIn = ListState.Idle, chatGptWelcome = first, formOpen = false,
                listing = if (listProblem != null && id != null) it.listing + (id to ListState.Failed(listProblem)) else it.listing - id.orEmpty(),
            ))
        }
    }
}

/** Abandon the ongoing login (the local callback is turned off). */
fun ModelSetupViewModel.cancelChatGptSignIn() {
    signIns.cancel()
    _state.update { it.copy(chatGptSignIn = ListState.Idle) }
}

fun ModelSetupViewModel.dismissChatGptWelcome() = _state.update { it.copy(chatGptWelcome = false) }

/**
 * Log in with the account xAI or OpenRouter:xAI, open the verified verification page in the browser, leave a short code on the interface, and wait for user confirmation;
 * OpenRouter Open the authorization page. After agreeing, return to the local callback and change to a Key belonging to the user.
 * After success, list the models, save this one, select one if there is no main model, and then open its details page ([ModelSetupUi.signedInProvider]).
 * On failure just say the category and error code (and write it down for diagnostic information). Runs in [signIns] like ChatGPT: MAX is in the background when the user is in the browser.
 */
fun ModelSetupViewModel.signInWithAccount(provider: AccountProvider) {
    val browser = browser ?: return
    if (signIns.running.value || _state.value.accountSignIn.running || _state.value.chatGptSignIn == ListState.Running) return
    _state.update { it.copy(accountSignIn = AccountSignInUi(provider = provider, running = true)) }
    val started = signIns.start(
        target = provider.target,
        noticeTitle = tr(R.string.account_signin_notif_title),
        noticeBody = tr(R.string.account_signin_notif_body),
    ) {
        try {
            val (p, failed) = withContext(io) {
                val (p, listed) = when (provider) {
                    AccountProvider.Xai -> connectXai(browser)
                    AccountProvider.OpenRouter -> connectOpenRouter(browser)
                }
                if (!store.roles.value.hasMain) {
                    val options = ModelOptions.ofProvider(p, store.list())
                    (ModelOptions.defaultMain(options) ?: options.firstOrNull()?.id)?.let { m -> use(ModelRole.Main, p, m, options) }
                }
                p to (listed as? ModelListResult.Failed)
            }
            browser.returnToApp()
            _state.update {
                it.copy(listing = if (failed != null) it.listing + (p.id to ListState.Failed(ModelsCopy.listFailure(failed))) else it.listing - p.id)
            }
            signIns.finishAccount(AccountOutcome(provider.target, providerId = p.id))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val failure = e as? AccountSignInException ?: AccountSignInException(AccountSignInFailure.Network, cause = e)
            signIns.recordAccountFailure(provider.name, failure.reason.name, failure.code)
            browser.returnToApp()
            signIns.finishAccount(AccountOutcome(provider.target, failure = ModelsCopy.accountFailure(failure)))
        }
    }
    if (!started) _state.update { it.copy(accountSignIn = AccountSignInUi()) }
}

/** xAI Log in with device code, list models, save (or update) which one. */
internal suspend fun ModelSetupViewModel.connectXai(browser: SignInBrowser): Pair<Provider, ModelListResult> {
    val session = store.xaiAuth.signIn(openBrowser = browser::open, onChallenge = ::publishDevice)
    val existing = store.xaiProvider()
    val listed = store.listModels(ProviderConfig.Kind.Xai, session.apiBase.ifBlank { XaiAuth.API_BASE }, session.accessToken)
    return store.connectAccount(session, (listed as? ModelListResult.Ok)?.models ?: existing?.models.orEmpty()) to listed
}

/** OpenRouter Authorize to change Key, list the models, click OpenRouter to save (or update) which one by default. */
internal suspend fun ModelSetupViewModel.connectOpenRouter(browser: SignInBrowser): Pair<Provider, ModelListResult> {
    val key = signInWithOpenRouter(store.openRouterAuth, browser::open, page = { e -> browser.page(e?.let(ModelsCopy::accountFailure)) })
    val existing = store.openRouterAccount()
    val listed = store.listModels(ProviderConfig.Kind.OpenAiCompat, OpenRouterAuth.API_BASE, key)
    return store.connectOpenRouter(key, (listed as? ModelListResult.Ok)?.models ?: existing?.models.orEmpty()) to listed
}

/** Leave the shortcode on the interface. Opening the browser is done by the login process, so I won’t open it again here. */
internal fun ModelSetupViewModel.publishDevice(c: DeviceChallenge) {
    val openUrl = c.verificationUriComplete ?: c.verificationUri
    val expiresAt = System.currentTimeMillis() + c.expiresInSec * 1000
    // The interface is then displayed via signIns.device (the reconstructed interface can also be received)
    signIns.showDevice(DevicePrompt(c.userCode, openUrl, expiresAt))
}

fun ModelSetupViewModel.cancelAccountSignIn() {
    signIns.cancel()
    _state.update { it.copy(accountSignIn = AccountSignInUi()) }
}

fun ModelSetupViewModel.dismissAccountFailure() = _state.update { it.copy(accountSignIn = AccountSignInUi()) }

/** The details page has been opened. */
fun ModelSetupViewModel.signedInShown() = _state.update { it.copy(signedInProvider = null) }

/** Log out of the account and log in: xAI clear the local token, OpenRouter delete the local token Key; keep the service provider and purpose, log in again and continue using it. */
fun ModelSetupViewModel.signOutAccount(providerId: String) {
    scope.launch {
        withContext(io) {
            val p = store.provider(providerId) ?: return@withContext
            if (p.kind == ProviderConfig.Kind.Xai) store.signOutAccount(providerId) else store.signOutOpenRouter(providerId)
        }
        _state.update { snapshot(it.copy(listing = it.listing - providerId)) }
    }
}

/** Exit ChatGPT Log in: Log out of the server and clear the token locally; the service provider and purpose remain unchanged, and you can continue to use it by logging in again. */
fun ModelSetupViewModel.signOutChatGpt(providerId: String) {
    scope.launch {
        val revoked = withContext(io) { store.signOutChatGpt(providerId) }
        _state.update { snapshot(it.copy(chatGptRevokeUnconfirmed = !revoked, listing = it.listing - providerId)) }
    }
}
