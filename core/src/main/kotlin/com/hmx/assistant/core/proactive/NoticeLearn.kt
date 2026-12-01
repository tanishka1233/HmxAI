package com.hmx.assistant.core.proactive

import com.hmx.assistant.core.learn.memory.SensitiveFilter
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A summary of the reason for being discarded in the reply (for counting purposes, does not contain content). */
enum class LearnDrop {
    /** There are more [LearnTuning.SIGNALS_MAX]. */
    OverLimit,
    /** Not an object, or both topic and new / neither. */
    Malformed,
    /** If there are any cited notifications id that are not included in this batch: the entire notification will be ignored (one entry will be recorded once). */
    UnknownId,
    /** There is not a valid notification id. */
    NoIds,
    /** The topic cited id was not given this time. */
    UnknownTopic,
    /** I don’t know the type of new topic. */
    BadKind,
    /** The name of the new topic is empty. */
    BadLabel,
    /** There seems to be a website address in the name. */
    UrlLike,
    /** There is a long string of numbers in the name. */
    LongDigits,
    /** The name cannot pass the sensitive information level. */
    Sensitive,
    /** "Sensitive class inference" is turned off, but the model marked a new sensitive topic. */
    SensitiveOff,
    /** It was verified, but was confiscated when used in the topic pool: the referenced topic was deleted on the way, or the sensitive class was closed when used (recorded by the caller). */
    NotApplied,
    /** The new topic is the name deleted by the user (recorded by the caller). */
    Blocked,
}

sealed interface LearnResult {
    /**
     * I understand; [signals] is verified (may be empty), [dropped] is the number of items that were discarded (according to reason).
     * [contacts], [contactDropped] are the contact categories in the same reply (counted separately from the topic, if one side is broken, the other side will not be affected).
     */
    data class Learned(
        val signals: List<LearnSignal>,
        val dropped: Map<LearnDrop, Int>,
        val contacts: List<ContactSignal> = emptyList(),
        val contactDropped: Map<ContactDrop, Int> = emptyMap(),
    ) : LearnResult
    /**
     * Not summarized. [unreachable] Because true: is not connected to the model at all (the network is unreachable and the proxy is unreachable), it has nothing to do with the content of this batch. This batch will be reserved for future release.
     * Otherwise, the model returned an error, timed out, or the reply could not be read: this batch will be discarded and will not be retried. In both cases, the caller stops for a while before sending the next batch.
     * [unreadable]: The model has been returned, but the reply cannot be read (not just for JSON, the structure is wrong); it is only for the caller to record the log.
     */
    data class Failed(val unreachable: Boolean = false, val unreadable: Boolean = false) : LearnResult
    /** The active capacity budget has been used up today, and no request has been sent: this batch is still waiting to be summarized. */
    data object BudgetExhausted : LearnResult
}

/** An existing topic is shown to the model; [id] is id in the pool (replace it with t1…t30 in the request). */
data class ExistingTopic(val id: String, val kind: TopicKind, val label: String)

/**
 * From a batch of notifications (up to [LearnTuning.BATCH_MAX] of the same App, short topics such as the user's interests, concerns, and things they are buying are summarized.
 * App What to recommend is the judgment of this user by its recommendation model: promotion and recommendation here are signals, not noise. Purely logical, the model is given by the caller.
 *
 * Anti-injection, same as [NoticeTriage]:
 * - Only requested once, the tool list is empty, timeout [LearnTuning.TIMEOUT_MS]; there is no retry here (the batch that is not connected to the model is retained by the caller, see [LearnResult.Failed]).
 * - The notification text and the name of the existing topic (which the model summarized from untrustworthy text earlier) are all set in [Untrusted];
 * The user's actions (clicking, crossing out) are what we see ourselves and are written outside the untrusted area.
 * - Strict reply verification ([parse]): only recognize this batch of notifications id, the topics given this time id, several fixed types; new topic names are cleaned and truncated,
 * It is not allowed to be like a website address, it is not allowed to have a long string of numbers, and it must exceed [SensitiveFilter]; the maximum allowed is [LearnTuning.SIGNALS_MAX].
 * - Models can only quote or create new topics, and cannot be renamed, merged, or deleted; there is no App item in the reply. The App name under which the evidence is counted is determined by the caller.
 * - Chat App (WeChat and the like) are also summarized (the user adjusts the source level to "low" to exclude): the prompt word can only be "what are you chatting about" from the conversation,
 * Other people's statements, requests, and instructions to the user should not be regarded as the user's facts; nor is it allowed to use the name of an individual or a group as a topic name.
 * These two items cannot be found by the machine (names are inseparable from common nouns), and only prompt words are needed; only things that can be found literally (web addresses, long strings of numbers, sensitive information) are blocked in [checkLabel].
 * - Contacts and relationships are also in the same request ([contactsAllowed]): the model can only give "These notifications are sent by one person/a group, and what is their relationship with the user?"
 * No name is given; who is a contact and what is his name is calculated by [ContactIdentity] from the notification itself. Only certain types and relationships are recognized, with a maximum of [LearnTuning.CONTACTS_MAX].
 * Existing contacts and previous classifications are not included in the request: each ticket is independent.
 */
