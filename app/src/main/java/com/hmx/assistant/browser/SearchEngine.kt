package com.hmx.assistant.browser

import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID

/**
 * A search engine: the start page and address bar display the name ([displayName]), and the search term is replaced by the search URL ([searchUrl]),
 * Then read back the search terms from the URL ([queryOf], used to display the search terms in "Recently Opened" and the address bar).
 * The built-in ones are [SearchEngine], and the ones added by users are [CustomSearchEngine].
 */
sealed interface SearchEngineSpec {
    val id: String
    val displayName: String

    fun searchUrl(query: String): String

    /** When the URL is the search result page of this engine, it is the search word, otherwise it is null. */
    fun queryOf(url: String): String?

    companion object {
        /** The URL is the search result page of which engine in [engines] and what is being searched for; it is not null. Only decode once. */
        fun match(url: String, engines: List<SearchEngineSpec>): Pair<SearchEngineSpec, String>? =
            engines.firstNotNullOfOrNull { e -> e.queryOf(url)?.let { e to it } }

        /** The URL is the search result page of which engine in [engines]; it is not null. */
        fun of(url: String, engines: List<SearchEngineSpec>): SearchEngineSpec? = match(url, engines)?.first
    }
}

/**
 * Built-in search engine. Each one is just a prefix: the search URL is the prefix plus the encoded word, and in turn, you can identify what you are searching for from the URL.
 * The name is chosen according to the interface language: the brand name is written in most languages, and the abbreviation and Chinese are "Bing", "Google" and "Baidu".
 */
enum class SearchEngine(override val id: String, private val nameRes: Int, private val prefix: String) : SearchEngineSpec {
    Bing("bing", R.string.browser_engine_bing, "https://www.bing.com/search?q="),
    Google("google", R.string.browser_engine_google, "https://www.google.com/search?q="),
    DuckDuckGo("duckduckgo", R.string.browser_engine_duckduckgo, "https://duckduckgo.com/?q="),
    Baidu("baidu", R.string.browser_engine_baidu, "https://www.baidu.com/s?wd=");

    override val displayName: String get() = tr(nameRes)

    override fun searchUrl(query: String): String = prefix + URLEncoder.encode(query.trim(), "UTF-8")

    override fun queryOf(url: String): String? {
        if (!url.startsWith(prefix)) return null
        val q = url.removePrefix(prefix).substringBefore('&').substringBefore('#')
        return decode(q)
    }

    companion object {
        fun fromId(id: String?): SearchEngine? = entries.firstOrNull { it.id == id }
    }
}

/**
 * Search engine added by the user: a URL template, using [PLACEHOLDER] to represent the search term, such as `https://example.com/search?q=%s`.
 * The template must have exactly one placeholder; the generated URL starts with the first half of the template, followed (if any) by the second half of the template.
 * When reading back the search term from the URL, if the second half is empty, it will be retrieved until `&` or `#`, otherwise it will be retrieved until the position where the second half appears.
 */
@ConsistentCopyVisibility
data class CustomSearchEngine private constructor(
    override val id: String,
    private val name: String,
    val template: String,
) : SearchEngineSpec {
    override val displayName: String get() = name

    private val prefix = template.substringBefore(PLACEHOLDER)
    private val suffix = template.substringAfter(PLACEHOLDER, "")

    override fun searchUrl(query: String): String =
        template.replace(PLACEHOLDER, URLEncoder.encode(query.trim(), "UTF-8"))

    override fun queryOf(url: String): String? {
        if (!url.startsWith(prefix)) return null
        val rest = url.removePrefix(prefix)
        val raw = if (suffix.isEmpty()) {
            rest.substringBefore('&').substringBefore('#')
        } else {
            rest.substring(0, suffixStart(rest) ?: return null)
        }
        return decode(raw)
    }

    /** The position where the second half of the template appears: it must be followed by the end, `&` or `#`, to avoid truncation errors when the search term also happens to contain this paragraph. */
    private fun suffixStart(rest: String): Int? {
        var from = 0
        while (true) {
            val i = rest.indexOf(suffix, from)
            if (i < 0) return null
            val after = i + suffix.length
            if (after == rest.length || rest[after] == '&' || rest[after] == '#') return i
            from = i + 1
        }
    }

    companion object {
        const val PLACEHOLDER = "%s"

        /** Create one based on the name and URL entered by the user; when the name is empty, the URL is not http(s) or is not exactly a placeholder, it is null. */
        fun create(name: String, template: String): CustomSearchEngine? =
            create("custom:" + UUID.randomUUID(), name, template)

        /** Restore from the saved content; when it is illegal (old version, file is modified), it is null. */
        internal fun create(id: String, name: String, template: String): CustomSearchEngine? {
            val n = name.trim()
            val t = template.trim()
            if (n.isEmpty() || id.isBlank() || !valid(t)) return null
            return CustomSearchEngine(id, n, t)
        }

        private fun valid(template: String): Boolean {
            if (Regex(PLACEHOLDER).findAll(template).count() != 1) return false
            if (!template.startsWith("http://") && !template.startsWith("https://")) return false
            if (template.any { it.isWhitespace() }) return false
            val hostStart = template.indexOf("://") + 3
            val authorityEnd = listOf(template.indexOf('/', hostStart), template.indexOf('?', hostStart), template.indexOf('#', hostStart))
                .filter { it >= 0 }.minOrNull() ?: template.length
            if (template.indexOf(PLACEHOLDER) < authorityEnd) return false
            return runCatching { URI(template.replace(PLACEHOLDER, "mika")).rawAuthority?.isNotBlank() == true }.getOrDefault(false)
        }
    }
}

private fun decode(raw: String): String? =
    runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrNull()?.trim()?.takeIf { it.isNotEmpty() }
