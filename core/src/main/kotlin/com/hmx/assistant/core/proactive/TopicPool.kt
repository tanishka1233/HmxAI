package com.hmx.assistant.core.proactive

import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlin.math.exp
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Types of topics (fixed types; models will not recognize others). */
@Serializable
enum class TopicKind(val wire: String) {
    /** Subject matter that seems interesting. */
    @SerialName("interest") Interest("interest"),
    /** Accounts, authors, channels to follow. */
    @SerialName("follow") Follow("follow"),
    /** Looking at something and wanting to buy it. */
    @SerialName("shopping") Shopping("shopping"),
    /** Active services and subscriptions. */
    @SerialName("service") Service("service"),
    /** Recurring personal matters (express delivery, commuting, bills) are only classified by category, excluding amount, order number, and address. */
    @SerialName("routine") Routine("routine");

    companion object {
        fun ofWire(s: String?): TopicKind? = entries.firstOrNull { it.wire == s }
    }
}

/**
 * A topic I saved up. [label] is a phrase summarized by the model from the untrusted notification text (cleaned and verified), and is only displayed as ordinary text.
 * [evidence]:App Package name → In which days (the epoch day of the local date, in ascending order) has this App verified it? The evidence is counted as "App × days", not by the number of entries.
 * App is always the package name given by ourselves, not from the model. [opened], [dismissed] are the notifications that the user has clicked on or crossed out and are classified here.
 * No original notification text is stored.
 */
@Serializable
data class ObservedTopic(
    val id: String,
    val kind: TopicKind,
    val label: String,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val evidence: Map<String, List<Long>> = emptyMap(),
    val opened: Int = 0,
    val dismissed: Int = 0,
    /** Sensitive inference (health, finance, religion, politics, sexual orientation): Only available when the user turns on "Sensitive inference". */
    val sensitive: Boolean = false,
) {
    /** There are several different "App × days". */
    val evidenceCount: Int get() = evidence.values.sumOf { it.size }

    /** Occurs on several different days (regardless of which App). */
    val days: Int get() = evidence.values.flatten().toSet().size

    /** Several App have confirmed this. */
    val apps: Int get() = evidence.size

    /** It is considered established if it appears on at least [LearnTuning.ESTABLISHED_DAYS] different days; it is not certain if it appears on only one day. */
    val established: Boolean get() = days >= LearnTuning.ESTABLISHED_DAYS

    /** Strength: the number of pieces of evidence, add one point if you click on it, and subtract one point if you cross it out, no less than 0. */
    val strength: Double
        get() = (evidenceCount + LearnTuning.OPENED_BONUS * opened - LearnTuning.DISMISSED_PENALTY * dismissed).coerceAtLeast(0.0)

    /** Retention: exp(-Δt / S), Δt is how long it has been since the last occurrence, S = [LearnTuning.STABILITY_DAYS] days × (1 + intensity). */
    fun retention(nowMs: Long): Double {
        val dtDays = (nowMs - lastSeenMs).coerceAtLeast(0L).toDouble() / LearnTuning.DAY_MS
        return exp(-dtDays / (LearnTuning.STABILITY_DAYS * (1 + strength)))
    }

    fun score(nowMs: Long): Double = strength * retention(nowMs)
}

/**
 * How the topic pool is placed: only topic name, type, count and time. [blocked] is the fingerprint of the topic name that is "no longer recorded" after the user deletes it.
 * (See [TopicPool.fingerprint]: only fingerprints, no name). [merged] is the fingerprint of the topic name merged by the user → id of the merged topic
 * (See [TopicPool.merge]; also fingerprint only).
 */
@Serializable
data class TopicPoolData(
    val version: Int = 1,
    val topics: List<ObservedTopic> = emptyList(),
    val blocked: List<String> = emptyList(),
    val merged: Map<String, String> = emptyMap(),
)

/** A verified summary: quote an existing topic ([topicId]), or create a new one ([newKind] + [newLabel]). [events] is the subscript in this batch. There is no App item. */
data class LearnSignal(
    val events: List<Int>,
    val topicId: String? = null,
    val newKind: TopicKind? = null,
    val newLabel: String? = null,
    /** Model marked sensitive new topic. */
    val sensitive: Boolean = false,
)

