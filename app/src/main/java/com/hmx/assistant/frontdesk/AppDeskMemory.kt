package com.hmx.assistant.frontdesk

import com.hmx.assistant.core.learn.memory.MemoryIndex
import com.hmx.assistant.core.learn.memory.MemoryItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

/** The total number of relevant memories put into the foreground context can be up to this many words. */
const val DESK_MEMORY_MAX_CHARS = 1_500

/** Each sentence can fetch at most this many related memories. */
private const val DESK_MEMORY_ITEMS = 5

/** The maximum time you can wait to check the memory is this long; when reading the memory file and it gets stuck, this paragraph will be missing, and the front desk will talk as usual. */
const val DESK_MEMORY_TIMEOUT_MS = 3_000L

/**
 * Relevant memory for each user's original sentence at the front desk: When the memory master switch ([enabled] is on, press this sentence to search, one line at a time, and the total length does not exceed [DESK_MEMORY_MAX_CHARS];
 * It is null when the switch is off, not retrieved, or exceeds [timeoutMs] and has not been read out. Read only local memory, not connected to the Internet.
 */
class AppDeskMemory(
    private val enabled: () -> Boolean,
    private val items: () -> List<MemoryItem>,
    private val timeoutMs: Long = DESK_MEMORY_TIMEOUT_MS,
) {
    suspend fun recall(text: String): String? {
        if (!enabled()) return null
        return withTimeoutOrNull(timeoutMs) {
            runInterruptible(Dispatchers.IO) { render(MemoryIndex(items()).search(text, DESK_MEMORY_ITEMS).map { it.first }) }
        }
    }

    private fun render(found: List<MemoryItem>): String? {
        val out = StringBuilder()
        for (item in found) {
            val line = "- " + item.content
            val next = if (out.isEmpty()) line else "\n$line"
            if (out.length + next.length > DESK_MEMORY_MAX_CHARS) {
                // If the first item is too long, cut it short and put it in. If the other items cannot fit, leave them out.
                if (out.isEmpty()) out.append(line.takeWhole(DESK_MEMORY_MAX_CHARS))
                break
            }
            out.append(next)
        }
        return out.toString().ifBlank { null }
    }
}
