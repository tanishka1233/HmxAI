package com.hmx.assistant.core.proactive

import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.screen.observation.Untrusted
import com.hmx.assistant.core.prompt.Prompts
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** The verified sentence is summarized in sections: [entries] is the paragraphs of notifications it is based on (at least one subscript in this batch), [text] is the sentence that has been cleaned and blocked. */
data class NoteSignal(val entries: List<Int>, val text: String)

/** The reason why a sentence was discarded (only counts, not content). */
enum class NoteDrop {
    /** There are more [LearnTuning.NOTES_MAX]. */
    OverLimit,
    /** Not an object, or no text. */
    Malformed,
    /** The quoted notification id is not in this batch (one in this sentence will be recorded once). */
    UnknownId,
    /** There is not a valid notification id: don't give it if you can't explain the basis. */
    NoIds,
    /** Unable to pass sensitive information levels (passwords, verification codes, card numbers, etc.). */
    Sensitive,
}

sealed interface NotesResult {
    data class Noted(val notes: List<NoteSignal>, val dropped: Map<NoteDrop, Int>) : NotesResult
    /** [unreachable]: The model is not connected at all, so this batch will be kept; otherwise, this batch will be considered done (no longer distributed). The same meaning as [LearnResult.Failed]. */
    data class Failed(val unreachable: Boolean = false) : NotesResult
    data object BudgetExhausted : NotesResult
}

/**
 * Level 1 of the day's news summary: a batch of original notifications from the same App (up to [LearnTuning.NOTES_BATCH_MAX] paragraphs) → a few sentences of "what happened".
 * Each sentence must point to the paragraphs of notices it is based on (id in this batch), and do not point to the ones that cannot be pointed to: the upper levels (day, week) only work on these sentences,
 * Only when you have evidence can you check back. Only add new sentences, do not rewrite previous ones (rewriting the same summary multiple times will spread the error further). Purely logical, the model is given by the caller.
 *
 * Anti-injection is the same as [NoticeLearn]: only requested once, the tool list is empty, and there is a timeout; the notification text is all in [Untrusted]; there is only one App in a batch;
 * The reply only recognizes the JSON value at the end ([ReplyJson]), which is strictly verified. The website address and long string of numbers (bill number, card number, phone number) in the sentence are blocked.
 * Don’t pass the entire sentence that doesn’t pass [SensitiveFilter].
 */
class NoticeNotes(private val model: ChatModel, private val language: String, private val timeoutMs: Long = LearnTuning.TIMEOUT_MS) {
    suspend fun note(packageName: String, entries: List<NoticeEntry>, zone: ZoneId): NotesResult {
        require(entries.isNotEmpty() && entries.size <= LearnTuning.NOTES_BATCH_MAX) { "batch size ${entries.size}" }
        require(entries.all { it.packageName == packageName }) { "one app per batch" }
        val messages = listOf(Message(Role.User, listOf(Part.Text(buildInput(packageName, entries, language, zone))), Author.MAX))
        val reply = try {
            withTimeoutOrNull(timeoutMs) { model.complete(Prompts.role(PROMPT), messages, emptyList()) }
                ?: return NotesResult.Failed()
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            return NotesResult.BudgetExhausted
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            return NotesResult.Failed()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            return NotesResult.Failed(unreachable = e is ModelError.Network || e is ModelError.Proxy)
        }
        val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        return parse(text, entries.size) ?: NotesResult.Failed()
    }

    companion object {
        const val PROMPT = "notice_notes"

        fun entryId(index: Int): String = CitedLines.id("e", index)

        private val TAG = Regex("<\\s*/?\\s*untrusted", RegexOption.IGNORE_CASE)
        private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

        private fun untrusted(s: String): String = Untrusted.wrap(s.replace(TAG, "(untrusted"))

        /** Input sent to the model: language, package name, and then listed paragraph by paragraph (the time, group chat or private chat is our own, outside of the untrustworthy part). */
        fun buildInput(packageName: String, entries: List<NoticeEntry>, language: String, zone: ZoneId): String = buildString {
            appendLine("Language for notes: $language")
            appendLine("App package: $packageName")
            appendLine()
            appendLine("Notifications (oldest first):")
            entries.forEachIndexed { i, e ->
                appendLine()
                appendLine("[${entryId(i)}] time: ${TIME.format(Instant.ofEpochMilli(e.atMs).atZone(zone))}")
                e.group?.let { appendLine("chat: ${if (it) "group" else "private"}") }
                val title = NoticeFilter.clean(e.title, LearnTuning.TITLE_MAX)
                val said = NoticeFilter.clean(listOfNotNull(e.sender?.takeIf(String::isNotBlank), e.text).joinToString(": "), LearnTuning.TEXT_MAX)
                if (title.isNotEmpty()) appendLine("title: ${untrusted(title)}")
                if (said.isNotEmpty()) appendLine("text: ${untrusted(said)}")
            }
        }.trimEnd()

        /**
         * Strictly read the reply: the JSON at the end is worth `{"notes":[…]}` or an array directly; other writing methods and extremely long ones cannot be read (null, the whole batch will fail).
         * Each sentence: There must be at least one notification in this batch id, and there must be text; the text must be cleaned, the URL and long strings of numbers must be blocked, and it must be cut off to [LearnTuning.NOTE_MAX].
         */
        fun parse(raw: String, entryCount: Int): NotesResult.Noted? =
            CitedLines.parse(raw, "notes", "e", entryCount, LearnTuning.NOTES_MAX, LearnTuning.NOTE_MAX)?.let { NotesResult.Noted(it.lines, it.dropped) }
    }
}
