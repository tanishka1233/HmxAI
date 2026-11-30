package com.hmx.assistant.browser

import com.hmx.assistant.core.cap.web.WebUrlPolicy

/**
 * A sentence entered in the address bar and homepage search box → the URL to be opened.
 * - Open it as it is with `://` (whether it can be opened is determined by [WebUrlPolicy.checkNavigable];
 * - localhost, IPv4, IPv6 in square brackets (can contain port and path), add http://;
 * - Like a domain name (English letters, numbers, hyphens separated by dots, the last paragraph is at least two letters or xn--, can include port and path) add https://;
 * - For the rest (including spaces, Chinese, only one word, email, etc.), use [engine] to search, and Bing will be the default.
 */
object AddressInput {
    private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")
    private val LABEL = Regex("^[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?$")
    private val TLD = Regex("^([A-Za-z]{2,63}|xn--[A-Za-z0-9-]{1,59})$")
    private val IPV4 = Regex("^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$")
    private val IPV6 = Regex("^\\[[0-9A-Fa-f:.]+]$")
    private val PORT = Regex("^\\d{1,5}$")

    /** null when the input is empty (only blank). */
    fun resolve(input: String, engine: SearchEngineSpec = SearchEngine.Bing): String? {
        val s = input.trim()
        if (s.isEmpty()) return null
        if (s.any { it.isWhitespace() }) return search(s, engine)
        if (SCHEME.containsMatchIn(s)) return s
        val (host, port) = authority(s) ?: return search(s, engine)
        if (port != null && (!PORT.matches(port) || port.toInt() !in 1..65535)) return search(s, engine)
        return when {
            host.equals("localhost", ignoreCase = true) || IPV4.matches(host) || IPV6.matches(host) -> "http://$s"
            domain(host) -> "https://$s"
            else -> search(s, engine)
        }
    }

    fun search(query: String, engine: SearchEngineSpec = SearchEngine.Bing): String = engine.searchUrl(query)

    /** When the URL is a search result page of a search engine in [engines], it is the search word, otherwise it is null. */
    fun searchQuery(url: String, engines: List<SearchEngineSpec> = SearchEngine.entries): String? =
        SearchEngineSpec.match(url, engines)?.second

    /** The host name and port from the beginning to the first / ? #; when there are characters such as @ that are not like the host name, it is null. */
    private fun authority(s: String): Pair<String, String?>? {
        val auth = s.substringBefore('/').substringBefore('?').substringBefore('#')
        if (auth.isEmpty() || '@' in auth) return null
        if (auth.startsWith("[")) {
            val end = auth.indexOf(']')
            if (end < 0) return null
            val rest = auth.substring(end + 1)
            if (rest.isNotEmpty() && !rest.startsWith(":")) return null
            return auth.substring(0, end + 1) to rest.removePrefix(":").ifEmpty { null }
        }
        val parts = auth.split(':')
        return when (parts.size) {
            1 -> parts[0] to null
            2 -> parts[0] to parts[1]
            else -> null
        }
    }

    private fun domain(host: String): Boolean {
        val labels = host.split('.')
        if (labels.size < 2) return false
        return labels.all { LABEL.matches(it) } && TLD.matches(labels.last())
    }
}
