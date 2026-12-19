package com.hmx.assistant.opencode

import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.opencode.OpenCodeJson.num
import com.hmx.assistant.opencode.OpenCodeJson.obj
import com.hmx.assistant.opencode.OpenCodeJson.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

data class OpenCodeUiState(
    val install: OpenCodeInstallState = OpenCodeInstallState(false, null, 0L),
    val busy: String? = null,
    val error: String? = null,
    val server: OpenCodeServerState = OpenCodeServerState.Stopped,
    val log: List<String> = emptyList(),
    val sessions: List<OpenCodeSession> = emptyList(),
    val sessionID: String? = null,
    val messages: List<OpenCodeMessage> = emptyList(),
    val streaming: String = "",
    val running: Boolean = false,
    val models: List<OpenCodeModel> = emptyList(),
    val model: OpenCodeModel? = null,
    val permissions: List<OpenCodePermission> = emptyList(),
    val forms: List<OpenCodeForm> = emptyList(),
    val diff: List<OpenCodeDiff> = emptyList(),
    val cost: Double = 0.0,
    val tokensIn: Long = 0,
    val tokensOut: Long = 0,
    val note: String? = null,
)

/**
 * The AntiGem-style slice of OpenCode MAX shows: install/update, one local server, sessions, streaming replies,
 * approval cards (permissions and forms), diffs and checkpoint-style undo.
 *
 * Everything here is one app-wide object; the settings screen only observes [state] and calls the small command
 * functions. Free OpenCode Zen models work because the requests go through the OpenCode CLI itself.
 */
