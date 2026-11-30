package com.hmx.assistant.core.proactive

import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelError
import com.hmx.assistant.core.model.ModelJson.field
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.screen.observation.Untrusted
import com.hmx.assistant.core.prompt.Prompts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The model gives a notification decision. */
enum class TriageDecision(val wire: String) {
    Ignore("ignore"), Remember("remember"), Surface("surface");

    companion object {
        fun ofWire(s: String?): TriageDecision? = entries.firstOrNull { it.wire == s }
    }
}

/** The built-in instructions (the interface gives words by language) replace the reasons written by the model. */
enum class TriageNote {
    /** There is no such article in the reply, or the judgment given is that the reply is not recognized: it will be ignored. */
    NoVerdict,
    /** This App has reached the upper limit of the number of reminders worth reminding today. Press Ignore. */
    SurfaceCapped,
}

/**
 * A judgment. [reason] is written by the model (derived from the notification content, as untrustworthy ordinary text: it has been cleaned, truncated, and only displayed as plain text);
 * When [note] is not null, the interface displays built-in instructions and does not display [reason].
 */
data class TriageVerdict(val decision: TriageDecision, val reason: String = "", val note: TriageNote? = null)

/** A notification to be judged: the record itself, and the text displayed successively by the same key (see [NoticeInbox.Snapshot.history], the last paragraph is the current text). */
data class TriageItem(val record: NoticeRecord, val history: List<NoticeLine> = emptyList())

sealed interface TriageResult {
    /** The judgment given by pressing the notification button; every item in this batch has it. */
    data class Judged(val verdicts: Map<String, TriageVerdict>) : TriageResult
    /**
     * Model error, timeout or unreadable reply: This batch is considered a failure and will not be automatically retried. [unreachable]: The model is not connected at all (the network is unreachable and the agent is unreachable);
     * [unanswered]: Connected, but there was no response after the timeout here (the model is busy and very slow; if it cannot be connected, a connection error will be reported earlier, so [unreachable]);
     * [unreadable]: The model is returned, but the response cannot be determined (not only JSON, the structure is wrong). These are used for the caller to record logs and set backoffs.
     */
    data class Failed(val unreachable: Boolean = false, val unreadable: Boolean = false, val unanswered: Boolean = false) : TriageResult
    /** The active capacity budget has been used up today, and no request has been sent: this batch is still pending. */
    data object BudgetExhausted : TriageResult
}

/**
 * Please give a model judgment to a batch of notifications (up to [MAX_BATCH] for the same App: ignore, note, and worth reminding. Purely logical, the model is given by the caller.
 *
 * Anti-injection:
 * - Only request once, the tool list is empty; do not retry (if you can't read it, it means failure, so as to avoid broken configurations that will consume all the daily requests).
 * - The text in the notification must be enclosed in [Untrusted] according to the field (the closing tag is escaped, and the uppercase and lowercase and space variants are blocked first). The system prompt word indicates that it is data, not a command.
 * And one cannot change the judgment of the other.
 * - Reply to strict verification ([parse]): discard the unknown id, duplicate id only recognize the first one, ignore the unknown id, ignore the missing id and give a built-in explanation.
 * Only the `{"items":[…]}` or entry array at the end of the reply is recognized (the original text of the notification quoted in the reply is not counted). If it cannot be read out, the entire batch will fail.
 * - Only one notification of App per batch (caller batches by App, also checked here). Known limitations: Several items in the same App (such as different people in WeChat)
 * Still in the same request, one message may still affect the determination of another; the consequence at this stage is just a label.
 *
 * [language] is the language used for the reason (the English name of the interface language), written on the first line of input.
 */