/**
 * Topic pool: pure logic, not thread-safe (used on the ProactiveRuntime serial coroutine).
 * Models can only "add a topic" or "reference a topic", and only users can rename, merge, and delete them. The only exceptions are intentionally left out: the model's new topics are marked Sensitive,
 * If it has the same name as an existing one, the existing one will also be marked as sensitive (it will only become stricter, not relaxed; the ones that were missed earlier can be made up in this way).
 * Irregular sorting: Sort it out every time you use the summary results or open that page ([maintain]).
 *
 * Topics deleted by the user alone will no longer be learned back: the fingerprint of its name will be recorded, and the model will not accept new topics with the same name (no matter which category it is classified into).
 * Recognize by name only: I can't stop you from changing the word. "Clear all", "clear a certain App", "delete sensitive ones" and what you forget after a long time are all another matter, don't remember them.
 *
 * After the user merges one topic into another ([merge]), the merged name is recorded as an alias: if the model creates a new topic with this name later, it will be counted as the one that is referenced and merged in.
 * "Don't record again" and aliases are two decisions on the same name, and they are calculated later: when merging a name, take it out of "no record again"; when deleting a topic,
 * Its name and the names that have been merged with it are recorded in "No Record" (the user deleted the merged one, and those names should not be learned again through the disappearance of the alias).
 *
 * The id of the topic is random ([randomId]), not serial numbered downwards: the serial number will be changed after "a new topic was created but not saved" or "the pool cannot be read, restart from empty"
 * Send it again, but the topics connected to the contact and the topics recorded in the event will only be recognized as id, and will be connected to irrelevant topics.
 */
class TopicPool(data: TopicPoolData = TopicPoolData(), private val newId: () -> String = ::randomId) {
    private val topics = LinkedHashMap<String, ObservedTopic>().apply { data.topics.forEach { put(it.id, it) } }
    private val blocked = LinkedHashSet(data.blocked)
    /** The fingerprint of the merged topic name → id of the merged topic. If the topic pointed at has disappeared (forgotten, cleared), it will not count. When saving or recognizing names, only the ones that are still there will be looked at. */
    private val aliases = LinkedHashMap(data.merged)
    /** The merged topic id → merged into id: in this process. At the moment of merging, the request in transit still refers to the merged topic. Not placed on disk (requests will not cross processes). */
    private val moved = HashMap<String, String>()

    fun data(): TopicPoolData =
        TopicPoolData(topics = topics.values.toList(), blocked = blocked.toList(), merged = aliases.filterValues { it in topics })

    /** There are several topics that users delete and no longer record. */
    val blockedCount: Int get() = blocked.size

    fun all(): List<ObservedTopic> = topics.values.toList()

    operator fun get(id: String): ObservedTopic? = topics[id]

    /**
     * There are [limit] existing topics for the model to see, and they are all selected from high to low according to strength × retention: first, those confirmed by [packageName](this batch's App) will occupy up to two-thirds of the positions;
     * The remaining positions are given to the strongest one among the others (no matter which App; even if its own position is not full, it will also go to this side).
     * The model can only reference what it can see: when there are many more topics in the pool than [limit], if you select only by intensity, the topic introduced before by App is probably not in it.
     * If it pushes the same thing again, the model will have to say something similar. The same App most likely recommends those themes, so give it its own first;
     * But not all: App with many topics (such as chat App) should not crowd out all the strong topics of other App - the same topic will also come from other App.
     */
    fun strongest(
        nowMs: Long,
        limit: Int = LearnTuning.EXISTING_MAX,
        includeSensitive: Boolean = false,
        packageName: String? = null,
    ): List<ObservedTopic> {
        val byScore = topics.values.filter { includeSensitive || !it.sensitive }.sortedByDescending { it.score(nowMs) }
        val own = if (packageName == null) emptyList() else byScore.filter { packageName in it.evidence }.take(limit * 2 / 3)
        val ownIds = own.mapTo(HashSet()) { it.id }
        return own + byScore.filter { it.id !in ownIds }.take(limit - own.size)
    }

    /** Use the statistics since the last result. [byEvent]: The subscript of this batch → belongs to the topic id. [blocked]: The new topics were deleted by the user, and several of them were confiscated. */
    data class Applied(val byEvent: Map<Int, Set<String>>, val applied: Int, val missing: Int, val blocked: Int = 0)

