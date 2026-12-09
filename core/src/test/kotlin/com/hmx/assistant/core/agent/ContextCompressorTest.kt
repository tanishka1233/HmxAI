package com.hmx.assistant.core.agent

import com.hmx.assistant.core.model.TokenEstimate
import com.hmx.assistant.core.model.Author
import com.hmx.assistant.core.assembly.toolDispatcher
import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.testing.answerReply
import com.hmx.assistant.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.Role
import com.hmx.assistant.core.model.StopReason
import com.hmx.assistant.core.model.Usage
import com.hmx.assistant.core.screen.observation.ObsForm
import com.hmx.assistant.core.screen.observation.ReadTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.hmx.assistant.core.testing.TOOLS

class ContextCompressorTest {
    private var seq = 0
    private val pad = "x".repeat(400)
    private val head = listOf(
        Message(Role.User, listOf(Part.Text("帮我查天气")), Author.MAX),
        Message(Role.User, listOf(Part.Text(ContextBuilder.envelope(ContextKind.Memory, "记忆", "1. 喜欢摄氏度"))), Author.MAX),
    )

    private fun round(name: String, args: String = "{}", result: String = """{"ok":true,"changed":true,"pad":"$pad"}"""): List<Message> {
        val id = "c${++seq}"
        return listOf(
            Message(Role.Assistant, listOf(Part.ToolCall(id, name, args)), Author.MAX),
            Message(Role.Tool, listOf(Part.ToolResult(id, result, isError = false)), Author.MAX),
        )
    }

    private fun taps(n: Int) = (1..n).flatMap { round("phone_tap", """{"target":"按钮$it"}""") }

    @Test fun modelOverrideReachesTheCallerAndMovesTheFirstCompaction() = runTest {
        val history = head + (1..40).flatMap { round("phone_tap", result = """{"pad":"${"x".repeat(1_360)}"}""") }
        assertTrue(uncalibrated(history) in 16_001..18_000)
        suspend fun sent(trigger: Int?): List<Message> {
            val transport = FakeModel(answerReply("ok"), contextTokens = 32_000)
            val model = object : ChatModel by transport {
                override val capabilities = transport.capabilities.copy(compactionTriggerTokens = trigger)
            }
            val caller = ModelCaller(model, toolDispatcher(FakeScreen()), null, SpeedFlags.OFF, RetryPolicy.NONE, {}, { 0 })
            caller.reset("")
            caller.ask(history, emptyList(), step = 1)
            return transport.requests.single()
        }
        assertEquals(history, sent(null))
        assertTrue(uncalibrated(sent(16_000)) < uncalibrated(history))
    }

    @Test fun overflowUsesTheTargetForTheSameModelOverride() {
        // 32K window, automatic target 12K; manual 16K target 10K when triggered.
        val user = Message(Role.User, listOf(Part.Text("x".repeat(26_000))), Author.User)
        val history = listOf(user) + (1..20).flatMap {
            round("phone_tap", """{"target":"ok","note":"${"x".repeat(1_600)}"}""", "{}")
        }
        fun retrySize(trigger: Int?): Int {
            val compressor = ContextCompressor(TOOLS, triggerOverride = trigger)
            assertTrue(compressor.overflow(history, 32_000))
            return uncalibrated(compressor.current(history, 32_000))
        }
        assertTrue(retrySize(null) in 10_001..12_000)
        assertTrue(retrySize(16_000) <= 10_000)
    }
    private fun summary(ms: List<Message>) = ms.firstNotNullOfOrNull { m ->
        m.plainText().takeIf { it.startsWith(ContextCompressor.HEADER) }
    }
    private fun toolRounds(ms: List<Message>) = ms.count { m -> m.role == Role.Assistant && m.parts.any { it is Part.ToolCall } }

    @Test fun underBudgetUntouched() {
        val h = head + taps(20)
        val c = ContextCompressor(TOOLS).compress(h, contextTokens = 128_000)
        // The trigger point has not been crossed: Send as is, without cutting one line.
        assertEquals(h, c.messages)
        assertEquals(0, c.foldedSteps)
    }

