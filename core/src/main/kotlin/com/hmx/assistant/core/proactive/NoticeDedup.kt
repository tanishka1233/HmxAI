package com.hmx.assistant.core.proactive

import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * Deduplication: For each notification key, record the time it was sent and the time of the latest message it saw. Keep [capacity] keys according to the most recently used ones.
 * Ordinary notifications are judged by (key, sending time); conversation-style notifications are only considered new if they are newer than the last time they were seen.
 * Only the time is recorded, not the content of the notification; the key is not recorded as it is: the key contains the App for sending the notification and the customized tag (may include the session ID),
 * What is written in the memory and [encode] is just the key SHA-256. The first [ID_HEX] hexadecimal digit ([idOf]) is taken. The original key cannot be deduced from what is written to the disk.
 *
 * The time of the message is filled in App, and cannot be fully believed ([trusted]): If you only look at the time, the time filled in to the future will be recorded as the water level, and the real new message will always be "older" than it;
 * Fill in 0 for all, and if several are squeezed into the same millisecond, the following ones will never be considered new. So if you can’t believe it, don’t enter the water level, and when there is comparable content from the previous chapter, compare the content:
 * Is there anything in the news this time that I haven’t seen before? The fingerprint of each message is only in the memory (it is not placed on the disk: the one that is placed on the disk only has time),
 * So for the first time after the process restarted, there was no way to compare it. We could only look at the time - I couldn't believe the time that time, but I had seen it before.
 */
class NoticeDedup(private val capacity: Int = DEFAULT_CAPACITY) {
    /** [sigs] are the fingerprints of the messages seen last time (only in memory, not read back). */
    private data class Seen(val postedAtMs: Long, val lastMessageAtMs: Long, val sigs: Set<Long>? = null)

    /** The messages you just saw this time in a received notification (from old to new); if it is not a conversation style, it is empty. */
    class Admitted(val newMessages: List<NoticeMessage>)