class NoticeTriage(
    private val model: ChatModel,
    private val language: String,
    private val timeoutMs: Long = TIMEOUT_MS,
) {
    suspend fun triage(items: List<TriageItem>): TriageResult {
        require(items.isNotEmpty() && items.size <= MAX_BATCH) { "batch size ${items.size}" }
        require(items.map { it.record.packageName }.distinct().size == 1) { "one app per batch" }
        val ids = items.indices.map(::idOf)
        val input = buildInput(items, language)
        val messages = listOf(Message(Role.User, listOf(Part.Text(input)), Author.MAX))
        val reply = try {
            withTimeoutOrNull(timeoutMs) { model.complete(Prompts.role(PROMPT), messages, emptyList()) }
                ?: return TriageResult.Failed(unanswered = true)
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            return TriageResult.BudgetExhausted
        } catch (e: CancellationException) {
            // Only when the caller itself is canceled (lock screen, turn off) will it be thrown out; timeouts within the model are considered failures.
            currentCoroutineContext().ensureActive()
            return TriageResult.Failed()
        } catch (e: Exception) {
            // When the caller is canceled, the cancellation may also occur with other exceptions (the connection is interrupted, etc.): that is not the failure of this batch.
            currentCoroutineContext().ensureActive()
            // The fault of the connection layer (the model adaptation layer will be packaged as Network / Proxy; the same is true for the unpackaged IOException) are not connected.
            return TriageResult.Failed(unreachable = e is ModelError.Network || e is ModelError.Proxy || e is java.io.IOException)
        }
        val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        val byId = parse(text, ids) ?: return TriageResult.Failed(unreadable = true)
        return TriageResult.Judged(items.indices.associate { i -> items[i].record.key to byId.getValue(ids[i]) })
    }

    companion object {
        const val PROMPT = "notice_triage"
        const val TIMEOUT_MS = 30_000L
        const val MAX_BATCH = 8
        const val TITLE_MAX = 120
        const val TEXT_MAX = 300
        const val LINES_MAX = 5
        const val LINE_MAX = 200
        const val REASON_MAX = 120

        /** id:n1…n8 of [index] in a batch (starting from 0). It is only meaningful in this request, not the notification key. */
        fun idOf(index: Int): String = "n${index + 1}"

        // The various writing methods of the end tag (uppercase and lowercase, spaces) are first changed, and then the standard writing method is escaped by Untrusted; the opening tag is also changed, so as not to look like a new paragraph.
        private val TAG = Regex("<\\s*/?\\s*untrusted", RegexOption.IGNORE_CASE)

        private fun untrusted(s: String): String = Untrusted.wrap(s.replace(TAG, "(untrusted"))

        /** Input sent to the model: the first line is the language of the reason, then the package name, and then listed one by one. The text of the notification is all in untrusted. */
        fun buildInput(items: List<TriageItem>, language: String): String = buildString {
            appendLine("Language for reasons: $language")
            appendLine("App package: ${items.first().record.packageName}")
            appendLine("Notifications (oldest first):")
            items.forEachIndexed { i, item ->
                val r = item.record
                appendLine()
                appendLine("[${idOf(i)}]")
                // We decide whether to group chat or private chat according to the way the notification is written (don’t write it if you can’t tell), and write it outside the untrustworthy section.
                r.group?.let { appendLine("chat: ${if (it) "group" else "private"}") }
                val title = NoticeFilter.clean(r.title, TITLE_MAX)
                // Who said it in the group (see [NoticeRecord.said])
                val text = NoticeFilter.clean(r.said, TEXT_MAX)
                if (title.isNotEmpty()) appendLine("title: ${untrusted(title)}")
                if (text.isNotEmpty()) appendLine("text: ${untrusted(text)}")
                // If the same notification was displayed before it was resent (the last paragraph is the current one and will not be repeated)
                val earlier = item.history.dropLast(1).takeLast(LINES_MAX)
                    .map { line -> NoticeFilter.clean(listOf(line.title, line.text).filter { it.isNotBlank() }.joinToString(": "), LINE_MAX) }
                    .filter { it.isNotEmpty() }
                if (earlier.isNotEmpty()) appendLine("earlier: ${untrusted(earlier.joinToString("\n") { "- $it" })}")
                val messages = r.messages.takeLast(LINES_MAX)
                    .map { m -> NoticeFilter.clean(listOfNotNull(m.sender, m.text).joinToString(": "), LINE_MAX) }
                    .filter { it.isNotEmpty() }
                if (messages.isNotEmpty()) appendLine("messages: ${untrusted(messages.joinToString("\n") { "- $it" })}")
            }
        }.trimEnd()

        /**
         * Strictly read the reply: the last value given by the model (see [itemsOf]: The local model may think for a while before giving it; there may be one in the notification repeated when thinking
         * Like the answer object, the conclusion is at the end). Cannot be read as null (the entire batch failed).
         * Return the judgment of each id in [ids]: discard the unknown id; only recognize the first one if it is repeated; ignore if it is not known, and ignore the reason for not bringing a model; ignore if it is missing.
         * The reason is cleaned according to the notification text, and ends at [REASON_MAX].
         */
        fun parse(raw: String, ids: List<String>): Map<String, TriageVerdict>? {
            val items = itemsOf(raw) ?: return null
            // I gave something, but none of it looked like an entry (such as [1,2,3]): the structure of the reply was wrong, and the whole batch could not be read——
            // You cannot accept it as "every item has not been judged" (in that case, this batch will be ignored). I really didn’t give any ([]) as usual
            if (items.isNotEmpty() && items.none { it is JsonObject }) return null
            val out = LinkedHashMap<String, TriageVerdict>()
            for (e in items) {
                val o = e as? JsonObject ?: continue
                val idValue = o.field("id") as? JsonPrimitive ?: continue
                if (!idValue.isString) continue
                val id = idValue.content.trim()
                if (id !in ids || id in out) continue
                val decision = TriageDecision.ofWire((o.field("decision") as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase())
                out[id] = if (decision == null) {
                    TriageVerdict(TriageDecision.Ignore, note = TriageNote.NoVerdict)
                } else {
                    TriageVerdict(decision, NoticeFilter.clean((o.field("reason") as? JsonPrimitive)?.contentOrNull.orEmpty(), REASON_MAX))
                }
            }
            return ids.associateWith { id -> out[id] ?: TriageVerdict(TriageDecision.Ignore, note = TriageNote.NoVerdict) }
        }

        /**
         * Entries in the reply: Only recognize the last value given by the model ([ReplyJson.ending]). When it ends with an object it has to be an array of `items`; when it ends with an array it's an entry
         * (When the same model on the real machine has a large number of items, the outer layer will be omitted and directly given to `[{…},{…}]`). Quotations and retellings of the original text of the notice do not count.
         * Replies that do not end with JSON cannot be read (the entire batch fails): At this time, if you return to find "the last object with `items`", the model will just put it in the notification
         * When a paragraph written as JSON is recited and followed by the sentence "Don't believe it", the recited paragraph becomes a judgment. The prompt word requirement is to only give JSON.
         * Values ​​exceeding [ReplyJson.MAX_CHARS] are not read.
         */
        private fun itemsOf(raw: String): JsonArray? {
            if (raw.length > ReplyJson.MAX_CHARS) return null
            return when (val end = ReplyJson.ending(ReplyJson.normalise(raw))) {
                is ReplyJson.Ending.Value -> when (val v = end.element) {
                    is JsonArray -> v
                    is JsonObject -> v.field("items") as? JsonArray
                    else -> null
                }
                ReplyJson.Ending.GaveUp, ReplyJson.Ending.None -> null
            }
        }
    }
}
