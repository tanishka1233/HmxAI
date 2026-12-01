package com.hmx.assistant.core.proactive

/**
 * When the user clicks on the reminder, MAX writes the message into the conversation: Lists several notifications deemed worthy of reminder. Pure function, no tuning model; fixed sentences ([Copy]) are given by App according to the interface language.
 *
 * This message will be displayed as Markdown (both on the conversation page and in the floating window). The words in the notice were written by others: clean and truncate them first ([NoticeFilter.clean]),
 * Then escape the meaningful symbols in Markdown ([plain]), and put them in quotation marks, not at the beginning of the line: the links, pictures, titles, and lists written in the notification are all just words.
 * I can’t click or layout. How it is treated when it is handed over to the model is irrelevant here (see [com.hmx.assistant.core.agent.NoticeTurn]).
 */
object NoticeTalk {
    /** The maximum number of messages in a message can be listed (new ones first); if there are extra messages, only the remaining messages will be listed. */
    const val ITEMS_MAX = 6
    const val APP_MAX = 40
    const val TITLE_MAX = 60
    const val TEXT_MAX = 200
    const val REASON_MAX = 80

    /**
     * [app] is the App name read from the system according to the package name, [time] is the scheduled time of App; [title](the conversation name), [text](that sentence; in groups, who said it)
     * From the notification, [reason] is the reason the model is written.
     */
    data class Item(val app: String, val time: String, val title: String, val text: String, val reason: String)

    /** A few fixed sentences: the beginning ([intro], the parameter is the number of items listed), the line of reasons ([reason], the parameter is the reason), the ones not listed ([more], the parameter is the number of items), and the end. */
    class Copy(val intro: (Int) -> String, val reason: (String) -> String, val more: (Int) -> String, val outro: String)

    /**
     * The message that was written, and the number of messages actually listed in it ([shown]: the first few messages that were handed in). Only those listed can be recorded as seen:
     * Keep the ones not listed and click on them next time. The number of messages is given by the person who wrote the message, and those who don't want to use it will be counted again.
     */
    class Composed(val text: String, val shown: Int)

    /** [items] New first, list the first [ITEMS_MAX] items; when empty, return null (nothing to say). */
    fun compose(items: List<Item>, copy: Copy): Composed? {
        if (items.isEmpty()) return null
        val shown = items.take(ITEMS_MAX)
        val text = buildString {
            append(copy.intro(shown.size))
            shown.forEachIndexed { i, it ->
                append("\n\n")
                // The first line: which App, which session (the title of the notification: person, group, or "account notification"), what time
                val title = field(it.title, TITLE_MAX)
                append("**").append(i + 1).append(". ").append(field(it.app, APP_MAX))
                if (title.isNotEmpty()) append(" · ").append(title)
                if (it.time.isNotBlank()) append(" · ").append(field(it.time, APP_MAX))
                append("**")
                // Second line: That sentence (who said it in the group)
                val text = field(it.text, TEXT_MAX)
                if (text.isNotEmpty()) append('\n').append('“').append(text).append('”')
                val reason = field(it.reason, REASON_MAX)
                if (reason.isNotEmpty()) append('\n').append(copy.reason(reason))
            }
            if (items.size > shown.size) append("\n\n").append(copy.more(items.size - shown.size))
            append("\n\n").append(copy.outro)
        }
        return Composed(text, shown.size)
    }

    private fun field(s: String, max: Int): String = plain(NoticeFilter.clean(s, max))

    // Symbols that will work in Markdown (CommonMark plus table, strikethrough): Adding a backslash in front is just a word
    private const val SPECIAL = "\\`*_[]<>&~#|"

    /** Escape the meaningful symbols in [s] in Markdown; [s] should already be a line (cleaned). */
    fun plain(s: String): String = buildString(s.length + 8) {
        for (ch in s) {
            if (ch in SPECIAL) append('\\')
            append(ch)
        }
    }
}