    @Test fun softPruneShrinksOldLargeResultsBeforeHardCompression() {
        val history = head + (1..20).flatMap {
            round("web_read_page", result = """{"text":"${"x".repeat(4_000)}","ok":true}""")
        }
        val before = TokenEstimate.of(history)
        val compressor = ContextCompressor(TOOLS)
        val soft = compressor.compress(history, contextTokens = 48_000)
        assertTrue("fixture should be above the 60% soft threshold but below the hard trigger: $before",
            before in 12_601..21_000)
        assertTrue(soft.rewritten)
        assertEquals(0, soft.foldedSteps)
        assertEquals(20, toolRounds(soft.messages))
        assertTrue(soft.messages.sumOf { m -> m.parts.filterIsInstance<Part.ToolResult>().count { HistoryPruner.OMITTED_READ in it.content } } > 0)
        val callIds = soft.messages.flatMap { m -> m.parts.filterIsInstance<Part.ToolCall>().map { it.id } }.toSet()
        val resultIds = soft.messages.flatMap { m -> m.parts.filterIsInstance<Part.ToolResult>().map { it.callId } }.toSet()
        assertEquals(callIds, resultIds)
        assertEquals(head, soft.messages.take(head.size))
        assertTrue(TokenEstimate.of(soft.messages) < before)
    }

    /**
     * Deterministic R12 benchmark: the same 120-round fixture is fed to the Phase 0 baseline (no early pruning) and Phase 1 (60% soft
     * trigger). A hard compression event is a rewrite on the target-driven compaction path, not the early prune itself.
     */
    @Test fun earlyPruneReducesHardCompressionEventsOnTheSameFixture() {
        val steps = 120
        // Build once: rebuilding the fixture would allocate new call ids and invalidate the compressor's covered prefix.
        val all = head + (1..steps).flatMap {
            round("web_read_page", result = """{"text":"${"x".repeat(4_000)}","ok":true}""")
        }
        fun history(n: Int) = all.take(head.size + 2 * n)
        fun run(share: Double): Pair<Int, Compressed> {
            val compressor = ContextCompressor(TOOLS, softPruneShare = share)
            var events = 0
            var last = Compressed(emptyList(), 0)
            for (n in 1..steps) {
                val h = history(n)
                val sent = compressor.current(h, 48_000)
                last = compressor.compress(h, 48_000, currentTokens = TokenEstimate.of(sent))
                if (last.rewritten && !last.earlyPrune) events++
            }
            return events to last
        }
        val (baseline, _) = run(1.0)
        val (phase1, final) = run(0.6)
        println("R12 compression events: baseline=$baseline phase1=$phase1")
        assertTrue("fixture must exercise the baseline: $baseline", baseline >= 3)
        assertTrue("compression events: baseline=$baseline phase1=$phase1", phase1 * 100 <= baseline * 70)

        // No important context is lost: every call/result pair remains and the newest rounds stay complete.
        val calls = final.messages.flatMap { it.parts.filterIsInstance<Part.ToolCall>() }
        val results = final.messages.flatMap { it.parts.filterIsInstance<Part.ToolResult>() }
        assertTrue("the newest rounds should remain complete", toolRounds(final.messages) >= 12)
        assertEquals(calls.map { it.id }.toSet(), results.map { it.callId }.toSet())
        assertTrue(final.messages.take(head.size) == head)
        val recent = final.messages.takeLast(12 * 2).flatMap { it.parts.filterIsInstance<Part.ToolResult>() }
        assertTrue(recent.none { HistoryPruner.OMITTED_READ in it.content })
        assertTrue(results.any { HistoryPruner.OMITTED_READ in it.content })
    }

    @Test fun softPruneRetainsEvidenceReferencesAndToolPairing() {
        val pageResult = Part.ToolResult(
            callId = "page-1",
            content = """{"text":"${"x".repeat(4_000)}","ok":true}""",
            isError = false,
            reads = listOf(ReadTag(42, ObsForm.Page)),
        )
        val evidenceRound = listOf(
            Message(Role.Assistant, listOf(Part.ToolCall("page-1", "web_read_page", """{"url":"https://example.com"}""")), Author.MAX),
            Message(Role.Tool, listOf(pageResult), Author.MAX),
        )
        val history = head + evidenceRound + (2..20).flatMap {
            round("web_read_page", result = """{"text":"${"x".repeat(4_000)}","ok":true}""")
        }
        val compressed = ContextCompressor(TOOLS).compress(history, contextTokens = 48_000)
        val callIds = compressed.messages.flatMap { it.parts.filterIsInstance<Part.ToolCall>().map { call -> call.id } }.toSet()
        val results = compressed.messages.flatMap { it.parts.filterIsInstance<Part.ToolResult>() }
        assertTrue(callIds.contains("page-1"))
        assertTrue(results.any { it.callId == "page-1" && "\"obsIds\":[42]" in it.content })
        assertEquals(callIds, results.map { it.callId }.toSet())
    }

