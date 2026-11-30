package com.hmx.assistant.settings

import android.content.Context
import com.hmx.assistant.core.cap.mcp.McpCatalog
import com.hmx.assistant.core.cap.mcp.McpCatalogParser

/**
 * MCP service directory packaged with App: read `assets/mcp/catalog.json`, loose parsing (single damaged entries are skipped, and other entries are not blocked).
 * The directory contains only declarative, secret-free defaults; secrets are entered by the user at connection time and are stored and delivered encrypted.
 */
object McpCatalogAssets {
    const val ASSET_PATH = "mcp/catalog.json"

    /** Catalog copy must cover UI languages; service distinguished names are not translated. */
    val REQUIRED_LOCALES: List<String> = listOf("en", "zh", "zh-Hant", "ar", "fa", "ja", "ko", "es", "pt", "ru", "id", "tr")

    fun load(context: Context): McpCatalog = parse(
        context.assets.open(ASSET_PATH).use { it.readBytes().toString(Charsets.UTF_8) },
    )

    /** Loose parsing; single bad presets are skipped, directory-level errors are thrown as usual. */
    fun parse(text: String): McpCatalog = McpCatalogParser.parseLenient(text)
}
