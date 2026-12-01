package com.hmx.assistant.task

import com.hmx.assistant.core.run.ChannelPeer
import com.hmx.assistant.core.run.MemoryRunStore
import com.hmx.assistant.core.run.RunId
import com.hmx.assistant.core.run.RunPhase
import com.hmx.assistant.core.run.RunStore
import com.hmx.assistant.core.run.StoredRun
import com.hmx.assistant.core.screen.uistate.AppWait

sealed interface StartResult<out R> {
    data class Started<R>(val run: R) : StartResult<R>
    /** The upper limit of the total number of tasks has been exceeded, and you will be ranked [position] in the queue. */
    data class Queued<R>(val run: R, val position: Int) : StartResult<R>
    /** Registered channel messages will not be executed again, including messages re-delivered by the server after the process is restarted. */
    data object DuplicateChannelMessage : StartResult<Nothing>
    /** This queue item has already been registered to run; whether the run is subsequently interrupted, canceled, or ended, it cannot be executed again. */
    data object DuplicateFollowUp : StartResult<Nothing>
    /** This conversation already has a task (running or queued): According to the M1 rule, it will not be accepted and the conversation will be queued by itself. */
    data object AlreadyRunningInConversation : StartResult<Nothing>
}

/**
 * Running tasks by conversation index, maximum total number of tasks, phone seats ([seats]) and global locks across tasks.
 * [limit] is just the upper limit of the total number (for wide constants, see [TaskCapacity]). The number of tasks that can be operated simultaneously on the phone is limited by the seat, and chatting is not affected by it.
 * [create] Create a task object during registration; R is [TaskRun] in the product, and is replaced with a normal object in the test.
 */