    /** Round number trigger: The size is far from the trigger point (1M window), but 40 rounds > keepRecent(12)+foldEvery(16)=28, still folding to the latest 12 rounds. */
    @Test fun foldsByRoundCountEvenWhenSizeIsSmall() {
        val h = head + taps(40)
        val c = ContextCompressor(TOOLS, foldEvery = 16).compress(h, contextTokens = 1_000_000)
        assertTrue(c.rewritten)
        assertEquals(28, c.foldedSteps)
        assertEquals(12, toolRounds(c.messages))
        assertTrue(summary(c.messages)!!.contains("Step 28 phone_tap(按钮28) → applied"))
    }

    /** The number of rounds is also triggered in a zigzag manner: only additions are made between two folds, not pressing at every step; the number of folds is much less than the number of steps. */
    @Test fun roundCountFoldsInBatchesNotEveryStep() {
        val all = head + taps(120)
        fun h(n: Int) = all.take(head.size + 2 * n)
        val c = ContextCompressor(TOOLS, foldEvery = 16)
        val outs = (1..120).map { c.compress(h(it), contextTokens = 1_000_000) }
        val rewrites = outs.zipWithNext().withIndex().filter { (_, p) -> p.first.messages != p.second.messages.take(p.first.messages.size) }.map { it.index + 2 }
        val folds = outs.zipWithNext().withIndex().filter { (_, p) -> p.first.foldedSteps != p.second.foldedSteps }.map { it.index + 2 }
        assertEquals(folds, rewrites)
        assertTrue("$rewrites", rewrites.isNotEmpty() && rewrites.size <= 10)
        rewrites.zipWithNext().forEach { (a, b) -> assertTrue("$rewrites", b - a > 1) }
    }

    /** By default, it is not triggered by the number of rounds (only by size), and 40 rounds are sent as is in the 1M window. */
    @Test fun withoutFoldEveryRoundCountDoesNotTrigger() {
        val h = head + taps(40)
        val c = ContextCompressor(TOOLS).compress(h, contextTokens = 1_000_000)
        assertEquals(h, c.messages)
        assertEquals(0, c.foldedSteps)
    }

    /** The trigger point is just below the entire request window: one press will bring you back below the target, using the lightest level (retaining the last 12 round trips). */
    private fun justOver(h: List<Message>) = windowFor(uncalibrated(h)) - 1

    @Test fun foldsOldestKeepsRecent12() {
        val h = head + taps(40)
        val c = ContextCompressor(TOOLS).compress(h, contextTokens = justOver(h))
        assertEquals(28, c.foldedSteps)
        assertEquals(12, toolRounds(c.messages))
        // The original words of the mission and the success criteria appear first, followed by the summary, and then the original text of the last 12 round trips.
        assertEquals(head, c.messages.take(2))
        assertTrue(summary(c.messages) == c.messages[2].plainText())
        assertEquals(ContextKind.Notice, ContextBuilder.kindOf(c.messages[2]))
        assertEquals(h.takeLast(24), c.messages.drop(3))
        val s = summary(c.messages)!!
        assertTrue(s, "Step 1 phone_tap(按钮1) → applied" in s && "Step 28 phone_tap(按钮28) → applied" in s && "Step 29" !in s)
    }

