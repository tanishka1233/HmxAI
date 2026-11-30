package com.hmx.assistant.core.proactive

import java.time.ZoneId
import kotlin.math.exp
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The contact is a person or a group (members of the group are not recorded separately). */
@Serializable
enum class ContactType(val wire: String) {
    @SerialName("person") Person("person"),
    @SerialName("group") Group("group");

    companion object {
        fun ofWire(s: String?): ContactType? = entries.firstOrNull { it.wire == s }
    }
}

/** Relationships with users (fixed types); groups also use these types (family groups, work groups, classmate groups). */
@Serializable
enum class ContactRelation(val wire: String) {
    @SerialName("family") Family("family"),
    /** Companion: Counting sensitive inference, the model can only provide it when "sensitive inference" is turned on. */
    @SerialName("partner") Partner("partner"),
    @SerialName("friend") Friend("friend"),
    @SerialName("colleague") Colleague("colleague"),
    @SerialName("classmate") Classmate("classmate"),
    @SerialName("other") Other("other"),
    @SerialName("unknown") Unknown("unknown");

    companion object {
        fun ofWire(s: String?): ContactRelation? = entries.firstOrNull { it.wire == s }
    }
}

/**
 * A saved contact (a person or a group). [id] is calculated by [ContactIdentity], [name] is the latest available display name in the notification title,
 * Neither comes from the model; the model only votes for types and relationships. Votes are recorded by day: [typeVotes], [relationVotes] are the days on which each value was voted (the epoch day of the local date, in ascending order),
 * The same value on the same day is only counted as one vote (ten messages in a day are also one vote). On which days did [days] appear? The original text of the message is not saved, nor is the number of messages per day saved.
 * [topics] are connected topics. id: are connected mechanically according to "which topic the notification of this conversation is assigned to", and are not given by the model.
 * [userRelation] was set by the user himself and has always exceeded the number of votes.
 */
@Serializable
data class ObservedContact(
    val id: String,
    val packageName: String,
    val name: String,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val typeVotes: Map<ContactType, List<Long>> = emptyMap(),
    val relationVotes: Map<ContactRelation, List<Long>> = emptyMap(),
    val days: List<Long> = emptyList(),
    val topics: List<String> = emptyList(),
    val userRelation: ContactRelation? = null,
) {
    /** Sensitive: Someone has voted for "partner", or the user has set himself as a partner. */
    val sensitive: Boolean get() = userRelation == ContactRelation.Partner || ContactRelation.Partner in relationVotes

    /** Type: The one with the most votes (if there are the same number, the most recent vote will be taken); if there are no votes, it will be an individual. */
    val type: ContactType
        get() = typeVotes.entries.maxWithOrNull(compareBy({ it.value.size }, { it.value.lastOrNull() ?: Long.MIN_VALUE }))?.key
            ?: ContactType.Person

    /**
     * Displayed relationship: Use the one set by the user; otherwise, the one with the most votes is the only one that has been voted on at least [LearnTuning.RELATION_MIN_DAYS] different days.
     * And it will only be displayed if it exceeds half of the total relationship votes ("uncertain" votes are also included in the total), otherwise it will be [ContactRelation.Unknown].
     */
    val relation: ContactRelation
        get() {
            userRelation?.let { return it }
            val total = relationVotes.values.sumOf { it.size }
            val top = relationVotes.entries.maxByOrNull { it.value.size } ?: return ContactRelation.Unknown
            return if (top.value.size >= LearnTuning.RELATION_MIN_DAYS && top.value.size * 2 > total) top.key else ContactRelation.Unknown
        }

    /** Whether the displayed relationship is set by the user (if not, it is just a guess). */
    val userSet: Boolean get() = userRelation != null

    /** It is established that it has occurred on at least [LearnTuning.CONTACT_ESTABLISHED_DAYS] different days. */
    val established: Boolean get() = days.size >= LearnTuning.CONTACT_ESTABLISHED_DAYS

    /** Intensity: The number of different days it occurs. */
    val strength: Double get() = days.size.toDouble()

    /** Retention: Same as topic, exp(-Δt / S), S = [LearnTuning.STABILITY_DAYS] days × (1 + intensity). */
    fun retention(nowMs: Long): Double {
        val dtDays = (nowMs - lastSeenMs).coerceAtLeast(0L).toDouble() / LearnTuning.DAY_MS
        return exp(-dtDays / (LearnTuning.STABILITY_DAYS * (1 + strength)))
    }

    fun score(nowMs: Long): Double = strength * retention(nowMs)
}

