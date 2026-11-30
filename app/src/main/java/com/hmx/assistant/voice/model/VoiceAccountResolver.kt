package com.hmx.assistant.voice.model

import com.hmx.assistant.core.model.KeyPoolManager
import com.hmx.assistant.settings.Provider
import com.hmx.assistant.settings.ProviderStore
import com.hmx.assistant.settings.activeApiKey
import com.hmx.assistant.settings.clientHeaders
import com.hmx.assistant.settings.hasKey
import com.hmx.assistant.settings.providerKey
import com.hmx.assistant.settings.providerKeys
import com.hmx.assistant.core.model.keyRejectionOf
import com.hmx.assistant.core.model.withKeyRotation
import kotlinx.coroutines.CancellationException
import java.security.MessageDigest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface VoiceProviderAccountSource {
    fun provider(id: String): Provider?
    fun activeApiKey(id: String): String?
    fun hasKey(id: String): Boolean
    fun keyRevision(id: String): Long
    fun headers(provider: Provider): Map<String, String>
    /** There are several keys in this key pool; if there is only one key, there is no need to rotate it. */
    fun keyCount(id: String): Int = 1
    /** Rejected by the upstream [key]: Accounting in the same place as the dialogue model (429 cooldown, 401/403 exhaustion), see [KeyPoolManager.markRejected]. */
    fun rejectKey(id: String, key: String, status: Int, retryAfterMs: Long?) {}
}

class ProviderStoreVoiceAccountSource(private val store: ProviderStore) : VoiceProviderAccountSource {
    override fun provider(id: String): Provider? = store.provider(id)

    override fun activeApiKey(id: String): String? =
        store.activeApiKey(id) ?: store.providerKey(id)?.let { KeyPoolManager.shared.parseKeys(it).firstOrNull() }

    override fun hasKey(id: String): Boolean = store.hasKey(id)
    override fun keyRevision(id: String): Long = store.providerKeyRevisions.value[id] ?: 0L
    override fun headers(provider: Provider): Map<String, String> = store.clientHeaders(provider)
    override fun keyCount(id: String): Int = store.providerKeys(id).size
    override fun rejectKey(id: String, key: String, status: Int, retryAfterMs: Long?) =
        KeyPoolManager.shared.markRejected(id, key, status, retryAfterMs)
}

sealed interface ResolvedAccount {
    val credentials: VoiceCredentials
    val credentialsConfigured: Boolean
    val configurationFingerprint: String

    data class ExistingProvider(
        val provider: Provider,
        override val credentials: VoiceCredentials,
        val headers: Map<String, String>,
        val keyRevision: Long,
        override val credentialsConfigured: Boolean = credentials.configured,
    ) : ResolvedAccount {
        override val configurationFingerprint: String
            get() = VoiceFingerprints.account(
                "provider:${provider.id}|${provider.kind}|${provider.baseUrl}|${provider.sessionHeader.orEmpty()}|$keyRevision",
            )

        override fun toString(): String =
            "ExistingProvider(providerId=${provider.id}, baseUrl=${provider.baseUrl}, keyRevision=$keyRevision, configured=$credentialsConfigured)"
    }

    data class VoiceOwned(
        val secretId: String,
        override val credentials: VoiceCredentials,
        override val credentialsConfigured: Boolean = credentials.configured,
        val configurationToken: String = "configured",
    ) : ResolvedAccount {
        override val configurationFingerprint: String
            get() = VoiceFingerprints.account("owned:$secretId|$configurationToken")

        override fun toString(): String = "VoiceOwned(secretId=$secretId, configured=$credentialsConfigured)"
    }

    data object None : ResolvedAccount {
        override val credentials: VoiceCredentials = VoiceCredentials()
        override val credentialsConfigured: Boolean = true
        override val configurationFingerprint: String = VoiceFingerprints.account("none")
    }
}

data class ResolvedVoiceModel(
    val service: VoiceService,
    val model: VoiceModel,
    val account: ResolvedAccount,
    val configurationFingerprint: String,
)

