package com.hmx.assistant.core.learn.memory

import com.hmx.assistant.core.model.TokenEstimate

/** [message] is null, which means there is no memory to bring this time; [usedIds] is the items actually listed in the block, and the order is the same as the list. */
data class MemoryBlock(val message: String?, val usedIds: List<String>)

/**
 * Memory block for each task: placed as a user message after the conversation above and before the original task text.
 *
 * Two ways to give:
 * - [Mode.Relevant]: Pinned + search results that exceed the threshold (approved practices are listed separately and have an upper limit), the total length is subject to [MAX_TOKENS]. An old practice with many memories.
 * - [Mode.Full]: Don’t miss out on one item (the method is still subject to [MAX_PROCEDURES], and the total length is subject to [fullBudget]).
 *
 * The default of the product is [Mode.Auto]: if the total memory fits the [fullBudget] of the model window, then the full amount will be injected (all the methods will be given), and it will be returned to the search if it exceeds.
 * The memory is not much (dozens of items, thousands of words), but the current model context often costs hundreds of thousands; full injection will not leak,
 * The prefix is also fixed, and it is cheaper to hit the context cache than "retrieving it differently every time".
 * But when the memory grows to tens of thousands of words, the context will be eaten up when the memory is full, so retrieval is retained as a retreat.
 */
object MemoryContext {
    const val MAX_TOKENS = 800
    /** The total upper limit for full injection; if it is exceeded, it means it is time to return to the search (see [Mode.Auto]). */
    const val FULL_MAX_TOKENS = 4_000
    /** A large context window can hold more memory; the floor is [FULL_MAX_TOKENS]. */
    const val FULL_CAP_TOKENS = 32_000
    /**
     * Full-injection budget follows the main model's context window: one sixteenth of it, clamped between
     * [FULL_MAX_TOKENS] and [FULL_CAP_TOKENS]. An unknown window (<= 0) uses the minimum.
     *
     * Without this, every model was capped at [FULL_MAX_TOKENS] and a memory that outgrew 4k tokens silently
     * fell back to relevance search, where a paraphrase in another language or script matches no keywords.
     */
    fun fullBudget(contextTokens: Int?): Int =
        ((contextTokens ?: 0) / 16).coerceIn(FULL_MAX_TOKENS, FULL_CAP_TOKENS)
    const val MAX_PINNED = 5
    const val MAX_RELEVANT = 8
    const val MAX_PROCEDURES = 3
    const val MIN_SCORE = 0.5

    /** [Relevant]: Only the pinned and retrieved items are included; [Full]: Full amount (throw away the oldest item if it exceeds the budget); [Auto]: Use the full amount if you can, otherwise return [Relevant]. */
    enum class Mode { Relevant, Full, Auto }

    private const val FACTS_HEADER = "Memories about the user (things the user told you; may be out of date; when they conflict with what the user says now, follow what they say now):"
    const val INFERRED = "inferred"
    private const val INFERRED_MARK = " (your own earlier inference, saved at the user's request; the user did not say this)"
    private const val PROCEDURES_HEADER = "Ways of doing things the user approved (when they conflict with what the user says now, follow what they say now):"

