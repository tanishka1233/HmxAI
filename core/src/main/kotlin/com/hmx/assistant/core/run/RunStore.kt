package com.hmx.assistant.core.run

/** Minimal persistent record of running status. After the operation is interrupted, you will only be notified and allowed to rerun, and will not resume running from the screen. */
data class StoredRun(
    val id: RunId,
    val threadId: String,
    val goal: String,
    val phase: RunPhase,
    val reply: String? = null,
    val deliveryId: String? = null,
    val roundInProgress: Boolean = false,
    val triggerWindowKey: String? = null,
    val runSucceeded: Boolean? = null,
    /** The reply address and inbound number of non-local tasks; old records will still be restored as local tasks by default. */
    val channelPeer: ChannelPeer? = null,
    val channelMessageId: String? = null,
    /** The original words of the conversation are shown to others and recorded; [goal] of the condition check operation is the generated check target, and the original text of the condition written by the user is stored here. */
    val userText: String? = null,
    /** The number of the persistent queue entry; this is used to prevent registered runs from being requeued for execution during recovery. */
    val followUpId: String? = null,
    /** The number of the detailed running record; after the process is interrupted, it is only read to generate instructions, and tool calls are not replayed accordingly. */
    val recordId: String? = null,
)

interface RunStore {
    fun save(record: StoredRun)
    fun get(id: RunId): StoredRun?
    fun all(): List<StoredRun>

    /** When restarting, interrupts are marked one by one, and the tool call cannot be run silently again. [live] contains the operations that are still running at the moment, so don’t move them. */
    fun interruptUnfinished(live: Set<RunId> = emptySet()): List<StoredRun> {
        val interrupted = all().filter { it.phase != RunPhase.Ended && it.phase != RunPhase.Interrupted && it.id !in live }
        interrupted.forEach { save(it.copy(phase = RunPhase.Interrupted)) }
        return interrupted
    }
}

class MemoryRunStore : RunStore {
    private val records = linkedMapOf<RunId, StoredRun>()
    @Synchronized override fun save(record: StoredRun) { records[record.id] = record }
    @Synchronized override fun get(id: RunId): StoredRun? = records[id]
    @Synchronized override fun all(): List<StoredRun> = records.values.toList()
}
