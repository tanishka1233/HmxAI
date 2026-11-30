package com.hmx.assistant.settings

import com.hmx.assistant.core.model.chatgpt.ChatGptAuth
import com.hmx.assistant.core.model.chatgpt.ChatGptSession
import com.hmx.assistant.core.model.chatgpt.ChatGptTokens
import com.hmx.assistant.core.model.oauth.AccountSession
import com.hmx.assistant.core.model.oauth.AccountTokens
import com.hmx.assistant.core.model.oauth.OauthTokenResult
import com.hmx.assistant.core.model.oauth.OpenRouterAuth
import com.hmx.assistant.core.model.oauth.XaiAuth
import com.hmx.assistant.core.model.ListedModel
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import com.hmx.assistant.settings.ProviderStore.Companion.CHATGPT_NAME
import com.hmx.assistant.settings.ProviderStore.Companion.XAI_NAME
import com.hmx.assistant.settings.ProviderStore.Companion.OPENROUTER_NAME
import com.hmx.assistant.settings.ProviderStore.Companion.OPENROUTER_SIGN_IN
import com.hmx.assistant.settings.ProviderStore.Companion.XAI_ACCOUNT
import com.hmx.assistant.settings.ProviderStore.Companion.get

// Service provider storage: ChatGPT, xAI, OpenRouter Account login and token refresh
/** ChatGPT Service provider login (exists in the same place as API Key and is also encrypted); there is no or cannot be solved as null. */
fun ProviderStore.chatGptSession(providerId: String): ChatGptSession? = ChatGptSession.fromJson(providerKey(providerId))

/** Connected ChatGPT service providers (only one). */
fun ProviderStore.chatGptProvider(): Provider? = _providers.value.firstOrNull { it.kind == ProviderConfig.Kind.ChatGpt }

/** Login successful: Save the login and listed models; if there is an existing ChatGPT service provider, update that one. */
fun ProviderStore.connectChatGpt(session: ChatGptSession, models: List<ListedModel>): Provider = synchronized(this) {
    connect(CHATGPT_NAME, ProviderConfig.Kind.ChatGpt, ChatGptAuth.API_BASE, session.toJson(), models) }

/**
 * Log out: first log out the refresh token on the server (clear it even if it cannot be confirmed), and then clear the local token; keep the registration (client_id) and account number, and use them when logging in again.
 * Returns whether the server confirms the logout. The service provider and its model and usage are not moved.
 */
suspend fun ProviderStore.signOutChatGpt(providerId: String): Boolean {
    val s = chatGptSession(providerId) ?: return true
    val revoked = s.refreshToken.isEmpty() || chatGptAuth.revoke(s.clientId, s.refreshToken)
    saveChatGptSession(providerId, s.signedOut())
    return revoked
}

/**
 * The device's local identity at ChatGPT and the client_id registered to it. The logo is generated when it is used for the first time and remains unchanged thereafter; client_id Write it down after registration.
 * Keep it after logging out (it will be used when logging in again without repeated registration), and forget it when deleting ChatGPT service provider. Both are not keys and are stored in clear text.
 */
fun ProviderStore.chatGptRegistration(): Pair<String, String?> {
    return synchronized(this) {
        val saved = runCatching { json.parseToJsonElement(chatGptHostFile.readText()).jsonObject }.getOrNull()
        val host = saved?.get("hostId")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        val client = saved?.get("clientId")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        if (host != null) return host to client
        val fresh = ChatGptAuth.newHostId()
        writeAtomically(chatGptHostFile, buildJsonObject { put("hostId", fresh) }.toString())
        return fresh to null
    }
}

/** Make a note of the registered client_id (note it before changing the token. If the change fails, there is no need to re-register next time). */
fun ProviderStore.rememberChatGptClient(clientId: String) {
    synchronized(this) {
        val host = chatGptRegistration().first
        writeAtomically(chatGptHostFile, buildJsonObject { put("hostId", host); put("clientId", clientId) }.toString())
    }
}

internal fun ProviderStore.saveChatGptSession(providerId: String, session: ChatGptSession) {
    synchronized(this) {
        if (provider(providerId) != null) setKey(providerId, session.toJson())
    }
}

internal fun ProviderStore.tokensFor(providerId: String): ChatGptTokens = synchronized(chatGptTokens) {
    chatGptTokens.getOrPut(providerId) {
        ChatGptTokens(chatGptAuth, { chatGptSession(providerId) }, { saveChatGptSession(providerId, it) })
    }
}

