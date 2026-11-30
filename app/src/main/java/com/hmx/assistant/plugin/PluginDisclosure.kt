package com.hmx.assistant.plugin

/**
 * Disclosure for users before installing a plug-in: what tools will be obtained (name → risk level) and whether the system prompt words will be rewritten.
 * The plugin script runs in the App process, and UI uses this disclosure to honestly tell users that it can read conversations, memories, and model keys.
 */
data class PluginDisclosure(val tools: List<Pair<String, String>>, val rewritesPrompt: Boolean)

fun PluginManifest.disclosure(): PluginDisclosure = PluginDisclosure(
    tools = tools.map { it.name to (it.risk ?: "read") },
    rewritesPrompt = promptTransform != null,
)

/** The default prompt word rules of the plug-in (persona.conf): all are comments, which means the prompt words are not changed; "Restore default" writes this back. */
val DEFAULT_PERSONA_CONF: String = """
    # Prompt rewriting configuration. Changes take effect on the next task.
    # prefix / suffix: wrap the whole system prompt (one line each)
    # replace: one per line, format  old text=>new text  (literal match, not regex)
    # Add [model name fragment] at the start of a line to limit it to that model, e.g. [claude]prefix=…
    #
    # Example: answer first, then explain
    # prefix=Lead with the conclusion, then the reasons. Say you are unsure when you are unsure; do not waffle.
    #
    # Example: remove a fixed phrase
    # replace=You are MAX, the user's personal assistant on their phone.=>You are MAX.
    #
    # Example: add a rule
    # suffix=Keep answers to three sentences unless the user asks for detail.
""".trimIndent()