/** How the contact is placed: the other person's display name, type and relationship ticket, date, and connected topics; [blocked] is the identity that is "no longer recorded" after deletion id (only id). */
@Serializable
data class ContactPoolData(
    val version: Int = 1,
    val contacts: List<ObservedContact> = emptyList(),
    val blocked: List<String> = emptyList(),
)

/** Classification of a verified contact: quote several notifications in this batch ([events] is the subscript), tell who sent them (type), and what relationship they have to the user. No name. */
data class ContactSignal(val events: List<Int>, val type: ContactType, val relation: ContactRelation)

/** The reason why the contact classification was discarded (for counting purposes, without content). */
enum class ContactDrop {
    /** There are more [LearnTuning.CONTACTS_MAX]. */
    OverLimit,
    /** It is not an object, or type is written as unknown/unknown. */
    Malformed,
    /** If there are any cited notifications id that are not included in this batch: the entire notification will be ignored (one entry will be recorded once). */
    UnknownId,
    /** There is not a valid notification id. */
    NoIds,
    /** "Summary Contacts and Relationships" is turned off (when requested or used). */
    Off,
    /** The referenced notification cannot calculate the identity, or the title cannot give a usable display name when seeing it for the first time. */
    NoIdentity,
    /** The user has deleted this contact ("no longer recorded"). */
    Blocked,
}

/**
 * Contact pool: pure logic, not thread-safe (used on the ProactiveRuntime serial coroutine).
 * Who is a contact is determined by [ContactIdentity]. The model only gives votes for type and relationship; relationships are always guessed unless the user sets them themselves.
 * The type (person or group) is calculated according to the writing method when the notification is clearly stated ([LearnEvent.group], see [NoticeShapes]. The model vote is only used when it is unclear.
 * Organize from time to time: use the summary results, or organize it when you open the page ([maintain]).
 */
class ContactPool(data: ContactPoolData = ContactPoolData()) {
    private val contacts = LinkedHashMap<String, ObservedContact>().apply { data.contacts.forEach { put(it.id, it) } }
    private val blocked = LinkedHashSet(data.blocked)

    fun data(): ContactPoolData = ContactPoolData(contacts = contacts.values.toList(), blocked = blocked.toList())

    fun all(): List<ObservedContact> = contacts.values.toList()

    operator fun get(id: String): ObservedContact? = contacts[id]

    val blockedCount: Int get() = blocked.size

    data class Applied(val accepted: Int, val dropped: Map<ContactDrop, Int>, val changed: Boolean)

