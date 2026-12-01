package com.hmx.assistant.settings

import com.hmx.assistant.core.model.ListedModel
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// Provider storage: connect, remember models, verify status and remove providers
/**
 * Add or replace the model configuration with the same id (the new one must be handed over to [choose], otherwise it will be deleted when no one uses it the next time it is read).
 * The configuration is linked to the service provider pointed by [ProviderConfig.providerId] (the interface type, address, and name are subject to the service provider);
 * If it is not pointed out or does not exist, just look for the corresponding service provider according to the interface type, address and name. If you cannot find it, create a new one.
 * [apiKey] is the service provider's Key:null means not to change, and the empty string means clearing.
 */
fun ProviderStore.save(cfg: ProviderConfig, apiKey: String?) {
    synchronized(this) {
        val p = provider(cfg.providerId) ?: findOrAddProvider(ProviderConnection.displayName(cfg), cfg.kind, cfg.baseUrl)
        val attached = cfg.copy(providerId = p.id, kind = p.kind, baseUrl = p.baseUrl, name = p.name)
        val list = _configs.value
        val i = list.indexOfFirst { it.id == cfg.id }
        if (attached.id in _roles.value.referenced && !attached.canUseForChat()) {
            require(list.getOrNull(i)?.let { it.providerId == p.id && it.model == attached.model } == true)
        }
        _configs.value = if (i >= 0) list.toMutableList().also { it[i] = attached } else list + attached
        if (apiKey != null) setKey(p.id, apiKey)
        writeConfig()
    }
}

/**
 * "Test and save" connects to a service provider: save it (name, interface type, address, Key) and the model listed.
 * If there is already a service provider with the same interface type, address and name, just update that one (change Key, change the list) without adding it repeatedly.
 * When [apiKey] is null, the existing Key will not be changed. [verified] is the model name that was replied to during this trial call, recorded in [Provider.verifiedModels];
 * [typed] is filled in manually by the user and is recorded as [Provider.typedModels].
 * [signIn] is the origin of Key (see [Provider.signIn]): the user fills in Key himself as null, and the authorized one is the mark of that company.
 * The two sources are from different service providers (addresses and names are not merged): authorization will not replace the Key filled in by the user, and only the authorized one will be deleted when logging out.
 * [untested] This is because the user skipped the test and saved it directly (see [Provider.savedUntested]): not a single model was listed, and no attempt was made to call it.
 * There is already this one, and it has been listed as a model or verified as outdated, it will not be re-marked as untested because of this parameter.
 */
fun ProviderStore.connect(
    name: String, kind: ProviderConfig.Kind, baseUrl: String, apiKey: String?, models: List<ListedModel>,
    sessionHeader: String? = ProviderPresets.forBaseUrl(baseUrl)?.sessionHeader,
    verified: Set<String> = emptySet(),
    signIn: String? = null,
    typed: Set<String> = emptySet(),
    untested: Boolean = false,
    nickname: String? = null,
): Provider {
    return synchronized(this) {
        val found = findOrAddProvider(name, kind, baseUrl, signIn)
        // There is no list to save when skipping the test: keep the list that has been listed before. Do not use an empty list to cover the existing list.
        val listed = if (untested && models.isEmpty()) found.models ?: models else models
        val p = found.copy(
            models = listed, sessionHeader = sessionHeader,
            verifiedModels = found.verifiedModels + verified, typedModels = found.typedModels + typed,
            // This time I have not tested it, this company has not verified the model, and has not made a list, so it is "not tested"; in other cases, it is regarded as "tested".
            savedUntested = untested && verified.isEmpty() && found.verifiedModels.isEmpty() && listed.isEmpty(),
            // If you don’t fill in the remark this time, keep the original one; the remark will not be involved in finding the same company (see [Provider.nickname])
            nickname = Provider.cleanNickname(nickname) ?: found.nickname,
        )
        _providers.value = _providers.value.map { if (it.id == p.id) p else it }
        repairUnavailableReasoningEfforts()
        if (apiKey != null) setKey(p.id, apiKey)
        writeConfig()
        return p
    }
}