/** The login of the subscription account (exists in the same place as API Key and is also encrypted); there is no or cannot be solved as null. */
fun ProviderStore.accountSession(providerId: String): AccountSession? = AccountSession.fromJson(providerKey(providerId))

fun ProviderStore.xaiProvider(): Provider? = _providers.value.firstOrNull { it.kind == ProviderConfig.Kind.Xai }

/**
 * Login successful: Save login and listed models. There is only one service provider when you log in with the same account, and you will update it when you log in again.
 */
fun ProviderStore.connectAccount(session: AccountSession, models: List<ListedModel>): Provider {
    return synchronized(this) {
        val (name, kind, base) = when (session.provider) {
            XaiAuth.PROVIDER -> Triple(XAI_NAME, ProviderConfig.Kind.Xai, XaiAuth.API_BASE)
            else -> throw IllegalArgumentException("unknown account provider")
        }
        val existing = _providers.value.firstOrNull { it.kind == kind }
        if (existing == null) return connect(name, kind, base, session.toJson(), models)
        val p = existing.copy(name = name, baseUrl = base, models = models)
        _providers.value = _providers.value.map { if (it.id == p.id) p else it }
        _configs.value = _configs.value.map { if (it.providerId == p.id) it.copy(baseUrl = base, name = name) else it }
        setKey(p.id, session.toJson())
        writeConfig()
        return p
    }
}

/** Log out: Only clear the token on this phone. xAI The authorization in the account needs to be disconnected in the settings of xAI. */
fun ProviderStore.signOutAccount(providerId: String) {
    synchronized(this) {
        val s = accountSession(providerId) ?: return
        saveAccount(providerId, s.signedOut())
    }
}

internal fun ProviderStore.saveAccount(providerId: String, session: AccountSession) {
    synchronized(this) {
        if (provider(providerId) == null) return
        setKey(providerId, session.toJson())
        val base = session.apiBase
        if (base.isNotBlank() && provider(providerId)?.baseUrl != base) {
            _providers.value = _providers.value.map { if (it.id == providerId) it.copy(baseUrl = base) else it }
            _configs.value = _configs.value.map { if (it.providerId == providerId) it.copy(baseUrl = base) else it }
            writeConfig()
        }
    }
}

/** The one authorized to connect using OpenRouter account; not null. */
fun ProviderStore.openRouterAccount(): Provider? = _providers.value.firstOrNull { it.signIn == OPENROUTER_SIGN_IN }

/**
 * The authorization has been changed to Key:. Press OpenRouter to save it as an ordinary OpenAI compatible service provider by default (Key encrypted as usual), marked as authorized.
 * The one that has been authorized will update it; the user fills in Key and the OpenRouter will not move, and the two companies coexist.
 */
fun ProviderStore.connectOpenRouter(apiKey: String, models: List<ListedModel>): Provider = synchronized(this) {
    connect(OPENROUTER_NAME, ProviderConfig.Kind.OpenAiCompat, OpenRouterAuth.API_BASE, apiKey, models, signIn = OPENROUTER_SIGN_IN) }

/** Exit OpenRouter Log in: Delete Key on this phone; keep the service provider, model and purpose. OpenRouter The Key over there requires the user to delete it on the Keys page. */
fun ProviderStore.signOutOpenRouter(providerId: String) {
    synchronized(this) {
        if (provider(providerId)?.signIn == OPENROUTER_SIGN_IN && providerId in keys) setKey(providerId, "")
    }
}

/**
 * The token exchanged by refreshing is written back, provided that the saved login has not changed during this period: changing the token has to wait for the network, and the user may have logged out or logged in again.
 * In this way, the old refresh result cannot be overwritten (otherwise, you will be logged back quietly after logging out, or the new login will be overwritten by the old token).
 */
internal fun ProviderStore.saveRefreshed(providerId: String, before: AccountSession, after: AccountSession) {
    synchronized(this) {
        val now = accountSession(providerId) ?: return
        if (now.refreshToken != before.refreshToken || now.accessToken != before.accessToken) return
        saveAccount(providerId, after)
    }
}

internal fun ProviderStore.accountTokensFor(providerId: String): AccountTokens = synchronized(accountTokens) {
    accountTokens.getOrPut(providerId) {
        AccountTokens(
            account = XAI_ACCOUNT,
            refresh = { session ->
                when (session.provider) {
                    XaiAuth.PROVIDER -> xaiAuth.refresh(session)
                    else -> OauthTokenResult.Rejected("unknown", terminal = true)
                }
            },
            load = { accountSession(providerId) },
            save = { before, after -> saveRefreshed(providerId, before, after) },
        )
    }
}
