package com.hmx.assistant.settings.ui.models

import com.hmx.assistant.R
import com.hmx.assistant.core.model.ApiKeyText
import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.KeyPoolManager
import com.hmx.assistant.core.model.ListFailure
import com.hmx.assistant.core.model.ModelEndpoint
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.ModelListResult
import com.hmx.assistant.core.model.ModelRole
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.settings.ModelOptions
import com.hmx.assistant.settings.ProbeResult
import com.hmx.assistant.settings.Provider
import com.hmx.assistant.settings.ProviderConfig
import com.hmx.assistant.settings.ProviderPresets
import com.hmx.assistant.settings.connect
import com.hmx.assistant.settings.isMainModel
import com.hmx.assistant.settings.listModels
import com.hmx.assistant.settings.markTyped
import com.hmx.assistant.settings.markVerified
import com.hmx.assistant.settings.probe
import com.hmx.assistant.settings.providerKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import com.hmx.assistant.settings.ui.models.ModelSetupViewModel.ProbeOutcome
import com.hmx.assistant.settings.ui.models.ModelSetupViewModel.Companion.PROBE_TIMEOUT_MS
import com.hmx.assistant.settings.ui.models.ModelSetupViewModel.Companion.MAX_NAME

// Model settings: adding service provider form, test saving and model detection
fun ModelSetupViewModel.openForm() = _state.update { it.copy(formOpen = true) }

fun ModelSetupViewModel.closeForm() {
    testJob?.cancel()
    _state.update { it.copy(formOpen = false, form = AddForm.of(ProviderPresets.all.first())) }
}

fun ModelSetupViewModel.selectPreset(label: String) {
    val p = AddForm.presetFor(label)
    if (p.label == _state.value.form.preset) return
    val form = _state.value.form
    edit { AddForm.of(p).copy(apiKey = form.apiKey, keyNotice = form.keyNotice) }
}

// If the interface type or address is changed, the "model not listed" last time will not be counted and needs to be listed again.
fun ModelSetupViewModel.setKind(kind: ProviderConfig.Kind) = edit { it.copy(kind = kind, noList = false) }

fun ModelSetupViewModel.setBaseUrl(url: String) = edit { it.copy(baseUrl = url, noList = false) }

fun ModelSetupViewModel.setAccountId(input: String) {
    val trimmed = input.trim()
    val accountId = when {
        trimmed.contains("/accounts/") -> trimmed.substringAfter("/accounts/").substringBefore("/").trim()
        trimmed.contains("dash.cloudflare.com/") -> trimmed.substringAfter("dash.cloudflare.com/").substringBefore("/").trim()
        else -> trimmed
    }
    val newUrl = if (accountId.isBlank()) {
        "https://api.cloudflare.com/client/v4/accounts/{account_id}/ai/v1"
    } else {
        "https://api.cloudflare.com/client/v4/accounts/$accountId/ai/v1"
    }
    setBaseUrl(newUrl)
}

/** Paste or change Key: verbatim to remove the zero-width; leave newlines and other characters that do not fit in the request header as is and mark them immediately. */
fun ModelSetupViewModel.setApiKey(key: String) {
    val accepted = ApiKeyText.accept(key)
    edit { it.copy(apiKey = accepted.text, keyNotice = accepted.notice) }
}

fun ModelSetupViewModel.setModel(model: String) = edit { it.copy(model = model) }

/** "Manually fill in the model name": Display the model name column when it is opened; clear it when it is closed (the column is always there when the model is not listed). */
fun ModelSetupViewModel.setManual(on: Boolean) = edit { it.copy(manual = on, model = if (on || it.noList) it.model else "") }

// Truncate by character (code point), do not cut emoji into half
fun ModelSetupViewModel.setName(name: String) = edit {
    val n = name.codePointCount(0, name.length)
    it.copy(name = if (n <= MAX_NAME) name else name.substring(0, name.offsetByCodePoints(0, MAX_NAME)))
}

fun ModelSetupViewModel.setNickname(nickname: String) = edit { it.copy(nickname = nicknameInput(nickname)) }

/** When entering comments, cut off the characters (code points) to [Provider.MAX_NICKNAME]; only use them when the beginning and end are blank (see [Provider.cleanNickname]). */
internal fun nicknameInput(text: String): String {
    val n = text.codePointCount(0, text.length)
    return if (n <= Provider.MAX_NICKNAME) text else text.substring(0, text.offsetByCodePoints(0, Provider.MAX_NICKNAME))
}

