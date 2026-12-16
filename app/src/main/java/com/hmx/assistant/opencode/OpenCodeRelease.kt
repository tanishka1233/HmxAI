package com.hmx.assistant.opencode

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** What `https://opencode.ai/update/api/latest/cli/npm` says the current OpenCode CLI is. */
data class OpenCodeRelease(val version: String, val packageName: String)

/** One platform build of a release, as listed by the npm registry. */
data class OpenCodeArtifact(val version: String, val url: String, val integrity: String, val size: Long)

class OpenCodeMetadataException(message: String) : Exception(message)

/**
 * Parsing and naming for the OpenCode CLI download. OpenCode ships one npm package per platform
 * (`@opencode/cli-linux-arm64-musl`, …) whose tarball contains `package/bin/opencode`; the official installer does the
 * same, this only keeps the metadata handling testable without a phone.
 */
object OpenCodeReleases {
    const val LATEST_URL = "https://opencode.ai/update/api/latest/cli/npm"
    private const val REGISTRY = "https://registry.npmjs.org"

    private val json = Json { ignoreUnknownKeys = true }

    fun parseLatest(body: String): OpenCodeRelease {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject
            ?: throw OpenCodeMetadataException("The OpenCode version service sent something unexpected.")
        val version = root.string("version")?.trim().orEmpty()
        if (version.isEmpty()) throw OpenCodeMetadataException("The OpenCode version service gave no version.")
        val metadata = root["metadata"] as? JsonObject
        val pkg = metadata?.string("package")?.trim()?.takeIf { it.isNotEmpty() }
            ?: root.string("package")?.trim()
            ?: "@opencode/cli"
        return OpenCodeRelease(version.removePrefix("v"), pkg)
    }

    fun parseArtifact(body: String, version: String): OpenCodeArtifact {
        val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject
            ?: throw OpenCodeMetadataException("The npm registry sent something unexpected.")
        val dist = root["dist"] as? JsonObject
            ?: throw OpenCodeMetadataException("This OpenCode build has no download in the registry.")
        val url = dist.string("tarball")?.trim().orEmpty()
        if (url.isEmpty()) throw OpenCodeMetadataException("This OpenCode build has no download address.")
        if (!url.startsWith("https://")) throw OpenCodeMetadataException("The OpenCode download address is not HTTPS.")
        val integrity = dist.string("integrity")?.trim().orEmpty()
        if (!integrity.startsWith("sha512-")) throw OpenCodeMetadataException("This OpenCode build has no sha512 checksum.")
        val size = (dist["unpackedSize"] as? JsonPrimitive)?.longOrNull ?: -1L
        return OpenCodeArtifact(version, url, integrity, size)
    }

    /** Platforms the PRoot Alpine sandbox can run. */
    fun target(abis: List<String>): String? = when {
        abis.any { it == "arm64-v8a" } -> "linux-arm64-musl"
        abis.any { it == "x86_64" || it == "x86-64" } -> "linux-x64-musl"
        else -> null
    }

    /** `@opencode/cli` + `linux-arm64-musl` → `@opencode/cli-linux-arm64-musl`. */
    fun platformPackage(packageName: String, target: String): String {
        val scope = packageName.substringBeforeLast('/', "")
        val name = packageName.substringAfterLast('/')
        return if (scope.isEmpty()) "$name-$target" else "$scope/$name-$target"
    }

    fun registryUrl(packageName: String, target: String, version: String): String =
        "$REGISTRY/${platformPackage(packageName, target)}/$version"

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
}