class TaskCenter<R : Any>(
    private val limit: () -> ParallelLimit,
    private val conversationOf: (R) -> String,
    /** The unique number of the task (the notification button carries it); the numbers of the two tasks before and after the same conversation are different. */
    private val keyOf: (R) -> String,
    val store: RunStore = MemoryRunStore(),
    val resources: ResourceScheduler = ResourceScheduler(),
    /** Same as the persistent queue of the next task in the conversation; in the test, it was replaced by memory implementation. */
    val followUps: FollowUpQueue = FollowUpQueue(),
    /** The key used for serialization of the same workspace; by default, they are isolated by conversation. After being passed to the workspace parser, the conversations of the same project will be queued for serialization. */
    private val workspaceOf: (R) -> String = conversationOf,
    private val resolveWorkspace: (String) -> String = { it },
    /** The number of seats on the mobile phone is read every time; it is called in the lock of [PhoneSeats], it must be cheap and does not take other locks. */
    seatCount: () -> Int = { 1 },
    private val create: (conversationId: String, goal: String) -> R,
) {
    private val running = mutableListOf<R>()
    private val queued = mutableListOf<R>()
    /** The quota for operating mobile phones at the same time is occupied according to the task number ([keyOf]); it will be released in [onEnded] at the end of the task. */
    val seats = PhoneSeats(seatCount)
    /** The caller during migration continues to take resources from here, and the actual ownership belongs to [resources]. */
    val clipLock get() = resources.clipboard
    val takeoverQueue get() = resources.takeoverQueue

    @Synchronized
    fun tryStart(conversationId: String, goal: String, queueInConversation: Boolean = false,
        channelPeer: ChannelPeer? = null, channelMessageId: String? = null,
        followUp: QueuedFollowUp? = null): StartResult<R> {
        if (channelMessageId != null && store.all().any {
            it.channelMessageId == channelMessageId && it.channelPeer == channelPeer
        }) return StartResult.DuplicateChannelMessage
        if (followUp != null && store.all().any { it.followUpId == followUp.id }) {
            followUps.remove(followUp.id)
            return StartResult.DuplicateFollowUp
        }
        val workspace = resolveWorkspace(conversationId)
        val sameConversation = byConversation(conversationId) != null
        if (sameConversation && !queueInConversation) {
            // Point sending and task ending collide: put back into the queue in the same lock, so the caller knows that the next item is still queued
            followUp?.let { followUps.add(it) }
            return StartResult.AlreadyRunningInConversation
        }
        val sameWorkspaceActive = runs().any { workspaceOf(it) == workspace }
        val run = create(conversationId, goal)
        val record = StoredRun(RunId(keyOf(run)), conversationId, goal, RunPhase.Preparing,
            channelPeer = channelPeer, channelMessageId = channelMessageId, followUpId = followUp?.id)
        return if (!sameConversation && !sameWorkspaceActive && running.size < limit().max) {
            store.save(record)
            running += run
            StartResult.Started(run)
        } else {
            // The capacity queue also retains persistent queue entries, which are removed only when markRunning is actually reached; process death will not leave an unrecoverable gap.
            store.save(record.copy(phase = RunPhase.Queued))
            queued += run
            StartResult.Queued(run, queued.size)
        }
    }

    @Synchronized fun runs(): List<R> = running + queued
    @Synchronized fun running(): List<R> = running.toList()
    @Synchronized fun queued(): List<R> = queued.toList()
    @Synchronized fun isQueued(run: R): Boolean = queued.any { it === run }
    @Synchronized fun byConversation(id: String): R? = runs().firstOrNull { conversationOf(it) == id }
    @Synchronized fun byKey(key: String): R? = runs().firstOrNull { keyOf(it) == key }

    /**
     * Tasks of occupying or waiting for the mobile phone seat (excluding [ignore]); tasks that only chat and do not touch the mobile phone are not counted.
     * The lock sequence is TaskCenter → [PhoneSeats], and the seat does not call back here.
     */
    @Synchronized fun phoneUsers(ignore: R? = null): List<R> {
        val keys = seats.holders().toSet() + seats.waiting()
        return runs().filter { it !== ignore && keyOf(it) in keys }
    }

    /**
     * The task [owner] wants to open [pkg] on its own screen: no one is occupying it, it is occupied by itself, or the occupied task is no longer using it ([stillUsed] is false,
     * For example, if App is turned off by itself), it will occupy and return true; otherwise, if another task is in use, return false. Checking and accounting are in the same lock. If two tasks open the same App at the same time, only one can succeed.
     */
    @Synchronized
    fun reserve(pkg: String, owner: String, stillUsed: () -> Boolean): Boolean {
        return resources.reserveApp(pkg, owner, { byKey(it) != null }, stillUsed)
    }

    /** Can the task [owner] occupy [pkg](check only, do not reserve; same rules as [reserve]) at this moment? */
    @Synchronized
    fun appFree(pkg: String, owner: String, stillUsed: () -> Boolean): Boolean =
        resources.appFree(pkg, owner, { byKey(it) != null }, stillUsed)

    /**
     * Task [owner] and other tasks are released [pkg], up to [timeoutMs](see [ResourceScheduler.awaitApp]: do not wait for those waiting on each other).
     * Hang and wait, do not take the lock here; press Run or not to start waiting for the task list at that moment.
     */
    suspend fun awaitApp(pkg: String, owner: String, timeoutMs: Long, free: suspend () -> Boolean): AppWait {
        val active = synchronized(this) { runs().map(keyOf).toSet() }
        return resources.awaitApp(pkg, owner, timeoutMs, { it in active }, free)
    }

    /** If it is still in the queue, it will be removed from the queue and return to true (the caller records it as canceled); if it has started to run, it will return to false and the task will be canceled by itself. */
    @Synchronized
    fun cancelIfQueued(run: R): Boolean {
        if (queued.none { it === run }) return false
        val record = store.get(RunId(keyOf(run)))
        record?.let { store.save(it.copy(phase = RunPhase.Ended)) }
        record?.followUpId?.let(followUps::remove)
        return queued.removeAll { it === run }
    }

    /** The task ends (or is canceled while queuing); returns the task that was released from the queue and should start running. */
    @Synchronized
    fun onEnded(run: R): List<R> {
        if (queued.removeAll { it === run }) return emptyList()
        running.removeAll { it === run }
        resources.releaseOwner(keyOf(run))
        seats.release(keyOf(run))
        val started = mutableListOf<R>()
        while (queued.isNotEmpty() && running.size < limit().max) {
            val index = queued.indexOfFirst { candidate ->
                val conv = conversationOf(candidate)
                val ws = workspaceOf(candidate)
                running.none { conversationOf(it) == conv || workspaceOf(it) == ws } &&
                    queued.takeWhile { it !== candidate }.none {
                        conversationOf(it) == conv || workspaceOf(it) == ws
                    }
            }
            if (index < 0) break
            val next = queued.removeAt(index)
            running += next
            store.get(RunId(keyOf(next)))?.let { store.save(it.copy(phase = RunPhase.Preparing)) }
            started += next
        }
        return started
    }

    @Synchronized fun markRunning(run: R) {
        val record = store.get(RunId(keyOf(run)))
        record?.let { store.save(it.copy(phase = RunPhase.Running, roundInProgress = true)) }
        // Only at this step does the persistent life cycle of the queued item end; previous crashes were caused by running ledger deduplication and reporting the interruption.
        record?.followUpId?.let(followUps::remove)
    }

    /** Detailed records have been issued: the ledger only stores its number, and the event generation account can be read after the process is restarted. */
    @Synchronized fun markRecord(run: R, recordId: String) {
        store.get(RunId(keyOf(run)))?.let { store.save(it.copy(recordId = recordId)) }
    }

    @Synchronized fun markResult(run: R, reply: String?, deliveryId: String? = null, successful: Boolean? = null) {
        store.get(RunId(keyOf(run)))?.let { store.save(it.copy(phase = RunPhase.Aftercare, reply = reply,
            deliveryId = deliveryId, runSucceeded = successful)) }
    }

    @Synchronized fun markDelivered(run: R) {
        store.get(RunId(keyOf(run)))?.let { store.save(it.copy(phase = RunPhase.Ended, roundInProgress = false)) }
    }

    /**
     * The user's original words received at the closing boundary and the original Run can no longer be injected: This conversation has no tasks at the moment and returns true (the caller tries to start);
     * Also, write the persistent queue first, and return false if the write is successful, and true if the write fails, allowing the caller to retry persistence with concurrency protection.
     * Check and stay in the same lock, and [onEnded] will not be staggered.
     */
    @Synchronized fun deferOrStart(threadId: String, text: String, id: String, source: QueuedSource = QueuedSource.Fallback): Boolean {
        if (byConversation(threadId) == null) return true
        // If the write fails, it will be handed over to startFollowUp and try again; tryStart will prevent concurrency in the same lock and will never report unplaced items as queued.
        return !followUps.add(QueuedFollowUp(id, threadId, text, System.currentTimeMillis(), source))
    }

    /** Before starting, make sure the queued items are persisted; claimed items already in the ledger do not need to be rewritten. */
    @Synchronized fun persistFollowUp(item: QueuedFollowUp): Boolean {
        if (store.all().any { it.followUpId == item.id }) {
            followUps.remove(item.id)
            return true
        }
        return followUps.containsId(item.id) || followUps.add(item)
    }

    /** The next item in this dialogue; only take one item, and only take it when there is no task in the dialogue. */
    @Synchronized fun takeReady(conversationId: String? = null): List<QueuedFollowUp> {
        val started = store.all().mapNotNull { it.followUpId }.toSet()
        started.forEach(followUps::remove)
        return followUps.claimNext({ byConversation(it) == null }, conversationId) { it.id in started }
    }

    @Synchronized fun cancelFollowUp(id: String): Boolean = followUps.cancel(id) != null

}

/** Migration period old name, existing callers and tests can still be gradually moved to TaskCenter. */
typealias TaskRegistry<R> = TaskCenter<R>