/** The connection information has changed: the ongoing test and the last failure reason are invalid. */
internal fun ModelSetupViewModel.edit(change: (AddForm) -> AddForm) {
    testJob?.cancel()
    _state.update { it.copy(form = change(it.form).copy(test = ListState.Idle)) }
}

/**
 * Test and save: If the model is listed, save the service provider and list (if it cannot be listed, please fill it in manually, or [saveWithoutTest] save it first).
 * If there is already a main model, only the model will be listed and no dialogue request will be sent. When there is no main model yet (first time starting, first company), pick a candidate: use it if you fill in the model name by hand.
 * Otherwise, press [ModelOptions.defaultMain] to no longer use the first dialogue model (the one marked TTS does not count); let it call the tool once (see [verifyMain]),
 * If the model passes, the master model will be saved; if the service provider fails, the master model will still be saved. If the master model is not determined, explain the reason and provide the entrance to "select the master model" ([ModelSetupUi.pickToProbe]).
 */
fun ModelSetupViewModel.testAndSave() {
    val f = _state.value.form
    if (!f.canTest) return
    val key = headerKey(f.apiKey) ?: return rejectKey()
    testJob?.cancel()
    _state.update { it.copy(form = it.form.copy(test = ListState.Running), probeNote = null, pickToProbe = null) }
    testJob = scope.launch {
        val baseUrl = f.baseUrl.trim()
        val typed = f.typedModel
        val models = when (val r = listSafely { store.listModels(f.kind, baseUrl, key.ifEmpty { null }, f.sessionHeader) }) {
            is ModelListResult.Ok -> r.models
            is ModelListResult.Failed -> {
                if (r.reason != ListFailure.NotSupported) {
                    _state.update { it.copy(form = it.form.copy(test = ListState.Failed(listMessage(r)), manual = true)) }
                    return@launch
                }
                emptyList()
            }
        }
        if (models.isEmpty()) {
            _state.update { it.copy(form = it.form.copy(test = ListState.Idle, noList = true)) }
            return@launch
        }
        val saved = try {
            withContext(io) {
                store.connect(
                    f.providerName, f.kind, baseUrl, key, models, f.sessionHeader,
                    typed = setOfNotNull(typed.takeIf { it.isNotEmpty() && models.none { model -> model.id == it } }),
                    nickname = f.nickname,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(form = it.form.copy(test = ListState.Failed(listFailureText(e)))) }
            return@launch
        }
        var note: String? = null
        if (!store.roles.value.hasMain) {
            val options = ModelOptions.ofProvider(saved, store.list())
            // If it is filled in by hand and it is stated in the list that MAX cannot be adjusted (it is not in options), do not try it.
            val candidate = typed.takeIf { t -> t.isNotBlank() && (models.none { it.id == t } || options.any { it.id == t }) }
                ?: ModelOptions.defaultMain(options, f.familyTokens) ?: options.firstOrNull()?.id
            if (candidate != null) {
                val problem = verifyMain(saved, candidate)
                if (problem == null) {
                    withContext(io) { store.provider(saved.id)?.let { use(ModelRole.Main, it, candidate, options) } }
                } else {
                    note = tr(R.string.model_saved_no_main, problem)
                }
            }
        }
        _state.update {
            snapshot(it.copy(
                form = AddForm.of(ProviderPresets.all.first()), formOpen = false,
                probeNote = note, pickToProbe = saved.id.takeIf { note != null },
            ))
        }
    }
}

/**
 * Do not test, save directly: just save the service provider according to the filled interface type, address and Key, do not list the model, do not try to call (see [AddForm.canSaveUntested]).
 * The saved one has [Provider.savedUntested], and the service provider page provides an entrance to refresh the directory.
 *
 * When the model name ([AddForm.typedModel] is filled in by hand, it will only be recorded as hand-filled - it will not be lost if it is not in the list, or the model cannot be listed in this company, and the list will be refreshed.
 *
 * The list parameter gives an empty list ("listed but none") instead of null:. This way "no model is listed" is the same as [Provider.savedUntested]
 * Let’s make a clear distinction between the two situations - there really is no list, or I didn’t list it this time.
 */
fun ModelSetupViewModel.saveWithoutTest() {
    val f = _state.value.form
    if (!f.canSaveUntested) return
    val key = headerKey(f.apiKey) ?: return rejectKey()
    testJob?.cancel()
    _state.update { it.copy(form = it.form.copy(test = ListState.Running), probeNote = null, pickToProbe = null) }
    testJob = scope.launch {
        val baseUrl = f.baseUrl.trim()
        val typed = f.typedModel
        try {
            withContext(io) {
                store.connect(
                    f.providerName, f.kind, baseUrl, key.ifEmpty { null }, emptyList(), f.sessionHeader, untested = true,
                    nickname = f.nickname,
                ).also { p -> if (typed.isNotEmpty()) store.markTyped(p.id, typed) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(form = it.form.copy(test = ListState.Failed(listFailureText(e)))) }
            return@launch
        }
        _state.update {
            snapshot(it.copy(
                form = AddForm.of(ProviderPresets.all.first()), formOpen = false,
                probeNote = tr(R.string.model_saved_untested, f.providerName),
            ))
        }
    }
}

/**
 * Take Key: and put it into the request header and collect it again (zero width is removed), and the leading and trailing blanks are removed. The line break will not fit into the header.
 * If it also contains characters that cannot be placed in the header, it is null, and the caller cannot send a request or save it.
 */
internal fun ModelSetupViewModel.headerKey(raw: String): String? {
    val accepted = ApiKeyText.accept(raw)
    if (accepted.notice == ApiKeyText.Notice.IllegalCharacters) return null
    val key = accepted.text.trim()
    if (key.isEmpty()) return ""
    val parsed = KeyPoolManager.shared.parseKeys(key)
    return if (parsed.isNotEmpty() && parsed.all { ApiKeyText.isHeaderLegal(it) }) key else null
}

/** Key on the form cannot be placed in the request header: marked red, stopped on the form, and no request is sent. */
internal fun ModelSetupViewModel.rejectKey() {
    _state.update { it.copy(form = it.form.copy(keyNotice = ApiKeyText.Notice.IllegalCharacters, test = ListState.Idle)) }
}

/** column model. The header value still allows OkHttp to receive the failure result when throwing, and prevents exceptions from escaping the coroutine and killing the process. The original text without the header in the message. */
internal suspend fun ModelSetupViewModel.listSafely(block: suspend () -> ModelListResult): ModelListResult = try {
    withContext(io) { block() }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    listFailure(e)
}

internal fun ModelSetupViewModel.listFailure(e: Exception): ModelListResult.Failed = when (e) {
    is ModelError.IllegalHeader, is IllegalArgumentException -> ModelListResult.Failed(ListFailure.IllegalKey)
    else -> ModelListResult.Failed(ListFailure.of(e), e.message.orEmpty())
}

internal fun ModelSetupViewModel.listMessage(r: ModelListResult.Failed): String = ModelsCopy.listFailure(r)

/** A sentence that fails to appear outside the column model. When the header value is illegal, the original exception text (which may contain Key) will not be exposed. */
internal fun ModelSetupViewModel.listFailureText(e: Exception): String = when (e) {
    is ModelError.IllegalHeader, is IllegalArgumentException -> tr(R.string.model_key_illegal_chars)
    else -> e.message.orEmpty()
}

/**
 * Let [model] call the tool once and follow the same model building path as the real task (the request header and session number are the same): Key Wrong, the request header required by the service provider is missing.
 * The model name is wrong and the model does not call the tool. It is exposed here without waiting for the first task. If it exceeds [PROBE_TIMEOUT_MS], it will not be counted as a failure, and the error report from the server will be sent as it is;
 * If a model cannot be found, indicate which one it is, and an example of a model name for an interface such as [exampleKind].
 */
internal suspend fun ModelSetupViewModel.probeModel(
    kind: ProviderConfig.Kind, baseUrl: String, key: String?, sessionHeader: String?,
    model: String, endpoint: ModelEndpoint?, caps: Capabilities, exampleKind: ProviderConfig.Kind,
    providerId: String = "",
): ProbeOutcome {
    val result = try {
        withContext(io) {
            withTimeout(PROBE_TIMEOUT_MS) {
                store.probe(kind, baseUrl, key, sessionHeader, model, endpoint, caps, providerId)
            }
        }
    } catch (e: TimeoutCancellationException) {
        return ProbeOutcome.Failed(tr(R.string.model_probe_timeout, model, (PROBE_TIMEOUT_MS / 1000).toInt()))
    }
    return when (result) {
        ProbeResult.ToolCalled -> ProbeOutcome.Passed
        ProbeResult.NoToolCall -> ProbeOutcome.NoToolCall(model)
        is ProbeResult.Failed -> when (val e = result.error) {
            is ModelError.ModelNotAvailable -> {
                val detail = e.detail.ifEmpty { e.message.orEmpty() }
                ProbeOutcome.Failed(tr(R.string.model_probe_not_available, model, detail))
            }
            is ModelError.ToolsUnsupported -> ProbeOutcome.Failed(tr(R.string.model_probe_no_tools_pick, model))
            is ModelError.ModelNotFound -> ProbeOutcome.Failed(
                tr(R.string.model_probe_not_found, model, ModelSetupCopy.modelExample(exampleKind)),
            )
            // The problem with the agency part: It’s impossible to say it’s an agent, but not a model or service provider.
            is ModelError.Proxy -> ProbeOutcome.Failed(tr(R.string.model_probe_failed, model, proxyReason(e)))
            is ModelError.IllegalHeader -> ProbeOutcome.Failed(tr(R.string.model_key_illegal_chars))
            else -> ProbeOutcome.Failed(tr(R.string.model_probe_failed, model, e.message.orEmpty()))
        }
    }
}

/**
 * Try calling [model] from the connected service provider: use the saved Key, request header, and the ability to follow the existing configuration or default.
 */
internal suspend fun ModelSetupViewModel.probeSaved(p: Provider, model: String): ProbeOutcome {
    val stored = store.provider(p.id)
        ?: return ProbeOutcome.Failed(tr(R.string.model_probe_not_found, model, ModelSetupCopy.modelExample(p.kind)))
    val options = ModelOptions.ofProvider(stored, store.list())
    val caps = options.firstOrNull { it.id == model }?.capabilities ?: ModelOptions.baseOf(stored)
    val listed = stored.models?.firstOrNull { it.id == model }
    val example = ProviderPresets.forHost(stored.baseUrl)?.kind ?: stored.kind
    return probeModel(
        stored.kind, stored.baseUrl, store.providerKey(p.id), stored.sessionHeader, model, listed?.endpoint, caps, example,
        providerId = stored.id,
    )
}

/**
 * Check before setting up the main model: let [model] call the tool once. If it only responds and does not call the tool, it will not pass (the main model must be able to call the tool).
 * [Provider.verifiedModels] only indicates that it has been replied and is not used as a basis for skipping; it is already the main model and will no longer be tested.
 * It is recorded as verified when passed. Returns the reason for failure, and the pass is null.
 */
internal suspend fun ModelSetupViewModel.verifyMain(p: Provider, model: String): String? {
    // verifiedModels only indicates that you have replied (transliteration and reply without tool are also counted), but cannot prove that you can call the tool; only the one that is already the main model will no longer be tested.
    if (store.isMainModel(p.id, model)) return null
    return when (val outcome = probeSaved(p, model)) {
        ProbeOutcome.Passed -> {
            withContext(io) { store.markVerified(p.id, model) }
            null
        }
        is ProbeOutcome.NoToolCall -> tr(R.string.model_probe_no_tools_pick, model)
        is ProbeOutcome.Failed -> outcome.message
    }
}

/**
 * Select the model name filled in by hand on the page. Look at the picture, lightweight and backup and try to call this one first (for the main model, go to [verifyMain]): If you fill it in manually, it will be exposed here, without waiting for the task to fail.
 * Just talking back and not using tools is considered a failure, except for looking at pictures (you don’t rely on tools for looking at pictures). Passed (including reply-only pictures) will be counted as verified. Returns the reason for failure, and the pass is null.
 */
internal suspend fun ModelSetupViewModel.verifyTyped(p: Provider, model: String, role: ModelRole): String? =
    when (val outcome = probeSaved(p, model)) {
        ProbeOutcome.Passed -> {
            withContext(io) { store.markVerified(p.id, model) }
            null
        }
        is ProbeOutcome.NoToolCall -> if (role == ModelRole.Vision) {
            withContext(io) { store.markVerified(p.id, model) }
            null
        } else tr(R.string.model_probe_no_tools_pick, model)
        is ProbeOutcome.Failed -> outcome.message
    }
