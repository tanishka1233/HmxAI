package com.hmx.assistant.mcp.ui

import com.hmx.assistant.core.cap.mcp.McpCatalog
import com.hmx.assistant.core.cap.mcp.McpPreset
import com.hmx.assistant.settings.McpServerConfig
import com.hmx.assistant.settings.McpServerStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The connection phase of guided access. The state machine of directory browsing and connection arrangement, UI only reads this state and does not assemble it by itself URL/header/argv. */
sealed interface McpConnectStage {
    /** Browsing catalog (or no presets open). */
    data object Browsing : McpConnectStage

    /** A preset has been opened: fill in fields / authorize / confirm stdio package / wait for connection. */
    data class Form(
        val preset: McpPreset,
        val values: Map<String, String>,
        val secretValues: Map<String, String>,
        val connecting: Boolean,
        val needsPackageConsent: Boolean,
        val error: String?,
    ) : McpConnectStage

    /** Connection successful and enabled;tools from the real tools directory. */
    data class Connected(val config: McpServerConfig, val tools: List<String>) : McpConnectStage
}

/**
 * Arrange directory defaults to the connection path of an existing [McpServerStore]: fill in the fields → (authorize/confirm the package if necessary) → connect and read the tool.
 * Secrets are only stored encrypted in store and are not entered in any logs or general configuration outside of this state.
 */
class McpConnectorState(
    private val store: McpServerStore,
    private val catalog: McpCatalog,
    private val scope: CoroutineScope,
) {
    private val _stage = MutableStateFlow<McpConnectStage>(McpConnectStage.Browsing)
    val stage: StateFlow<McpConnectStage> = _stage.asStateFlow()

    /** Connection/authorization task in progress; test with join to wait for finalization, UI to abort with [cancel]. */
    internal var inFlight: Job? = null
        private set

    /** Open the preset, and only the fields declared by the preset will be displayed; stdio is included and enters pending confirmation when it has not yet been confirmed. Reopening the same preset retains uncommitted non-secret drafts and discards secret drafts. */
    fun openPreset(id: String) {
        cancel()
        val preset = catalog.presets.find { it.id == id } ?: return
        val needsConsent = preset.packageSpec?.let { !store.packageAccepted(it) } == true
        val existing = _stage.value as? McpConnectStage.Form
        _stage.value = if (existing?.preset?.id == id) {
            existing.copy(connecting = false, error = null, needsPackageConsent = needsConsent, secretValues = emptyMap())
        } else {
            McpConnectStage.Form(
                preset = preset,
                values = emptyMap(),
                secretValues = emptyMap(),
                connecting = false,
                needsPackageConsent = needsConsent,
                error = null,
            )
        }
    }

    /** Update fields: Secret fields are stored separately from ordinary fields, and secrets never enter the ordinary configuration. */
    fun updateField(id: String, value: String) {
        val form = _stage.value as? McpConnectStage.Form ?: return
        val isSecret = form.preset.fields.any { it.id == id && it.secret }
        _stage.value = if (isSecret) {
            form.copy(secretValues = form.secretValues + (id to value))
        } else {
            form.copy(values = form.values + (id to value))
        }
    }

    /** Confirm the stdio package (name + exact version + source) before continuing to connect. */
    fun confirmPackage() {
        val form = _stage.value as? McpConnectStage.Form ?: return
        form.preset.packageSpec?.let { store.acceptPackage(it) }
        connect()
    }

    /** No authentication / API Key / stdio (confirmed packet) connection entry. OAuth Use [authorize]. */
    fun connect() {
        val form = _stage.value as? McpConnectStage.Form ?: return
        val preset = form.preset
        val spec = preset.packageSpec
        if (spec != null && !store.packageAccepted(spec)) {
            _stage.value = form.copy(needsPackageConsent = true, error = null)
            return
        }
        launch(form) {
            store.connectPreset(preset.id, form.values, form.secretValues).fold(
                onSuccess = { result ->
                    store.presetConfig(preset.id, form.values).fold(
                        onSuccess = { config -> McpConnectStage.Connected(config, result.tools) },
                        onFailure = { form.copy(connecting = false, error = it.message) },
                    )
                },
                onFailure = { form.copy(connecting = false, error = it.message) },
            )
        }
    }

    /** OAuth: Save the configuration and go through the existing discovery/registration/PKCE process; the callback automatically reads the tool directory after getting the token. Retry/reauthorize reuses the same config id without generating duplicate entries. */
    fun authorize(openBrowser: (String) -> Unit) {
        val form = _stage.value as? McpConnectStage.Form ?: return
        val preset = form.preset
        launch(form) {
            val config = store.presetConfig(preset.id, form.values).getOrElse {
                return@launch form.copy(connecting = false, error = it.message)
            }
            val saved = store.savePreset(config).getOrElse {
                return@launch form.copy(connecting = false, error = it.message)
            }
            store.authorize(saved, openBrowser).getOrElse {
                store.setEnabled(saved.id, false)
                return@launch form.copy(connecting = false, error = it.message)
            }
            store.test(saved).fold(
                onSuccess = { McpConnectStage.Connected(saved, it.tools) },
                onFailure = {
                    store.setEnabled(saved.id, false)
                    form.copy(connecting = false, error = it.message)
                },
            )
        }
    }

    /** Retry after failure: Use the original default current field and confirmed status. */
    fun retry() = connect()

    /**
     * Only replace secrets in non-null fields in [secrets]; null values ​​retain the original secret. Only write encrypted storage, no normal configuration.
     * Fields not declared in the default snapshot are ignored, preventing arbitrary keys from being written as secrets.
     */
    fun replaceSecrets(config: McpServerConfig, secrets: Map<String, String>) {
        val declared = config.presetSnapshot?.fields?.filter { it.secret }?.map { it.id }?.toSet()
        secrets.forEach { (fieldId, value) ->
            if (value.isNotBlank() && (declared == null || fieldId in declared)) {
                store.setSecret(config.id, fieldId, value)
            }
        }
    }

    /** Cancels connection/download in progress; drafts (non-secret input) remain in Form. */
    fun cancel() {
        inFlight?.cancel()
        inFlight = null
        val form = _stage.value as? McpConnectStage.Form ?: return
        if (form.connecting) _stage.value = form.copy(connecting = false)
    }

    /** Return to catalog browsing. */
    fun close() {
        cancel()
        _stage.value = McpConnectStage.Browsing
    }

    private fun launch(form: McpConnectStage.Form, block: suspend () -> McpConnectStage) {
        inFlight = scope.launch {
            _stage.value = form.copy(connecting = true, error = null)
            val result = try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Preflight errors such as missing required fields are also presented in a failure state without bubbling and crashing.
                form.copy(connecting = false, error = e.message ?: e.javaClass.simpleName)
            }
            _stage.value = if (result is McpConnectStage.Form) {
                // Fields can still be edited during the connection; bring back the current draft (non-secret value + secret value + package confirmation status) when settled, and do not overwrite edits with the old snapshot at the moment of click.
                val current = _stage.value as? McpConnectStage.Form
                result.copy(
                    values = current?.values ?: result.values,
                    secretValues = current?.secretValues ?: result.secretValues,
                    needsPackageConsent = current?.needsPackageConsent ?: result.needsPackageConsent,
                )
            } else {
                result
            }
        }
    }
}
