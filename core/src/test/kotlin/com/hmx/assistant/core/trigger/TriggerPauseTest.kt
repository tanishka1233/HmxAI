package com.hmx.assistant.core.trigger

import com.hmx.assistant.core.run.PauseFlag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The plan for the end of the suspension period: record as "skip due to suspension", no make-up runs will be made after resumption; only subsequent periods will be released after resumption. */
class TriggerPauseTest {
    @Test fun dueWindowWhilePausedIsSkippedAndNotReplayedAfterResume() {
        val store = MemoryTriggerStore()
        store.upsert(TriggerDefinition("daily", "t", "do", 1_000, intervalMs = 10_000))
        store.upsert(TriggerDefinition("once", "t", "do", 1_000))
        var paused = true
        val sent = mutableListOf<Pair<String, Long>>()
        val engine = TriggerEngine(store, {}, paused = PauseFlag { paused }) { t, w -> sent += t.id to w.dueAtMs }

        engine.fire(1_000)
        assertTrue(sent.isEmpty())
        val skipped = store.windows()
        assertEquals(2, skipped.size)
        assertTrue(skipped.all { it.state == TriggerWindowState.Skipped && it.reason == PauseFlag.REASON })

        paused = false
        // Ring again at the same time after recovery (alarm reset, process restart fire): The skipped time period will no longer be distributed.
        engine.fire(1_000)
        engine.fire(5_000)
        assertTrue(sent.isEmpty())
        // The time period of the one-time plan has been recorded and will not run again if it is restored.
        assertEquals(false, store.get("once")!!.enabled)

        // Run as usual in the new period after recovery
        engine.fire(11_000)
        assertEquals(listOf("daily" to 11_000L), sent)
    }

    @Test fun idleOnlyPlanIsSkippedWhilePausedInsteadOfWaitingForResume() {
        val store = MemoryTriggerStore()
        store.upsert(TriggerDefinition("idle", "t", "do", 1_000, idleOnly = true))
        var paused = true
        val sent = mutableListOf<String>()
        val engine = TriggerEngine(store, {}, isIdle = { false }, paused = PauseFlag { paused }) { t, _ -> sent += t.id }

        engine.fire(1_000)
        assertEquals(TriggerWindowState.Skipped, store.windows().single().state)
        paused = false
        engine.fire(2_000)
        assertTrue(sent.isEmpty())
    }
}
