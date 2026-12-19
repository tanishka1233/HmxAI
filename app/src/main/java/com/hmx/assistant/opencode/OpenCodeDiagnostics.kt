package com.hmx.assistant.opencode

import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.run.record.Redactor
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Privacy-safe diagnosis categories for the OpenCode bridge. Never carry secret values or raw server output. */
enum class OpenCodeDiagnosticCategory(val wire: String) {
    MISSING_CREDENTIAL("missing_credential"),
    CREDENTIAL_REGISTERED("credential_registered"),
    REGISTRATION_FAILED("registration_failed"),
    INVALID_AUTH("invalid_auth"),
    ANONYMOUS_FREE_LIMIT("anonymous_free_limit"),
    AUTHENTICATED_QUOTA_EXHAUSTED("authenticated_quota_exhausted"),
    UNSUPPORTED_MODEL("unsupported_model"),
    INVALID_ENDPOINT("invalid_endpoint"),
    PROVIDER_UNAVAILABLE("provider_unavailable"),
    LOCAL_SERVER_FAILURE("local_server_failure"),
}

enum class OpenCodeCredentialStateKind(val wire: String) {
    NOT_SYNCED("not_synced"),
    MISSING("missing_credential"),
    SYNCED("credential_registered"),
    REGISTRATION_FAILED("registration_failed"),
    INVALID_AUTH("invalid_auth"),
    INVALID_ENDPOINT("invalid_endpoint"),
    LOCAL_SERVER_FAILURE("local_server_failure"),
}

data class OpenCodeCredentialStatus(
    val kind: OpenCodeCredentialStateKind = OpenCodeCredentialStateKind.NOT_SYNCED,
    val failure: OpenCodeDiagnosticCategory? = null,
    val message: String? = null,
)

/** A credential failure that is safe to show to the user and to put in a diagnostic snapshot (no key material). */
class OpenCodeCredentialException(
    val category: OpenCodeDiagnosticCategory,
    message: String,
) : Exception(message)

/** Safe diagnostic snapshot of the OpenCode bridge; rendered by the About diagnostics exporter. */
data class OpenCodeDiagnostics(
    val installed: Boolean,
    val server: String,
    val credential: String,
    val lastFailure: String?,
)