    /**
     * Use the summary of a batch on the pool. [packageName] is of this batch App (the batch we divided ourselves), and the evidence is only recorded in his name.
     * If the referenced topic is deleted by the user during the request, it will be discarded and will not be revived; if the topic is merged into another by the user, that one will be counted as referenced.
     * If a new topic is of the same type as an existing topic and has the same name (uppercase and lowercase, full width, and blank spaces are not counted), it will be cited; if it does not have the same name and the name has been deleted by the user (no matter what kind), it will be counted as the one cited and included;
     * None, but the name was deleted by the user (no matter which one it was originally), so it will not be accepted.
     * The same notification will only be counted as clicked/crossed out once for the same topic.
     *
     * Evidence that a reply can be remembered for a maximum of one day on a topic: When several summaries fall on the same topic, they are grouped together and recorded as the day when the latest one in the notifications they reference was sent.
     * Therefore, the batch that crossed midnight (the ones from last night and this morning were received after being unlocked in the morning) cannot make the topic "established" based on one judgment. The date is the day when the notice is issued, not the day of judgment.
     */
    fun apply(
        packageName: String,
        events: List<LearnEvent>,
        signals: List<LearnSignal>,
        nowMs: Long,
        zone: ZoneId,
        allowSensitive: Boolean = false,
    ): Applied {
        // The notifications (subscripts) that each topic is referenced in this time, and whether any of them are marked as sensitive
        val cites = LinkedHashMap<String, LinkedHashSet<Int>>()
        val flagged = HashSet<String>()
        var applied = 0
        var missing = 0
        var refused = 0
        for (s in signals) {
            val cited = s.events.distinct().filter { it in events.indices }
            if (cited.isEmpty()) continue
            // When "Sensitive Inference" is off: New topics marked as sensitive will not be accepted, and existing sensitive topics will not be included in evidence (the switch is used at the moment when the results are used)
            if (!allowSensitive && s.sensitive) { missing++; continue }
            val id = when {
                s.topicId != null -> (moved[s.topicId] ?: s.topicId).takeIf { it in topics }
                // First identify the existing topics with the same name (retain them as usual), then identify the name that the user has deleted; only when starting a new one will you check whether the name has been deleted by the user.
                s.newKind != null && s.newLabel != null -> findSame(s.newKind, s.newLabel)?.id
                    ?: aliases[fingerprint(s.newLabel)]?.takeIf { it in topics }
                    ?: if (fingerprint(s.newLabel) in blocked) { refused++; continue } else create(s.newKind, s.newLabel, s.sensitive, nowMs)
                else -> null
            }
            if (id == null || (!allowSensitive && topics.getValue(id).sensitive)) { missing++; continue }
            cites.getOrPut(id) { LinkedHashSet() } += cited
            if (s.sensitive) flagged += id
            applied++
        }
        val byEvent = HashMap<Int, MutableSet<String>>()
        for ((id, cited) in cites) {
            val t = topics.getValue(id)
            val seen = cited.maxOf { events[it].postedAtMs }.coerceAtMost(nowMs)
            topics[id] = t.copy(
                evidence = addDays(t.evidence, packageName, listOf(dayOf(seen, zone))),
                lastSeenMs = maxOf(t.lastSeenMs, seen),
                opened = t.opened + cited.count { events[it].outcome == LearnOutcome.Opened },
                dismissed = t.dismissed + cited.count { events[it].outcome == LearnOutcome.Dismissed },
                sensitive = t.sensitive || id in flagged,
            )
            cited.forEach { byEvent.getOrPut(it) { HashSet() } += id }
        }
        maintain(nowMs)
        // Topics that were thrown away during organization are no longer pointed at
        return Applied(byEvent.mapValues { (_, ids) -> ids.filterTo(HashSet()) { it in topics } }, applied, missing, refused)
    }

    /**
     * The summarized notifications are then clicked/crossed out: added to the topic to which they belong. Returns true if there are changes.
     * When "Sensitive Class Inference" is turned off ([allowSensitive] is false), the sensitive topic will not move: turning it off means that nothing will be added to it.
     */
    fun addOutcome(ids: Set<String>, outcome: LearnOutcome, allowSensitive: Boolean = false): Boolean {
        var changed = false
        for (id in ids) {
            val t = topics[id] ?: continue
            if (t.sensitive && !allowSensitive) continue
            topics[id] = when (outcome) {
                LearnOutcome.Opened -> t.copy(opened = t.opened + 1)
                LearnOutcome.Dismissed -> t.copy(dismissed = t.dismissed + 1)
                LearnOutcome.None -> continue
            }
            changed = true
        }
        return changed
    }

