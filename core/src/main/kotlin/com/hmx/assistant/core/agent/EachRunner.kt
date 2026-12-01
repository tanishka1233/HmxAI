package com.hmx.assistant.core.agent

import kotlinx.serialization.json.JsonObject

/**
 * Q3+Q4 Prototype: Loop executor (unwired) for `do_each`. Wrap the "positioning/scrolling/deduplication" of [ScrollCursor],
 * Added "make one" failure semantics (stop/skip) and compact summary. `read`/`scroll`/`doItem` are all callbacks - in real implementation
 * It's suspend + go ActionExecutor. Pure callbacks are used here to make the semantics clear.
 *
 * Q3 Conclusion: There is no difference in the executor between looping in place (not opening the item, changing status/removing in place) and "open → do → return"——
 * The executor only cares about "this task was not completed"; when removing in place, the list moves up, but contentKey remains unchanged, and the cursor deduplicates as usual.
 *
 * Q4 Conclusion: Failure semantics = stop if you can’t do it (Stop, safe default, stay and try again) or skip and continue (Skip, commonly used in delivery classes,
 * If you fail, remember done to avoid hitting the same line in the next round).
 */
internal class EachRunner(
    private val role: String?,
    private val text: String?,
    private val onError: OnError,
) {
    enum class OnError { Stop, Skip }

    data class Outcome(val contentKey: String, val ok: Boolean)

    /** A compact summary of a cycle - exactly what is handed back to the model when N rolls into 1 round. */
    data class Summary(
        val done: Int,          // number of items completed
        val failed: Int,        // number of items failed
        val stoppedAt: String?, // which item (contentKey) Stop mode halted at; null when finished
        val perItem: List<Outcome>,
    )

    /** [doItem] Return true=made, false=failed. Stop Stop if the mode fails (do not remember done for that one), Skip Also remember done if the mode fails and continue. */
    suspend fun run(
        read: suspend () -> List<JsonObject>,
        scroll: suspend () -> Unit,
        doItem: suspend (EachCursor.Item) -> Boolean,
        maxItems: Int = MAX_ITEMS,
    ): Summary {
        val cursor = ScrollCursor(role, text)
        val outcomes = mutableListOf<Outcome>()
        var justScrolled = false
        while (outcomes.size < maxItems) {
            val elements = read()
            when (val s = cursor.advance(elements, justScrolled)) {
                is ScrollCursor.Step.DoNext -> {
                    val ok = doItem(s.item)
                    outcomes += Outcome(s.item.contentKey, ok)
                    if (ok || onError == OnError.Skip) {
                        cursor.finish(s.item)
                        justScrolled = false
                    } else {
                        return Summary(outcomes.count { it.ok }, outcomes.count { !it.ok }, s.item.contentKey, outcomes)
                    }
                }
                ScrollCursor.Step.Scroll -> { scroll(); justScrolled = true }
                ScrollCursor.Step.End -> return Summary(outcomes.count { it.ok }, outcomes.count { !it.ok }, null, outcomes)
            }
        }
        // The upper limit is limited only by the number of entries attempted to be processed; scrolling does not account for the quota, and it is ended by End of the cursor when the scrolling cannot be completed.
        return Summary(outcomes.count { it.ok }, outcomes.count { !it.ok }, "__guard__", outcomes)
    }

    companion object {
        private const val MAX_ITEMS = 100_000
    }
}