class VoiceAccountResolver(
    private val providers: VoiceProviderAccountSource,
    private val owned: VoiceOwnedAccountSource,
) {
    constructor(store: ProviderStore, owned: VoiceOwnedAccountSource) :
        this(ProviderStoreVoiceAccountSource(store), owned)

    fun resolve(service: VoiceService): ResolvedAccount = when (val source = service.account) {
        is VoiceAccount.ExistingProvider -> {
            val provider = providers.provider(source.providerId) ?: throw VoiceModelError.MissingAccount(source.providerId)
            ResolvedAccount.ExistingProvider(
                provider = provider,
                credentials = VoiceCredentials(apiKey = providers.activeApiKey(provider.id).orEmpty()),
                headers = providers.headers(provider),
                keyRevision = providers.keyRevision(provider.id),
                credentialsConfigured = providers.hasKey(provider.id),
            )
        }
        is VoiceAccount.VoiceOwned -> {
            val credentials = owned.read(source.secretId) ?: throw VoiceModelError.MissingCredentials()
            ResolvedAccount.VoiceOwned(
                secretId = source.secretId,
                credentials = credentials,
                configurationToken = owned.configurationToken(source.secretId),
            )
        }
        VoiceAccount.None -> ResolvedAccount.None
    }

    fun resolve(service: VoiceService, model: VoiceModel): ResolvedVoiceModel {
        if (service.id != model.serviceId) throw VoiceModelError.IncompleteConfig("Voice model belongs to another service")
        val account = resolve(service)
        return ResolvedVoiceModel(
            service = service,
            model = model,
            account = account,
            configurationFingerprint = configurationFingerprint(service, model),
        )
    }

    /** [model] The borrowed conversation provider key pool contains more than one key and is worth rotating. There is only one voice service with its own key. */
    fun pooled(model: ResolvedVoiceModel): Boolean =
        (model.account as? ResolvedAccount.ExistingProvider)?.let { providers.keyCount(it.provider.id) > 1 } == true

    /**
     * Send a request using the account of [model]. If you borrow the account of the dialogue service provider, use that company's key pool, and share the same key, the same polling, and the dialogue model.
     * The same cooldown: Each time you request to take a handful from the pool, if it is rejected (429/401/403, see [keyRejectionOf]), the account will be recorded according to the dialogue, and the next one in the pool will be reissued.
     * At most once per hand ([withKeyRotation]). When [mayRetry] is false (for example, the voice has been handed over during streaming reading), the key will not be changed and resent.
     * The voice service with its own key is sent once as it is.
     */
    suspend fun <T> withPooledKey(
        model: ResolvedVoiceModel,
        mayRetry: () -> Boolean = { true },
        send: suspend (ResolvedVoiceModel) -> T,
    ): T {
        val account = model.account as? ResolvedAccount.ExistingProvider ?: return send(model)
        val providerId = account.provider.id
        val resolvedKey = account.credentials.apiKey.ifBlank { null }
        val result = withKeyRotation(
            // Like keySupplier of the dialogue model, each request is fetched: polling, skipping the cool-down key are all done in the pool
            nextKey = { providers.activeApiKey(providerId) ?: resolvedKey },
            rejected = { key, retryAfterMs, status -> providers.rejectKey(providerId, key, status, retryAfterMs) },
            rejectionOf = { outcome: Result<T> ->
                outcome.exceptionOrNull()?.takeIf { mayRetry() }?.let(::keyRejectionOf)
            },
            send = { key ->
                val keyed = model.copy(account = account.copy(credentials = VoiceCredentials(apiKey = key.orEmpty())))
                try {
                    Result.success(send(keyed))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            },
        )
        return result.getOrThrow()
    }

    /**
     * Non-decrypting configuration fingerprint for [model] under [service]. Used by probe gating and UI probe
     * state so that no secret plaintext is ever read just to display or compare progress; decryption stays at
     * connection time only. For provider accounts it keys on the provider's public fields and key revision, and
     * for owned accounts on the secret id and the ciphertext token, never the decrypted credentials.
     */
    fun configurationFingerprint(service: VoiceService, model: VoiceModel): String {
        val accountFingerprint: String
        val providerBaseUrl: String?
        when (val source = service.account) {
            is VoiceAccount.ExistingProvider -> {
                val provider = providers.provider(source.providerId)
                    ?: throw VoiceModelError.MissingAccount(source.providerId)
                accountFingerprint = VoiceFingerprints.account(
                    "provider:${provider.id}|${provider.kind}|${provider.baseUrl}|${provider.sessionHeader.orEmpty()}|${providers.keyRevision(provider.id)}",
                )
                providerBaseUrl = provider.baseUrl
            }
            is VoiceAccount.VoiceOwned -> {
                accountFingerprint = VoiceFingerprints.account("owned:${source.secretId}|${owned.configurationToken(source.secretId)}")
                providerBaseUrl = null
            }
            VoiceAccount.None -> {
                accountFingerprint = VoiceFingerprints.account("none")
                providerBaseUrl = null
            }
        }
        return VoiceFingerprints.model(accountFingerprint, providerBaseUrl, model)
    }

    /** Non-decrypting credential-presence check for UI/profile display; never reads secret plaintext. */
    fun credentialsConfigured(service: VoiceService): Boolean = when (val source = service.account) {
        is VoiceAccount.ExistingProvider -> providers.hasKey(source.providerId)
        is VoiceAccount.VoiceOwned -> owned.configurationToken(source.secretId).isNotBlank()
        VoiceAccount.None -> true
    }
}

private object VoiceFingerprints {
    private val json = Json

    fun account(value: String): String = sha256(value)

    fun model(accountFingerprint: String, providerBaseUrl: String?, model: VoiceModel): String {
        val accountEndpoint = providerBaseUrl
            ?: listOfNotNull(model.stt?.endpoint, model.tts?.endpoint, model.realtime?.endpoint).joinToString("|")
        return sha256(accountFingerprint + "|" + accountEndpoint + "|" + json.encodeToString(model))
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