    @Test fun keepsTheAskUserRoundEvenWhenATaskProgressCallComesFirst() {
        // #714 lets a round carry a task_progress call ahead of the one action that
        // actually runs. The compressor must judge the round by that action, not
        // by the progress report, or the user's answer is folded away.
        val ask = listOf(
            Message(Role.Assistant, listOf(
                Part.ToolCall("p1", "task_progress", """{"updates":[]}"""),
                Part.ToolCall("a1", "ask_user", """{"question":"Continue?"}"""),
            ), Author.MAX),
            Message(Role.Tool, listOf(
                Part.ToolResult("p1", """{"ok":true}""", isError = false),
                Part.ToolResult("a1", """{"answer":"yes"}""", isError = false),
            ), Author.MAX),
        )
        val h = head + taps(30) + ask + taps(20)
        val c = ContextCompressor(TOOLS).compress(h, contextTokens = justOver(h))
        assertTrue(
            "the ask_user round was folded",
            c.messages.any { m -> m.parts.any { it is Part.ToolCall && it.name == "ask_user" } },
        )
        assertTrue(
            "the user's answer was folded",
            c.messages.any { m -> m.parts.any { it is Part.ToolResult && it.callId == "a1" } },
        )
    }

    @Test fun appendOnlyBetweenCompactions() {
        val all = head + taps(120)
        fun h(n: Int) = all.take(head.size + 2 * n)
        val c = ContextCompressor(TOOLS)
        val ctx = 8000
        val outs = (1..120).map { c.compress(h(it), contextTokens = ctx) }
        val rewrites = outs.zipWithNext().withIndex().filter { (_, p) -> p.first.messages != p.second.messages.take(p.first.messages.size) }.map { it.index + 2 }
        val folds = outs.zipWithNext().withIndex().filter { (_, p) -> p.first.foldedSteps != p.second.foldedSteps }.map { it.index + 2 }
        // Each rewrite is a compression (the number of folds changes), and only appends are made between two compressions; the number of compressions is much less than the number of steps.
        assertEquals(folds, rewrites)
        assertTrue("$rewrites", rewrites.isNotEmpty() && rewrites.size <= 10)
        rewrites.zipWithNext().forEach { (a, b) -> assertTrue("$rewrites", b - a > 1) }
        // The entire request issued is always within the available window (minus the output reservation)
        outs.forEach { assertTrue(uncalibrated(it.messages) <= ContextLimits.of(ctx).usable) }
    }

    @Test fun oversizedNewestResultIsShrunkToFitTheWindow() {
        val huge = round("run_command", """{"command":"cat big.log"}""",
            """{"ok":true,"exitCode":0,"output":"${"日志".repeat(40_000)}"}""")
        val h = head + taps(3) + huge
        val ctx = 16_000
        val c = ContextCompressor(TOOLS).compress(h, contextTokens = ctx, fixedOverhead = 1000)
        assertTrue("${uncalibrated(c.messages, 1000)}", uncalibrated(c.messages, 1000) <= ContextLimits.of(ctx).usable)
        val last = c.messages.last().parts.filterIsInstance<Part.ToolResult>().single()
        assertTrue(last.content, HistoryPruner.OMITTED_READ in last.content && "\"exitCode\":0" in last.content)
        val calls = c.messages.flatMap { m -> m.parts.filterIsInstance<Part.ToolCall>().map { it.id } }
        val results = c.messages.flatMap { m -> m.parts.filterIsInstance<Part.ToolResult>().map { it.callId } }
        assertEquals(calls, results)
    }