    /**
     * [rewrite]: Replace the old tool name mentioned in the method with the current one (see LegacyNames.rewrite); the default is as is.
     * [mode] keeps the old search behavior by default; the product path (AgentLoop) is passed explicitly [Mode.Auto].
     */
    fun build(
        items: List<MemoryItem>,
        goal: String,
        lastUserTurn: String?,
        rewrite: (String) -> String = { it },
        mode: Mode = Mode.Relevant,
        queryEmbedding: FloatArray? = null,
        itemEmbeddings: Map<String, FloatArray> = emptyMap(),
        /** Main-model context window in tokens; see [fullBudget]. */
        contextTokens: Int? = null,
    ): MemoryBlock {
        val active = items.filter { it.status == MemoryStatus.active }
        if (active.isEmpty()) return MemoryBlock(null, emptyList())
        val fullMax = fullBudget(contextTokens)
        if (mode == Mode.Full) full(active, rewrite, fullMax)?.let { return it }
        // Auto:If you can fit it in, just give it all; If you can’t fit it in (you already have a lot of memories), return to the search and don’t cram tens of thousands of words into the context.
        if (mode == Mode.Auto) fullIfFits(active, rewrite, fullMax)?.let { return it }

        val query = listOfNotNull(goal, lastUserTurn).joinToString("\n")
        val ranked = MemoryIndex(active).search(query, limit = active.size, queryEmbedding = queryEmbedding, itemEmbeddings = itemEmbeddings)
        val score = ranked.associate { it.first.id to it.second }

        // The upper limit of the method includes the top ones.
        var procedures = 0
        fun procedureFits(m: MemoryItem) = m.kind != MemoryKind.procedure || procedures < MAX_PROCEDURES

        val pinned = mutableListOf<MemoryItem>()
        for (m in active.filter { it.pinned }
            .sortedWith(compareByDescending<MemoryItem> { score[it.id] ?: 0.0 }.thenByDescending { it.updatedAt })) {
            if (pinned.size == MAX_PINNED) break
            if (!procedureFits(m)) continue
            if (m.kind == MemoryKind.procedure) procedures++
            pinned += m
        }
        val relevant = mutableListOf<MemoryItem>()
        for ((item, s) in ranked) {
            if (s < MIN_SCORE || relevant.size == MAX_RELEVANT) break
            if (item.pinned || !procedureFits(item)) continue
            if (item.kind == MemoryKind.procedure) procedures++
            relevant += item
        }

        // Keep the priority from high to low: top (according to score) first, relevant (according to score) last; super long ones are removed from the end.
        val keep = (pinned + relevant).toMutableList()
        while (keep.isNotEmpty()) {
            val (message, ids) = render(keep, rewrite)
            if (TokenEstimate.of(message) <= MAX_TOKENS) return MemoryBlock(message, ids)
            keep.removeAt(keep.lastIndex)
        }
        return MemoryBlock(null, emptyList())
    }

    /**
     * Full volume: top ones first, others in descending order of update time; there are up to [MAX_PROCEDURES] methods.
     * When exceeding [FULL_MAX_TOKENS], discard the oldest common entry first, then discard the method; if all are discarded and exceed, return null (leave it to retrieval).
     */
    private fun full(active: List<MemoryItem>, rewrite: (String) -> String, max: Int): MemoryBlock? {
        val (allFacts, allProcedures) = ordered(active)
        val facts = allFacts.toMutableList()
        val procedures = allProcedures.toMutableList()
        while (facts.isNotEmpty() || procedures.isNotEmpty()) {
            val (message, ids) = render(facts + procedures, rewrite)
            if (TokenEstimate.of(message) <= max) return MemoryBlock(message, ids)
            if (facts.isNotEmpty()) facts.removeAt(facts.lastIndex) else procedures.removeAt(procedures.lastIndex)
        }
        return null
    }

    /**
     * Only the full amount can be loaded; if it cannot be loaded, null will be returned, and the caller will return to retrieval.
     * The method is consistent: cutting off the first few items based on the update time will discard the ones related to this task (truncation is only done based on relevance in the search).
     */
    private fun fullIfFits(active: List<MemoryItem>, rewrite: (String) -> String, max: Int): MemoryBlock? {
        val (facts, procedures) = ordered(active, maxProcedures = Int.MAX_VALUE)
        val (message, ids) = render(facts + procedures, rewrite)
        return if (TokenEstimate.of(message) <= max) MemoryBlock(message, ids) else null
    }

    private fun ordered(active: List<MemoryItem>, maxProcedures: Int = MAX_PROCEDURES): Pair<List<MemoryItem>, List<MemoryItem>> {
        val sorted = active.sortedWith(compareByDescending<MemoryItem> { it.pinned }.thenByDescending { it.updatedAt })
        return sorted.filter { it.kind != MemoryKind.procedure } to
            sorted.filter { it.kind == MemoryKind.procedure }.take(maxProcedures)
    }

    private fun render(items: List<MemoryItem>, rewrite: (String) -> String): Pair<String, List<String>> {
        val (procedures, facts) = items.partition { it.kind == MemoryKind.procedure }
        val sections = listOf(FACTS_HEADER to facts, PROCEDURES_HEADER to procedures).filter { it.second.isNotEmpty() }
        val message = sections.joinToString("\n\n") { (header, list) ->
            header + "\n" + list.withIndex().joinToString("\n") { (i, m) ->
                "${i + 1}. ${if (m.kind == MemoryKind.procedure) rewrite(m.content) else m.content}" +
                    // MAX The items I summarized are not what the users said: the title of this paragraph says "What the users told you", mark them out one by one.
                    if (m.source.type == INFERRED) INFERRED_MARK else ""
            }
        }
        return message to (facts + procedures).map { it.id }
    }
}
