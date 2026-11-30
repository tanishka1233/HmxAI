package com.hmx.assistant.core.prompt

import java.util.concurrent.ConcurrentHashMap

/**
 * The prompt words released with App are all under the resource directory prompts/, see prompts/README.md for hierarchy:
 * system/ Identity (L0), capabilities/ One paragraph for each ability (L1), tools/ Description of each tool, feedback/ Feedback from the tool and main loop to the model,
 * roles/ Internal roles (list criteria, verification, description, positioning...).
 * {{name}} in the text is filled in by the caller; if it is omitted, an error will be reported directly and the placeholder will not be sent to the model.
 */
object Prompts {
    private val cache = ConcurrentHashMap<String, String>()

    /** Original text of the resource (remove leading and trailing blanks). */
    fun read(path: String): String = cache.getOrPut(path) {
        checkNotNull(Prompts::class.java.getResourceAsStream("/prompts/$path")) { "missing prompts/$path" }
            .bufferedReader(Charsets.UTF_8).use { it.readText() }.trim()
    }

    fun system(name: String): String = read("system/$name.md")

    fun capability(name: String): String = read("capabilities/$name.md")

    fun role(name: String): String = read("roles/$name.md")

    /** A short description of the set of entrance tools (prompts/entries/<Tool name>.md). */
    fun entry(tool: String): String = read("entries/$tool.md")

    /** A tool sends instructions to the model (prompts/tools/<file>.md), fill in the placeholders. */
    fun tool(file: String, vararg vars: Pair<String, Any?>): String = fill(read("tools/$file.md"), vars.toMap())

    /** One-pass replacement: Even if there is {{…}} in the filled-in value (words on the screen, user's words), it will remain unchanged. */
    fun fill(template: String, vars: Map<String, Any?>): String = PLACEHOLDER.replace(template) { m ->
        val k = m.groupValues[1]
        check(k in vars) { "unfilled placeholder {{$k}} in: ${template.take(80)}" }
        vars[k].toString()
    }

    private val PLACEHOLDER = Regex("\\{\\{([a-z0-9_]+)\\}\\}")
}