    @Test fun downwardCalibrationCannotLetOneHugeScreenBypassCompaction() = runTest {
        val first = ModelReply(
            listOf(Part.ToolCall("open_settings", "phone_launch_app", """{"package":"com.android.settings"}""")),
            StopReason.ToolUse, Usage(inputTokens = 972, outputTokens = 20),
        )
        val transport = FakeModel(first, answerReply("done"), contextTokens = 32_768)
        val caller = ModelCaller(transport, toolDispatcher(FakeScreen()), null, SpeedFlags.OFF, RetryPolicy.NONE, {}, { 0 })
        caller.reset("")
        // The number of characters is not token: the original text of this opening is about 8K characters; if the fake server reports 972 and enters token, the old logic will push the incremental estimate to the lower limit of 0.5.
        val opening = listOf(Message(Role.User, listOf(Part.Text("x".repeat(8_000))), Author.User))
        caller.ask(opening, emptyList(), step = 1)
        val reply = Message(Role.Assistant, first.parts, Author.MAX)
        caller.noteReply(reply, transport, first.usage)

        val elements = (1..400).joinToString(",") { i ->
            """{"ref":"@e$i","role":"TextView","name":"Setting item $i","center":{"x":500,"y":100},"bounds":[0,0,1080,120],"resourceId":"android:id/title"}"""
        }
        val nodes = (1..400).joinToString(",") { i ->
            """{"role":"TextView","ref":"@e$i","text":"Setting item $i","resourceId":"android:id/title","bounds":[0,0,1080,120]}"""
        }
        val screen = """{"ok":true,"snapshotId":"settings","elements":[$elements],"tree":[{"id":1,"type":"application","nodes":[$nodes]}]}"""
        assertTrue("test fixture chars=${screen.length}", screen.length > 90_000)
        assertTrue(
            "test fixture must reproduce the old trigger bypass",
            972 + 20 + UsageMeter.estimate(TokenEstimate.of(screen), 0.5) < ContextLimits.of(32_768).trigger,
        )
        val history = opening + reply + Message(Role.Tool, listOf(Part.ToolResult("open_settings", screen, false)), Author.MAX)
        caller.ask(history, emptyList(), step = 2)

        val sent = transport.requests[1]
        val result = sent.flatMap { it.parts }.filterIsInstance<Part.ToolResult>().single()
        assertTrue("a single new screen must be capped before sending", HistoryPruner.OMITTED_READ in result.content)
        assertTrue("raw JSON must not be resent at ${screen.length} chars", "android:id/title" !in result.content)
        assertTrue(uncalibrated(sent) <= ContextLimits.of(32_768).usable)
    }

    @Test fun overheadHeavySmallWindowNeverExceedsTheWindow() {
        val all = head + taps(40)
        val ctx = 4000
        val overhead = 1800
        val c = ContextCompressor(TOOLS)
        // The fixed overhead almost occupies the trigger point: there is a hysteresis after each compression, and it will not be compressed at every step; the entire request sent can always be accommodated
        var rewrites = 0
        for (n in 1..40) {
            val out = c.compress(all.take(head.size + 2 * n), contextTokens = ctx, fixedOverhead = overhead)
            if (out.rewritten) rewrites++
            assertTrue("$n: ${uncalibrated(out.messages, overhead)}", uncalibrated(out.messages, overhead) <= ctx)
        }
        assertTrue("$rewrites", rewrites in 1..20)
    }

    @Test fun foldedObservationsKeepScreenshotId() {
        val obs = round("phone_observe", "{}", """{"ok":true,"snapshotId":"s1","screenshotId":7,"elements":[],"pad":"$pad"}""")
        val dump = round("phone_list_elements", "{}", """{"ok":true,"snapshotId":"s2","screenshotId":8,"pad":"$pad"}""")
        val h = head + obs + dump + taps(20)
        val s = summary(ContextCompressor(TOOLS).compress(h, contextTokens = 1000).messages)!!
        assertTrue(s, "Step 1 phone_observe #7 → applied" in s && "Step 2 phone_list_elements #8 → applied" in s)
    }

    @Test fun pinnedMessagesKept() {
        val knowledge = Message(Role.User, listOf(Part.Text(ContextBuilder.envelope(ContextKind.AppKnowledge, "天气 App", "…"))), Author.MAX)
        val inputRound = round("ask_user", """{"prompt":"哪个城市?"}""", """{"ok":true}""") +
            Message(Role.User, listOf(Part.Text("北京")), Author.MAX)
        // The answers to the follow-up questions may also be directly used as tool results.
        val inputAsResult = round("ask_user", """{"prompt":"哪天?"}""", """{"ok":true,"answer":"明天"}""")
        val confirmRound = round("request_confirmation", """{"action":"send"}""", """{"ok":true,"approved":true}""")
        val takeoverRound = round("hand_to_user", """{"reason":"login","message":"请登录"}""", """{"outcome":"complete","ok":true}""")
        val h = head + taps(2) + knowledge + inputRound + taps(2) + takeoverRound + inputAsResult + confirmRound + taps(20)
        val c = ContextCompressor(TOOLS).compress(h, contextTokens = 1000)
        for (m in head + knowledge + inputRound + takeoverRound + inputAsResult + confirmRound) assertTrue("$m", m in c.messages)
        assertTrue(c.foldedSteps > 0)
        val summaries = c.messages.mapNotNull { m -> m.plainText().takeIf { it.startsWith(ContextCompressor.HEADER) } }
        assertTrue(summaries.flatMap { it.lines() }.none { "request_" in it || "hand_to_user" in it })
        // The order of preservation remains unchanged
        val kept = c.messages.filter { it in h }
        assertEquals(h.filter { it in kept }, kept)
    }

