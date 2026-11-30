package com.hmx.assistant.core.screen.observation

/**
 * Untrusted content (webpage text and script results, network responses, other AI answers, words in the platform) is a fixed mark when it is passed to the model.
 * Only apply it once where you can create this observation and write tool results, and do not apply it for subsequent cropping and compression; the meaning of the mark must be stated once in the system prompt word.
 * The closing tag in the text is escaped, and the text cannot be closed at this level in advance. What is recorded in the ledger is the original text without markings.
 */
object Untrusted {
    const val OPEN = "<untrusted>"
    const val CLOSE = "</untrusted>"
    const val OVERHEAD = 2 + OPEN.length + CLOSE.length

    /** Set the tag; return the empty one as is. */
    fun wrap(text: String): String = if (text.isEmpty()) text else "$OPEN\n" + text.replace(CLOSE, "<\\/untrusted>") + "\n$CLOSE"

    /** The entire wrapped field must still meet the maximum length declared by the tool. */
    fun wrapWithin(text: String, maxChars: Int): String {
        require(maxChars >= OVERHEAD)
        val escaped = text.replace(CLOSE, "<\\/untrusted>")
        return if (escaped.isEmpty()) escaped else "$OPEN\n${escaped.take(maxChars - OVERHEAD)}\n$CLOSE"
    }
}
