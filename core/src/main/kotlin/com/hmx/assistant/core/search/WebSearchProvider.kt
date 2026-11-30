package com.hmx.assistant.core.search

/**
 * Which service provides web search. The request methods and return formats of each company are different, and there is no universal agreement, so they are implemented separately according to the service provider, and there is no "custom endpoint":
 * To connect to other searches, you can build your own SearXNG (which itself can aggregate dozens of search engines), or connect to a MCP server that provides search tools.
 * Several managed service addresses are fixed, only fill in the key; SearXNG fill in the instance address, no key is required. [wire] Save settings, you can only add them later and cannot rename or delete them.
 */
enum class WebSearchProvider(val wire: String) {
    /** Google Search grounding via Gemini API (`tools: [{googleSearch: {}}]`). */
    Google("google"),
    /** You.com: If you don’t fill in the key, you can use the free interface (100 times a day), if you fill in the key, you can use the paid interface. */
    You("you"),
    /** Jina Search(s.jina.ai): Must have key. */
    Jina("jina"),
    /** Exa Search(api.exa.ai): Must have key. */
    Exa("exa"),
    /** DeepSeek Search (api.deepseek.com/v1/tools/search): There must be a key, the same one used in the conversation DeepSeek API Key. */
    DeepSeek("deepseek"),
    /** Self-built SearXNG instance: fill in the instance address without a key; the instance must open JSON output. */
    SearXNG("searxng");

    /** The user is required to fill in the address: SearXNG instance address. */
    val needsEndpoint: Boolean get() = this == SearXNG

    /** There is a key box. */
    val takesKey: Boolean get() = this != SearXNG && this != Google

    /** If you don’t fill in the key, you can’t use it, and you won’t be allowed to save it. */
    val keyRequired: Boolean get() = this == Jina || this == Exa || this == DeepSeek

    /** According to [endpoint], [apiKey], [groundingAvailable] this one can be used; it can be used as null. */
    fun problem(endpoint: String, apiKey: String, groundingAvailable: Boolean = true): Problem? = when {
        this == Google && !groundingAvailable -> Problem.UnsupportedProvider
        needsEndpoint && WebSearch.parseEndpoint(endpoint) == null -> Problem.Endpoint
        keyRequired && apiKey.isBlank() -> Problem.Key
        else -> null
    }

    enum class Problem { Endpoint, Key, UnsupportedProvider }

    companion object {
        /** The value stored in the setting; when it is not recognized, it is null. */
        fun of(wire: String?): WebSearchProvider? = entries.firstOrNull { it.wire == wire }
    }
}