    @Test fun domainKnowledgeAfterWebRoundStaysPinned() {
        val nav = round("web_navigate", """{"url":"https://shop.example.com/"}""",
            """{"ok":true,"surface":"web","tabId":"t1","url":"https://shop.example.com/","pad":"$pad"}""")
        val siteKnowledge = Message(Role.User, listOf(Part.Text(ContextBuilder.envelope(ContextKind.SiteKnowledge, "好店", "网页做法…"))), Author.MAX)
        val h = head + taps(2) + nav + siteKnowledge + taps(20)
        val c = ContextCompressor(TOOLS).compress(h, contextTokens = 1000)
        assertTrue(c.foldedSteps > 0)
        assertTrue(siteKnowledge in c.messages)
        assertTrue("所在的往返被折叠了", nav.first() !in c.messages)
    }

    @Test fun pairingIntactAfterFold() {
        val skipped = Part.ToolCall("p2", "phone_tap", "{}")
        val parallel = listOf(
            Message(Role.Assistant, listOf(Part.ToolCall("p1", "phone_observe", "{}"), skipped), Author.MAX),
            Message(Role.Tool, listOf(Part.ToolResult("p1", """{"ok":true,"elements":[]}""", false),
                Part.ToolResult("p2", """{"ok":false,"error":"parallel_tool_call_skipped"}""", true)), Author.MAX),
            Message(Role.User, listOf(Part.Text("Current phone screenshot"), Part.Image("aaa")), Author.MAX),
        )
        val h = head + taps(3) + parallel + taps(3) + parallel.map { m ->
            Message(m.role, m.parts.map { p -> when (p) {
                is Part.ToolCall -> p.copy(id = p.id + "b"); is Part.ToolResult -> p.copy(callId = p.callId + "b"); else -> p } }, Author.MAX)
        } + taps(12)
        for (aggressive in listOf(false, true)) {
            val out = ContextCompressor(TOOLS).compress(h, contextTokens = 1000, aggressive = aggressive).messages
            val calls = out.flatMap { m -> m.parts.filterIsInstance<Part.ToolCall>().map { it.id } }
            val results = out.flatMap { m -> m.parts.filterIsInstance<Part.ToolResult>().map { it.callId } }
            assertEquals(calls.sorted(), results.sorted())
            out.forEachIndexed { i, m ->
                m.parts.filterIsInstance<Part.ToolResult>().forEach { r ->
                    val prev = out.subList(0, i).last { it.role == Role.Assistant }
                    assertTrue(prev.parts.any { it is Part.ToolCall && it.id == r.callId })
                }
            }
        }
    }

    @Test fun aggressiveKeeps6() {
        val h = head + taps(20)
        // The model has been said to be too long: no matter how much the estimate is, it will be suppressed
        val c = ContextCompressor(TOOLS).compress(h, contextTokens = 1_000_000, aggressive = true)
        // Discount 14 times, keep the most recent 6 times
        assertEquals(14, c.foldedSteps)
        assertEquals(6, toolRounds(c.messages))
        assertEquals(h.takeLast(12), c.messages.takeLast(12))
    }

