package com.hmx.assistant.core.model

import okhttp3.Request
import java.util.UUID

/**
 * The external conversation number of a conversation: each request of the same conversation (main model, picture viewing, lightweight, title creation, verification, intention judgment, explanation after termination) uses the same one.
 * Based on this, the service provider routes the request to one place and reuses the prompt word cache. Deduced from the dialogue id (UUID v3, irreversible), the dialogue id itself is not sent out.
 * Requests that do not belong to any conversation (connection tests, column models) use a new number of [fresh] each time.
 */
@JvmInline
value class ModelSession(val id: String) {
    companion object {
        fun of(conversationId: String): ModelSession =
            ModelSession(UUID.nameUUIDFromBytes("mika-conversation:$conversationId".toByteArray()).toString())

        fun fresh(): ModelSession = ModelSession(UUID.randomUUID().toString())
    }
}

/** Each request sent to the model service carries a header; the Key header is added by each adapter. */
object ClientHeaders {
    /**
     * [userAgent] indicates which version it is MAX (given by App, core does not write the version number); [sessionHeader] is the first name where the service provider declares that the session number should be placed,
     * If there is no statement (null or empty), the session number will not be sent.
     */
    fun of(userAgent: String, sessionHeader: String?, session: ModelSession): Map<String, String> = buildMap {
        put("User-Agent", userAgent)
        if (!sessionHeader.isNullOrBlank()) put(sessionHeader.trim(), session.id)
    }
}

internal fun Request.Builder.withHeaders(headers: Map<String, String>): Request.Builder =
    apply { headers.forEach { (k, v) -> headerOrReject(k, v) } }
