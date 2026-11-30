package com.hmx.assistant.core.model

/** The key was rejected by the upstream with: HTTP status (429 Throttling; 401/403 Invalid or Blocked) and its proposed cooldown. */
data class KeyRejection(val status: Int, val retryAfterMs: Long?)

/**
 * A logical request is rotated according to the key pool: When the result of [send] is judged as "this key is rejected" by [rejectionOf], first submit [rejected]
 * (The wiring area records the status code 429 Cooling or 401/403 Exhausted), then ask [nextKey] for the next resend; each key can be tried once at most.
 * If there are no other keys available in the pool, the last result will be returned unchanged. Budgets, cancellations and network errors are not handled here.
 */
suspend fun <T> withKeyRotation(
    nextKey: () -> String?,
    rejected: ((key: String, retryAfterMs: Long?, status: Int) -> Unit)?,
    rejectionOf: (T) -> KeyRejection?,
    send: suspend (String?) -> T,
): T {
    var key = nextKey()
    val attempted = mutableSetOf(key)
    while (true) {
        val result = send(key)
        val rejection = rejectionOf(result) ?: return result
        if (key == null || rejected == null) return result
        rejected(key, rejection.retryAfterMs, rejection.status)
        val next = nextKey()
        if (next.isNullOrBlank() || !attempted.add(next)) return result
        key = next
    }
}

/** Dialogue adapter path: reject based on original HTTP status. The rejection callback carries a status code, and the wiring distinguishes 429 cooling and 401/403 exhaustion accordingly. */
internal suspend fun requestWithKeyRotation(
    nextKey: () -> String?,
    rejected: ((String, Long?, Int) -> Unit)?,
    send: suspend (String?) -> RawResponse,
): RawResponse = withKeyRotation(nextKey, rejected, { response ->
    if (response.status in REJECTED_KEY_STATUSES) {
        KeyRejection(response.status, HttpSupport.retryAfterMs(response.retryAfter, response.body))
    } else null
}, send)

/**
 * In the failures that have been mapped to [ModelError] (speech transcription, reading, etc. without calling [RawResponse]), is it "this key is rejected".
 * Search along the cause chain: the speech layer will wrap [ModelError] and throw it away. Recognizes the same three states as [requestWithKeyRotation].
 */
fun keyRejectionOf(error: Throwable): KeyRejection? = generateSequence(error) { it.cause }
    .take(MAX_CAUSE_DEPTH)
    .firstNotNullOfOrNull { cause ->
        when (cause) {
            is ModelError.RateLimited -> KeyRejection(429, cause.retryAfterMs)
            is ModelError.Auth -> KeyRejection(401, null)
            is ModelError.Server -> cause.status.takeIf { it in REJECTED_KEY_STATUSES }?.let { KeyRejection(it, null) }
            else -> null
        }
    }

private val REJECTED_KEY_STATUSES = setOf(401, 403, 429)
private const val MAX_CAUSE_DEPTH = 8
