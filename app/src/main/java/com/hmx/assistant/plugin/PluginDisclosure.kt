package com.hmx.assistant.plugin

/**
 * 装一个插件前给用户看的披露:会得到哪些工具(名字 → 风险等级)与会不会改写系统提示词。
 * 插件脚本跑在 App 进程内,UI 用这份披露诚实地告诉用户它能读到对话、记忆和模型密钥。
 */
data class PluginDisclosure(val tools: List<Pair<String, String>>, val rewritesPrompt: Boolean)

fun PluginManifest.disclosure(): PluginDisclosure = PluginDisclosure(
    tools = tools.map { it.name to (it.risk ?: "read") },
    rewritesPrompt = promptTransform != null,
)

/** 插件默认的提示词规则(persona.conf):全是注释,等于不改提示词;「还原默认」写回这份。 */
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
