package com.hmx.assistant.core.frontdesk

/** A task sent by the front desk: [words] is the user's original words when dispatching the order, [at] is the time when the order is dispatched. */
data class DeskTaskEntry(val taskId: String, val title: String, val words: String, val at: Long)

/** In this dialogue, the tasks assigned by the front desk are arranged in order of dispatch; check it to prevent duplicate orders and check task numbers. Thread safe. */
class DeskLedger {
    /** Each item and its duplicate check key (which item the front desk wants; the default is the original word). */
    private val entries = mutableListOf<Pair<DeskTaskEntry, String>>()

    @Synchronized
    fun add(entry: DeskTaskEntry, asked: String = entry.words) {
        entries += entry to asked.trim()
    }

    @Synchronized
    fun all(): List<DeskTaskEntry> = entries.map { it.first }

    @Synchronized
    fun get(taskId: String): DeskTaskEntry? = entries.firstOrNull { it.first.taskId == taskId }?.first

    /** [since] and the latest one sent after that with the same duplicate check key (ignoring leading and trailing blanks); if not, it is null. */
    @Synchronized
    fun find(asked: String, since: Long): DeskTaskEntry? {
        val key = asked.trim()
        return entries.lastOrNull { (entry, k) -> entry.at >= since && k == key }?.first
    }
}
