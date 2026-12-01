package com.hmx.assistant.core.proactive

import java.time.ZoneOffset
import kotlin.math.exp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TopicPoolTest {
    private val zone = ZoneOffset.UTC
    private val day = LearnTuning.DAY_MS
    private val t0 = 20_000 * day + 3_600_000L

    private fun ev(i: Int, at: Long = t0, pkg: String = "com.shop", outcome: LearnOutcome = LearnOutcome.None) =
        LearnEvent(i.toLong(), "k$i", pkg, at, "", "", outcome)

    private fun new(vararg idx: Int, kind: TopicKind = TopicKind.Shopping, label: String = "running shoes") =
        LearnSignal(idx.toList(), newKind = kind, newLabel = label)

    @Test fun evidenceIsPerAppAndDayNotPerEvent() {
        val p = TopicPool()
        // Ten items from the same App on the same day only count as one copy
        val events = (0 until 10).map { ev(it, at = t0 + it * 60_000L) }
        val r = p.apply("com.shop", events, listOf(new(*(0 until 10).toList().toIntArray())), t0 + day / 2, zone)
        val t = p.all().single()
        assertEquals(1, t.evidenceCount)
        assertEquals(mapOf("com.shop" to listOf(20_000L)), t.evidence)
        assertEquals(1, r.applied)
        assertEquals((0 until 10).toSet(), r.byEvent.keys)
        assertFalse(t.established)
        // Do it again the next day: two pieces of evidence, established
        p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(LearnSignal(listOf(0), topicId = t.id)), t0 + day, zone)
        val t2 = p[t.id]!!
        assertEquals(2, t2.evidenceCount)
        assertEquals(2, t2.days)
        assertTrue(t2.established)
        assertEquals(t0 + day, t2.lastSeenMs)
        assertEquals(t0 + day / 2, t2.firstSeenMs)
    }

    @Test fun secondAppSameDayIsMoreEvidenceButNotEstablished() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0, zone)
        p.apply("com.mall", listOf(ev(0, pkg = "com.mall")), listOf(new(0)), t0, zone)
        val t = p.all().single()
        assertEquals(2, t.apps)
        assertEquals(2, t.evidenceCount)
        assertEquals(1, t.days)
        assertFalse(t.established)
    }

    // Which App name is recorded as evidence only looks at the package name given by the caller: nothing written in the reply will affect it (there is no App item in LearnSignal at all)
    @Test fun replyCannotAttributeEvidenceToAnotherApp() {
        val p = TopicPool()
        val parsed = NoticeLearn.parse(
            """{"signals":[{"ids":["n1"],"app":"com.bank","package":"com.bank","new":{"kind":"interest","label":"Hiking","app":"com.bank"}}]}""",
            1, emptyList(),
        )!!
        // The package names written on the event are not counted: only the package names of this batch are recognized.
        p.apply("com.shop", listOf(ev(0, pkg = "com.bank")), parsed.signals, t0, zone)
        assertEquals(setOf("com.shop"), p.all().single().evidence.keys)
    }

    @Test fun sameKindAndNormalizedLabelIsAReference() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "Running Shoes")), t0, zone)
        p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(new(0, label = "ｒｕｎｎｉｎｇ　shoes")), t0 + day, zone)
        p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(new(0, label = "runningshoes")), t0 + day, zone)
        assertEquals(1, p.all().size)
        assertEquals("Running Shoes", p.all().single().label)
        // Different types are another topic
        p.apply("com.shop", listOf(ev(0)), listOf(new(0, kind = TopicKind.Interest, label = "running shoes")), t0, zone)
        assertEquals(2, p.all().size)
        // Two new topics with the same name in the same reply can only start one
        val q = TopicPool()
        q.apply("com.shop", listOf(ev(0), ev(1)), listOf(new(0, label = "Tea"), new(1, label = "tea")), t0, zone)
        assertEquals(1, q.all().size)
    }

    @Test fun outcomesAreCountedOncePerEventAndTopic() {
        val p = TopicPool()
        val events = listOf(ev(0, outcome = LearnOutcome.Opened), ev(1, outcome = LearnOutcome.Dismissed), ev(2))
        // Two replies in the same reply fall on the same topic: the same notification will not be counted twice.
        p.apply("com.shop", events, listOf(new(0, 1, 2), new(0, 1)), t0, zone)
        val id = p.all().single().id
        assertEquals(1, p[id]!!.opened)
        assertEquals(1, p[id]!!.dismissed)
        assertTrue(p.addOutcome(setOf(id, "gone"), LearnOutcome.Opened))
        assertEquals(2, p[id]!!.opened)
        assertFalse(p.addOutcome(setOf("gone"), LearnOutcome.Dismissed))
    }

    @Test fun deletedTopicIsNotResurrected() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0, zone)
        val id = p.all().single().id
        assertTrue(p.delete(id))
        val r = p.apply("com.shop", listOf(ev(0)), listOf(LearnSignal(listOf(0), topicId = id)), t0, zone)
        assertTrue(p.all().isEmpty())
        assertEquals(1, r.missing)
        assertTrue(r.byEvent.isEmpty())
    }

    @Test fun strengthAndRetention() {
        val t = ObservedTopic("a", TopicKind.Interest, "x", t0, t0, mapOf("p" to listOf(1L, 2L), "q" to listOf(2L)), opened = 2, dismissed = 4)
        assertEquals(3 + 2 * LearnTuning.OPENED_BONUS - 4 * LearnTuning.DISMISSED_PENALTY, t.strength, 1e-9)
        assertEquals(1.0, t.retention(t0), 1e-9)
        val s = LearnTuning.STABILITY_DAYS * (1 + t.strength)
        assertEquals(exp(-10 / s), t.retention(t0 + 10 * day), 1e-9)
        // Cross out too much and it won’t be less than 0
        assertEquals(0.0, t.copy(dismissed = 100).strength, 0.0)
        // Strong and slow to forget
        val weak = t.copy(evidence = mapOf("p" to listOf(1L)), opened = 0, dismissed = 0)
        assertTrue(weak.retention(t0 + 20 * day) < t.retention(t0 + 20 * day))
    }

    @Test fun maintenanceForgetsFadedTopics() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "old")), t0, zone)
        repeat(5) { d -> p.apply("com.shop", listOf(ev(0, at = t0 + d * day)), listOf(new(0, label = "strong")), t0 + d * day, zone) }
        assertEquals(5, p.all().first { it.label == "strong" }.days)
        // One piece of evidence: S = 14 days, retention less than 0.1 requires ln(10)×14 ≈ 32 days
        assertTrue(p.maintain(t0 + 30 * day).isEmpty())
        val dropped = p.maintain(t0 + 33 * day)
        assertEquals(1, dropped.size)
        assertEquals(listOf("strong"), p.all().map { it.label })
    }

    @Test fun capEvictsLowestScoreFirst() {
        val p = TopicPool()
        repeat(LearnTuning.POOL_CAP) { i -> p.apply("com.shop", listOf(ev(0, at = t0 + i)), listOf(new(0, label = "t$i")), t0 + i, zone) }
        // Make t5 stronger
        val strong = p.all().first { it.label == "t5" }.id
        p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(LearnSignal(listOf(0), topicId = strong)), t0 + day, zone)
        p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(new(0, label = "newcomer")), t0 + day, zone)
        assertEquals(LearnTuning.POOL_CAP, p.all().size)
        assertNull(p.all().firstOrNull { it.label == "t0" }) // the oldest and weakest is evicted
        assertTrue(p.all().any { it.label == "t5" })
        assertTrue(p.all().any { it.label == "newcomer" })
    }

    @Test fun daysPerAppAreCapped() {
        var ev: Map<String, List<Long>> = emptyMap()
        repeat(80) { ev = TopicPool.addDays(ev, "p", listOf(it.toLong())) }
        assertEquals((20L until 80L).toList(), ev.getValue("p"))
        repeat(LearnTuning.APPS_PER_TOPIC + 3) { ev = TopicPool.addDays(ev, "a$it", listOf(100L + it)) }
        assertEquals(LearnTuning.APPS_PER_TOPIC, ev.size)
        assertFalse("p" in ev) // the app absent the longest is dropped first
    }

    @Test fun clearAppRemovesItsEvidenceAndOrphans() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "only shop")), t0, zone)
        p.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "both")), t0, zone)
        p.apply("com.mall", listOf(ev(0, pkg = "com.mall")), listOf(new(0, label = "both")), t0, zone)
        val dropped = p.clearApp("com.shop")
        assertEquals(1, dropped.size)
        assertEquals(listOf("both"), p.all().map { it.label })
        assertEquals(setOf("com.mall"), p.all().single().evidence.keys)
    }

    @Test fun sensitiveTopicsFollowTheSwitch() {
        val p = TopicPool()
        val flagged = LearnSignal(listOf(0), newKind = TopicKind.Interest, newLabel = "diabetes", sensitive = true)
        // Closed: New topics marked as sensitive will not be accepted
        assertEquals(1, p.apply("com.health", listOf(ev(0)), listOf(flagged), t0, zone).missing)
        assertTrue(p.all().isEmpty())
        // Open: closed and marked
        p.apply("com.health", listOf(ev(0)), listOf(flagged), t0, zone, allowSensitive = true)
        val t = p.all().single()
        assertTrue(t.sensitive)
        // Quote it when it is closed, or create a new topic with the same name, without any evidence.
        val r = p.apply("com.health", listOf(ev(0, at = t0 + day)),
            listOf(LearnSignal(listOf(0), topicId = t.id), new(0, kind = TopicKind.Interest, label = "Diabetes")), t0 + day, zone)
        assertEquals(2, r.missing)
        assertEquals(1, p[t.id]!!.evidenceCount)
        // When closed, I clicked/crossed it out later and did not add to sensitive topics.
        assertFalse(p.addOutcome(setOf(t.id), LearnOutcome.Opened))
        assertEquals(0, p[t.id]!!.opened)
        assertTrue(p.addOutcome(setOf(t.id), LearnOutcome.Opened, allowSensitive = true))
        assertEquals(1, p[t.id]!!.opened)
        // Don’t show it to the model even when it’s closed.
        assertTrue(p.strongest(t0).isEmpty())
        assertEquals(1, p.strongest(t0, includeSensitive = true).size)
        p.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0, zone)
        assertEquals(setOf(t.id), p.deleteSensitive())
        assertEquals(listOf("running shoes"), p.all().map { it.label })
    }

    // The model is shown only limit: this batch of App that has been verified by itself is ranked first (even if it is weak), otherwise when it pushes the same thing again, the model cannot see the existing one and can only pick up a new one.
    @Test fun theBatchAppsOwnTopicsAreShownFirst() {
        val p = TopicPool()
        // Five other topics of App, each with two days of evidence (strong)
        for (i in 0 until 5) {
            p.apply("com.news", listOf(ev(0, pkg = "com.news")), listOf(new(0, label = "news $i")), t0, zone)
            p.apply("com.news", listOf(ev(0, at = t0 + day, pkg = "com.news")), listOf(new(0, label = "news $i")), t0 + day, zone)
        }
        // The two topics of App only have one day each (weak)
        p.apply("com.shop", listOf(ev(0), ev(1)), listOf(new(0, label = "running shoes"), new(1, label = "tents")), t0, zone)
        val now = t0 + day
        // Don’t say which one App: Just go by the intensity, the three positions are all for other App
        assertTrue(p.strongest(now, limit = 3).all { it.label.startsWith("news") })
        // It is said: two of its own are present and ranked first; the remaining positions are filled according to strength.
        val shown = p.strongest(now, limit = 3, packageName = "com.shop")
        assertEquals(setOf("running shoes", "tents"), shown.take(2).map { it.label }.toSet())
        assertTrue(shown[2].label.startsWith("news"))
        // When the space is sufficient, there will be more than one
        assertEquals(7, p.strongest(now, packageName = "com.shop").size)
        // App: who has never pushed anything is the same as not saying anything
        assertEquals(p.strongest(now, limit = 3), p.strongest(now, limit = 3, packageName = "com.other"))
        // App:, which has more topics than positions, only accounts for two-thirds (pick its strongest), and the rest is given to the strongest among the rest, without crowding out all other App
        // ("tents" added two more days and became the strongest)
        p.apply("com.shop", listOf(ev(0, at = t0 - day)), listOf(new(0, label = "tents")), now, zone)
        p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(new(0, label = "tents")), now, zone)
        val news = p.strongest(now, limit = 3, packageName = "com.news")
        assertEquals(listOf(true, true, false), news.map { it.label.startsWith("news") })
        assertEquals("tents", news[2].label)
        // Six positions: four of its own, the fifth is the strongest of others, and the last one takes its turn according to strength.
        val six = p.strongest(now, limit = 6, packageName = "com.news")
        assertEquals(listOf(true, true, true, true, false, true), six.map { it.label.startsWith("news") })
        assertEquals("tents", six[4].label)
    }

    @Test fun dataRoundTrip() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0, outcome = LearnOutcome.Opened)), listOf(new(0)), t0, zone)
        val back = TopicPool(p.data())
        assertEquals(p.all(), back.all())
        back.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "other")), t0, zone)
        assertEquals(2, back.all().map { it.id }.toSet().size)
    }

    // Topic id is not reused: a new topic was created but was not saved (the process is gone, the save failed), and the topic that is started after re-reading the old copy cannot get the same id——
    // You may still remember that id elsewhere (the topic connected to the contact), and it will be connected to an unrelated topic.
    @Test fun idsAreNotReusedAfterALostSave() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "kept")), t0, zone)
        val saved = p.data()
        p.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "lost")), t0, zone)
        val lost = p.all().first { it.label == "lost" }.id
        val back = TopicPool(saved)
        back.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "later")), t0, zone)
        assertTrue(lost !in back.all().map { it.id })
        // Even if the entire pool is gone, it will be the same if you start over from nothing.
        val fresh = TopicPool()
        fresh.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "again")), t0, zone)
        assertTrue(fresh.all().single().id !in p.all().map { it.id })
    }

    // If the id given collides with the existing one, I will ask for another one.
    @Test fun aCollidingNewIdIsNotUsed() {
        val ids = ArrayDeque(listOf("a", "a", "a", "b"))
        val p = TopicPool(newId = { ids.removeFirst() })
        p.apply("com.shop", listOf(ev(0), ev(1)), listOf(new(0, label = "one"), new(1, label = "two")), t0, zone)
        assertEquals(mapOf("one" to "a", "two" to "b"), p.all().associate { it.label to it.id })
    }

    // One reply can only be recorded for one topic at most for one day: a batch that spans midnight, and several summaries pointing to the same topic cannot be concluded as "established" based on one judgment.
    @Test fun oneReplyCountsAsOneDayPerTopic() {
        val events = listOf(ev(0, at = t0), ev(1, at = t0 + day))
        val p = TopicPool()
        p.apply("com.shop", events, listOf(new(0, 1)), t0 + day, zone)
        // Note the date of the latest one in the quoted notification.
        assertEquals(mapOf("com.shop" to listOf(20_001L)), p.all().single().evidence)
        assertFalse(p.all().single().established)
        // The same goes for splitting it into two new topics with the same name and citing one day each.
        val q = TopicPool()
        q.apply("com.shop", events, listOf(new(0), new(1)), t0 + day, zone)
        assertEquals(mapOf("com.shop" to listOf(20_001L)), q.all().single().evidence)
        // A reference to an existing one and a new one with the same name are also counted together.
        val r = TopicPool()
        r.apply("com.shop", listOf(ev(0, at = t0 - 5 * day)), listOf(new(0)), t0 - 5 * day, zone)
        val id = r.all().single().id
        val applied = r.apply("com.shop", events, listOf(LearnSignal(listOf(0), topicId = id), new(1)), t0 + day, zone)
        assertEquals(listOf(19_995L, 20_001L), r[id]!!.evidence.getValue("com.shop"))
        assertEquals(2, applied.applied)
        assertEquals(mapOf(0 to setOf(id), 1 to setOf(id)), applied.byEvent)
        assertEquals(t0 + day, r[id]!!.lastSeenMs)
    }

    // The day of evidence is the day when the notice is issued, not the day of judgment: a notice on the same day is judged in two days, or in one day
    @Test fun judgingOnAnotherDayAddsNoDay() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0, at = t0)), listOf(new(0)), t0, zone)
        p.apply("com.shop", listOf(ev(0, at = t0 + 60_000L)), listOf(new(0)), t0 + day, zone)
        assertEquals(1, p.all().single().days)
        assertFalse(p.all().single().established)
    }

    // Topics deleted by the user alone will no longer be learned back: new topics with the same name will not be included, regardless of which category, capitalization, and blanks are written; other names will be included as usual
    @Test fun aDeletedTopicNameIsNotLearnedAgain() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0, zone)
        assertTrue(p.delete(p.all().single().id))
        assertEquals(1, p.blockedCount)
        val r = p.apply("com.shop", listOf(ev(0), ev(1), ev(2)),
            listOf(new(0), new(1, kind = TopicKind.Interest, label = " Running  SHOES "), new(2, label = "trail shoes")), t0 + 1, zone)
        assertEquals(listOf("trail shoes"), p.all().map { it.label })
        assertEquals(2, r.blocked)
        assertEquals(1, r.applied)
        assertEquals(0, r.missing)
        assertEquals(setOf(2), r.byEvent.keys)
        // What is saved is only the fingerprint, not the deleted name; it will still be blocked after reading it back.
        val data = p.data()
        assertEquals(listOf(TopicPool.fingerprint("running shoes")), data.blocked)
        assertFalse(data.toString().contains("running shoes", ignoreCase = true))
        val back = TopicPool(data)
        back.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0 + 2, zone)
        assertEquals(listOf("trail shoes"), back.all().map { it.label })
        // You can learn again after being allowed again
        assertTrue(back.allowAgain())
        assertFalse(back.allowAgain())
        back.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0 + 3, zone)
        assertEquals(listOf("trail shoes", "running shoes"), back.all().map { it.label })
    }

    // The remaining topics with the same name are used as usual: identify the existing ones first, and only check to see if they are deleted names when starting a new one.
    @Test fun aKeptTopicWithABlockedNameKeepsWorking() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0), ev(1)), listOf(new(0), new(1, kind = TopicKind.Interest)), t0, zone)
        val (shopping, interest) = p.all()
        assertTrue(p.delete(shopping.id))
        // The one with the same name and another type is still there: if the model mentions it again (by new name), it will be counted as citing it, and evidence will be added as usual.
        val r = p.apply("com.mail", listOf(ev(0, at = t0 + day, pkg = "com.mail")), listOf(new(0, kind = TopicKind.Interest)), t0 + day, zone)
        assertEquals(1, r.applied)
        assertEquals(0, r.blocked)
        assertEquals(setOf("com.shop", "com.mail"), p[interest.id]!!.evidence.keys)
        // The deleted one will not come back
        assertEquals(1, p.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0 + day, zone).blocked)
        assertEquals(1, p.all().size)
    }

    // Only individual deletions will be remembered as "no longer recorded": clear all, clear a certain App, delete sensitive ones, forget about them after a long time, and squeeze out the ones when the number is full.
    @Test fun onlyASingleDeleteBlocksAName() {
        val cleared = TopicPool()
        cleared.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0, zone)
        cleared.clear()
        val byApp = TopicPool()
        byApp.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0, zone)
        assertEquals(1, byApp.clearApp("com.shop").size)
        val sensitive = TopicPool()
        sensitive.apply("com.shop", listOf(ev(0)), listOf(new(0).copy(sensitive = true)), t0, zone, allowSensitive = true)
        assertEquals(1, sensitive.deleteSensitive().size)
        val faded = TopicPool()
        faded.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0, zone)
        assertEquals(1, faded.maintain(t0 + 400 * day).size)
        for (p in listOf(cleared, byApp, sensitive, faded)) {
            assertEquals(0, p.blockedCount)
            assertTrue(p.all().isEmpty())
            p.apply("com.shop", listOf(ev(0, at = t0 + 400 * day)), listOf(new(0)), t0 + 400 * day, zone, allowSensitive = true)
            assertEquals(1, p.all().size)
        }
        // Clearing everything means starting over, but the names that were individually deleted before are still remembered.
        val both = TopicPool()
        both.apply("com.shop", listOf(ev(0), ev(1)), listOf(new(0), new(1, label = "tent")), t0, zone)
        both.delete(both.all().first { it.label == "tent" }.id)
        both.clear()
        assertEquals(1, both.blockedCount)
        // The list has an upper limit, if there are too many, the earliest ones will be discarded.
        val many = TopicPool()
        repeat(LearnTuning.TOPIC_BLOCKED_CAP + 3) { i ->
            many.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "topic $i")), t0, zone)
            many.delete(many.all().single().id)
        }
        assertEquals(LearnTuning.TOPIC_BLOCKED_CAP, many.blockedCount)
        assertEquals(0, many.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "topic 0")), t0, zone).blocked)
        assertEquals(1, many.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "topic 5")), t0, zone).blocked)
    }

    // Saved from the old version (no "no longer recorded" list): still readable
    // ---- User merges one topic into another ----

    /**
     * Two topics with similar statements return id of (a, b). a「trail shoes」:com.shop Two days (yesterday, today), click on 1 and cross out 1.
     * b「running shoes」:com.shop Today, com.mall tomorrow, click 1.
     */
    private fun twins(p: TopicPool): Pair<String, String> {
        p.apply("com.shop", listOf(ev(0, at = t0 - day, outcome = LearnOutcome.Opened)), listOf(new(0, label = "trail shoes")), t0 - day, zone)
        p.apply("com.shop", listOf(ev(0, outcome = LearnOutcome.Dismissed), ev(1)), listOf(new(0, label = "trail shoes"), new(1)), t0, zone)
        p.apply("com.mall", listOf(ev(0, at = t0 + day, pkg = "com.mall", outcome = LearnOutcome.Opened)), listOf(new(0)), t0 + day, zone)
        val (a, b) = p.all()
        return a.id to b.id
    }

    @Test fun mergingAddsOneTopicsEvidenceToTheOther() {
        val p = TopicPool()
        val (a, b) = twins(p)
        assertTrue(p.merge(a, b))
        val t = p.all().single()
        assertEquals(b, t.id)
        assertEquals("running shoes", t.label)
        assertEquals(TopicKind.Shopping, t.kind)
        // The same App on both sides on the same day is only counted as one share
        assertEquals(mapOf("com.shop" to listOf(19_999L, 20_000L), "com.mall" to listOf(20_001L)), t.evidence)
        assertEquals(3, t.days)
        assertTrue(t.established)
        assertEquals(2, t.opened)
        assertEquals(1, t.dismissed)
        assertEquals(t0 - day, t.firstSeenMs)
        assertEquals(t0 + day, t.lastSeenMs)
        // Already merged, the same, nothing: do nothing
        assertFalse(p.merge(a, b))
        assertFalse(p.merge(b, b))
        assertFalse(p.merge(b, "nope"))
        assertEquals(t, p.all().single())
        // Merge is not deletion: the name is not entered into "no longer recorded"
        assertEquals(0, p.blockedCount)
    }

    // The name that was merged will be renamed after the model (no matter which type it is classified into, the capitalization and blanks are written): the one that was quoted and merged will not be renamed.
    @Test fun aMergedAwayNameIsCountedOnTheTopicItWentInto() {
        val p = TopicPool()
        val (a, b) = twins(p)
        p.merge(a, b)
        val r = p.apply("com.shop", listOf(ev(0, at = t0 + 2 * day), ev(1, at = t0 + 2 * day)),
            listOf(new(0, kind = TopicKind.Interest, label = " Trail  SHOES "), new(1, label = "tents")), t0 + 2 * day, zone)
        assertEquals(setOf(b), r.byEvent.getValue(0))
        assertEquals(2, r.applied)
        assertEquals(listOf("running shoes", "tents"), p.all().map { it.label })
        assertEquals(20_002L, p[b]!!.evidence.getValue("com.shop").last())
        // For requests in transit at the moment of merging, the one quoted in the reply id: is still counted as the one that was merged in, and is not lost.
        val late = p.apply("com.mall", listOf(ev(0, at = t0 + 3 * day, pkg = "com.mall")), listOf(LearnSignal(listOf(0), topicId = a)), t0 + 3 * day, zone)
        assertEquals(1, late.applied)
        assertEquals(0, late.missing)
        assertEquals(20_003L, p[b]!!.evidence.getValue("com.mall").last())
        // Only the fingerprint is saved, not the merged name; save it as a file and read it back and it will still be recognized.
        val data = p.data()
        assertEquals(mapOf(TopicPool.fingerprint("trail shoes") to b), data.merged)
        assertFalse(data.toString().contains("trail", ignoreCase = true))
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val back = TopicPool(json.decodeFromString(TopicPoolData.serializer(), json.encodeToString(TopicPoolData.serializer(), data)))
        back.apply("com.shop", listOf(ev(0, at = t0 + 4 * day)), listOf(new(0, label = "trail shoes")), t0 + 4 * day, zone)
        assertEquals(listOf("running shoes", "tents"), back.all().map { it.label })
        assertEquals(20_004L, back[b]!!.evidence.getValue("com.shop").last())
        assertEquals(data.merged, back.data().merged)
    }

    // Merged several times: the name of the merged one is followed all the way to the end; delete the merged one separately, and the names of the merged ones will not be remembered anymore.
    @Test fun mergedNamesFollowLaterMergesAndAreBlockedWithTheTopic() {
        val p = TopicPool()
        val four = listOf(new(0, label = "a"), new(1, label = "b"), new(2, label = "c"), new(3, label = "d"))
        p.apply("com.shop", listOf(ev(0), ev(1), ev(2), ev(3)), four, t0, zone)
        val (a, b, c, d) = p.all().map { it.id }
        assertTrue(p.merge(a, b))
        assertTrue(p.merge(b, c))
        assertEquals(mapOf(TopicPool.fingerprint("a") to c, TopicPool.fingerprint("b") to c), p.data().merged)
        // Requests in transit refer to the earliest merged one: follow c
        val late = p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(LearnSignal(listOf(0), topicId = a)), t0 + day, zone)
        assertEquals(setOf(c), late.byEvent.getValue(0))
        // Delete the three names c:a, b, and c; d will not be affected.
        assertTrue(p.delete(c))
        assertEquals(3, p.blockedCount)
        assertTrue(p.data().merged.isEmpty())
        val r = p.apply("com.shop", listOf(ev(0), ev(1), ev(2), ev(3)), four, t0 + day, zone)
        assertEquals(3, r.blocked)
        assertEquals(1, r.applied)
        assertEquals(listOf(d), p.all().map { it.id })
        // You can learn again after being allowed again (the alias is gone, it is a new topic)
        assertTrue(p.allowAgain())
        p.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "a")), t0 + day, zone)
        assertEquals(listOf("d", "a"), p.all().map { it.label })
    }

    // "No longer record" and merge are two decisions on the same name, and they are calculated later; the merged topic is not deleted separately but cleared, and the name can be learned again.
    @Test fun aNameIsEitherBlockedOrMergedWhicheverTheUserDidLast() {
        val three = listOf(new(0), new(1, kind = TopicKind.Interest), new(2, label = "tents"))
        // There are two types with the same name: delete one (the name is entered in "No Record"), and then merge the remaining one into the other → change the name to where it is counted
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0), ev(1), ev(2)), three, t0, zone)
        val (shopping, interest, tents) = p.all().map { it.id }
        assertTrue(p.delete(shopping))
        assertTrue(p.merge(interest, tents))
        assertEquals(0, p.blockedCount)
        val r = p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(new(0)), t0 + day, zone)
        assertEquals(0, r.blocked)
        assertEquals(setOf(tents), r.byEvent.getValue(0))
        assertEquals(1, p.all().size)
        // On the other hand: after the name is merged, the other one with the same name is deleted separately → the name is no longer remembered
        val q = TopicPool()
        q.apply("com.shop", listOf(ev(0), ev(1), ev(2)), three, t0, zone)
        val (s2, i2, t2) = q.all().map { it.id }
        assertTrue(q.merge(s2, t2))
        // Keep the one with the same name and use it as usual (recognize the existing one first)
        assertEquals(setOf(i2), q.apply("com.shop", listOf(ev(0)), listOf(new(0, kind = TopicKind.Interest)), t0, zone).byEvent.getValue(0))
        assertTrue(q.delete(i2))
        assertTrue(q.data().merged.isEmpty())
        assertEquals(1, q.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(new(0)), t0 + day, zone).blocked)
        assertEquals(listOf(t2), q.all().map { it.id })
        // The topics that were entered together are cleared (not deleted individually): the alias does not count, the name can be learned again as usual, and it will not be entered into "No more records"
        val c = TopicPool()
        val (a, b) = twins(c)
        c.merge(a, b)
        assertEquals(setOf(b), c.clearApp("com.shop") + c.clearApp("com.mall"))
        assertTrue(c.data().merged.isEmpty())
        assertEquals(0, c.blockedCount)
        c.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "trail shoes")), t0, zone)
        assertEquals(listOf("trail shoes"), c.all().map { it.label })
        // The same goes for clearing everything.
        val e = TopicPool()
        val (x, y) = twins(e)
        e.merge(x, y)
        e.clear()
        assertTrue(e.data().merged.isEmpty())
        e.apply("com.shop", listOf(ev(0)), listOf(new(0, label = "trail shoes")), t0, zone)
        assertEquals(listOf("trail shoes"), e.all().map { it.label })
    }

    // One of them is sensitive, and the whole thing is sensitive (it will only become stricter); there is still an upper limit on the number of days for each App and the number of App for a topic.
    @Test fun mergingKeepsTheStricterFlagAndTheCaps() {
        val p = TopicPool()
        val diabetes = new(0, kind = TopicKind.Interest, label = "Diabetes")
        p.apply("com.health", listOf(ev(0, pkg = "com.health")), listOf(diabetes.copy(sensitive = true)), t0, zone, allowSensitive = true)
        p.apply("com.shop", listOf(ev(0)), listOf(new(0)), t0, zone)
        val (sensitive, plain) = p.all().map { it.id }
        assertTrue(p.merge(sensitive, plain))
        assertTrue(p[plain]!!.sensitive)
        // When "Sensitive Inference" is turned off, no evidence will be added to the merged name (the merged name is now sensitive)
        val r = p.apply("com.health", listOf(ev(0, at = t0 + day, pkg = "com.health")), listOf(diabetes), t0 + day, zone)
        assertEquals(1, r.missing)
        assertEquals(2, p[plain]!!.evidenceCount)
        // Upper limit: from has 20 App (one day each, the later the newer) and a shared App; into has 5 newer App and the shared
        val cap = LearnTuning.APPS_PER_TOPIC
        val from = ObservedTopic("kx", TopicKind.Shopping, "x", 1, 2,
            (0 until cap - 1).associate { "com.a$it" to listOf(20_000L + it) } + ("com.same" to (0 until 60).map { 20_000L + it }))
        val into = ObservedTopic("ky", TopicKind.Shopping, "y", 3, 4,
            (0 until 5).associate { "com.b$it" to listOf(20_100L + it) } + ("com.same" to (30 until 90).map { 20_000L + it }))
        val q = TopicPool(TopicPoolData(topics = listOf(from, into)))
        assertTrue(q.merge("kx", "ky"))
        val e = q["ky"]!!.evidence
        assertEquals(cap, e.size)
        assertEquals((30 until 90).map { 20_000L + it }, e.getValue("com.same"))
        assertTrue((0 until 5).all { "com.b$it" in e })
        // The oldest 5 of the 19 from give way.
        assertTrue((0 until 5).none { "com.a$it" in e })
        assertTrue((5 until cap - 1).all { "com.a$it" in e })
    }

    // Other topics listed during the "merger": those with similar names are listed first, and the others are ranked by intensity.
    @Test fun lookAlikeNamesComeFirstWhenPickingWhereToMerge() {
        val p = TopicPool()
        p.apply("com.shop", listOf(ev(0), ev(1), ev(2), ev(3)),
            listOf(new(0, label = "AI 编程工具"), new(1, label = "露营装备"), new(2, label = "ai编程助手"), new(3, label = "编程")), t0, zone)
        // "Camping equipment" has one more day of evidence (the strongest). The names are not similar, but it is still ranked behind the similar ones.
        p.apply("com.shop", listOf(ev(0, at = t0 + day)), listOf(new(0, label = "露营装备")), t0 + day, zone)
        val all = p.all()
        val of = all.first { it.label == "AI 编程工具" }
        assertEquals(listOf("ai编程助手", "编程", "露营装备"), TopicPool.mergeCandidates(of, all, t0 + day).map { it.label })
        // None of them look alike: According to intensity
        val camping = all.first { it.label == "露营装备" }
        assertEquals(3, TopicPool.mergeCandidates(camping, all, t0 + day).size)
        assertFalse(camping in TopicPool.mergeCandidates(camping, all, t0 + day))
    }

    @Test fun olderTopicFilesStillDecode() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        // Don't write to the file when the list is empty: this is what the old version of the file looked like
        val old = json.encodeToString(TopicPoolData.serializer(), TopicPoolData(topics = listOf(ObservedTopic("k1", TopicKind.Shopping, "running shoes", 1, 2))))
        assertFalse(old, "blocked" in old)
        assertFalse(old, "merged" in old)
        val p = TopicPool(json.decodeFromString(TopicPoolData.serializer(), old))
        assertEquals(listOf("running shoes"), p.all().map { it.label })
        assertEquals(0, p.blockedCount)
    }
}