    /** Arrangement: Keep the ones lower than [LearnTuning.FORGET_BELOW] and throw them away; if there are more than [LearnTuning.POOL_CAP], drop the ones with the lowest intensity × keep. Returns the discarded id. */
    fun maintain(nowMs: Long): Set<String> {
        val dropped = HashSet<String>()
        topics.values.filter { it.retention(nowMs) < LearnTuning.FORGET_BELOW }.forEach { dropped += it.id }
        dropped.forEach(topics::remove)
        if (topics.size > LearnTuning.POOL_CAP) {
            topics.values.sortedBy { it.score(nowMs) }.take(topics.size - LearnTuning.POOL_CAP).forEach {
                dropped += it.id
                topics.remove(it.id)
            }
        }
        return dropped
    }

    /** The user deletes one: the topic with the same name will not be remembered in the future (only the fingerprint of the name will be remembered); the same will be true for the names that have been merged into it. */
    fun delete(id: String): Boolean {
        val t = topics.remove(id) ?: return false
        // Its own name is placed at the end (when the list is full, the oldest one is discarded first)
        val names = aliases.filterValues { it == id }.keys + fingerprint(t.label)
        for (f in names) {
            // This name is no longer an alias for someone (the same goes for another topic with the same name that was merged before: the decision made later counts)
            aliases.remove(f)
            blocked.remove(f)
            blocked += f
        }
        while (blocked.size > LearnTuning.TOPIC_BLOCKED_CAP) blocked.remove(blocked.first())
        return true
    }

    /**
     * The user combined [fromId] with [intoId]: the two are actually the same thing (the model was renamed in a different way). All that is left is [intoId], which is used for names and types:
     * The evidence is combined according to "App × day" (the same App on both sides of the same day will only be counted as one), and the number of clicks and crosses is added up (the same notification will be counted once if both sides are counted).
     * If you can't tell the difference, ignore it), even if one of them is sensitive (it will only become more severe), take the earliest and latest time of occurrence.
     * The name of [fromId] is recorded as an alias (see class annotation); the name of [fromId] is changed to [intoId].
     * If the two are the same, or one of them is no longer there (as it was before on the page), do nothing and return false. Inseparable: There is no reverse operation.
     */
    fun merge(fromId: String, intoId: String): Boolean {
        if (fromId == intoId) return false
        val from = topics[fromId] ?: return false
        val into = topics[intoId] ?: return false
        topics.remove(fromId)
        val union = LinkedHashMap<String, List<Long>>()
        for (pkg in into.evidence.keys + from.evidence.keys) {
            union[pkg] = (into.evidence[pkg].orEmpty() + from.evidence[pkg].orEmpty()).toSortedSet().toList().takeLast(LearnTuning.DAYS_PER_APP)
        }
        // App There are more recent ones that have appeared
        val kept = union.entries.sortedByDescending { it.value.lastOrNull() ?: Long.MIN_VALUE }.take(LearnTuning.APPS_PER_TOPIC).map { it.key }.toSet()
        topics[intoId] = into.copy(
            firstSeenMs = minOf(into.firstSeenMs, from.firstSeenMs),
            lastSeenMs = maxOf(into.lastSeenMs, from.lastSeenMs),
            evidence = union.filterKeys { it in kept },
            opened = into.opened + from.opened,
            dismissed = into.dismissed + from.dismissed,
            sensitive = into.sensitive || from.sensitive,
        )
        // The aliases pointing to the topic that no longer exist will be removed at this time; the aliases that were previously linked to from will be changed to into
        aliases.values.removeAll { it != fromId && it !in topics }
        aliases.replaceAll { _, id -> if (id == fromId) intoId else id }
        val f = fingerprint(from.label)
        aliases.remove(f)
        aliases[f] = intoId
        blocked.remove(f)
        while (aliases.size > LearnTuning.TOPIC_MERGED_CAP) aliases.remove(aliases.keys.first())
        moved.replaceAll { _, id -> if (id == fromId) intoId else id }
        moved[fromId] = intoId
        return true
    }