    private val seen = object : LinkedHashMap<String, Seen>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Seen>) = size > capacity
    }

    /** [record] Is there any new content? If so, write it down and return to true. */
    fun accept(record: NoticeRecord): Boolean = admit(record) != null

    /** [record] If there is any new content, write it down and tell which messages in it you have just seen this time; if there is no new content, it is null. */
    @Synchronized fun admit(record: NoticeRecord): Admitted? {
        val id = idOf(record.key)
        val before = seen[id]
        if (!record.conversation || record.messages.isEmpty()) {
            val fresh = before == null || record.postedAtMs != before.postedAtMs
            // The fingerprints of the last message are retained: this time there is no message (or they are all empty), and the next time it is brought it will be even better.
            if (fresh) seen[id] = Seen(record.postedAtMs, before?.lastMessageAtMs ?: Long.MIN_VALUE, before?.sigs)
            return if (fresh) Admitted(emptyList()) else null
        }
        // The water level I remember is later than the time when this notice was issued: it cannot be true, as if there is no
        val mark = before?.lastMessageAtMs?.takeIf { trusted(it, record.postedAtMs) || it < 1 } ?: Long.MIN_VALUE
        val sigs = record.messages.map(::fingerprint)
        val known = before?.sigs
        val new = when {
            before == null -> record.messages
            // There are comparable contents from the previous episode: there are things in this message that I haven’t seen before (App I just squeezed the oldest ones out of the list and filled in the wrong time, so there will be no miscalculation)
            known != null -> record.messages.filterIndexed { i, _ -> sigs[i] !in known }
            // The first time after restarting: I can only look at the time, and I only accept the time that I can trust.
            else -> record.messages.filter { trusted(it.atMs, record.postedAtMs) && it.atMs > mark }
        }
        val newest = record.messages.filter { trusted(it.atMs, record.postedAtMs) }.maxOfOrNull { it.atMs }
        val fresh = before == null || new.isNotEmpty()
        // Even if it’s not new, just write down what’s said this time: it’ll be better next time
        seen[id] = Seen(if (fresh) record.postedAtMs else before!!.postedAtMs, maxOf(newest ?: Long.MIN_VALUE, mark), sigs.toSet())
        return if (fresh) Admitted(new) else null
    }

    @Synchronized fun clear() = seen.clear()

    @Synchronized fun size(): Int = seen.size

    /** `{"v":2,"seen":[[key id, sent time, latest message time], …]}`, from old to new. */
    @Synchronized fun encode(): String = JsonObject(mapOf(
        "v" to JsonPrimitive(FORMAT),
        "seen" to JsonArray(seen.map { (id, v) ->
            JsonArray(listOf(JsonPrimitive(id), JsonPrimitive(v.postedAtMs), JsonPrimitive(v.lastMessageAtMs)))
        }),
    )).toString()

    companion object {
        const val DEFAULT_CAPACITY = 500
        /** The saved format version; if it is not read in this version, it will be regarded as empty. */
        const val FORMAT = 2
        const val ID_HEX = 16
        private const val HEX = "0123456789abcdef"

        /** The SHA-256 of id:UTF-8 of the notification key is the first [ID_HEX] digit in lowercase hexadecimal. Handwritten hexadecimal does not require Android 34 HexFormat. */
        fun idOf(key: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            return buildString(ID_HEX) {
                for (i in 0 until ID_HEX / 2) {
                    val b = digest[i].toInt() and 0xff
                    append(HEX[b ushr 4]); append(HEX[b and 0x0f])
                }
            }
        }

        private fun isId(s: String) = s.length == ID_HEX && s.all { it in HEX }

        /** The time of the message can be much later than the time when the notification is sent: it is common for the clock of the server sending the message to be slightly faster than that of the mobile phone. */
        const val CLOCK_SKEW_MS = 2 * 60_000L

        /**
         * The time of the message itself ([atMs], filled in by App who sent the notification, believe it or not: it must be between 1 and the sending time recorded by the system ([postedAtMs]),
         * A little later ([CLOCK_SKEW_MS] also counts. Those who did not fill in the form, those who filled in 0, or those who filled in much later than the notice was issued (wrongly filled in, deliberately filled in until the future) will not be trusted.
         * The notification log also uses this entry to time it.
         */
        fun trusted(atMs: Long, postedAtMs: Long): Boolean = atMs in 1..postedAtMs + CLOCK_SKEW_MS

        /** Fingerprint of a message (who said it, what was said, what time): the first 8 bytes of SHA-256. It is only used to compare "I didn't see you last time" in memory. */
        private fun fingerprint(m: NoticeMessage): Long {
            val d = MessageDigest.getInstance("SHA-256").digest((m.sender.orEmpty() + "\u0000" + m.text + "\u0000" + m.atMs).toByteArray(Charsets.UTF_8))
            var out = 0L
            for (i in 0 until 8) out = (out shl 8) or (d[i].toLong() and 0xff)
            return out
        }

        /** Read back the result of [encode]; those that cannot be read (damaged, other format versions, id are not like id) are empty. */
        fun decode(text: String?, capacity: Int = DEFAULT_CAPACITY): NoticeDedup {
            val d = NoticeDedup(capacity)
            if (text.isNullOrBlank()) return d
            runCatching {
                val o = Json.parseToJsonElement(text).jsonObject
                require(o.getValue("v").jsonPrimitive.int == FORMAT)
                val entries = o.getValue("seen").jsonArray.map { e ->
                    val a = e.jsonArray
                    val id = a[0].jsonPrimitive.content
                    require(a[0].jsonPrimitive.isString && isId(id))
                    id to Seen(a[1].jsonPrimitive.long, a[2].jsonPrimitive.long)
                }
                entries.forEach { (k, v) -> d.seen[k] = v }
            }.onFailure { d.seen.clear() }
            return d
        }
    }
}
