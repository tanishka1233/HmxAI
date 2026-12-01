package com.hmx.assistant.download

import com.hmx.assistant.about.MaxLinks
import com.hmx.assistant.about.UpdateMirror
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * Whitelist of download addresses, shared by App updates and voice packs. The address can only be the "official address" itself, or "built-in/user-added image prefix + official address".
 * The image itself is still trusted by the user; after downloading, the size and summary are still verified (the signature of the update package is also verified), and the address is relaxed to prevent other files from being loaded in.
 *
 * - Update package ([suffix] is `.apk`): the official address can only be the HTTPS release attachment of the MAX warehouse.
 * - Voice package ([suffix] is empty): The official address is the Release address or upstream address given in the list, and the caller passes in the precise address of this file.
 * The Release address is also the release attachment of the MAX warehouse; the upstream address only recognizes HuggingFace fixed commits (`/resolve/<commit>/`),
 * As well as the GitHub original file (original license text) that is separately stated in the list and is also permanently submitted. Mirroring only mirrors GitHub post attachments.
 */
object DownloadUrls {
    private val release = "${MaxLinks.RELEASES}/download/".toHttpUrl()
    private val commit = "[0-9a-f]{40}"
    /** The upstream host and its fixed submission path form: `/<author>/<repo>/resolve/<commit>/…`, `/<author>/<repo>/<commit>/…`. */
    private val upstream = mapOf(
        "huggingface.co" to Regex("/[^/]+/[^/]+/resolve/$commit/.+"),
        "raw.githubusercontent.com" to Regex("/[^/]+/[^/]+/$commit/.+"),
    )

    /** [url] is the HTTPS release attachment of the MAX warehouse, and ends with [suffix] (not case sensitive; empty is not limited). */
    fun requireRelease(url: String, suffix: String?) {
        val parsed = url.toHttpUrl()
        requireHttps(parsed)
        require(parsed.host == release.host)
        require(parsed.encodedPath.startsWith(release.encodedPath))
        requireSuffix(parsed, suffix)
    }

    /**
     * [url] can only be [official] itself, or a prefix in [mirrors] + [official].
     * When [suffix] is `.apk`, it is the rule for update packets; when it is empty, it is the rule for voice packets. [official] can be Release or the upstream address.
     * If unqualified, throw [IllegalArgumentException].
     */
    fun requireTrusted(url: String, official: String, mirrors: List<UpdateMirror>, suffix: String?) {
        if (url == official) {
            if (suffix != null) requireRelease(url, suffix) else requireOfficialPackUrl(url)
            return
        }
        require(mirrors.any { url == it.prefix + official }) { "not an official or configured mirror URL" }
        // The caller of the official address of the update package has been verified a priori; there are two official addresses for voice packages, and the image can only be applied to the Release address.
        if (suffix == null) requireRelease(official, null)
        val parsed = url.toHttpUrl()
        require(parsed.isHttps)
        require(parsed.username.isEmpty() && parsed.password.isEmpty())
        requireSuffix(parsed, suffix)
    }

    private fun requireOfficialPackUrl(url: String) {
        val parsed = url.toHttpUrl()
        if (parsed.host == release.host) return requireRelease(url, null)
        requireHttps(parsed)
        val path = requireNotNull(upstream[parsed.host]) { "not a trusted voice-pack host" }
        require(parsed.query == null && parsed.fragment == null)
        require(path.matches(parsed.encodedPath))
    }

    private fun requireHttps(parsed: HttpUrl) {
        require(parsed.isHttps && parsed.port == 443)
        require(parsed.username.isEmpty() && parsed.password.isEmpty())
    }

    private fun requireSuffix(parsed: HttpUrl, suffix: String?) {
        if (suffix != null) require(parsed.encodedPath.endsWith(suffix, ignoreCase = true))
    }
}
