package com.hmx.assistant.settings

/**
 * Accent color (main button, selection, switch, user message, link): Default blue, any combination with dark and light colors ([ThemeMode]).
 * Green, orange, and red are not provided: they already indicate success, need for you, and error. For the values ​​of each color, see `ui/theme/Colors.kt` and `palette`.
 */
enum class ThemeAccent {
    Blue, Indigo, Purple, Pink, Teal, Graphite;

    companion object {
        fun parse(s: String?): ThemeAccent = entries.firstOrNull { it.name == s } ?: Blue
    }
}
