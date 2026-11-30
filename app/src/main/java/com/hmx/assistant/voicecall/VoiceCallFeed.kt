package com.hmx.assistant.voicecall

import com.hmx.assistant.core.frontdesk.DeskTaskPhase
import com.hmx.assistant.core.frontdesk.DeskTaskView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * An item in the conversation flow on the call page: a sentence (you/MAX, the mid-sentence is partial), or a work step card.
 * The call page only displays the content of this call; the entire conversation is on the chat page, and previous calls are in the "Call History".
 */
sealed interface VoiceCallFeedItem {
    val id: Long

    data class Said(
        override val id: Long,
        val speaker: Speaker,
        val text: String,
        val partial: Boolean,
    ) : VoiceCallFeedItem

    /** A task sent by the front desk: the steps are arranged in the order of appearance, the last one is the current step; [phase] is the stage of the task at the moment. */
    data class Task(
        override val id: Long,
        val taskId: String,
        val title: String,
        val steps: List<String>,
        val phase: DeskTaskPhase,
    ) : VoiceCallFeedItem {
        /** Not finished yet (in progress, queued, waiting for you to process). */
        val running: Boolean get() = phase == DeskTaskPhase.Running || phase == DeskTaskPhase.Queued || phase == DeskTaskPhase.NeedsYou
    }

    enum class Speaker { User, MAX }
}

/**
 * Conversation flow on the call page: line up the transcript of the conversation (including the half-sentence) with the tasks assigned by the front desk, and draw bubbles directly on the page.
 * Just display, don't write to store (writing back to chat is [VoiceCallTranscript]'s job). Each callback may come from different threads and is locked internally.
 *
 * - What you said: partial paragraphs are replaced with the same paragraph, and final is settled.
 * - MAX said: The draft replaces the same paragraph paragraph by paragraph, and final (or non-final when interrupted) settles.
 * - Service: One card for each task sent by the front desk, see [onTasks].
 */
class VoiceCallFeed(private val maxItems: Int = MAX_ITEMS) {
    private val _items = MutableStateFlow<List<VoiceCallFeedItem>>(emptyList())
    val items: StateFlow<List<VoiceCallFeedItem>> = _items

    private val lock = Any()
    private var nextId = 0L
    /** The task number that has been completed when the task board is received for the first time (sent before, not on the card); if it has not been received yet, it is null. */
    private var ignored: Set<String>? = null
    // recent There are only 3 entries. When the collector merges and loses intermediate snapshots, it will roll over the intermediate steps; the whole process steps that comes with the snapshot is the complete account.
    private fun steps(view: DeskTaskView) =
        (view.steps.map { it.text } + view.recent + listOfNotNull(view.line)).distinct()

    fun onUser(text: String, isFinal: Boolean) = said(VoiceCallFeedItem.Speaker.User, text, partial = !isFinal)

    fun onAssistantDraft(text: String) = said(VoiceCallFeedItem.Speaker.MAX, text, partial = true)

    /** The assistant's words are settled; the interrupted part (isFinal=false) is also settled, and whatever is said is taken care of. */
    @Suppress("UNUSED_PARAMETER")
    fun onAssistant(text: String, isFinal: Boolean) = said(VoiceCallFeedItem.Speaker.MAX, text, partial = false)

    /**
     * The task board for this conversation at the front desk: one card for each task (according to task number), which is queued to the end of the conversation flow when it appears for the first time.
     * After that, every time there is a new progress, add one step and the stage will change accordingly. When I first received it, it was an old task that had been completed and was not on the card.
     */
    fun onTasks(views: List<DeskTaskView>) {
        synchronized(lock) {
            val baseline = ignored ?: views.filter { it.state in ENDED }.map { it.taskId }.toSet().also { ignored = it }
            var current = _items.value
            // The ones that have been carded on this channel will still change accordingly; the ones that have not been carded and have been closed are earlier and have not been carded.
            for (view in views.filter { it.taskId !in baseline || hasCard(current, it.taskId) }) current = withTask(current, view)
            if (current !== _items.value) publish(current)
        }
    }

    private fun hasCard(current: List<VoiceCallFeedItem>, taskId: String) =
        current.any { it is VoiceCallFeedItem.Task && it.taskId == taskId }

    private fun withTask(current: List<VoiceCallFeedItem>, view: DeskTaskView): List<VoiceCallFeedItem> {
        val seen = steps(view)
        val index = current.indexOfFirst { it is VoiceCallFeedItem.Task && it.taskId == view.taskId }
        if (index < 0) return current + VoiceCallFeedItem.Task(nextId++, view.taskId, view.title, seen, view.state)
        val card = current[index] as VoiceCallFeedItem.Task
        val steps = card.steps + seen.filter { it !in card.steps }
        if (steps == card.steps && view.state == card.phase) return current
        return current.toMutableList().also { it[index] = card.copy(steps = steps, phase = view.state) }
    }

    private fun said(speaker: VoiceCallFeedItem.Speaker, text: String, partial: Boolean) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        synchronized(lock) {
            val current = _items.value
            val index = current.indexOfLast { it is VoiceCallFeedItem.Said && it.speaker == speaker && it.partial }
            publish(
                if (index >= 0) {
                    val item = current[index] as VoiceCallFeedItem.Said
                    current.toMutableList().also { it[index] = item.copy(text = clean, partial = partial) }
                } else {
                    current + VoiceCallFeedItem.Said(nextId++, speaker, clean, partial)
                },
            )
        }
    }

    /** If there are more than [maxItems], only the latest one will be kept (the entire paragraph will be in the chat page). */
    private fun publish(items: List<VoiceCallFeedItem>) {
        _items.value = if (items.size > maxItems) items.takeLast(maxItems) else items
    }

    companion object {
        const val MAX_ITEMS = 80

        private val ENDED = setOf(DeskTaskPhase.Done, DeskTaskPhase.Failed, DeskTaskPhase.Cancelled)
    }
}