    /** Re-allow deleted topics (all at once). */
    fun allowAgain(): Boolean {
        if (blocked.isEmpty()) return false
        blocked.clear()
        return true
    }

    /** Clear all: start over, do not record in "no more records" (retain the ones that have been remembered); and do not remember the names that have been forgotten. */
    fun clear() {
        topics.clear()
        aliases.clear()
        moved.clear()
    }

    /** Delete all sensitive topics (the user turned off "sensitive category inference" and selected delete). Returns the deleted id. */
    fun deleteSensitive(): Set<String> {
        val ids = topics.values.filter { it.sensitive }.map { it.id }.toSet()
        ids.forEach(topics::remove)
        return ids
    }

    /** Remove all evidence for a certain App; therefore, topics with no evidence are deleted. Return deleted topic id. */
    fun clearApp(packageName: String): Set<String> {
        val dropped = HashSet<String>()
        for (t in topics.values.toList()) {
            if (packageName !in t.evidence) continue
            val left = t.evidence - packageName
            if (left.isEmpty()) {
                topics.remove(t.id)
                dropped += t.id
            } else {
                topics[t.id] = t.copy(evidence = left)
            }
        }
        return dropped
    }

    private fun findSame(kind: TopicKind, label: String): ObservedTopic? {
        val n = normalize(label)
        return topics.values.firstOrNull { it.kind == kind && normalize(it.label) == n }
    }

    private fun create(kind: TopicKind, label: String, sensitive: Boolean, nowMs: Long): String {
        var id = newId()
        while (id in topics) id = newId()
        topics[id] = ObservedTopic(id, kind, label, firstSeenMs = nowMs, lastSeenMs = nowMs, sensitive = sensitive)
        return id
    }

    companion object {
        /** New topic's id:`k` plus 12 random hexadecimal digits. */
        fun randomId(): String = "k" + UUID.randomUUID().toString().replace("-", "").take(12)

        private val SPACES = Regex("[\\s\\p{Z}\\u200B\\uFEFF]+")

        /** Fingerprint of topic name: The name after [normalize] is counted, regardless of the type. Save it without a name: Things deleted by the user should not be left intact. */
        fun fingerprint(label: String): String = NoticeDedup.idOf("topic:" + normalize(label))

        /**
         * When "merging", other topics are listed for users to choose: those whose names resemble [of] are ranked first (the more adjacent words that are the same, the higher they are; the ones to be merged are mostly the ones with similar expressions.
         * When there are many topics, people should not read them from scratch), and the rest are kept in order of intensity × retention from high to low.
         */
        fun mergeCandidates(of: ObservedTopic, all: List<ObservedTopic>, nowMs: Long): List<ObservedTopic> {
            val pairs = pairsOf(of.label)
            return all.filter { it.id != of.id }
                .sortedWith(compareByDescending<ObservedTopic> { t -> pairsOf(t.label).count { it in pairs } }.thenByDescending { it.score(nowMs) })
        }

        private fun pairsOf(label: String): Set<String> = normalize(label).windowed(2).toSet()

        /** Compare topic names using: full half-width, compatible characters, regardless of case, and whitespace is not counted. */
        fun normalize(label: String): String =
            SPACES.replace(Normalizer.normalize(label, Normalizer.Form.NFKC).lowercase(Locale.ROOT), "")

        fun dayOf(ms: Long, zone: ZoneId): Long = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toEpochDay()

        /** Add the days of App (remove duplicates, ascending order, keep only the most recent [LearnTuning.DAYS_PER_APP] days); App will lose the ones that have not appeared for the longest time. */
        internal fun addDays(evidence: Map<String, List<Long>>, packageName: String, days: List<Long>): Map<String, List<Long>> {
            val merged = (evidence[packageName].orEmpty() + days).toSortedSet().toList().takeLast(LearnTuning.DAYS_PER_APP)
            val out = LinkedHashMap(evidence)
            out[packageName] = merged
            while (out.size > LearnTuning.APPS_PER_TOPIC) {
                val stalest = out.entries.filter { it.key != packageName }.minByOrNull { it.value.lastOrNull() ?: Long.MIN_VALUE } ?: break
                out.remove(stalest.key)
            }
            return out
        }
    }
}