    @Test fun summaryLineFormat() {
        val h = head +
            round("phone_tap", """{"ref":"@e3","snapshotId":"s1","target":"设置"}""", """{"ok":true,"changed":true}""") +
            round("phone_scroll", """{"direction":"down"}""", """{"ok":true,"changed":false}""") +
            round("phone_launch_app", """{"package":"com.x"}""", """{"ok":false,"error":"app_not_found","message":"…"}""") +
            round("phone_back") +
            round("phone_type_text", """{"text":"${"天气".repeat(30)}"}""", """{"ok":true}""") +
            listOf(Message(Role.Assistant, listOf(Part.Text("我想想")), Author.MAX), Message(Role.User, listOf(Part.Text("nudge")), Author.MAX)) +
            round("phone_observe", "{}", """{"ok":true,"elements":[]}""") +
            taps(12)
        val s = ContextCompressor(TOOLS).compress(h, contextTokens = 100).let { summary(it.messages)!! }
        assertEquals(
            listOf(
                ContextCompressor.HEADER,
                ContextCompressor.SUMMARY_REMINDER,
                "Step 1 phone_tap(设置) → applied",
                "Step 2 phone_scroll(down) → no change",
                "Step 3 phone_launch_app(com.x) → app_not_found",
                "Step 4 phone_back → applied",
                "Step 5 phone_type_text(${"天气".repeat(10)}…) → applied",
                "Step 7 phone_observe → applied",
            ),
            s.lines().take(8),
        )
    }

    @Test fun oneSummaryPerContiguousRun() {
        val takeover = round("hand_to_user", """{"reason":"login"}""", """{"outcome":"complete","ok":true}""")
        val h = head + taps(3) + takeover + taps(2) + taps(12)
        // Model report is too long: keep the last 6 round trips
        val out = ContextCompressor(TOOLS).compress(h, contextTokens = 1_000_000, aggressive = true).messages
        val texts = out.map { it.plainText() }
        // First 2 items, first paragraph summary, retained takeover round-trips, second paragraph summary, last 6 round-trips
        assertTrue(texts[2]!!.startsWith(ContextCompressor.HEADER) && "Step 3" in texts[2]!! && "Step 5" !in texts[2]!!)
        assertEquals(takeover, out.subList(3, 5))
        assertTrue(texts[5]!!.startsWith(ContextCompressor.HEADER))
        assertEquals(listOf(ContextCompressor.HEADER, ContextCompressor.SUMMARY_REMINDER) + listOf("Step 5 phone_tap(按钮1) → applied", "Step 6 phone_tap(按钮2) → applied") +
            (7..12).map { "Step $it phone_tap(按钮${it - 6}) → applied" },
            texts[5]!!.lines())
        assertEquals(2 + 1 + 2 + 1 + 12, out.size)
    }

    @Test fun resultOutcomes() {
        fun one(result: Part.ToolResult?): String {
            val id = "r${++seq}"
            val r = listOf(Message(Role.Assistant, listOf(Part.ToolCall(id, "phone_tap", "{}")), Author.MAX)) +
                listOfNotNull(result?.let { Message(Role.Tool, listOf(it.copy(callId = id)), Author.MAX) })
            val h = head + r + taps(12)
            return summary(ContextCompressor(TOOLS).compress(h, contextTokens = 100).messages)!!.lines()[2].substringAfter(" → ")
        }
        assertEquals("no result", one(null))
        assertEquals("failed", one(Part.ToolResult("", """{"message":"boom"}""", isError = true)))
        assertEquals("ref_expired", one(Part.ToolResult("", """{"error":"ref_expired"}""", isError = true)))
        assertEquals("timeout", one(Part.ToolResult("", "timeout", isError = true)))
        assertEquals("failed", one(Part.ToolResult("", "出了点问题", isError = true)))
        assertEquals("applied", one(Part.ToolResult("", "done", isError = false)))
    }

    @Test fun fixedOverheadCountsAgainstBudget() {
        val h = head + taps(20)
        val context = windowFor(uncalibrated(h))
        assertEquals(0, ContextCompressor(TOOLS).compress(h, context).foldedSteps)
        assertTrue(ContextCompressor(TOOLS).compress(h, context, fixedOverhead = 100).foldedSteps > 0)
    }

