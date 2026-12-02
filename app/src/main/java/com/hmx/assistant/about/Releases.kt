package com.hmx.assistant.about

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** A released version: version number (without v), title, update description (Markdown), release date, release page, APK direct link. */
data class ReleaseInfo(
    val version: String,
    val name: String,
    /** Update instructions. */
    val notes: String,
    /** Release date yyyy-MM-dd; empty if the source is not written. */
    val date: String?,
    val pageUrl: String,
    val apkUrl: String?,
    /** APK The number of bytes of the attachment; it is empty when the interface is not provided. */
    val apkSize: Long? = null,
    /** APK The summary of the attachment is in the form of `sha256:<hex>`; the earlier attachment does not have it, so it only relies on the package name, version number and signature. */
    val apkDigest: String? = null,
    /** The attachment list has been read. An empty apkUrl indicates that there is no compatibility package in the list. */
    val apkListKnown: Boolean = false,
) {
    /** The address opened by "Download from GitHub": If there is APK, just download the direct link APK, if not, open the release page. */
    val downloadUrl: String get() = apkUrl ?: pageUrl
}

/**
 * Read the version information of GitHub publishing page interface (releases/latest): tag_name, name, body, published_at, html_url,
 * and browser_download_url in assets for APK for this machine (see [pickApk]).
 */
object Releases {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * In addition to the full-architecture package `MAX-v<version>.apk`, there may also be packages with only native libraries of a certain architecture, with names ending in `-<suffix>.apk`.
     * The key is the Android name of ABI and the value is the attachment name suffix.
     */
    private val ABI_APK_SUFFIX = mapOf("arm64-v8a" to "arm64")

    /** An attachment in the release. When checking the update and going to the bottom of the release page, the attachment information is read from the web page, and the fields are consistent with API. */
    internal data class ReleaseAsset(val name: String, val url: String, val size: Long? = null, val digest: String? = null)

    /** [deviceAbis] is natively supported ABI, sorted by preference (Build.SUPPORTED_ABIS); when empty, only the full architecture package is taken. */
    fun fromGitHub(text: String, deviceAbis: List<String> = emptyList()): ReleaseInfo {
        val o = json.parseToJsonElement(text).jsonObject
        val tag = o.str("tag_name") ?: error("no tag_name")
        val body = o.str("body").orEmpty()
        val assets = (o["assets"] as? JsonArray)?.mapNotNull { (it as? JsonObject)?.toAsset() }
        val apk = pickAsset(assets.orEmpty(), deviceAbis)
        val version = AppVersion.normalize(tag)
        return ReleaseInfo(
            version = version,
            name = o.str("name")?.takeIf { it.isNotBlank() } ?: version,
            notes = body.trim(),
            date = o.str("published_at")?.take(10)?.takeIf { it.length == 10 },
            pageUrl = o.str("html_url") ?: "${MaxLinks.RELEASES}/tag/$tag",
            apkUrl = apk?.url,
            apkSize = apk?.size,
            apkDigest = apk?.digest,
            apkListKnown = assets != null,
        )
    }

    /**
     * The version found from the bottom of the release page: only tag, and the update description is empty (the description is only in API).
     * If [assets] is null, it means that the attachment page cannot be read. In this case, the full architecture package address is inferred from the fixed artifact naming of the active release channel (currently `Mika-$tag.apk` on the verified upstream channel).
     * When the attachment page has been read, only packages in the list that are compatible with the device are provided.
     */
    internal fun fromPage(tag: String, assets: List<ReleaseAsset>?, deviceAbis: List<String>, releasesUrl: String): ReleaseInfo {
        val base = releasesUrl.trimEnd('/')
        val apk = assets?.let { pickAsset(it, deviceAbis) }
        val version = AppVersion.normalize(tag)
        return ReleaseInfo(
            version = version,
            name = version,
            notes = "",
            date = null,
            pageUrl = "$base/tag/$tag",
            apkUrl = apk?.url ?: if (assets == null) "$base/download/$tag/Mika-$tag.apk" else null,
            apkSize = apk?.size,
            apkDigest = apk?.digest,
            apkListKnown = assets != null,
        )
    }

    /**
     * If the machine supports a certain architecture and there is a dedicated package for this architecture in the release, the dedicated package (smaller) will be used; otherwise, the full architecture package will be used.
     * Only the special packages for other architectures are not fetched (cannot be installed), and then the release page is opened.
     */
    internal fun pickAsset(assets: List<ReleaseAsset>, deviceAbis: List<String>): ReleaseAsset? {
        val apks = assets.filter { it.name.endsWith(".apk", ignoreCase = true) }
        fun named(suffix: String) = apks.firstOrNull { it.name.endsWith("-$suffix.apk", ignoreCase = true) }
        val forDevice = deviceAbis.firstNotNullOfOrNull { abi -> ABI_APK_SUFFIX[abi]?.let(::named) }
        val universal = apks.firstOrNull { a -> ABI_APK_SUFFIX.values.none { a.name.endsWith("-$it.apk", ignoreCase = true) } }
        return forDevice ?: universal
    }

    /** Compares the suitability of the selected APK to the machine, using the same ABI priority as accessory selection. */
    internal fun apkPreference(url: String?, deviceAbis: List<String>): Int {
        if (url == null) return 0
        val name = url.substringBefore('?').substringBefore('#').substringAfterLast('/')
        val suffix = ABI_APK_SUFFIX.values.firstOrNull { name.endsWith("-$it.apk", ignoreCase = true) }
            ?: return 1
        val index = deviceAbis.indexOfFirst { ABI_APK_SUFFIX[it] == suffix }
        return if (index < 0) 0 else deviceAbis.size - index + 1
    }

    private fun JsonObject.toAsset(): ReleaseAsset? {
        val name = str("name") ?: return null
        val url = str("browser_download_url") ?: return null
        return ReleaseAsset(name, url, strOrNumber("size")?.toLongOrNull(), str("digest"))
    }

    /** For saving: write down the latest version found, the red dot will still be there when you open App next time. */
    fun toJson(r: ReleaseInfo): JsonObject = buildJsonObject {
        put("version", r.version)
        put("name", r.name)
        put("notes", r.notes)
        r.date?.let { put("date", it) }
        put("pageUrl", r.pageUrl)
        r.apkUrl?.let { put("apkUrl", it) }
        r.apkSize?.let { put("apkSize", it) }
        r.apkDigest?.let { put("apkDigest", it) }
        if (r.apkListKnown) put("apkListKnown", true)
    }

    fun fromJson(o: JsonObject): ReleaseInfo? = runCatching {
        ReleaseInfo(
            version = o.str("version")!!, name = o.str("name") ?: o.str("version")!!, notes = o.str("notes").orEmpty(),
            date = o.str("date"), pageUrl = o.str("pageUrl") ?: MaxLinks.RELEASES, apkUrl = o.str("apkUrl"),
            apkSize = o.strOrNumber("apkSize")?.toLongOrNull(), apkDigest = o.str("apkDigest"),
            apkListKnown = (o["apkListKnown"] as? JsonPrimitive)?.booleanOrNull == true,
        )
    }.getOrNull()

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.strOrNumber(key: String): String? = (this[key] as? JsonPrimitive)?.content
}
