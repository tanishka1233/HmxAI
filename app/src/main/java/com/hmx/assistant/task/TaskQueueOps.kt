package com.hmx.assistant.task

import com.hmx.assistant.MaxApp
import com.hmx.assistant.i18n.tr
import android.os.Build
import com.hmx.assistant.R
import com.hmx.assistant.chat.ConversationStore
import com.hmx.assistant.core.agent.Conversation
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.run.ChannelPeer
import com.hmx.assistant.core.run.Channel
import com.hmx.assistant.core.run.Delivery
import com.hmx.assistant.core.run.SendOutcome
import com.hmx.assistant.settings.FeatureFlags
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import com.hmx.assistant.task.TaskService.Companion.nextResultId
import com.hmx.assistant.task.TaskService.Companion.notifyDelivery
import com.hmx.assistant.task.TaskService.Companion.start

// Task service: concurrent quota, inquiry queue and channel receipt
internal fun TaskService.localDeliveryChannel(scheduled: Boolean) = LocalChannel { _, delivery ->
    if (delivery is Delivery.Ask) {
        center.byConversation(delivery.threadId)?.let(::refreshNotifications)
        SendOutcome.Delivered
    } else {
        val run = center.byConversation(delivery.threadId)
        val resultId = nextResultId()
        val own = delivery !is Delivery.Result ||
            ownResultNotice(delivery, run?.key, run?.state?.value ?: TaskState.Idle, (application as MaxApp).deskReportsEnding)
        notifyDelivery(this, delivery, resultId, scheduled, ownResult = own)
    }
}

/**
 * When the task is completed, whether to send a "task completed" notification by itself: run [runKey] and end with [end], the front desk will follow it at the moment and will tell the ending.
 * ([deskReportsEnding]), the one in the front desk is the only sound; it will be sent after the process is gone ([Delivery.Result.restored]),
 * I can't find which time it was run, so I send it myself just like other situations.
 */
internal fun ownResultNotice(
    delivery: Delivery.Result,
    runKey: String?,
    end: TaskState,
    deskReportsEnding: (runKey: String, end: TaskState) -> Boolean,
): Boolean = delivery.restored || runKey == null || !deskReportsEnding(runKey, end)

/**
 * The upper limit of the total number of tasks: wide constant (see [TaskCapacity]), the number of tasks operating the phone at the same time is managed by [seatLimit].
 * Every time a decision is made to start or queue, it is published to [TaskCenterState.parallelLimit], and the front desk predicts based on the same number.
 */
internal fun TaskService.limit(): ParallelLimit =
    ParallelLimit(TaskCapacity.max(lowRam), null).also { taskState._parallelLimit.value = it }

/**
 * Number of mobile seats. Called in the lock of the seat and registration area: the settings in the read-only memory and the [TaskService.lowRam] written down when opening the service,
 * Do not block reading and writing, and do not take other locks.
 */
internal fun TaskService.seatLimit(): ParallelLimit =
    ParallelCapability.detect(Build.VERSION.SDK_INT, lowRam, FeatureFlags.get(this).parallelMax())

/** The smallest slot in the registry that no one uses; only called within the registry's lock. */
internal fun TaskService.freeSlot(): Int {
    val used = center.runs().map { it.slot }.toSet()
    return generateSequence(0) { it + 1 }.first { it !in used }
}

/** This conversation will start on the spot if it is empty; if there are any tasks, they will stay in the persistent queue and be handed over when it ends ([onRunEnded]). Check and stay in the same lock. */
internal fun TaskService.deferMessage(threadId: String, text: String, messageId: String) {
    // Do not leave the next item when paused: cannot start running by itself after resuming
    if (pausedBlocks()) return
    val item = QueuedFollowUp(messageId, threadId, text, System.currentTimeMillis(), QueuedSource.Fallback)
    if (center.deferOrStart(threadId, text, messageId, QueuedSource.Fallback)) startFollowUp(item)
    else keepForeground()
}

