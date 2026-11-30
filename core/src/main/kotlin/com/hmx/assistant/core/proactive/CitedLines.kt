package com.hmx.assistant.core.proactive

import com.hmx.assistant.core.model.ModelJson.field
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The reading method common to all levels of the day's message summary: the model's reply is a series of sentences, each sentence must point to the input item it is based on (id in this request), do not point if it cannot be pointed;
 * One of the quoted id is not included in this request, so the entire sentence is not required.
 * Only the JSON value at the end of the reply ([ReplyJson]): `{"<key>":[…]}` or a direct array is recognized; other writing methods and extremely long ones cannot be read.
 * The text of each sentence is cleaned according to the method of notification text. The URL and long string of numbers are blocked out ([LearnText.maskLinksAndLongNumbers]) and cut off to [maxLen];
 * Don’t use the entire sentence that cannot pass the level of sensitive information ([LearnText.sensitive]: password, verification code, card number, etc., plus other names such as login code).
 */
internal object CitedLines {
    /**
     * [brief]: A summary given side by side with the sentence in the reply (only `{"<key>":[…],"brief":"…"}` is available; used to summarize the day, week, and month).
     * It does not point to any input, so it is only left in when it says the sentences it has accepted: none of them have been accepted, or there are sentences that cannot pass the sensitive information level because the basis cannot be explained.
     * Things like [NoteDrop.OverLimit] are discarded ([NoteDrop.OverLimit] does not count - it is just written too much). There may still be discarded content in the summary, but don't. None or unqualified is null.
     */
    class Parsed(val lines: List<NoteSignal>, val dropped: Map<NoteDrop, Int>, val brief: String? = null)

    /**
     * [idPrefix] Add the serial number to the input entry id(`e1`…, `s1`…), a total of [count]; a maximum of [maxItems] sentences can be recognized at a time. It cannot be read as null.
     */
    fun parse(raw: String, key: String, idPrefix: String, count: Int, maxItems: Int, maxLen: Int): Parsed? {
        if (raw.length > ReplyJson.MAX_CHARS) return null
        var rawBrief: String? = null
        val items = when (val end = ReplyJson.ending(ReplyJson.normalise(raw))) {
            is ReplyJson.Ending.Value -> when (val v = end.element) {
                is JsonArray -> v
                is JsonObject -> {
                    rawBrief = (v.field("brief") as? JsonPrimitive)?.takeIf { it.isString }?.content
                    v.field(key) as? JsonArray ?: return null
                }
                else -> return null
            }
            else -> return null
        }
        // I gave you things, but none of them are objects (such as [1,2,3]): the structure of the reply is wrong and cannot be read - it cannot be accepted as "not a word is written"
        // (When summarized in paragraphs, those who haven’t written a single sentence will mark the original text as done)
        if (items.isNotEmpty() && items.none { it is JsonObject }) return null
        val dropped = LinkedHashMap<NoteDrop, Int>()
        fun drop(d: NoteDrop) { dropped[d] = (dropped[d] ?: 0) + 1 }
        val out = ArrayList<NoteSignal>()
        items.forEachIndexed { i, e ->
            if (i >= maxItems) return@forEachIndexed drop(NoteDrop.OverLimit)
            val o = e as? JsonObject ?: return@forEachIndexed drop(NoteDrop.Malformed)
            val ids = (o.field("ids") as? JsonArray).orEmpty()
                .map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim()?.let { id -> index(id, idPrefix, count) } }
            // Part of the sentence that quoted id: that is not in this request cannot be explained, so the whole sentence is not needed (not just cross out the id
            if (ids.any { it == null }) return@forEachIndexed drop(NoteDrop.UnknownId)
            val valid = ids.filterNotNull().distinct()
            if (valid.isEmpty()) return@forEachIndexed drop(NoteDrop.NoIds)
            val rawText = (o.field("text") as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
            val full = NoticeFilter.clean(rawText, 1_000)
            if (full.isEmpty()) return@forEachIndexed drop(NoteDrop.Malformed)
            if (LearnText.sensitive(full)) return@forEachIndexed drop(NoteDrop.Sensitive)
            val text = NoticeFilter.cap(LearnText.maskLinksAndLongNumbers(full, LearnTuning.NOTE_DIGIT_RUN_MAX), maxLen).trim()
            if (text.isEmpty()) return@forEachIndexed drop(NoteDrop.Malformed)
            out += NoteSignal(valid, text)
        }
        val clean = out.isNotEmpty() && dropped.keys.all { it == NoteDrop.OverLimit }
        return Parsed(out, dropped, if (clean) rawBrief?.let(LearnText::brief) else null)
    }

    fun id(prefix: String, index: Int): String = "$prefix${index + 1}"

    private fun index(id: String, prefix: String, count: Int): Int? {
        if (!id.startsWith(prefix)) return null
        val n = id.substring(prefix.length).toIntOrNull() ?: return null
        return (n - 1).takeIf { it in 0 until count && id(prefix, it) == id }
    }
}
