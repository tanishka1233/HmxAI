package com.hmx.assistant.proactive

import com.hmx.assistant.core.model.Capabilities
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.StopReason
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.proactive.LearnTuning
import com.hmx.assistant.core.proactive.NoticeHints
import com.hmx.assistant.core.proactive.NoticeInbox
import com.hmx.assistant.core.proactive.NoticeRecord
import com.hmx.assistant.core.proactive.NoticeTriage
import com.hmx.assistant.core.proactive.TargetedModel
import com.hmx.assistant.core.proactive.TopicPoolData
import com.hmx.assistant.core.proactive.TriageConsent
import com.hmx.assistant.core.proactive.TriagePlanner
import com.hmx.assistant.core.proactive.TriageTarget
import com.hmx.assistant.core.model.usage.ProactiveBudget
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** After disabling a App in "Application Access": its received records, pending judgments, reminders, and events to be summarized are all removed, and the requests currently being sent are canceled and will no longer be sent. */
@OptIn(ExperimentalCoroutinesApi::class)
class BlockedAppsTest {
    private class Fake(var reply: String) : ChatModel {
        override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8_000, reasoning = false)
        val packages = mutableListOf<String>()
        var gate: CompletableDeferred<Unit>? = null
        var cancelled = 0
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            val text = (messages.single().parts.single() as Part.Text).text
            packages += Regex("App package: (\\S+)").find(text)!!.groupValues[1]
            try {
                gate?.await()
            } catch (e: kotlinx.coroutines.CancellationException) {
                cancelled++
                throw e
            }
            return ModelReply(listOf(Part.Text(reply)), StopReason.EndTurn, null)
        }
    }

    private class MemStore : TopicPoolStore {
        var data = TopicPoolData()
        override fun load() = data
        override fun save(data: TopicPoolData) { this.data = data }
        override fun dropBroken() {}
        override fun wipe() { data = TopicPoolData() }
    }

    private val target = TriageTarget("p1", "Provider", "m1")

    private inner class Env(val scope: TestScope) {
        val allowed = setOf("com.chat", "com.other")
        val blocked = HashSet<String>()
        /** "Application access" cannot be read. */
        var known = true
        val gate get() = AppGate(known, blocked.toSet())
        val locked = MutableStateFlow(false)
        val busy = MutableStateFlow(false)
        val inbox = NoticeInbox(clock = { scope.testScheduler.currentTime }, zone = { ZoneOffset.UTC })
        val hints = NoticeHints()
        val judge = Fake("""{"items":[{"id":"n1","decision":"surface","reason":"r"},{"id":"n2","decision":"surface","reason":"r"}]}""")
        val distil = Fake("""{"signals":[]}""")
        private fun hooks(m: ChatModel) = TriageHooks(
            target = { target }, model = { TargetedModel(target, m) },
            tokensToday = { 0 }, callsToday = { 0 }, usageVersion = { MutableStateFlow(0L) }, busy = busy,
        )
        val triage = TriageRunner(
            inbox, hooks(judge), on = { true }, consent = { TriageConsent.of(target) },
            budgetLimit = { ProactiveBudget.DEFAULT_DAILY_LIMIT }, language = { "English" },
            clock = { scope.testScheduler.currentTime }, planner = TriagePlanner(zone = { ZoneOffset.UTC }),
            suspended = { !known },
        )
        val learn = LearnRunner(
            hooks(distil), on = { true }, consent = { TriageConsent.of(target) },
            budgetLimit = { ProactiveBudget.DEFAULT_DAILY_LIMIT }, language = { "English" },
            eligible = { BlockedApps.learnEligible(it, allowed, emptySet(), blocked) },
            suspended = { !known },
            sensitive = { false }, store = MemStore(),
            clock = { scope.testScheduler.currentTime }, zone = { ZoneOffset.UTC },
        )

        init {
            scope.backgroundScope.launch { triage.watch(locked) { locked.value } }
            scope.backgroundScope.launch { learn.watch(locked) { locked.value } }
            scope.runCurrent()
        }

        private var n = 0
        /** Receive a message as ProactiveRuntime.admit: into the inbox and into the summary buffer. */
        fun post(pkg: String) {
            n++
            val r = NoticeRecord("$pkg-$n", pkg, scope.testScheduler.currentTime + n, "title $n", "text $n")
            if (BlockedApps.readable(pkg, allowed, gate) && BlockedApps.admits(r, allowed, gate)) {
                inbox.add(r)
                learn.capture(r)
            }
            scope.runCurrent()
        }

        fun syncHints() = hints.sync(inbox.state.value.records, triage.state.value.marks, true)

        fun block(pkg: String) {
            blocked += pkg
            changed()
        }

        /** "Application access" cannot be read / can be read again. */
        fun access(known: Boolean) {
            this.known = known
            changed()
        }

        /** Do the same thing when ProactiveRuntime receives "Application access changed." */
        private fun changed() {
            BlockedApps.accessChanged(gate, inbox, triage, learn)
            scope.runCurrent()
        }
    }

    private fun TestScope.wait(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test fun learnEligibilityHonoursTheBlockedSet() {
        assertTrue(BlockedApps.learnEligible("com.chat", setOf("com.chat"), emptySet(), emptySet()))
        assertFalse(BlockedApps.learnEligible("com.chat", setOf("com.chat"), emptySet(), setOf("com.chat")))
        assertFalse(BlockedApps.learnEligible("com.chat", setOf("com.chat"), setOf("com.chat"), emptySet()))
        assertFalse(BlockedApps.learnEligible("com.chat", emptySet(), emptySet(), emptySet()))
        assertFalse(BlockedApps.learnEligible("com.hmx.assistant", setOf("com.hmx.assistant"), emptySet(), emptySet()))
    }

    @Test fun blockingPurgesQueuedRecordsHintsAndEvents() = runTest {
        val e = Env(this)
        // The first one is judged as worthy of reminder and is in the reminder list.
        e.post("com.chat")
        wait(TriagePlanner.WINDOW_MS)
        e.syncHints()
        assertEquals(1, e.hints.state.value.list.size)
        // Here are a few more items to be judged and summarized
        e.post("com.chat"); e.post("com.other")
        assertEquals(2, e.triage.state.value.counts.pending)
        assertEquals(3, e.learn.state.value.pending)
        e.block("com.chat")
        assertTrue(e.inbox.state.value.records.none { it.packageName == "com.chat" })
        assertEquals(1, e.triage.state.value.counts.pending)
        assertTrue(e.triage.state.value.marks.keys.none { it.startsWith("com.chat") })
        e.syncHints()
        assertTrue(e.hints.state.value.list.isEmpty())
        assertEquals(1, e.learn.state.value.pending)
        assertEquals(1, e.learn.state.value.buffered)
        // When the batch is collected and expired, only other App will be sent.
        wait(TriagePlanner.WINDOW_MS)
        wait(LearnTuning.DUE_AGE_MS)
        e.post("com.other")
        assertEquals(listOf("com.chat", "com.other"), e.judge.packages)
        assertTrue(e.distil.packages.none { it == "com.chat" })
    }

    @Test fun blockingCancelsRequestsInFlightForThatApp() = runTest {
        val e = Env(this)
        e.judge.gate = CompletableDeferred()
        e.distil.gate = CompletableDeferred()
        repeat(LearnTuning.DUE_COUNT) { e.post("com.chat") }
        assertTrue(e.learn.requestActive)
        wait(TriagePlanner.WINDOW_MS)
        assertTrue(e.triage.requestActive)
        e.block("com.chat")
        assertFalse(e.triage.requestActive)
        assertFalse(e.learn.requestActive)
        assertEquals(1, e.judge.cancelled)
        assertEquals(1, e.distil.cancelled)
        assertEquals(0, e.learn.state.value.buffered)
        assertTrue(e.inbox.state.value.records.isEmpty())
        // There is no result in releasing it, and it will not be released again.
        e.judge.gate!!.complete(Unit)
        e.distil.gate!!.complete(Unit)
        wait(24 * 3_600_000L)
        assertTrue(e.triage.state.value.marks.isEmpty())
        assertEquals(listOf("com.chat"), e.judge.packages)
        assertEquals(listOf("com.chat"), e.distil.packages)
    }

    @Test fun blockingAnotherAppLeavesTheRequestAlone() = runTest {
        val e = Env(this)
        e.judge.gate = CompletableDeferred()
        e.post("com.chat")
        wait(TriagePlanner.WINDOW_MS)
        assertTrue(e.triage.requestActive)
        e.block("com.other")
        assertTrue(e.triage.requestActive)
        e.judge.gate!!.complete(Unit)
        runCurrent()
        assertEquals(1, e.triage.state.value.marks.size)
    }

    // ---- The "Application Access" setting cannot be read: I don't know which App are not allowed to touch, the whole thing is stopped, and the saved ones are not moving ----

    @get:org.junit.Rule val tmp = org.junit.rules.TemporaryFolder()

    @Test fun unreadableAppAccessReadsNoNotifications() {
        val broken = java.io.File(tmp.root, "broken.json").apply { writeText("{broken") }
        val state = com.hmx.assistant.settings.AppAccessStore(broken).current()
        assertFalse(state.available)
        // When it cannot be read out, the "disabled" list is empty: just looking at it will treat it as if none of them are disabled.
        assertTrue(state.blocked.isEmpty())
        val unknown = AppGate.of(state)
        assertFalse(unknown.known)
        val r = NoticeRecord("k", "com.chat", 1L, "title", "text")
        assertFalse(BlockedApps.readable("com.chat", setOf("com.chat"), unknown))
        assertFalse(BlockedApps.admits(r, setOf("com.chat"), unknown))
        // None of the files are readable (none are disabled)
        val fresh = com.hmx.assistant.settings.AppAccessStore(java.io.File(tmp.root, "none.json")).current()
        val known = AppGate.of(fresh)
        assertTrue(known.known)
        assertTrue(BlockedApps.readable("com.chat", setOf("com.chat"), known))
        assertTrue(BlockedApps.admits(r, setOf("com.chat"), known))
        assertFalse(BlockedApps.readable("com.chat", setOf("com.chat"), known.copy(blocked = setOf("com.chat"))))
    }

    @Test fun unreadableAppAccessStopsRequestsAndKeepsWhatIsQueued() = runTest {
        val e = Env(this)
        // There are DUE_COUNT items in this batch: the judged replies will be judged for each one (the default fake reply will only judge the first two, and the rest will be considered as failures before sending)
        e.judge.reply = (1..LearnTuning.DUE_COUNT).joinToString(",", """{"items":[""", "]}") { """{"id":"n$it","decision":"ignore","reason":"r"}""" }
        e.judge.gate = CompletableDeferred()
        e.distil.gate = CompletableDeferred()
        repeat(LearnTuning.DUE_COUNT) { e.post("com.chat") }
        wait(TriagePlanner.WINDOW_MS)
        assertTrue(e.triage.requestActive)
        assertTrue(e.learn.requestActive)
        val records = e.inbox.state.value.records.size
        assertEquals(LearnTuning.DUE_COUNT, records)
        val buffered = e.learn.state.value.buffered

        e.access(known = false)
        // The two requests being sent have stopped; there is no shortage of items in the inbox to be summarized.
        assertFalse(e.triage.requestActive)
        assertFalse(e.learn.requestActive)
        assertEquals(1, e.judge.cancelled)
        assertEquals(1, e.distil.cancelled)
        assertEquals(TriageStatus.Suspended, e.triage.state.value.status)
        assertEquals(LearnStatus.Suspended, e.learn.state.value.status)
        assertEquals(records, e.inbox.state.value.records.size)
        assertEquals(buffered, e.learn.state.value.buffered)
        assertEquals(buffered, e.learn.state.value.pending)
        // Notifications coming during this period will not be received; they will not be sent no matter how long you wait.
        e.post("com.chat"); e.post("com.other")
        wait(24 * 3_600_000L)
        assertEquals(records, e.inbox.state.value.records.size)
        assertEquals(buffered, e.learn.state.value.buffered)
        assertEquals(1, e.judge.packages.size)
        assertEquals(1, e.distil.packages.size)

        // You can read it: continue to do it, it turns out that those re-issued
        e.judge.gate = null
        e.distil.gate = null
        e.access(known = true)
        wait(TriagePlanner.WINDOW_MS)
        // The stop is not considered a failure, and there is no other resend: summarize the resend batch; determine that one batch has the most MAX_BATCH items, and these are completed in two batches
        assertTrue(LearnTuning.DUE_COUNT in NoticeTriage.MAX_BATCH + 1..2 * NoticeTriage.MAX_BATCH)
        assertEquals(listOf("com.chat", "com.chat", "com.chat"), e.judge.packages)
        assertEquals(listOf("com.chat", "com.chat"), e.distil.packages)
        val c = e.triage.state.value.counts
        assertEquals(0, c.pending)
        assertEquals(0, c.failed)
        assertEquals(records, c.judged)
        assertEquals(0, e.learn.state.value.pending)
        assertEquals(0, e.learn.state.value.feed.getValue("com.chat").failed)
    }

    // During the period when it could not be read, the user reset it and disabled a App:. When it could be read, clear it first, and then proceed. It will not be sent out.
    @Test fun whenAppAccessComesBackTheBlockedAppIsPurgedBeforeAnythingIsSent() = runTest {
        val e = Env(this)
        // We haven’t collected enough batch yet, it’s not the time yet: everyone is queuing up
        e.post("com.chat"); e.post("com.chat"); e.post("com.other")
        e.access(known = false)
        wait(24 * 3_600_000L)
        assertTrue(e.judge.packages.isEmpty())
        assertTrue(e.distil.packages.isEmpty())
        assertEquals(3, e.inbox.state.value.records.size)
        e.blocked += "com.chat"
        e.access(known = true)
        wait(TriagePlanner.WINDOW_MS)
        wait(LearnTuning.DUE_AGE_MS)
        e.post("com.other")
        assertTrue(e.inbox.state.value.records.none { it.packageName == "com.chat" })
        assertEquals(listOf("com.other"), e.judge.packages.distinct())
        assertEquals(listOf("com.other"), e.distil.packages.distinct())
    }
}
