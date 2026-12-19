package com.hmx.assistant.settings

import com.hmx.assistant.core.model.KeyPoolManager
import com.hmx.assistant.core.model.ModelRole

// Service provider storage: API Key addition, deletion, rotation and quota connection
/** All configuration keys for the service provider (KeyPool). */
fun ProviderStore.providerKeys(providerId: String): List<String> {
    val raw = providerKey(providerId) ?: return emptyList()
    return KeyPoolManager.shared.parseKeys(raw)
}

/** Append new keys to the service provider's key pool. */
fun ProviderStore.addProviderKey(providerId: String, newKey: String) {
    synchronized(this) {
        val current = providerKeys(providerId)
        val added = KeyPoolManager.shared.parseKeys(newKey)
        val combined = (current + added).distinct()
        setKey(providerId, combined.joinToString(", "))
    }
}

/** Removes the specified key from the service provider's key pool. */
fun ProviderStore.removeProviderKey(providerId: String, keyToRemove: String) {
    synchronized(this) {
        val current = providerKeys(providerId)
        val remaining = current.filterNot { it == keyToRemove }
        setKey(providerId, remaining.joinToString(", "))
    }
}

/** The currently active and available keys of the service provider (prioritize automatic polling from KeyPool to avoid current-limiting keys). */
fun ProviderStore.activeApiKey(providerId: String): String? {
    val raw = providerKey(providerId) ?: return null
    KeyPoolManager.shared.register(providerId, raw)
    return KeyPoolManager.shared.getActiveKey(providerId) ?: providerKeys(providerId).firstOrNull()
}

/** This model configures Key of the service provider it belongs to. Dynamically preferentially return healthy active keys from KeyPool. */
fun ProviderStore.apiKey(configId: String): String? =
    _configs.value.firstOrNull { it.id == configId }?.let { activeApiKey(it.providerId) }

/** Service provider's Key original text. If it cannot be unlocked (for example, the keystore is cleared by the system), it will be treated as if there is no Key. */
fun ProviderStore.providerKey(providerId: String): String? {
    val enc = synchronized(this) { keys[providerId] } ?: return null
    return runCatching { String(cipher.decrypt(decode(enc))) }.getOrNull()
}

/** Only configure Key for service providers that still match this quota query. */
internal fun ProviderStore.allowanceKey(provider: Provider, revision: Long): String? = synchronized(this) {
    if (matchesAllowanceConnection(provider, revision)) providerKey(provider.id) else null }

internal fun ProviderStore.matchesAllowanceConnection(provider: Provider, revision: Long): Boolean {
    val current = provider(provider.id) ?: return false
    return current.baseUrl == provider.baseUrl && current.kind == provider.kind && current.signIn == provider.signIn &&
        (_providerKeyRevisions.value[provider.id] ?: 0L) == revision
}

/** This service provider does not have Key stored (local service does not need to be filled in). */
fun ProviderStore.hasKey(providerId: String): Boolean = synchronized(this) { providerId in keys }

internal fun ProviderStore.setKey(providerId: String, apiKey: String) {
    keys = if (apiKey.isEmpty()) keys - providerId else keys + (providerId to encode(cipher.encrypt(apiKey.toByteArray())))
    writeAtomically(keyFile, keysJson())
    val revisions = _providerKeyRevisions.value
    _providerKeyRevisions.value = revisions + (providerId to ((revisions[providerId] ?: 0L) + 1))
    KeyPoolManager.shared.register(providerId, apiKey)
}

/** Replace Key of a service provider (all models below it use this one). */
fun ProviderStore.updateProviderKey(providerId: String, apiKey: String) {
    synchronized(this) {
        if (provider(providerId) != null) setKey(providerId, apiKey)
    }
}

/**
 * Current OpenCode Zen key for the local OpenCode server. When [providerId] is known (the chat model was built from
 * that provider), its current active key is authoritative, including key rotation and removal. Otherwise pick the
 * Zen provider used by the configured roles (or the first Zen provider).
 */
fun ProviderStore.openCodeZenKey(providerId: String? = null): String? {
    val id = if (providerId != null) {
        providerId.takeIf { provider(it) != null }
    } else {
        val zen = _providers.value.filter { OpenCodeZen.isZenEndpoint(it.baseUrl) }
        val preferred = listOf(ModelRole.Main, ModelRole.Vision, ModelRole.Light)
            .mapNotNull { configFor(it)?.providerId }
            .firstOrNull { candidate -> zen.any { it.id == candidate } }
        preferred ?: zen.firstOrNull()?.id
    } ?: return null
    return activeApiKey(id)?.trim()?.takeIf { it.isNotEmpty() }
}