/** Change the remark of this house (see [Provider.nickname]); if it is empty, the remark will be removed. Just like other changes, change and write the same configuration file in the lock. */
fun ProviderStore.setProviderNickname(providerId: String, nickname: String?) {
    synchronized(this) {
        val p = provider(providerId) ?: return
        val clean = Provider.cleanNickname(nickname)
        if (p.nickname == clean) return
        _providers.value = _providers.value.map {
            if (it.id == providerId) it.copy(nickname = clean) else it
        }
        writeConfig()
    }
}

/** Note the last model listed by the service provider. If it is listed, it means that "not tested" is no longer true (the company that skipped the test and saved it clears the mark here). */
fun ProviderStore.rememberModels(providerId: String, models: List<ListedModel>) {
    synchronized(this) {
        if (provider(providerId) == null) return
        _providers.value = _providers.value.map {
            if (it.id == providerId) it.copy(models = models, savedUntested = false) else it
        }
        repairUnavailableReasoningEfforts()
        writeConfig()
    }
}

/**
 * Note that [model] got a reply from this test call (see [Provider.verifiedModels]).
 * If the test passes, it means that "not tested" is no longer valid. The company that skipped the test and saved it clears the mark here - this model was originally in
 * [Provider.verifiedModels] must also be cleared and cannot be returned directly.
 */
fun ProviderStore.markVerified(providerId: String, model: String) {
    synchronized(this) {
        val p = provider(providerId) ?: return
        if (model in p.verifiedModels && !p.savedUntested) return
        _providers.value = _providers.value.map {
            if (it.id == providerId) it.copy(verifiedModels = it.verifiedModels + model, savedUntested = false) else it
        }
        writeConfig()
    }
}

/** Note down the [model](see [Provider.typedModels]) that the user filled in manually here. */
fun ProviderStore.markTyped(providerId: String, model: String) {
    synchronized(this) {
        val p = provider(providerId) ?: return
        if (model in p.typedModels) return
        _providers.value = _providers.value.map { if (it.id == providerId) it.copy(typedModels = it.typedModels + model) else it }
        writeConfig()
    }
}

/**
 * Delete a service provider: the model configuration below it is deleted together with Key. Use its purpose to return to the default (the main model becomes unselected, not used for viewing pictures, and the main model is used lightly);
 * The interface has already explained which uses need to be re-selected before deleting them. What is deleted is ChatGPT, and the registered client_id is also forgotten (the local identity is retained):
 * Log in and register again next time, and you can change your account.
 */
fun ProviderStore.removeProvider(providerId: String) {
    synchronized(this) {
        if (provider(providerId)?.kind == ProviderConfig.Kind.ChatGpt) {
            writeAtomically(chatGptHostFile, buildJsonObject { put("hostId", chatGptRegistration().first) }.toString())
        }
        _providers.value = _providers.value.filterNot { it.id == providerId }
        val gone = _configs.value.filter { it.providerId == providerId }.map { it.id }.toSet()
        _configs.value = _configs.value.filterNot { it.providerId == providerId }
        // The group loses these members; the group with all the members is deleted and its purpose is returned to the default.
        _groups.value = _groups.value
            .map { g -> g.copy(members = g.members.filterNot { it.configId in gone }) }
            .filter { it.members.isNotEmpty() }
        repairGroupRoles()
        _roles.value = _roles.value.keepOnly(_configs.value.map { it.id }.toSet(), usableGroupIds())
        prune()
        if (providerId in keys) setKey(providerId, "")
        _providerKeyRevisions.value -= providerId
        writeConfig()
    }
}

internal fun ProviderStore.findOrAddProvider(name: String, kind: ProviderConfig.Kind, baseUrl: String, signIn: String? = null): Provider {
    val key = ProviderConnection.keyOf(kind, baseUrl, name)
    _providers.value.firstOrNull { it.key == key && it.signIn == signIn }?.let { return it }
    val p = Provider(newId(), name.trim(), kind, baseUrl.trim(), signIn = signIn)
    _providers.value = _providers.value + p
    return p
}
