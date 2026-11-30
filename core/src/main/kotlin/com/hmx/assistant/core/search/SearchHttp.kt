package com.hmx.assistant.core.search

import com.hmx.assistant.core.model.ApiKeyText
import com.hmx.assistant.core.net.JsonHttp
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response

/**
 * The section shared by all search service providers: sending a request, changing the common HTTP status to failure for the model, and reading JSON.
 * Each special status is recognized by [special] first: it can be a failure (such as SearXNG's 403), or it can be a result (such as Jina's zero hit return of 422).
 */
internal object SearchHttp {
    /** A summary can be at most this long: the endpoint is not trusted and the entire page of text cannot be crammed into the model context. */
    private const val MAX_SNIPPET_CHARS = 600

    fun json(body: JsonObject): RequestBody = JsonHttp.json(body)

    /**
     * If there are characters in the key that cannot fit in the request header, an authentication failure will be given directly to the model: otherwise, the exception message thrown by OkHttp will carry the entire key.
     * Returns null when legal.
     */
    fun unusableKey(key: String): WebSearchResult.Failure? =
        if (ApiKeyText.isHeaderLegal(key)) null
        else WebSearchResult.Failure("authentication_failed", "The configured API key contains unusable characters.")

    suspend fun call(
        client: OkHttpClient,
        request: Request,
        special: (Response) -> WebSearchResult? = { null },
        parse: (JsonObject) -> WebSearchResult,
    ): WebSearchResult = JsonHttp.call(
        client, request, "search", special = special,
        failure = { WebSearchResult.Failure(it.code, it.message, it.retryAfterSeconds) },
        parse = parse,
    )

    fun text(o: JsonObject, name: String): String = JsonHttp.text(o, name)

    /** No results without URL; excerpt truncated. */
    fun hit(title: String, url: String, snippet: String): WebSearchHit? =
        if (url.isBlank()) null else WebSearchHit(title, url, snippet.trim().let(::clip))

    /** Truncate by code point: Digests coming from untrusted endpoints, surrogate pairs such as emoji cannot be cut into half characters. */
    private fun clip(s: String): String =
        if (s.codePointCount(0, s.length) <= MAX_SNIPPET_CHARS) s
        else s.substring(0, s.offsetByCodePoints(0, MAX_SNIPPET_CHARS)) + "…"
}