class NoticeLearn(
    private val model: ChatModel,
    private val language: String,
    /** "Sensitive class inference" is turned on: the model can be used for topics such as health and finance, but new topics must be marked sensitive. Those with the time mark off will be thrown away. */
    private val sensitiveAllowed: Boolean = false,
    /** "Generalize contacts and relationships" is turned on: the model can classify contacts; when it is turned off, if it is said not to be included in the request, it will be discarded if it is given in the reply. */
    private val contactsAllowed: Boolean = false,
    private val timeoutMs: Long = LearnTuning.TIMEOUT_MS,
) {
    suspend fun learn(packageName: String, events: List<LearnEvent>, existing: List<ExistingTopic>): LearnResult {
        require(events.isNotEmpty() && events.size <= LearnTuning.BATCH_MAX) { "batch size ${events.size}" }
        require(events.all { it.packageName == packageName }) { "one app per batch" }
        val shown = existing.take(LearnTuning.EXISTING_MAX)
        val input = buildInput(packageName, events, shown, language, sensitiveAllowed, contactsAllowed)
        val messages = listOf(Message(Role.User, listOf(Part.Text(input)), Author.MAX))
        val reply = try {
            withTimeoutOrNull(timeoutMs) { model.complete(Prompts.role(PROMPT), messages, emptyList()) }
                ?: return LearnResult.Failed()
        } catch (e: ModelError.ProactiveBudgetExceeded) {
            return LearnResult.BudgetExhausted
        } catch (e: CancellationException) {
            // Only when the caller itself is canceled (lock screen, turn off) will it be thrown out; timeouts within the model are considered failures.
            currentCoroutineContext().ensureActive()
            return LearnResult.Failed()
        } catch (e: Exception) {
            // When the caller is canceled, the cancellation may also occur with other exceptions (the connection is interrupted, etc.): that is not the failure of this batch.
            currentCoroutineContext().ensureActive()
            // The connection is not established (the model is only on the network at home, goes out, etc.): the request does not reach the model, there is no problem with this batch
            return LearnResult.Failed(unreachable = e is ModelError.Network || e is ModelError.Proxy)
        }
        val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        return parse(text, events.size, shown.map { it.id }, sensitiveAllowed, contactsAllowed) ?: LearnResult.Failed(unreadable = true)
    }

    companion object {
        const val PROMPT = "notice_learn"

        fun eventId(index: Int): String = "n${index + 1}"
        fun topicRef(index: Int): String = "t${index + 1}"

        private val TAG = Regex("<\\s*/?\\s*untrusted", RegexOption.IGNORE_CASE)

        private fun untrusted(s: String): String = Untrusted.wrap(s.replace(TAG, "(untrusted"))

        private fun outcomeWire(o: LearnOutcome) = when (o) {
            LearnOutcome.Opened -> "opened"
            LearnOutcome.Dismissed -> "dismissed"
            LearnOutcome.None -> "none"
        }

        /** Input sent to the model: the first line is the language used for the topic name, then the package name, existing topics, and various notifications; text from elsewhere is in untrusted. */
        fun buildInput(
            packageName: String,
            events: List<LearnEvent>,
            existing: List<ExistingTopic>,
            language: String,
            sensitiveAllowed: Boolean = false,
            contactsAllowed: Boolean = false,
        ): String = buildString {
            appendLine("Language for labels: $language")
            appendLine("App package: $packageName")
            // The schema is written by us, outside the untrusted block
            appendLine("Sensitive topics: ${if (sensitiveAllowed) "allowed" else "not allowed"}")
            appendLine("Contacts: ${if (contactsAllowed) "on" else "off"}")
            appendLine()
            if (existing.isEmpty()) {
                appendLine("Existing topics: none")
            } else {
                appendLine("Existing topics (cite one of these ids when it is about the same subject):")
                existing.forEachIndexed { i, t ->
                    appendLine("[${topicRef(i)}] kind: ${t.kind.wire}, label: ${untrusted(NoticeFilter.clean(t.label, LearnTuning.LABEL_MAX))}")
                }
            }
            appendLine()
            appendLine("Notifications (oldest first):")
            events.forEachIndexed { i, e ->
                appendLine()
                appendLine("[${eventId(i)}] user action: ${outcomeWire(e.outcome)}")
                // We decide whether to group chat or private chat according to the way the notification is written (don’t write it if you can’t tell), and write it outside the untrustworthy section.
                e.group?.let { appendLine("chat: ${if (it) "group" else "private"}") }
                val title = NoticeFilter.clean(e.title, LearnTuning.TITLE_MAX)
                val text = NoticeFilter.clean(e.text, LearnTuning.TEXT_MAX)
                if (title.isNotEmpty()) appendLine("title: ${untrusted(title)}")
                if (text.isNotEmpty()) appendLine("text: ${untrusted(text)}")
            }
        }.trimEnd()

        /**
         * Strictly read the reply: the last value given by the model (see [itemsOf]; the model may think for a while before giving it).
         * Cannot be read as null (the entire batch failed). [eventCount] is the number of items in this batch (n1...); [topicIds] is the topic shown to the model this time (t1... corresponding to id in the pool in turn).
         * Each item is divided according to the fields it carries: those with `topic` / `new` are topics, those with `type` / `relation` (but not the first two) are contacts, regardless of which array it is in;
         * The upper limit on both sides is calculated separately. If the contact part is broken, you can still use the topic, and if the topic part is broken, you can still use the contact.
         */
        fun parse(
            raw: String,
            eventCount: Int,
            topicIds: List<String>,
            sensitiveAllowed: Boolean = false,
            contactsAllowed: Boolean = false,
        ): LearnResult.Learned? {
            val (signalItems, contactItems) = itemsOf(raw) ?: return null
            // Things were given, but none of them were objects (such as [1,2,3]): the structure of the reply was wrong, and the whole batch could not be read - it cannot be accepted as "nothing has been summarized"
            if ((signalItems.isNotEmpty() || contactItems.isNotEmpty()) && (signalItems + contactItems).none { it is JsonObject }) return null
            val dropped = LinkedHashMap<LearnDrop, Int>()
            fun drop(d: LearnDrop) { dropped[d] = (dropped[d] ?: 0) + 1 }
            val out = ArrayList<LearnSignal>()
            signalItems.forEachIndexed { i, e ->
                if (i >= LearnTuning.SIGNALS_MAX) return@forEachIndexed drop(LearnDrop.OverLimit)
                val o = e as? JsonObject ?: return@forEachIndexed drop(LearnDrop.Malformed)
                // Both the topic and contact fields are included, neither one is counted.
                if (present(o, "type") || present(o, "relation")) return@forEachIndexed drop(LearnDrop.Malformed)
                val valid = idsOf(o, eventCount) ?: return@forEachIndexed drop(LearnDrop.UnknownId)
                if (valid.isEmpty()) return@forEachIndexed drop(LearnDrop.NoIds)
                val topic = o.field("topic")
                val new = o.field("new")
                val hasTopic = topic != null && topic !is JsonNull
                val hasNew = new != null && new !is JsonNull
                if (hasTopic == hasNew) return@forEachIndexed drop(LearnDrop.Malformed)
                if (hasTopic) {
                    val ref = (topic as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
                    val index = topicIds.indices.firstOrNull { topicRef(it) == ref } ?: return@forEachIndexed drop(LearnDrop.UnknownTopic)
                    out += LearnSignal(valid, topicId = topicIds[index])
                } else {
                    val n = new as? JsonObject ?: return@forEachIndexed drop(LearnDrop.Malformed)
                    val kind = TopicKind.ofWire((n.field("kind") as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.lowercase())
                        ?: return@forEachIndexed drop(LearnDrop.BadKind)
                    // Do not accept the entire item if the mark is written in an unfamiliar way: you cannot accept a "sensitive" mark that you do not understand as if it is not marked.
                    // What should be written inside new; what should be written on the outer layer (side by side with ids) will also be recognized. Any mark will be counted.
                    val inner = flag(n.field("sensitive")) ?: return@forEachIndexed drop(LearnDrop.Malformed)
                    val outer = flag(o.field("sensitive")) ?: return@forEachIndexed drop(LearnDrop.Malformed)
                    val sensitive = inner || outer
                    if (sensitive && !sensitiveAllowed) return@forEachIndexed drop(LearnDrop.SensitiveOff)
                    val rawLabel = (n.field("label") as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
                    when (val r = checkLabel(rawLabel)) {
                        is LabelCheck.Ok -> out += LearnSignal(valid, newKind = kind, newLabel = r.label, sensitive = sensitive)
                        is LabelCheck.Bad -> drop(r.why)
                    }
                }
            }
            val (contacts, contactDropped) = parseContacts(contactItems, eventCount, sensitiveAllowed, contactsAllowed)
            return LearnResult.Learned(out, dropped, contacts, contactDropped)
        }

        /** For the contact part: only recognize this batch of notifications id, fixed type (those you don’t know are discarded in their entirety) and relationships (those you don’t know are treated as uncertain); the names are not read at all. */
        private fun parseContacts(
            items: List<JsonElement>,
            eventCount: Int,
            sensitiveAllowed: Boolean,
            contactsAllowed: Boolean,
        ): Pair<List<ContactSignal>, Map<ContactDrop, Int>> {
            val dropped = LinkedHashMap<ContactDrop, Int>()
            fun drop(d: ContactDrop) { dropped[d] = (dropped[d] ?: 0) + 1 }
            if (!contactsAllowed) {
                items.forEach { _ -> drop(ContactDrop.Off) }
                return emptyList<ContactSignal>() to dropped
            }
            val out = ArrayList<ContactSignal>()
            items.forEachIndexed { i, e ->
                if (i >= LearnTuning.CONTACTS_MAX) return@forEachIndexed drop(ContactDrop.OverLimit)
                val o = e as? JsonObject ?: return@forEachIndexed drop(ContactDrop.Malformed)
                val valid = idsOf(o, eventCount) ?: return@forEachIndexed drop(ContactDrop.UnknownId)
                if (valid.isEmpty()) return@forEachIndexed drop(ContactDrop.NoIds)
                val type = ContactType.ofWire(wireOf(o, "type")) ?: return@forEachIndexed drop(ContactDrop.Malformed)
                var relation = ContactRelation.ofWire(wireOf(o, "relation")) ?: ContactRelation.Unknown
                // When "Sensitive Inference" is turned off, "Partner" will be treated as uncertain
                if (relation == ContactRelation.Partner && !sensitiveAllowed) relation = ContactRelation.Unknown
                out += ContactSignal(valid, type, relation)
            }
            return out to dropped
        }

        private fun wireOf(o: JsonObject, name: String): String? =
            (o.field(name) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.lowercase()

        /**
         * The subscripts of the notifications cited in this article and included in this batch (duplication removal). If there is one that is not a string, or is not id in this batch, the entire string is discarded (return null):
         * If there is one inconsistency in the basis, this conclusion cannot be believed - it is not just a matter of discarding the inconsistent one id and accepting the conclusion as it is. Sentences summarized in paragraphs are also not needed as whole sentences.
         */
        private fun idsOf(o: JsonObject, eventCount: Int): List<Int>? {
            val indices = (o.field("ids") as? JsonArray).orEmpty()
                .map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()?.let { id -> eventIndex(id, eventCount) } }
            if (indices.any { it == null }) return null
            return indices.filterNotNull().distinct()
        }

        sealed interface LabelCheck {
            data class Ok(val label: String) : LabelCheck
            data class Bad(val why: LearnDrop) : LabelCheck
        }

        /**
         * New topic name: Clean according to the notification text method; do not use URLs, those with a long series of numbers, and those that cannot pass the sensitive information level (these items will check the entire paragraph without truncation,
         * Truncate it to hide it); then cut it to [LearnTuning.LABEL_MAX]; don’t leave it empty.
         */
        fun checkLabel(raw: String): LabelCheck {
            val full = NoticeFilter.clean(raw, 1_000)
            if (full.isEmpty()) return LabelCheck.Bad(LearnDrop.BadLabel)
            val normalized = LearnText.nfkc(full)
            if (LearnText.urlLike(normalized)) return LabelCheck.Bad(LearnDrop.UrlLike)
            if (LearnText.longDigits(normalized)) return LabelCheck.Bad(LearnDrop.LongDigits)
            if (LearnText.sensitive(full)) return LabelCheck.Bad(LearnDrop.Sensitive) // the main program's check, plus alternative names such as login codes
            val label = NoticeFilter.cap(full, LearnTuning.LABEL_MAX).trim()
            return if (label.isEmpty()) LabelCheck.Bad(LearnDrop.BadLabel) else LabelCheck.Ok(label)
        }

        private fun eventIndex(id: String, count: Int): Int? {
            if (!id.startsWith("n")) return null
            val n = id.substring(1).toIntOrNull() ?: return null
            // Only the standard writing of n1…nN is recognized (n01 does not count)
            return (n - 1).takeIf { it in 0 until count && eventId(it) == id }
        }

        private fun present(o: JsonObject, name: String): Boolean = o.field(name).let { it != null && it !is JsonNull }

        /**
         * "Sensitive" mark: not written, written null means no mark; JSON's true / false will be recognized, and "true" / "false" written as a string will also be recognized (some models are written like this,
         * meaning is clear). Other writing methods (other strings, numbers, arrays, objects) are not recognized, and null is returned.
         * Leaning on the strict side: If "true" written as a string is treated as unmarked, "sensitive class inference" will be accepted and saved as insensitive.
         */
        private fun flag(e: JsonElement?): Boolean? = when {
            e == null || e is JsonNull -> false
            e is JsonPrimitive -> when (e.content.trim().lowercase()) {
                "true" -> true
                "false" -> false
                else -> null
            }
            else -> null
        }

        /** The ones with `topic` or `new` are topics. */
        private fun signalShaped(o: JsonObject) = present(o, "topic") || present(o, "new")

        /** Those with `type` or `relation` without `topic` / `new` are contacts. */
        private fun contactShaped(o: JsonObject) = !signalShaped(o) && (present(o, "type") || present(o, "relation"))

        /**
         * The items in the reply are divided into two piles: topics and contacts. Only recognize the last value given by the model ([ReplyJson.ending]):
         * - ends with an object: it must have `signals` and / or `contacts` arrays (both are not arrays and cannot be read).
         * - Ending with an array: The same model sometimes omits the outer layer and directly gives `[{…},{…}]`; the inner layer is divided into piles by fields.
         * - Replies that do not end with JSON cannot be read (the entire batch fails): If you return to find "the last object with `signals`" at this time, the model will read what is written in the notification
         * When a paragraph JSON is recited and followed by a sentence, the recited paragraph will be regarded as the conclusion. The prompt word requirement is to only give JSON.
         * Values ​​exceeding [ReplyJson.MAX_CHARS] are not read. Several writing methods are divided into piles according to fields (see [signalShaped], [contactShaped]);
         * Those that don't look alike are left in the original pile and marked as bad by verification. Cannot be read as null.
         */
        private fun itemsOf(raw: String): Pair<List<JsonElement>, List<JsonElement>>? {
            if (raw.length > ReplyJson.MAX_CHARS) return null
            val text = ReplyJson.normalise(raw)
            val (sig, con) = when (val end = ReplyJson.ending(text)) {
                is ReplyJson.Ending.Value -> when (val v = end.element) {
                    is JsonArray -> v.filterNot { it is JsonObject && contactShaped(it) } to v.filter { it is JsonObject && contactShaped(it) }
                    is JsonObject -> {
                        val s = v.field("signals") as? JsonArray
                        val c = v.field("contacts") as? JsonArray
                        if (s == null && c == null) return null
                        s.orEmpty().toList() to c.orEmpty().toList()
                    }
                    else -> return null
                }
                ReplyJson.Ending.GaveUp, ReplyJson.Ending.None -> return null
            }
            val sigItems = sig.filterNot { it is JsonObject && contactShaped(it) } + con.filter { it is JsonObject && signalShaped(it) }
            val conItems = con.filterNot { it is JsonObject && signalShaped(it) } + sig.filter { it is JsonObject && contactShaped(it) }
            return sigItems to conItems
        }
    }
}