    @Test fun keepsLatestFullReadAndDiffChain() {
        val full = round("phone_observe", "{}", """{"ok":true,"snapshotId":"s1","elements":[{"ref":"@e1"}],"pad":"$pad"}""")
        val diffs = (2..3).flatMap { round("phone_back", "{}", """{"ok":true,"screen":{"snapshotId":"s$it","full":false,"added":[]},"pad":"$pad"}""") }
        val h = head + taps(3) + full + diffs + taps(20)
        val out = ContextCompressor(TOOLS,diffScreens = true).compress(h, contextTokens = 1000).messages
        val kept = out.flatMap { it.parts }.filterIsInstance<Part.ToolResult>().map { it.content }
        assertTrue(kept.any { "\"s1\"" in it })
        // The previous ordinary round trip will be folded as usual.
        assertTrue(summary(out)!!.contains("tap(按钮1)"))
        // Not retained when compressed hard
        val hard = ContextCompressor(TOOLS,diffScreens = true).compress(h, contextTokens = 1000, aggressive = true).messages
        assertTrue(hard.flatMap { it.parts }.filterIsInstance<Part.ToolResult>().none { "\"s1\"" in it.content })
    }

    // #263: When only folding to the 12th round, the screen left in the round trip can be read by yourself (the first part is the full amount s9), and the full amount s1 before the border is folded as usual;
    // When s9 is the difference after s3, s1 is still retained (follow the original method; s3 has been replaced by a placeholder, s1 is not enough to understand s9)
    @Test fun dropsEarlierFullReadWhenKeptScreensAreSelfContained() {
        val (folded, kept) = compressWithLatest("""{"snapshotId":"s9","full":true,"elements":[{"ref":"@e1"}]}""")
        assertTrue(kept.any { "\"s9\"" in it } && kept.none { "\"s1\"" in it })
        val (foldedWithBase, keptWithBase) = compressWithLatest("""{"snapshotId":"s9","base":"s3","full":false,"added":[]}""")
        assertTrue(keptWithBase.any { "\"s9\"" in it } && keptWithBase.any { "\"s1\"" in it })
        // Stopped at 12 rounds both times: first 30 clicks, two diffs, and (first) s1 fold off
        assertEquals(listOf(38, 37), listOf(folded, foldedWithBase))
    }

    @Test fun keepsTableObservationAsBaseForLaterDiff() {
        val (_, kept) = compressWithLatest("""{"snapshotId":"s9","base":"s1","full":false,"added":[]}""",
            rows = """"elementTables":[{"columns":["ref"],"rows":[["@e1"]]}]""")
        assertTrue(kept.any { "elementTables" in it && "\"s1\"" in it })
    }

    // The mobile phone and the web page each have their own difference chain: the remaining round trip contains the full amount of the web page first, and the difference between the mobile phone and the mobile phone is still connected to the full amount of the mobile phone in front of the boundary, which cannot be folded.
    @Test fun keepsPhoneBaseWhenKeptRoundsStartWithAWebFullScreen() {
        val web = round("web_interact", "{}", """{"ok":true,"screen":{"snapshotId":"w1","full":true,"elements":[{"ref":"@w1"}]},"pad":"$pad"}""")
        val (folded, kept) = compressWithLatest("""{"snapshotId":"p2","base":"s3","full":false,"added":[]}""", before = web)
        assertTrue(kept.any { "\"w1\"" in it } && kept.any { "\"s1\"" in it })
        assertEquals(37, folded)
    }

    /** Before boundary: 30 clicks, full s1, two differences, 5 clicks; 12 left: [before], one return with [screen], remaining clicks. Go back and fold a few steps and leave the tool as a result. */
    private fun compressWithLatest(screen: String, before: List<Message> = emptyList(), rows: String = """"elements":[{"ref":"@e1"}]"""): Pair<Int, List<String>> {
        val full = round("phone_observe", "{}", """{"ok":true,"snapshotId":"s1",$rows,"pad":"$pad"}""")
        val diffs = (2..3).flatMap { round("phone_back", "{}", """{"ok":true,"screen":{"snapshotId":"s$it","base":"s${it - 1}","full":false,"added":[]},"pad":"$pad"}""") }
        val latest = round("phone_back", "{}", """{"ok":true,"screen":$screen,"pad":"$pad"}""")
        val h = head + taps(30) + full + diffs + taps(5) + before + latest + taps(11 - before.size / 2)
        val c = ContextCompressor(TOOLS, diffScreens = true).compress(h, contextTokens = 10_000)
        return c.foldedSteps to c.messages.flatMap { it.parts }.filterIsInstance<Part.ToolResult>().map { it.content }
    }
}
