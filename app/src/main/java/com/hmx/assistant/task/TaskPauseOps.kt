package com.hmx.assistant.task

import android.widget.Toast
import com.hmx.assistant.MaxApp
import com.hmx.assistant.R
import com.hmx.assistant.core.agent.FailKind
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.run.Channel
import com.hmx.assistant.core.run.ChannelPeer
import com.hmx.assistant.core.run.Delivery
import com.hmx.assistant.core.run.Outbox
import com.hmx.assistant.core.run.RunOrigin
import com.hmx.assistant.core.run.RunProvenance
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.settings.MaxPause
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

// Task service: Block new tasks and stop the task at hand when the user pauses MAX

/**
 * The user paused MAX([MaxPause]): no new tasks are started or taken from the queue.
 * Each entrance has been checked once before sending the request; this is the second door of the service door, blocking those that the user pauses after checking and before reaching the service.
 */
internal fun TaskService.pausedBlocks(): Boolean = MaxPause.get(this).paused()

/**
 * Start requests that are blocked at the door during pause: terminate their sources one by one, and do not leave them until they are automatically run after resumption.
 * This time of timing is recorded as "skipped due to pause"; the report submitted by the computer fails; this step of the workflow is recorded as failed (stopped for confirmation, and the user decides after recovery);
 * The queued item is removed from the persistent queue; the channel message is first confirmed to be received, and then tries its best to reply with "paused"; a prompt is initiated on the interface.
 */
internal fun TaskService.finishPausedStart(
    provenance: RunProvenance,
    triggerKey: String?,
    mcpExternalId: String?,
    workflowAttemptId: String?,
    channelPeer: ChannelPeer?,
    channelMessageId: String?,
    followUp: QueuedFollowUp?,
) {
    val app = application as MaxApp
    triggerKey?.let { TriggerRuntime.skippedPaused(this, it) }
    mcpExternalId?.let {
        app.remoteTasks.ended(it, TaskState.Failed(com.hmx.assistant.core.run.PauseFlag.REMOTE_MESSAGE, FailKind.Environment), emptyList())
    }
    workflowAttemptId?.let(app::workflowPaused)
    followUp?.let { center.followUps.remove(it.id) }
    val peer = channelPeer ?: followUp?.channelPeer
    val messageId = channelMessageId ?: followUp?.channelMessageId
    if (peer != null && messageId != null) {
        val channel = runCatching { channelFor(peer) }.getOrNull()
        if (channel != null) scope.launch(start = CoroutineStart.UNDISPATCHED) {
            channel.acknowledge(messageId)
            replyPaused(outbox, channel, peer, messageId)
        }
    }
    if (provenance.origin == RunOrigin.Ui && followUp == null) {
        Toast.makeText(this, tr(R.string.pause_blocked_task), Toast.LENGTH_LONG).show()
    }
    // The promise of starting in the foreground must be fulfilled; when there are no tasks in the foreground, remove them immediately and prevent the "Preparing" notification from flashing and then disappearing.
    if (foreground != null || taskState._busy.value) keepForeground()
    else {
        startInForeground(null, preparingNotification())
        stopForeground(android.app.Service.STOP_FOREGROUND_REMOVE)
    }
}

/**
 * The user has just paused: all running and queued tasks are stopped, and the next item in the persistent queue is also removed (no dark queue is left, and it will not start running by itself after recovery).
 * Those that are queued are directly recorded as canceled; those that are running are canceled normally, and the timing, computer, workflow and channel are completed at the end.
 */
internal fun TaskService.stopForPause() {
    center.followUps.clear()
    for (run in center.runs()) {
        if (center.cancelIfQueued(run)) cancelQueued(run) else run.cancel()
    }
}

/**
 * The channel owner issued a stop command (#861): Stop the running and queued tasks in this channel conversation. Only look at tasks in the same channel and same conversation,
 * Tasks handed over by mobile phones, computers and other conversations will not be touched; tasks waiting for others to handle on mobile phones will be canceled and finished as usual.
 */
internal fun TaskService.stopChannelThread(channelId: String, threadId: String) {
    for (run in center.runs()) {
        val peer = run.channelPeer ?: continue
        if (peer.channelId != channelId || peer.threadId != threadId) continue
        if (center.cancelIfQueued(run)) cancelQueued(run) else run.cancel()
    }
    // The same conversation messages queued behind the stuck task are also removed, otherwise they will continue to run after stopping.
    for (item in center.followUps.pendingFor(threadId)) {
        if (item.channelPeer?.channelId == channelId) center.followUps.cancel(item.id)
    }
}

internal fun ChannelPeer?.sameThread(peer: ChannelPeer) =
    this != null && channelId == peer.channelId && threadId == peer.threadId

/** Reply to the stop command: If there are a few stops, say stopped. If there are no stops, tell the truth. After being reliably delivered to the ledger, the same command will only be answered once, and it will be ignored if it cannot be sent. */
internal suspend fun replyStopped(outbox: Outbox, channel: Channel, peer: ChannelPeer, messageId: String, stopped: Int) {
    val text = if (stopped > 0) tr(R.string.channel_stop_reply, stopped) else tr(R.string.channel_stop_none)
    try {
        outbox.deliver(channel, peer, Delivery.Notice("stopped:${peer.channelId}:$messageId", peer.threadId, text))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
    }
}

/**
 * New messages coming from the channel during the suspension period (the caller has confirmed receipt): try your best to reply "MAX has been suspended, and this has not been started." Issued after reliable delivery to the ledger,
 * Only respond to the same message once; forget it if it cannot be sent, do not let it block the confirmation, and do not allow the channel to be redone.
 */
internal suspend fun replyPaused(outbox: Outbox, channel: Channel, peer: ChannelPeer, messageId: String) {
    try {
        outbox.deliver(channel, peer, Delivery.Notice("paused:${peer.channelId}:$messageId", peer.threadId, tr(R.string.pause_channel_reply)))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
    }
}