/** The user explicitly selected "queuing": if there are still tasks in this conversation, they will be written into the persistent queue; if they happen to be empty, they will be started on the spot. */
internal fun TaskService.queueFollowUp(threadId: String, text: String, messageId: String, source: QueuedSource) {
    // Not joining the team during timeout: If you join the team, you will start running by yourself after resuming. The item written by the caller is also removed.
    if (pausedBlocks()) {
        center.followUps.remove(messageId)
        finishPausedStart(com.hmx.assistant.core.run.RunProvenance(), null, null, null, null, null, followUp = null)
        return
    }
    val item = QueuedFollowUp(messageId, threadId, text, System.currentTimeMillis(), source)
    if (center.deferOrStart(threadId, text, messageId, source)) {
        // This dialogue is just empty: do not join the queue first, go directly to startNew; if another task comes in the meantime, tryStart will put its atom back into the queue
        startFollowUp(item)
    } else {
        keepForeground()
    }
}

/** Get the next item in this conversation; only get one item, registered or put back by startNew. */
internal fun TaskService.drainReady(conversationId: String?) {
    if (pausedBlocks() || teachingBlocks()) return
    center.takeReady(conversationId).forEach(::startFollowUp)
}

/** Start a queued item; first confirm that it has been written to the disk. If it cannot be started, put it back in the queue. Don't stop in the claim state. */
internal fun TaskService.startFollowUp(item: QueuedFollowUp) {
    if (!center.persistFollowUp(item)) return
    runCatching {
        startNew(item.text, item.conversationId, provenance = item.provenance, followUp = item,
            channelPeer = item.channelPeer, channelMessageId = item.channelMessageId)
    }.onFailure { center.followUps.add(item) }
}

internal fun TaskService.channelFor(peer: ChannelPeer, scheduled: Boolean = false): Channel = when (peer.channelId) {
    LocalChannel.ID -> if (scheduled) scheduledLocalChannel else localChannel
    else -> checkNotNull((application as com.hmx.assistant.MaxApp).wechat.channelFor(peer.channelId)) {
        "unknown channel ${peer.channelId}"
    }
}

internal fun TaskService.acknowledgeChannel(peer: ChannelPeer?, messageId: String?) {
    if (peer != null && messageId != null) channelFor(peer).acknowledge(messageId)
}

/**
 * Each newly registered task is only confirmed once and does not forward the running phase. Immediately enter the reliable delivery ledger and occupy the sending sequence,
 * Network sending occurs in the background; repeated messages will not create a task and therefore will not be confirmed again.
 */
internal fun TaskService.acceptChannel(run: TaskRun) {
    val peer = run.channelPeer ?: return
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        outbox.deliver(channelFor(peer), peer,
            Delivery.Notice("accepted:${run.key}", peer.threadId, tr(R.string.channel_task_accepted)))
    }
}

/** The task in the queue is canceled (has been removed from the queue): it has not started running, and is directly recorded as canceled; the next task behind it will be picked up. */
internal fun TaskService.cancelQueued(run: TaskRun) {
    run.handoffUnconsumed(cancelled = true)
    run.mcpExternalId?.let { (application as com.hmx.assistant.MaxApp).remoteTasks.ended(it, TaskState.Cancelled, run.steers.value, run.runId.value, run.sharedFiles.value) }
    run.workflowAttemptId?.let { attempt ->
        (application as com.hmx.assistant.MaxApp).workflowInterrupted(attempt)
    }
    run.triggerWindowKey?.let { key ->
        TriggerRuntime.actionFailed(this, key, Conversation.CANCELLED_OUTCOME)
    }
    run.end(TaskState.Cancelled)
    recordTurn(ConversationStore.shared(this), run, TaskState.Cancelled, null, audios = run.audios.value, videos = run.videos.value)
    run.mcpExternalId = null
    publishRuns()
    center.queued().forEachIndexed { i, q -> q.queue(i + 1) }
    drainReady(run.conversationId)
}
