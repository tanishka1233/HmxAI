package com.hmx.assistant.core.model

/**
 * SSE Framing: Feed in line by line, save `data:` lines, and when encountering blank lines, combine them into one event and hand it over; other fields (event:, id:, comments) are not read.
 * Streaming reading and "The entire reply is actually SSE" are shared.
 */
internal class SseFramer {
    private val data = mutableListOf<String>()

    /** Feeds a line; returns an event if the line ends, otherwise returns null. */
    fun feed(line: String): String? = when {
        line.isEmpty() -> flush()
        isData(line) -> { data += line.removePrefix("data:").removePrefix(" "); null }
        else -> null
    }

    /** Hand over the event that has not encountered a blank line (called when the stream ends); if not, return null. */
    fun flush(): String? {
        if (data.isEmpty()) return null
        val event = data.joinToString("\n")
        data.clear()
        return event
    }

    companion object {
        /** This line delivers data (`data:` field); comments, event / id / retry and blank lines are just the frame of the stream without content. */
        fun isData(line: String): Boolean = line.startsWith("data:")
    }
}
