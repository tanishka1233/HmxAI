package com.hmx.assistant.task

import com.hmx.assistant.core.run.RunId
import com.hmx.assistant.core.run.ChannelPeer
import com.hmx.assistant.core.run.RunPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class TaskRegistryTest {
    private data class Run(val conversationId: String, val goal: String) {
        val key = "$conversationId/$goal"
    }

    private var limit = ParallelLimit(2, null)
    private val registry = TaskRegistry({ limit }, { it.conversationId }, { it.key }) { c, g -> Run(c, g) }

    @Test fun secondConversationStartsWhenLimitTwo() {
        val a = registry.tryStart("a", "设置版本号")
        val b = registry.tryStart("b", "新建闹钟")
        assertTrue(a is StartResult.Started)
        assertTrue(b is StartResult.Started)
        assertEquals(listOf("a", "b"), registry.running().map { it.conversationId })
        assertEquals(Run("b", "新建闹钟"), registry.byConversation("b"))
    }

    @Test fun sameConversationQueues() {
        registry.tryStart("a", "一")
        // There is already a task in the same conversation: follow the M1 rules and leave it to the conversation to queue up. The registration office will not accept it.
        assertSame(StartResult.AlreadyRunningInConversation, registry.tryStart("a", "二"))
        assertEquals(1, registry.runs().size)
    }

    @Test fun scheduledRunsQueueBehindSameConversationEvenWithFreeParallelSlot() {
        val first = (registry.tryStart("a", "现在的任务") as StartResult.Started).run
        val scheduled = registry.tryStart("a", "到点的任务", queueInConversation = true) as StartResult.Queued
        assertEquals(listOf(first), registry.running())
        assertEquals(listOf(scheduled.run), registry.queued())
        assertEquals(listOf(scheduled.run), registry.onEnded(first))
    }

    @Test fun overLimitQueues() {
        limit = ParallelLimit(1, null)
        registry.tryStart("a", "一")
        val b = registry.tryStart("b", "二")
        val c = registry.tryStart("c", "三")
        assertEquals(1, (b as StartResult.Queued).position)
        assertEquals(2, (c as StartResult.Queued).position)
        assertEquals(listOf("a"), registry.running().map { it.conversationId })
        assertEquals(listOf("b", "c"), registry.queued().map { it.conversationId })
        assertTrue(registry.isQueued(b.run))
        // You cannot accept a second conversation in a queue.
        assertSame(StartResult.AlreadyRunningInConversation, registry.tryStart("c", "四"))
    }

    @Test fun endedRunStartsQueued() {
        limit = ParallelLimit(1, null)
        val a = (registry.tryStart("a", "一") as StartResult.Started).run
        val b = (registry.tryStart("b", "二") as StartResult.Queued).run
        registry.tryStart("c", "三")
        assertEquals(listOf(b), registry.onEnded(a))
        assertEquals(listOf("b"), registry.running().map { it.conversationId })
        assertEquals(listOf("c"), registry.queued().map { it.conversationId })
        assertNull(registry.byConversation("a"))
        // The one in the queue is cancelled: no new one is released, the queue moves forward
        val c = registry.byConversation("c")!!
        assertEquals(emptyList<Run>(), registry.onEnded(c))
        assertEquals(emptyList<Run>(), registry.queued())
    }

    // Tasks that only involve chatting do not occupy seats: there is no need to wait for the lock to be returned
    @Test fun phoneUsersIgnoreChatOnlyRuns() = runTest {
        val a = (registry.tryStart("a", "一") as StartResult.Started).run
        (registry.tryStart("b", "二") as StartResult.Started).run
        registry.seats.take(a.key) {}
        assertEquals(listOf(a), registry.phoneUsers())
        assertEquals(emptyList<Run>(), registry.phoneUsers(ignore = a))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun endingRunReleasesItsSeat() = runTest {
        val center = TaskRegistry({ limit }, { it.conversationId }, { it.key }, seatCount = { 1 }) { c, g -> Run(c, g) }
        val a = (center.tryStart("a", "一") as StartResult.Started).run
        val b = (center.tryStart("b", "二") as StartResult.Started).run
        center.seats.take(a.key) {}
        launch { center.seats.take(b.key) {} }
        runCurrent()
        assertEquals(listOf(b.key), center.seats.waiting())
        // Even if you are waiting for a seat, you can use your mobile phone.
        assertEquals(listOf(a, b), center.phoneUsers())
        center.onEnded(a)
        runCurrent()
        assertTrue(center.seats.holds(b.key))
        assertEquals(emptyList<String>(), center.seats.waiting())
    }

    // The two tasks using mobile phones are completed at the same time: each places the seat first and then decides to lock it. The one that decides later will not wait because the previous one has not finished onEnded
    @Test fun runsEndingTogetherSeeNoPhoneUsersAfterReleasingSeats() = runTest {
        val registry = TaskRegistry({ limit }, { it.conversationId }, { it.key }, seatCount = { 2 }) { c, g -> Run(c, g) }
        val a = (registry.tryStart("a", "一") as StartResult.Started).run
        val b = (registry.tryStart("b", "二") as StartResult.Started).run
        registry.seats.take(a.key) {}
        registry.seats.take(b.key) {}
        registry.seats.release(a.key)
        assertEquals(listOf(b), registry.phoneUsers(ignore = a))
        registry.seats.release(b.key)
        assertEquals(emptyList<Run>(), registry.phoneUsers(ignore = b))
        // onEnded It's harmless to play it again
        registry.onEnded(a)
        registry.onEnded(b)
        assertEquals(emptyList<String>(), registry.seats.holders())
    }

    // Two tasks need to open the same App: at the same time. The one that gets it first can open it, and the other one gets "In use for other tasks"
    @Test fun sameAppReservedByFirstRun() {
        val a = (registry.tryStart("a", "一") as StartResult.Started).run
        val b = (registry.tryStart("b", "二") as StartResult.Started).run
        assertTrue(registry.reserve("settings", a.key) { true })
        assertTrue(registry.reserve("settings", a.key) { true })
        assertFalse(registry.reserve("settings", b.key) { true })
        // The occupied task no longer uses it (App turned it off by itself): leave it for later
        assertTrue(registry.reserve("settings", b.key) { false })
        assertFalse(registry.reserve("settings", a.key) { true })
        // The mission is over, and the occupied bags will be released together.
        registry.onEnded(b)
        assertTrue(registry.reserve("settings", a.key) { true })
    }

    @Test fun centerUsesItsResourceSchedulerForMainScreenAndClipboard() {
        assertSame(registry.resources.takeoverQueue, registry.takeoverQueue)
        assertSame(registry.resources.clipboard, registry.clipLock)
    }

    @Test fun cancelIfQueuedOnlyTakesQueuedRuns() {
        limit = ParallelLimit(1, null)
        val a = (registry.tryStart("a", "一") as StartResult.Started).run
        val b = (registry.tryStart("b", "二") as StartResult.Queued).run
        assertFalse(registry.cancelIfQueued(a))
        assertTrue(registry.cancelIfQueued(b))
        assertFalse(registry.cancelIfQueued(b))
        assertEquals(emptyList<Run>(), registry.onEnded(a))
        assertEquals(RunPhase.Ended, registry.store.get(RunId(b.key))?.phase)
    }

    @Test fun centerStoresTransitionsBeforeAndAfterDelivery() {
        limit = ParallelLimit(1, null)
        val a = (registry.tryStart("a", "一") as StartResult.Started).run
        val b = (registry.tryStart("b", "二") as StartResult.Queued).run
        assertEquals(RunPhase.Preparing, registry.store.get(RunId(a.key))?.phase)
        assertEquals(RunPhase.Queued, registry.store.get(RunId(b.key))?.phase)
        registry.markRunning(a)
        assertEquals(true, registry.store.get(RunId(a.key))?.roundInProgress)
        registry.markResult(a, "好了")
        assertEquals("好了", registry.store.get(RunId(a.key))?.reply)
        registry.markDelivered(a)
        assertEquals(RunPhase.Ended, registry.store.get(RunId(a.key))?.phase)
        registry.onEnded(a)
        assertEquals(RunPhase.Preparing, registry.store.get(RunId(b.key))?.phase)
    }

    @Test fun channelMessageIsExecutedOnlyOnceAndKeepsItsReplyAddress() {
        val peer = ChannelPeer("wechat", "owner", "thread")
        val first = registry.tryStart("thread", "任务", queueInConversation = true,
            channelPeer = peer, channelMessageId = "message-1")
        val duplicate = registry.tryStart("thread", "任务", queueInConversation = true,
            channelPeer = peer, channelMessageId = "message-1")
        assertTrue(first is StartResult.Started)
        assertSame(StartResult.DuplicateChannelMessage, duplicate)
        val key = (first as StartResult.Started).run.key
        assertEquals(peer, registry.store.get(RunId(key))?.channelPeer)
        assertEquals("message-1", registry.store.get(RunId(key))?.channelMessageId)
        assertEquals(1, registry.runs().size)
    }

    @Test fun consecutiveChannelMessagesQueueInOrderWithoutMergingOrRepeatingRedeliveries() {
        val peer = ChannelPeer("wechat", "owner", "thread")
        val first = registry.tryStart("thread", "相同的话", queueInConversation = true,
            channelPeer = peer, channelMessageId = "message-1")
        val second = registry.tryStart("thread", "相同的话", queueInConversation = true,
            channelPeer = peer, channelMessageId = "message-2")
        val redelivered = registry.tryStart("thread", "相同的话", queueInConversation = true,
            channelPeer = peer, channelMessageId = "message-2")

        assertTrue(first is StartResult.Started)
        assertTrue(second is StartResult.Queued)
        assertSame(StartResult.DuplicateChannelMessage, redelivered)
        assertEquals(listOf("相同的话", "相同的话"), registry.runs().map { it.goal })
    }

    @Test fun messagesAtFinishingBoundaryAreKeptInOrder() {
        val run = (registry.tryStart("thread", "原来的") as StartResult.Started).run
        assertFalse(registry.deferOrStart("thread", "first", "id-1"))
        assertFalse(registry.deferOrStart("thread", "second", "id-2"))
        // There is also a task in the dialogue: don’t hand it over
        assertEquals(emptyList<QueuedFollowUp>(), registry.takeReady())
        registry.onEnded(run)
        // Only one item is taken from the same conversation at a time; the second item continues to be queued before the first item is finished.
        assertEquals(listOf("first"), registry.takeReady().map { it.text })
        assertEquals(listOf("second"), registry.takeReady().map { it.text })
        assertEquals(emptyList<QueuedFollowUp>(), registry.takeReady())
    }

    // The closing and leaving a message happen at the same time: either start on the spot, or leave it and hand it over at the closing, so you won’t lose both ends.
    @Test fun deferRacingWithEndNeverStrandsTheMessage() {
        repeat(200) { i ->
            val run = (registry.tryStart("t$i", "原来的") as StartResult.Started).run
            var startedNow = false
            val t = Thread { startedNow = registry.deferOrStart("t$i", "插话", "id-$i") }
            t.start()
            registry.onEnded(run)
            t.join()
            val handedOut = registry.takeReady().any { it.conversationId == "t$i" }
            assertTrue("message $i lost or duplicated", startedNow != handedOut)
        }
    }

    // If you stay, just wait for your own dialogue to be free, and not wait for other dialogue tasks.
    @Test fun deferredMessageStartsWhenItsConversationIsFree() {
        val a = (registry.tryStart("a", "一") as StartResult.Started).run
        registry.tryStart("b", "别的对话")
        assertFalse(registry.deferOrStart("a", "下一件", "id-a"))
        registry.onEnded(a)
        assertEquals(listOf("下一件"), registry.takeReady().map { it.text })
        assertTrue(registry.deferOrStart("c", "空着的对话", "id-c"))
    }

    @Test fun sameWorkspaceConversationsSerializeWhileOtherWorkspacesRunInParallel() {
        val workspaces = mapOf("p1-a" to "p:proj-1", "p1-b" to "p:proj-1", "p1-c" to "p:proj-1", "other" to "other")
        val shared = TaskRegistry<Run>(
            { ParallelLimit(2, null) },
            { it.conversationId },
            { it.key },
            workspaceOf = { workspaces[it.conversationId] ?: it.conversationId },
            resolveWorkspace = { workspaces[it] ?: it },
        ) { c, g -> Run(c, g) }

        val first = (shared.tryStart("p1-a", "步1") as StartResult.Started).run
        val second = (shared.tryStart("p1-b", "步2") as StartResult.Queued)
        val third = (shared.tryStart("p1-c", "步3") as StartResult.Queued)
        val other = (shared.tryStart("other", "独立任务") as StartResult.Started).run

        assertEquals(1, second.position)
        assertEquals(2, third.position)
        assertEquals(listOf(first, other), shared.running())

        // When other ends, p1-b/p1-c still needs to wait for p1-a to complete and cannot run into p:proj-1 concurrently.
        assertEquals(emptyList<Run>(), shared.onEnded(other))
        assertEquals(listOf(first), shared.running())

        // When p1-a ends, just press FIFO to release p1-b, p1-c to continue queuing
        assertEquals(listOf(second.run), shared.onEnded(first))
        assertEquals(listOf(second.run), shared.running())
        assertEquals(listOf(third.run), shared.queued())

        assertEquals(listOf(third.run), shared.onEnded(second.run))
        assertEquals(listOf(third.run), shared.running())
    }
}