    /**
     * Classify a batch of contacts and use them in the pool. [events] is what this batch looks like now (the title is still there); the identity is calculated as [strategy].
     * A notification of classification reference falls on several identities, and each identity counts one vote. When "sensitive inference" is turned off ([allowSensitive] is false), the "partner" is considered uncertain.
     * [topicsByEvent] is the topic to which each notification in this batch is assigned: a notification belonging to a certain contact, and its topic is connected to this contact (mechanically, not given by the model).
     *
     * A reply is recorded for a maximum of one day for a contact, and a maximum of one vote for each type and relationship: several classifications falling on the same identity are combined together and recorded in the notifications they refer to.
     * The day the latest one was sent. Therefore, a group that crosses midnight cannot make up the two days needed to show a relationship based on one judgment. The date is the day when the notice is issued, not the day of judgment.
     */
    fun apply(
        events: List<LearnEvent>,
        signals: List<ContactSignal>,
        topicsByEvent: Map<Int, Set<String>>,
        nowMs: Long,
        zone: ZoneId,
        allowSensitive: Boolean = false,
        strategy: ContactIdStrategy = LearnTuning.CONTACT_ID,
    ): Applied {
        // The title is the speaker but not the conversation name (a group chat without a conversation name). I can’t identify which conversation it is: don’t remember it.
        val ids = events.map { if (it.titleIsSpeaker) null else ContactIdentity.of(it.packageName, it.key, it.title, strategy) }
        // The list of "no longer recorded" may still record id: according to the previous algorithm (with notification button). This notification happens to be it according to the previous algorithm, so the current id will also be recorded.
        // Otherwise, if the algorithm is changed, the contacts deleted by the user will quietly come back.
        // The longer the list is considered a change: it needs to be saved. Otherwise, as soon as the process is restarted and the notification key is changed, the previous id will not match, and the deleted one will come back.
        var carried = false
        if (strategy != ContactIdStrategy.KeyAndTitle) events.forEachIndexed { i, e ->
            val now = ids[i]?.id ?: return@forEachIndexed
            if (now in blocked) return@forEachIndexed
            // There are already contacts on id now (the one left by the user has been replaced, or the new one has been recorded after changing the notification button): No. If you bring it, it will be on the list
            // On the list again: left on the page, never to be moved again, without any explanation. If the user doesn't want it, he can delete it again. This time, he presses the session name. Even if he changes the key, he can still delete it.
            if (now in contacts) return@forEachIndexed
            val before = ContactIdentity.of(e.packageName, e.key, e.title, ContactIdStrategy.KeyAndTitle)?.id
            // Replace it with the current id instead of adding another one: the old one will no longer be used (the current id can also block the notification button after changing it). If you keep both,
            // A deletion occupies two positions in the list. When the list is full, changing one will squeeze out another one. Delete the ones that have not been replaced.
            if (before != null && before in blocked) { blocked.remove(before); block(now); carried = true }
        }
        // Use the display name that can be given by the most recent conversation in this batch; if not, use the old one; if it cannot be given for the first time, it will not be remembered.
        fun nameOf(id: String): String? = events.indices.filter { ids[it]?.id == id }.sortedBy { events[it].postedAtMs }
            .mapNotNull { ids[it]?.name }.lastOrNull()
        val dropped = LinkedHashMap<ContactDrop, Int>()
        fun drop(d: ContactDrop) { dropped[d] = (dropped[d] ?: 0) + 1 }
        // This time, the notification (subscript) to which each identity is referenced, as well as the type and relationship of the submitted
        class Cite {
            val cited = LinkedHashSet<Int>()
            val types = LinkedHashSet<ContactType>()
            val relations = LinkedHashSet<ContactRelation>()
        }
        val cites = LinkedHashMap<String, Cite>()
        var accepted = 0
        for (s in signals) {
            val cited = s.events.distinct().filter { it in events.indices }
            val relation = if (!allowSensitive && s.relation == ContactRelation.Partner) ContactRelation.Unknown else s.relation
            var used = false
            for ((id, idx) in cited.groupBy { ids[it]?.id }) {
                if (id == null) { drop(ContactDrop.NoIdentity); continue }
                if (id in blocked) { drop(ContactDrop.Blocked); continue }
                if (id !in contacts && nameOf(id) == null) { drop(ContactDrop.NoIdentity); continue }
                val c = cites.getOrPut(id) { Cite() }
                c.cited += idx
                // Is it a group or a person: If the way of writing the notice can be explained clearly (several quotes are the same), use it instead of the model; if it is unclear, use the model.
                c.types += knownType(idx.map { events[it].group }) ?: s.type
                c.relations += relation
                used = true
            }
            if (used) accepted++
        }
        var changed = false
        for ((id, cite) in cites) {
            val name = nameOf(id)
            val first = cite.cited.minOf { events[it].postedAtMs }.coerceAtMost(nowMs)
            val seen = cite.cited.maxOf { events[it].postedAtMs }.coerceAtMost(nowMs)
            val day = listOf(TopicPool.dayOf(seen, zone))
            val c = contacts[id] ?: ObservedContact(id, events[cite.cited.first()].packageName, name!!, firstSeenMs = first, lastSeenMs = seen)
            contacts[id] = c.copy(
                name = name ?: c.name,
                firstSeenMs = minOf(c.firstSeenMs, first),
                lastSeenMs = maxOf(c.lastSeenMs, seen),
                days = addDays(c.days, day),
                typeVotes = cite.types.fold(c.typeVotes) { votes, type -> vote(votes, type, day) },
                relationVotes = cite.relations.fold(c.relationVotes) { votes, relation -> vote(votes, relation, day) },
            )
            changed = true
        }
        // The topic is connected to the contact: the notification in this batch belongs to the contact (currently in the pool), and the topic it is assigned to
        for ((i, topicIds) in topicsByEvent) {
            val id = ids.getOrNull(i)?.id ?: continue
            val c = contacts[id] ?: continue
            val next = (c.topics - topicIds + topicIds).takeLast(LearnTuning.CONTACT_TOPICS)
            if (next != c.topics) { contacts[id] = c.copy(topics = next); changed = true }
        }
        return Applied(accepted, dropped, changed || carried)
    }

