package com.hmx.assistant.core.learn.knowledge

enum class Surface { Android, Web, Desktop }

/** A piece of App(APP.md,[Surface.Android]) or site(SITE.md,[Surface.Web]) knowledge. */
data class KnowledgeEntry(
    val name: String,
    val display: String,
    val surface: Surface,
    val packages: List<String>,
    val domains: List<String>,
    val aliases: List<String>,
    val open: String?,
    val description: String,
    val body: String?,
    /** When there are multiple package names for the same App, the alias corresponds to the corresponding package name (such as "Meituan Takeout" → Takeout independent package). */
    val packageAliases: Map<String, String> = emptyMap(),
    /** Pages that have been verified by real devices and can be directly accessed by open_link; the header is written as `links: ["name | uri", "name | uri | package name", …]`. */
    val links: List<Link> = emptyList(),
    /** The entry name of another running surface of the same service: App entry writes its site, and site entry writes its App. */
    val related: List<String> = emptyList(),
    /** Declaration of site command (only available on site); script text is taken from [GuideCatalog.siteCommands]. */
    val commands: List<SiteCommandDecl> = emptyList(),
    /** Attached to the text is MAX a trial draft of App self-study and unverified knowledge. */
    val trial: Boolean = false,
) {
    /** The name shared by App of the same service and the site: the name of App when the site is associated with App. */
    val service: String get() = if (surface == Surface.Web) related.firstOrNull() ?: name else name
}

/** A direct link; the web link must contain [packageName](which App opens it). */
data class Link(val name: String, val uri: String, val packageName: String? = null)