/** Small helpers for handling OpenCode credentials without retaining or exposing their raw value. */
internal object OpenCodeSecret {
    fun fingerprint(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /** Redact an arbitrary provider/server message, including if a server echoes the submitted key. */
    fun safeText(raw: String?, secret: String? = null): String {
        var text = raw.orEmpty()
        if (!secret.isNullOrEmpty()) text = text.replace(secret, Redactor.MASK)
        text = Redactor.text(text)
        text = KEY_FIELD.replace(text) { match -> match.groupValues[1] + Redactor.MASK }
        return text.replace(Regex("""\s+"""), " ").trim().take(200)
    }

    private val KEY_FIELD = Regex("""(?i)(["']?(?:api[_-]?key|key)["']?\s*[:=]\s*["']?)[^\s,"'}\\]+""")
}

/**
 * Keeps the installed OpenCode server's `opencode` integration credential in sync with MAX's stored OpenCode Zen key.
 *
 * Credentials are sent only over loopback HTTP to the official integration endpoint
 * (`POST /api/integration/opencode/connect/key`) and inspected/cleaned through `/api/credential`. Only a SHA-256
 * fingerprint of the key is kept in memory; the raw key and credential list secrets are never logged or surfaced.
 * A credential created here uses [CREDENTIAL_LABEL], so cleanup only ever removes MAX-managed stale entries and leaves
 * credentials the user created separately untouched.
 */
class OpenCodeCredentialSync(
    private val client: OpenCodeClient,
    private val integrationID: String = INTEGRATION_ID,
    private val label: String = CREDENTIAL_LABEL,
) {
    private val lock = Mutex()
    private var syncedEndpoint: String? = null
    private var syncedFingerprint: String? = null
    private val _status = MutableStateFlow(OpenCodeCredentialStatus())
    val status: StateFlow<OpenCodeCredentialStatus> = _status.asStateFlow()

    suspend fun reset() = lock.withLock {
        syncedEndpoint = null
        syncedFingerprint = null
        _status.value = OpenCodeCredentialStatus()
    }

    /**
     * Make the server at [endpoint] use [apiKey] (or no MAX-managed credential when it is null/blank).
     * Safe to call before every request: a repeated call for the same server and key is a local no-op.
     */
    suspend fun sync(endpoint: OpenCodeEndpoint, apiKey: String?) = lock.withLock {
        val secret = apiKey?.trim()?.takeIf { it.isNotEmpty() }
        val fingerprint = secret?.let(OpenCodeSecret::fingerprint)
        // Include a digest of the loopback password so a restarted server on a reused port is treated as a new endpoint.
        val endpointKey = endpoint.baseUrl + "#" + OpenCodeSecret.fingerprint(endpoint.password).take(16)

        // Fast path: this exact server and key were already verified by this process.
        if (syncedEndpoint == endpointKey && syncedFingerprint == fingerprint) {
            val expected = if (fingerprint == null) OpenCodeCredentialStateKind.MISSING else OpenCodeCredentialStateKind.SYNCED
            if (_status.value.kind == expected) return@withLock
        }

        try {
            val entries = client.credentials()
                .filter { it.integrationID == integrationID }
            val managed = entries.filter { it.label == label }

            if (secret == null) {
                // The user removed MAX's Zen key: drop only MAX-managed stale entries, never other credentials.
                for (entry in managed) client.removeCredential(entry.id)
                syncedEndpoint = endpointKey
                syncedFingerprint = null
                _status.value = OpenCodeCredentialStatus(OpenCodeCredentialStateKind.MISSING, OpenCodeDiagnosticCategory.MISSING_CREDENTIAL)
                return@withLock
            }

            val active = entries.firstOrNull { it.active }
            if (active != null && active.type == "key" && active.keyFingerprint == fingerprint) {
                // Already active (including across a server restart): no duplicate registration.
                removeStale(managed.filter { it.id != active.id })
                markSynced(endpointKey, fingerprint)
                return@withLock
            }

            val reusable = managed.firstOrNull { it.type == "key" && it.keyFingerprint == fingerprint }
            if (reusable != null) {
                client.activateCredential(reusable.id)
                removeStale(managed.filter { it.id != reusable.id })
                markSynced(endpointKey, fingerprint)
                return@withLock
            }

            // No matching credential yet: use the official key-connect endpoint (it activates the new credential).
            client.connectKey(integrationID, secret, label)
            val after = client.credentials().filter { it.integrationID == integrationID }
            val activeAfter = after.firstOrNull { it.active }
            if (activeAfter == null || activeAfter.type != "key" || activeAfter.keyFingerprint != fingerprint) {
                throw OpenCodeCredentialException(
                    OpenCodeDiagnosticCategory.REGISTRATION_FAILED,
                    "OpenCode did not activate the forwarded OpenCode Zen credential.",
                )
            }
            removeStale(after.filter { it.label == label && it.id != activeAfter.id })
            markSynced(endpointKey, fingerprint)
        } catch (e: CancellationException) {
            throw e
        } catch (e: OpenCodeCredentialException) {
            markFailed(e.category, e.message.orEmpty())
            throw e
        } catch (e: OpenCodeApiException) {
            // With no MAX-managed key there is nothing to forward or clean on an older CLI without the credential API.
            // Keep anonymous free-model access working and report the missing credential instead.
            if (secret == null && e.status in setOf(404, 405, 501)) {
                syncedEndpoint = endpointKey
                syncedFingerprint = null
                _status.value = OpenCodeCredentialStatus(
                    OpenCodeCredentialStateKind.MISSING,
                    OpenCodeDiagnosticCategory.MISSING_CREDENTIAL,
                )
                return@withLock
            }
            val category = when (e.status) {
                404, 405, 501 -> OpenCodeDiagnosticCategory.INVALID_ENDPOINT
                401, 403 -> OpenCodeDiagnosticCategory.INVALID_AUTH
                else -> OpenCodeDiagnosticCategory.REGISTRATION_FAILED
            }
            val detail = OpenCodeSecret.safeText(e.message, secret)
            val message = when (category) {
                OpenCodeDiagnosticCategory.INVALID_ENDPOINT ->
                    "This OpenCode CLI does not support the credential endpoint required to forward the OpenCode Zen key. Update OpenCode and try again."
                OpenCodeDiagnosticCategory.INVALID_AUTH ->
                    "The local OpenCode server rejected authentication while preparing the OpenCode Zen credential (HTTP ${e.status})."
                else -> if (detail.isNotBlank()) {
                    "Could not forward the OpenCode Zen credential (HTTP ${e.status}): $detail"
                } else {
                    "Could not forward the OpenCode Zen credential (HTTP ${e.status})."
                }
            }
            markFailed(category, message)
            throw OpenCodeCredentialException(category, message)
        } catch (e: java.io.IOException) {
            val message = "Could not reach the local OpenCode server to forward the OpenCode Zen credential."
            markFailed(OpenCodeDiagnosticCategory.LOCAL_SERVER_FAILURE, message)
            throw OpenCodeCredentialException(OpenCodeDiagnosticCategory.LOCAL_SERVER_FAILURE, message)
        } catch (e: Exception) {
            val detail = OpenCodeSecret.safeText(e.message, secret)
            val message = if (detail.isBlank()) {
                "Could not prepare the local OpenCode credential."
            } else {
                "Could not prepare the local OpenCode credential: $detail"
            }
            markFailed(OpenCodeDiagnosticCategory.REGISTRATION_FAILED, message)
            throw OpenCodeCredentialException(OpenCodeDiagnosticCategory.REGISTRATION_FAILED, message)
        }
    }

    private suspend fun removeStale(entries: List<OpenCodeCredential>) {
        for (entry in entries) client.removeCredential(entry.id)
    }

    private fun markSynced(endpointKey: String, fingerprint: String) {
        syncedEndpoint = endpointKey
        syncedFingerprint = fingerprint
        _status.value = OpenCodeCredentialStatus(OpenCodeCredentialStateKind.SYNCED)
    }

    private fun markFailed(category: OpenCodeDiagnosticCategory, message: String) {
        // Failure is not cached: the next request retries against whatever server endpoint is current then.
        syncedEndpoint = null
        syncedFingerprint = null
        val kind = when (category) {
            OpenCodeDiagnosticCategory.INVALID_ENDPOINT -> OpenCodeCredentialStateKind.INVALID_ENDPOINT
            OpenCodeDiagnosticCategory.INVALID_AUTH -> OpenCodeCredentialStateKind.INVALID_AUTH
            OpenCodeDiagnosticCategory.LOCAL_SERVER_FAILURE -> OpenCodeCredentialStateKind.LOCAL_SERVER_FAILURE
            else -> OpenCodeCredentialStateKind.REGISTRATION_FAILED
        }
        _status.value = OpenCodeCredentialStatus(kind, category, OpenCodeSecret.safeText(message))
    }

    companion object {
        const val INTEGRATION_ID = "opencode"
        const val CREDENTIAL_LABEL = "MAX OpenCode Zen"
    }
}

/** Map a classified model error from the OpenCode bridge to a privacy-safe diagnostics category. */
internal fun diagnosticCategoryFor(error: ModelError): OpenCodeDiagnosticCategory = when (error) {
    is ModelError.Auth -> OpenCodeDiagnosticCategory.INVALID_AUTH
    is ModelError.FreeUsageLimit -> OpenCodeDiagnosticCategory.ANONYMOUS_FREE_LIMIT
    is ModelError.QuotaExceeded -> OpenCodeDiagnosticCategory.AUTHENTICATED_QUOTA_EXHAUSTED
    is ModelError.ModelNotFound, is ModelError.ModelNotAvailable -> OpenCodeDiagnosticCategory.UNSUPPORTED_MODEL
    is ModelError.OpenCodeCredentialFailed -> when (error.category) {
        OpenCodeDiagnosticCategory.INVALID_ENDPOINT.wire -> OpenCodeDiagnosticCategory.INVALID_ENDPOINT
        OpenCodeDiagnosticCategory.INVALID_AUTH.wire -> OpenCodeDiagnosticCategory.INVALID_AUTH
        OpenCodeDiagnosticCategory.LOCAL_SERVER_FAILURE.wire -> OpenCodeDiagnosticCategory.LOCAL_SERVER_FAILURE
        OpenCodeDiagnosticCategory.MISSING_CREDENTIAL.wire -> OpenCodeDiagnosticCategory.MISSING_CREDENTIAL
        else -> OpenCodeDiagnosticCategory.REGISTRATION_FAILED
    }
    is ModelError.Server -> OpenCodeDiagnosticCategory.PROVIDER_UNAVAILABLE
    is ModelError.Network, is ModelError.OpenCodeServerFailed -> OpenCodeDiagnosticCategory.LOCAL_SERVER_FAILURE
    else -> OpenCodeDiagnosticCategory.PROVIDER_UNAVAILABLE
}