    /**
     * Organizing: remove links pointing to topics that no longer exist (no checking when [liveTopics] is null: the topic pool is not read out); retain links lower than [LearnTuning.FORGET_BELOW] and discard them (those with relationships set by the user will not be discarded);
     * When there are more than [LearnTuning.CONTACT_CAP], the one with the lowest strength × retention will be discarded (those with relationships set by the user will also not be discarded). Returns true if changed.
     */
    fun maintain(nowMs: Long, liveTopics: Set<String>?): Boolean {
        var changed = liveTopics != null && forgetTopicsWhere { it !in liveTopics }
        val auto = contacts.values.filter { it.userRelation == null }
        auto.filter { it.retention(nowMs) < LearnTuning.FORGET_BELOW }.forEach { contacts.remove(it.id); changed = true }
        if (contacts.size > LearnTuning.CONTACT_CAP) {
            contacts.values.filter { it.userRelation == null }.sortedBy { it.score(nowMs) }
                .take(contacts.size - LearnTuning.CONTACT_CAP).forEach { contacts.remove(it.id); changed = true }
        }
        return changed
    }

    /** The topic [from] was merged into [into] by the user: the one connected to it is changed to the one connected to it (remaining in the original position; if both are connected, only one is left). Returns true if changed. */
    fun remapTopic(from: String, into: String): Boolean {
        var changed = false
        for (c in contacts.values.toList()) {
            if (from !in c.topics) continue
            contacts[c.id] = c.copy(topics = c.topics.map { if (it == from) into else it }.distinct())
            changed = true
        }
        return changed
    }

    /** The topic was deleted: the contact is no longer connected to it. Returns true if there are changes. */
    fun forgetTopics(ids: Set<String>): Boolean = ids.isNotEmpty() && forgetTopicsWhere { it in ids }

    private fun forgetTopicsWhere(gone: (String) -> Boolean): Boolean {
        var changed = false
        for (c in contacts.values.toList()) {
            if (c.topics.none(gone)) continue
            contacts[c.id] = c.copy(topics = c.topics.filterNot(gone))
            changed = true
        }
        return changed
    }

    /** The user sets the relationship; null is returned and guessed based on the number of votes. */
    fun setRelation(id: String, relation: ContactRelation?): Boolean {
        val c = contacts[id] ?: return false
        if (c.userRelation == relation) return false
        contacts[id] = c.copy(userRelation = relation)
        return true
    }

