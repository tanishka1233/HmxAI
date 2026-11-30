package com.hmx.assistant.core.search

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A web search result; the text is only untrustworthy information and cannot be used as an instruction. */
data class WebSearchHit(val title: String, val url: String, val snippet: String)

sealed interface WebSearchResult {
    data class Success(val hits: List<WebSearchHit>) : WebSearchResult
    data class Failure(val code: String, val message: String, val retryAfterSeconds: Long? = null) : WebSearchResult
}

/** Web search port. It is provided according to the service provider selected by the user (see [WebSearchProvider]); the search tool will not be provided without configuration. */
interface WebSearch {
    suspend fun search(query: String, count: Int): WebSearchResult

    companion object {
        /** Maximum number of items required at one time: each company has different upper limit, click this to avoid sending too much untrustworthy content into the model context. */
        const val MAX_COUNT = 10

        /** Only accept HTTP(S), do not include query or fragment, or account password in the address to avoid conflict with request parameters. */
        fun parseEndpoint(raw: String): HttpUrl? = raw.trim().toHttpUrlOrNull()?.takeIf {
            (it.scheme == "https" || it.scheme == "http") && it.query == null && it.fragment == null &&
                it.username.isEmpty() && it.password.isEmpty()
        }
    }
}