class OpenCodeAgent(
    private val installer: OpenCodeInstaller,
    private val server: OpenCodeServer,
    private val client: OpenCodeClient,
    private val scope: CoroutineScope,
    /**
     * Current OpenCode Zen key from MAX's provider store, resolved for the provider currently in use. When null
     * (tests), the key passed to [chatModel] is used instead.
     */
    private val apiKeyProvider: ((String?) -> String?)? = null,
) {
    private val _state = MutableStateFlow(OpenCodeUiState(install = installer.state()))
    val state: StateFlow<OpenCodeUiState> = _state.asStateFlow()

    private val credentialSync = OpenCodeCredentialSync(client)
    private val _lastFailure = MutableStateFlow<OpenCodeDiagnosticCategory?>(null)
    private var factoryApiKey: String? = null
    private var preferredProviderId: String? = null
    private val CREDENTIAL_FAILURES = setOf(
        OpenCodeDiagnosticCategory.MISSING_CREDENTIAL,
        OpenCodeDiagnosticCategory.REGISTRATION_FAILED,
        OpenCodeDiagnosticCategory.INVALID_AUTH,
        OpenCodeDiagnosticCategory.INVALID_ENDPOINT,
        OpenCodeDiagnosticCategory.LOCAL_SERVER_FAILURE,
    )

    private var eventsJob: Job? = null
    private var streamingMessageID: String? = null
    private var selectionKey: String? = null
    private var lastPrompt: String? = null
    private val failedModels: MutableSet<String> = java.util.Collections.synchronizedSet(mutableSetOf())

    init {
        client.beforeRequest = { endpoint ->
            try {
                credentialSync.sync(endpoint, currentApiKey(preferredProviderId))
                clearCredentialFailure()
            } catch (e: OpenCodeCredentialException) {
                _lastFailure.value = e.category
                throw e
            }
        }
        scope.launch { server.log.collect { lines -> _state.update { it.copy(log = lines.takeLast(8)) } } }
        scope.launch { server.state.collect { s -> _state.update { it.copy(server = s) } } }
    }

    /**
     * Build the main-chat adapter for a free OpenCode Zen model. It reuses the same installed CLI and loopback server;
     * starting the server here is what makes the main chat work without opening this settings screen first.
     */
    fun chatModel(
        modelID: String,
        capabilities: Capabilities,
        apiKey: String? = null,
        providerId: String? = null,
    ): OpenCodeChatModel {
        if (providerId != null) preferredProviderId = providerId
        if (apiKeyProvider == null && !apiKey.isNullOrBlank()) factoryApiKey = apiKey.trim()
        val keyProvider: () -> String? = { currentApiKey(providerId) }
        return OpenCodeChatModel(
            client = client,
            modelID = modelID,
            capabilities = capabilities,
            prepare = { ensureServerForChat(providerId) },
            apiKeyProvider = keyProvider,
            onDiagnostic = { error -> _lastFailure.value = diagnosticCategoryFor(error) },
        )
    }

    private fun currentApiKey(providerId: String? = null): String? {
        if (apiKeyProvider != null) {
            // A removed/rotated key must be observed live; never fall back to a key from an earlier chat model.
            val live = runCatching { apiKeyProvider?.invoke(providerId) }.getOrNull()
            return live?.trim()?.takeIf { it.isNotEmpty() }
        }
        return factoryApiKey?.trim()?.takeIf { it.isNotEmpty() }
    }

    private suspend fun ensureServerForChat(providerId: String? = null) {
        if (!installer.state().installed) {
            _lastFailure.value = OpenCodeDiagnosticCategory.LOCAL_SERVER_FAILURE
            throw OpenCodeServerException("OpenCode is not installed. Install it from Settings > Advanced > OpenCode agent.")
        }
        val endpoint = try {
            server.ensure()
        } catch (e: OpenCodeServerException) {
            _lastFailure.value = OpenCodeDiagnosticCategory.LOCAL_SERVER_FAILURE
            throw e
        }
        syncCredentials(endpoint, providerId)
    }

    private suspend fun syncCredentials(endpoint: OpenCodeEndpoint, providerId: String? = null) {
        try {
            credentialSync.sync(endpoint, currentApiKey(providerId))
            clearCredentialFailure()
        } catch (e: OpenCodeCredentialException) {
            _lastFailure.value = e.category
            throw e
        }
    }

    /** A successful sync supersedes an earlier credential/local-server failure, without hiding a model failure. */
    private fun clearCredentialFailure() {
        val current = _lastFailure.value
        if (current != null && current in CREDENTIAL_FAILURES) _lastFailure.value = null
    }

    /** Privacy-safe snapshot of the bridge for the About diagnostics exporter; contains no credentials. */
    fun diagnostics(): OpenCodeDiagnostics {
        val credential = credentialSync.status.value
        val credentialText = credential.kind.wire + (credential.failure?.let { failure ->
            if (failure == credentialFailureOf(credential.kind)) "" else ": ${failure.wire}"
        } ?: "")
        val serverText = when (val s = server.state.value) {
            OpenCodeServerState.Stopped -> "stopped"
            OpenCodeServerState.Starting -> "starting"
            is OpenCodeServerState.Running -> "running" + (s.version?.takeIf { it.isNotBlank() }?.let { " (${it.take(40)})" } ?: "")
            is OpenCodeServerState.Failed -> "failed"
        }
        return OpenCodeDiagnostics(
            installed = installer.state().installed,
            server = serverText,
            credential = credentialText,
            lastFailure = _lastFailure.value?.wire,
        )
    }

    fun refresh() {
        _state.update { it.copy(install = installer.state()) }
        if (!installer.state().installed) return
        run("Loading OpenCode") {
            val list = client.sessions()
            _state.update { it.copy(sessions = list) }
            val current = _state.value.sessionID?.takeIf { id -> list.any { it.id == id } } ?: list.firstOrNull()?.id
            if (current != null) selectSession(current) else newSession()
        }
    }

    fun install() = run("Installing OpenCode") {
        val result = installer.install { line -> _state.update { it.copy(note = line) } }
        _state.update { it.copy(install = result, note = null) }
        startServer()
        refresh()
    }

    fun uninstall() = run("Removing OpenCode") {
        eventsJob?.cancel()
        eventsJob = null
        server.stop()
        credentialSync.reset()
        installer.uninstall()
        _state.value = OpenCodeUiState(install = installer.state())
    }

    fun startServer() = run("Starting OpenCode") {
        val endpoint = server.ensure { line -> _state.update { it.copy(note = line) } }
        syncCredentials(endpoint, preferredProviderId)
        _state.update { it.copy(note = null) }
        watchEvents()
        loadModels()
    }

    fun stopServer() = run("Stopping OpenCode") {
        eventsJob?.cancel()
        eventsJob = null
        server.stop()
        credentialSync.reset()
    }

    fun newSession() = run("Creating a session") {
        loadModels()
        val model = _state.value.model
        val session = client.createSession("MAX coding", model = model)
        selectionKey = model?.let { keyOf(session.id, it) }
        _state.update { it.copy(sessionID = session.id, model = model, messages = emptyList(), streaming = "", diff = emptyList(), permissions = emptyList(), forms = emptyList(), running = false) }
        refreshSessions()
    }

    fun selectSession(id: String) = run("Opening the session") {
        selectionKey = null
        _state.update { it.copy(sessionID = id, streaming = "", running = false, error = null) }
        loadModels()
        refreshMessages()
        refreshAttention()
        refreshDiff()
        refreshSessions()
    }

    fun send(text: String, queue: Boolean = false) {
        val sessionID = _state.value.sessionID ?: return
        if (text.isBlank()) return
        val trimmed = text.trim()
        scope.launch {
            _state.update { it.copy(running = true, error = null, streaming = "") }
            streamingMessageID = null
            lastPrompt = trimmed
            failedModels.clear()
            try {
                ensureSelection(sessionID)
                promptWithModelFallback(sessionID, trimmed, queue)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    private suspend fun ensureSelection(sessionID: String) {
        if (_state.value.model == null) loadModels()
        val model = _state.value.model ?: return
        if (selectionKey != keyOf(sessionID, model)) {
            runCatching { client.selectModel(sessionID, model) }.onSuccess { selectionKey = keyOf(sessionID, model) }
        }
    }

    private suspend fun promptWithModelFallback(sessionID: String, text: String, queue: Boolean) {
        try {
            client.prompt(sessionID, text, queue)
            refreshMessages()
            watchEvents()
        } catch (e: OpenCodeApiException) {
            if (OpenCodeChatProtocol.isModelUnavailable(e.message) && switchToNextFree(sessionID)) {
                promptWithModelFallback(sessionID, text, queue)
            } else {
                throw e
            }
        }
    }

    /** Switch the session to another free model after the gateway refused the current one; false when none is left. */
    private suspend fun switchToNextFree(sessionID: String): Boolean {
        val current = _state.value.model
        if (current != null) failedModels += current.id
        var next = OpenCodeModelChoice.nextFree(current, _state.value.models, failedModels)
        if (next == null) {
            loadModels()
            next = OpenCodeModelChoice.nextFree(current, _state.value.models, failedModels)
        }
        next ?: return false
        return runCatching {
            client.selectModel(sessionID, next)
            selectionKey = keyOf(sessionID, next)
            _state.update { it.copy(model = next, error = null) }
            true
        }.getOrDefault(false)
    }

    private suspend fun retryAfterModelUnavailable(sessionID: String) {
        val prompt = lastPrompt ?: return
        if (!switchToNextFree(sessionID)) {
            _state.update { it.copy(error = "Model is unavailable. No other free model is available.") }
            return
        }
        _state.update { it.copy(running = true, error = null, streaming = "") }
        streamingMessageID = null
        try {
            // The retry itself may fail fast with the next model being unavailable too; keep switching until one works.
            promptWithModelFallback(sessionID, prompt, false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e)
        }
    }

    fun stop() = scope.launch {
        val sessionID = _state.value.sessionID ?: return@launch
        runCatching { client.interrupt(sessionID) }.onFailure { fail(it) }
        _state.update { it.copy(running = false) }
    }

    fun selectModel(model: OpenCodeModel) = scope.launch {
        val sessionID = _state.value.sessionID
        if (sessionID == null) {
            _state.update { it.copy(model = model) }
            return@launch
        }
        runCatching {
            client.selectModel(sessionID, model)
            selectionKey = keyOf(sessionID, model)
            _state.update { it.copy(model = model) }
        }.onFailure { fail(it) }
    }

    fun permissionDecision(permission: OpenCodePermission, decision: String) = scope.launch {
        runCatching {
            client.replyPermission(permission.sessionID.ifBlank { _state.value.sessionID.orEmpty() }, permission.id, decision)
            _state.update { s -> s.copy(permissions = s.permissions.filterNot { it.id == permission.id }) }
        }.onFailure { fail(it) }
    }

    fun answerForm(form: OpenCodeForm, answer: JsonObject) = scope.launch {
        runCatching {
            client.replyForm(form.sessionID.ifBlank { _state.value.sessionID.orEmpty() }, form.id, answer)
            _state.update { s -> s.copy(forms = s.forms.filterNot { it.id == form.id }) }
        }.onFailure { fail(it) }
    }

    /** Undo to before [messageID]: stage, then commit; the server keeps the files until the commit. */
    fun undoTo(messageID: String) = scope.launch {
        val sessionID = _state.value.sessionID ?: return@launch
        runCatching {
            client.stageRevert(sessionID, messageID)
            client.commitRevert(sessionID)
            refreshMessages()
            refreshDiff()
        }.onFailure { fail(it) }
    }

    fun clearError() {
        _state.update { it.copy(error = null, note = null) }
    }

    private fun watchEvents() {
        if (eventsJob?.isActive == true) return
        eventsJob = scope.launch {
            client.events().collect { event ->
                val current = _state.value.sessionID
                if (event.sessionID != null && (current == null || event.sessionID != current)) {
                    // Keep the session list fresh even for other sessions, but never let background bridge sessions
                    // drive the coding screen's state.
                    if (event.type.startsWith("session.")) refreshSessions()
                    return@collect
                }
                when (event.type) {
                    "session.text.started" -> {
                        streamingMessageID = event.assistantMessageID
                        _state.update { it.copy(streaming = "", running = true) }
                    }
                    "session.text.delta" -> {
                        if (event.assistantMessageID != null && streamingMessageID != event.assistantMessageID) {
                            streamingMessageID = event.assistantMessageID
                            _state.update { it.copy(streaming = "") }
                        }
                        val delta = event.delta.orEmpty()
                        if (delta.isNotEmpty()) _state.update { it.copy(streaming = it.streaming + delta, running = true) }
                    }
                    "session.text.ended" -> {
                        val full = event.data.str("text")
                        if (!full.isNullOrEmpty()) _state.update { it.copy(streaming = full) }
                    }
                    "session.execution.started", "session.tool.called", "session.reasoning.started" ->
                        _state.update { it.copy(running = true) }
                    "session.execution.failed" -> {
                        val error = event.data.obj("error")
                        val message = error?.str("message") ?: error?.str("type") ?: event.data.str("message")
                        _state.update { it.copy(running = false) }
                        refreshMessages()
                        refreshAttention()
                        refreshDiff()
                        refreshSessions()
                        val sid = event.sessionID ?: _state.value.sessionID
                        if (sid != null && OpenCodeChatProtocol.isModelUnavailable(message)) {
                            retryAfterModelUnavailable(sid)
                        }
                    }
                    "session.execution.succeeded", "session.execution.interrupted", "session.idle" -> {
                        _state.update { it.copy(running = false) }
                        refreshMessages()
                        refreshAttention()
                        refreshDiff()
                        refreshSessions()
                    }
                    "permission.asked" -> {
                        val permission = OpenCodeJson.permission(event.data)
                        if (permission.id.isNotBlank()) _state.update { s ->
                            s.copy(permissions = (s.permissions.filterNot { it.id == permission.id } + permission))
                        }
                    }
                    "permission.replied" -> {
                        val id = event.data.str("id") ?: event.data.str("requestID")
                        if (id != null) _state.update { s -> s.copy(permissions = s.permissions.filterNot { it.id == id }) }
                    }
                    "form.created" -> {
                        val form = event.data.obj("form")?.let(OpenCodeJson::form)
                        if (form != null && form.id.isNotBlank()) _state.update { s ->
                            s.copy(forms = s.forms.filterNot { it.id == form.id } + form)
                        }
                    }
                    "form.replied", "form.cancelled" -> {
                        val form = event.data.obj("form")?.let(OpenCodeJson::form)
                        val id = form?.id ?: event.data.str("formID") ?: event.data.str("id")
                        if (id != null) _state.update { s -> s.copy(forms = s.forms.filterNot { it.id == id }) }
                    }
                    "session.usage.updated" -> _state.update {
                        it.copy(
                            cost = event.data.num("cost") ?: it.cost,
                            tokensIn = event.data.obj("tokens")?.num("input")?.toLong() ?: it.tokensIn,
                            tokensOut = event.data.obj("tokens")?.num("output")?.toLong() ?: it.tokensOut,
                        )
                    }
                    "session.created", "session.deleted", "session.renamed" -> refreshSessions()
                }
            }
        }
    }

    private suspend fun refreshSessions() {
        runCatching { client.sessions() }.onSuccess { list -> _state.update { it.copy(sessions = list) } }
    }

    private suspend fun refreshMessages() {
        val sessionID = _state.value.sessionID ?: return
        runCatching { client.messages(sessionID) }.onSuccess { list ->
            val session = _state.value.sessions.firstOrNull { it.id == sessionID }
            _state.update {
                it.copy(
                    messages = list,
                    streaming = if (it.running) it.streaming else "",
                    cost = session?.cost ?: it.cost,
                    tokensIn = session?.tokensIn ?: it.tokensIn,
                    tokensOut = session?.tokensOut ?: it.tokensOut,
                )
            }
        }
    }

    private suspend fun refreshAttention() {
        val sessionID = _state.value.sessionID ?: return
        runCatching { client.permissions(sessionID) }.onSuccess { list -> _state.update { it.copy(permissions = list) } }
        runCatching { client.forms(sessionID) }.onSuccess { list -> _state.update { it.copy(forms = list) } }
    }

    private suspend fun refreshDiff() {
        val sessionID = _state.value.sessionID ?: return
        runCatching { client.diff(sessionID) }.onSuccess { list -> _state.update { it.copy(diff = list) } }
    }

    private suspend fun loadModels() {
        runCatching { client.models() }.onSuccess { raw ->
            val list = raw.filterNot { OpenCodeModelChoice.isStale(it.id) }
            val chosen = OpenCodeModelChoice.choose(_state.value.model, list)
            _state.update { s -> s.copy(models = list, model = chosen) }
            val sessionID = _state.value.sessionID
            if (chosen != null && sessionID != null && selectionKey != keyOf(sessionID, chosen)) {
                runCatching { client.selectModel(sessionID, chosen) }.onSuccess {
                    selectionKey = keyOf(sessionID, chosen)
                }
            }
        }
    }

    private fun keyOf(sessionID: String, model: OpenCodeModel): String =
        "$sessionID/${model.providerID}/${model.id}"

    private fun run(label: String, block: suspend () -> Unit) {
        scope.launch {
            _state.update { it.copy(busy = label, error = null) }
            try {
                block()
            } catch (e: Exception) {
                fail(e)
            } finally {
                _state.update { it.copy(busy = null) }
            }
        }
    }

    private fun credentialFailureOf(kind: OpenCodeCredentialStateKind): OpenCodeDiagnosticCategory? = when (kind) {
        OpenCodeCredentialStateKind.MISSING -> OpenCodeDiagnosticCategory.MISSING_CREDENTIAL
        OpenCodeCredentialStateKind.REGISTRATION_FAILED -> OpenCodeDiagnosticCategory.REGISTRATION_FAILED
        OpenCodeCredentialStateKind.INVALID_AUTH -> OpenCodeDiagnosticCategory.INVALID_AUTH
        OpenCodeCredentialStateKind.INVALID_ENDPOINT -> OpenCodeDiagnosticCategory.INVALID_ENDPOINT
        OpenCodeCredentialStateKind.LOCAL_SERVER_FAILURE -> OpenCodeDiagnosticCategory.LOCAL_SERVER_FAILURE
        else -> null
    }

    private fun fail(e: Throwable) {
        val key = currentApiKey(preferredProviderId)
        val mapped = when (e) {
            is OpenCodeCredentialException -> if (e.category == OpenCodeDiagnosticCategory.LOCAL_SERVER_FAILURE) {
                ModelError.OpenCodeServerFailed(OpenCodeSecret.safeText(e.message, key))
            } else {
                ModelError.OpenCodeCredentialFailed(e.category.wire, OpenCodeSecret.safeText(e.message, key))
            }
            is OpenCodeApiException -> OpenCodeChatProtocol.mapError(e, key)
            is OpenCodeServerException -> ModelError.OpenCodeServerFailed(OpenCodeSecret.safeText(e.message, key))
            else -> null
        }
        mapped?.let { _lastFailure.value = diagnosticCategoryFor(it) }
        val message = when {
            mapped != null -> OpenCodeSecret.safeText(mapped.message, key).ifBlank { mapped::class.simpleName.orEmpty() }
            else -> OpenCodeSecret.safeText(e.message, key).ifBlank { e.javaClass.simpleName }
        }
        _state.update { it.copy(error = message, note = null, busy = null) }
    }
}