    /**
     * The user deletes one: the same session will not be remembered again (only id will be remembered). When what is deleted is an item saved according to the previous algorithm (make up for the deletions that were not saved before),
     * Which one it should be according to the current algorithm id is also recorded - those with the same name will be merged into one ([adoptIdentities]), and it cannot be returned through the conversion method.
     */
    fun delete(id: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Boolean {
        val c = contacts.remove(id) ?: return false
        block(id)
        if (fromAnOlderStrategy(id)) ContactIdentity.ofStored(c.packageName, c.name, strategy)?.let(::block)
        return true
    }

    /**
     * To make up for a remembered deletion ([id] is the contact deleted at that time: delete it as usual if it is still there; if it is no longer there, also record [id] in "Never Record".
     * There is a problem: after changing the previous entry to the current identity ([adoptIdentities]), it is not saved, and the user deletes the changed entry and it is not saved either.
     * The process is gone - the file read out next time will still be the previous file, which does not have this id. If you just skip it, then change the identity again, and the deleted ones will be back.
     * Returns true if there are changes.
     */
    fun forget(id: String, strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Boolean {
        if (delete(id, strategy)) return true
        if (id in blocked) return false
        block(id)
        return true
    }

    private fun block(id: String) {
        blocked.remove(id)
        blocked += id
        while (blocked.size > LearnTuning.CONTACT_BLOCKED_CAP) blocked.remove(blocked.first())
    }

    /**
     * Change the contacts saved according to the previous algorithm (with the notification button) to the current identity ([strategy], only look at the session name): the same names in the same App are merged into one.
     * In the past, one more notification key was saved for the same group every time, so here they are combined. Those that do not reflect the current identity (the name is empty) are left as they are, waiting for them to be forgotten.
     * When merging: the union of the dates, types and relationships that have occurred; for names and user-specified relationships, use the one that has recently appeared; if it has not been determined, use the other one;
     * All consecutive topics are retained (the most recent one is retained when the upper limit is exceeded). If your current identity is listed in "No Record", it will not be retained.
     * Do nothing when you are already in your current identity. Returns true if there are changes. It must be adjusted after completing the recorded deletions (those deletions are recorded as the previous id).
     */
    fun adoptIdentities(strategy: ContactIdStrategy = LearnTuning.CONTACT_ID): Boolean {
        if (strategy != ContactIdStrategy.Title || contacts.keys.none(::fromAnOlderStrategy)) return false
        val out = LinkedHashMap<String, ObservedContact>()
        for (c in contacts.values) {
            val id = if (fromAnOlderStrategy(c.id)) ContactIdentity.ofStored(c.packageName, c.name, strategy) ?: c.id else c.id
            if (id in blocked) continue
            val moved = if (id == c.id) c else c.copy(id = id)
            out[id] = out[id]?.let { merge(it, moved) } ?: moved
        }
        contacts.clear()
        contacts.putAll(out)
        return true
    }

    /** Re-allow deleted contacts (all at once). */
    fun allowAgain(): Boolean {
        if (blocked.isEmpty()) return false
        blocked.clear()
        return true
    }

    /** Clear all: It is a restart, and it will not be recorded in "No more records". */
    fun clear(): Boolean {
        if (contacts.isEmpty()) return false
        contacts.clear()
        return true
    }

    /** Clearing a certain App will also not be recorded in "No more records". */
    fun clearApp(packageName: String): Boolean = contacts.values.removeAll { it.packageName == packageName }

    /**
     * Turn off "Sensitive Class Inference" and select Delete: Remove the "Partner" vote (if the user cannot set it, it is not inference). Returns true if there are changes.
     */
    fun deleteSensitive(): Boolean {
        var changed = false
        for (c in contacts.values.toList()) {
            if (ContactRelation.Partner !in c.relationVotes) continue
            contacts[c.id] = c.copy(relationVotes = c.relationVotes - ContactRelation.Partner)
            changed = true
        }
        return changed
    }

    companion object {
        /** Several notifications are said to be group (or private chat) types; some are unclear and inconsistent with each other as null. */
        private fun knownType(groups: List<Boolean?>): ContactType? = when {
            groups.isEmpty() || groups.any { it == null } -> null
            groups.all { it == true } -> ContactType.Group
            groups.none { it == true } -> ContactType.Person
            else -> null
        }

        // The previous algorithm (key plus title, only this one was used in the released version) gave id: its letters plus a hexadecimal hash. Character by character comparison, no regularization required
        private fun fromAnOlderStrategy(id: String): Boolean {
            val prefix = ContactIdStrategy.KeyAndTitle.prefix
            return id.length == prefix.length + NoticeDedup.ID_HEX && id.startsWith(prefix) &&
                id.drop(prefix.length).all { it in '0'..'9' || it in 'a'..'f' }
        }

        /** The two are actually the same contact: merged into one (see [adoptIdentities] for rules). id, App use [a]. */
        private fun merge(a: ObservedContact, b: ObservedContact): ObservedContact {
            val (older, newer) = if (b.lastSeenMs >= a.lastSeenMs) a to b else b to a
            fun <K> votes(x: Map<K, List<Long>>, y: Map<K, List<Long>>): Map<K, List<Long>> =
                (x.keys + y.keys).associateWith { addDays(x[it].orEmpty(), y[it].orEmpty()) }
            return a.copy(
                name = newer.name,
                firstSeenMs = minOf(a.firstSeenMs, b.firstSeenMs),
                lastSeenMs = maxOf(a.lastSeenMs, b.lastSeenMs),
                typeVotes = votes(a.typeVotes, b.typeVotes),
                relationVotes = votes(a.relationVotes, b.relationVotes),
                days = addDays(a.days, b.days),
                // When the upper limit is exceeded, the most recent one is retained: topics connected to both sides are counted according to the position of the newer one (the same as the usual rules for refreshing connections)
                topics = (older.topics - newer.topics.toSet() + newer.topics).distinct().takeLast(LearnTuning.CONTACT_TOPICS),
                userRelation = newer.userRelation ?: older.userRelation,
            )
        }

        private fun addDays(old: List<Long>, days: List<Long>): List<Long> =
            (old + days).toSortedSet().toList().takeLast(LearnTuning.CONTACT_DAYS)

        /** A day with one value only counts as one vote: the vote is the day on which it was cast. */
        private fun <T> vote(votes: Map<T, List<Long>>, value: T, days: List<Long>): Map<T, List<Long>> {
            val out = LinkedHashMap(votes)
            out[value] = addDays(votes[value].orEmpty(), days)
            return out
        }
    }
}
