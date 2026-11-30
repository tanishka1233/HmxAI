package com.hmx.assistant.chat

/**
 * Automatic archiving: Conversations with no new messages for a long time are archived (just like manual archiving, they can be restored in the archive view at any time).
 * It is turned off by default, and the number of days can be selected in Settings › My Data › Auto-Archive Dialog.
 */
object AutoArchive {
    /** Optional number of days to "archive after no new messages"; 0 means off. */
    val DAYS = listOf(0, 7, 30, 90, 180)

    /** The length of time without new news is considered "too long": starting from the moment [days] days ago. */
    fun cutoff(days: Int, now: Long): Long = now - days * DAY_MS

    /**
     * Select the ones that should be archived this time from [all]: not yet archived, not pinned, last modified earlier than [cutoff],
     * And there has been no manual unarchiving recently (manually restored conversations are considered quiet again if they are restored before [cutoff].
     * [keep] (the running task, the conversation the user is watching at the moment).
     */
    fun candidates(all: List<ConversationSummary>, cutoff: Long, keep: Set<String> = emptySet()): List<String> =
        all.asSequence()
            .filter { it.archivedAt == null && it.pinnedAt == null }
            .filter { it.updatedAt < cutoff }
            .filter { it.restoredAt == null || it.restoredAt < cutoff }
            .filter { it.id !in keep }
            .map { it.id }
            .toList()

    /**
     * Run it once according to the settings and return a few archives. Judge based on message time; old records missing time fall back to file time;
     * After a new round of writing comes in, the archive will be automatically canceled like manual archiving (see [ConversationStore.append]).
     */
    fun run(
        store: ConversationStore,
        days: Int,
        running: Collection<String> = emptyList(),
        currentId: String? = null,
        now: Long = System.currentTimeMillis(),
        isRunning: (String) -> Boolean = { false },
    ): Int {
        if (days <= 0) return 0
        val keep = running.toSet() + listOfNotNull(currentId)
        val cutoff = cutoff(days, now)
        return store.autoArchiveCandidates().asSequence()
            .filter { it.id !in keep }
            .count { store.archiveIfStillEligible(it, cutoff, at = now, isRunning = isRunning) }
    }

    private const val DAY_MS = 24L * 60 * 60 * 1000
}
