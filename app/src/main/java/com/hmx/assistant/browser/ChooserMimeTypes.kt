package com.hmx.assistant.browser

/** The type given by the web page file selection box → the MIME type of the system selector. */
object ChooserMimeTypes {
    /**
     * The extension (starting with `.`) is given to [mimeOf] and replaced with MIME, and the others are left as they are; empty ones are discarded; if there is none, all types are used.
     */
    fun of(acceptTypes: List<String>, mimeOf: (String) -> String?): List<String> {
        val types = acceptTypes.mapNotNull { raw ->
            val t = raw.trim()
            when {
                t.isEmpty() -> null
                t.startsWith(".") -> mimeOf(t.removePrefix(".").lowercase())
                else -> t
            }
        }.distinct()
        return types.ifEmpty { listOf("*/*") }
    }
}
