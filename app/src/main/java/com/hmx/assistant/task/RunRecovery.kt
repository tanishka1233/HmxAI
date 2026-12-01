package com.hmx.assistant.task

import com.hmx.assistant.R
import com.hmx.assistant.i18n.tr
import com.hmx.assistant.chat.ConversationStore
import com.hmx.assistant.core.agent.StopSummary
import com.hmx.assistant.core.agent.Turn
import com.hmx.assistant.core.run.record.RunRecords
import com.hmx.assistant.core.run.Channel
import com.hmx.assistant.core.run.ChannelPeer
import com.hmx.assistant.core.run.Delivery
import com.hmx.assistant.core.run.DeliveryState
import com.hmx.assistant.core.run.Outbox
import com.hmx.assistant.core.run.RunId
import com.hmx.assistant.core.run.RunPhase
import com.hmx.assistant.core.run.RunStore
import com.hmx.assistant.core.run.StoredRun
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/** When restoring, you need to tell several things about timing triggers; transfer them to [TriggerRuntime] in the product. */
interface TriggerOutcomes {
    fun interrupted(key: String, reason: String)
    fun delivered(key: String)
    fun actionFailed(key: String, reason: String)
}

/**
 * The aftermath of "interrupted operation": resend existing replies, do not resend if the status is unknown, otherwise inform "interrupted operation" and write it into the conversation.
 * Two entrances: both the [recover](App startup after the process restarts and the task service startup will be adjusted. It is only done once in the process, and nothing is done in the later ones;
 * App starts up before any service in the process, so no new runs of this process will be misjudged when called for the first time),
 * And [settleInterrupted] when the task service is destroyed and the process is still there. **Never continue running from the middle**: The screen state cannot be restored.
 *
 * There is no additional field for "Notified". Please refer to the delivery ledger: If there is no reply, the prompt of `interrupted:<run>` will be recorded. If the status is unknown or the delivery fails, the corresponding prompt will be recorded.
 * If there is a record, it will not be processed again. The operation when the reply is delivered is directly converted to Ended. Therefore, both entrances and multiple calls are only notified once.
 */
class RunRecovery(
    private val store: RunStore,
    private val outbox: Outbox,
    private val channels: (String) -> Channel?,
    private val triggers: TriggerOutcomes,
    private val conversations: ConversationStore,
    private val scope: CoroutineScope,
    private val records: RunRecords? = null,
    private val label: (String) -> String = { it },
    private val appLabel: (String) -> String = { it },
    private val languageTag: () -> String? = { null },
    private val scheduledLocalChannel: Channel? = null,
) {
    private val done = AtomicBoolean(false)
    private val lock = Mutex()

    /** The marking is done synchronously here (newly opened runs will not be touched); the aftermath will be done slowly in [scope]. Returns the run marked as interrupted. If it is not the first call, it will be empty. */
    fun recover(live: Set<RunId> = emptySet()): List<StoredRun> {
        if (!done.compareAndSet(false, true)) return emptyList()
        val interrupted = store.interruptUnfinished(live)
        settleInterrupted()
        return interrupted
    }

    /**
     * Clean up all operations that have been interrupted and have not been notified. When the task service is destroyed, it is called on the spot (the process is still there, the user does not have to wait until the next startup to know),
     * The [recover] at startup will also be scanned to catch those who were killed on the spot before finishing.
     */
    fun settleInterrupted() {
        scope.launch {
            lock.withLock {
                store.all().filter { it.phase == RunPhase.Interrupted && !told(it) }
                    .forEach { run -> runCatching { settle(run) } }
            }
        }
    }

    private fun resultId(run: StoredRun) = run.deliveryId ?: "result:${run.id.value}"
        .takeIf { run.channelPeer != null && outbox.get(it)?.delivery is Delivery.Result }

    private fun noticeIds(run: StoredRun) =
        if (resultId(run) != null) listOf("uncertain:${resultId(run)}", "failed:${resultId(run)}")
        else listOf("interrupted:${run.id.value}")

    private fun told(run: StoredRun) = noticeIds(run).any { outbox.get(it) != null }

    private suspend fun settle(run: StoredRun) {
        run.triggerWindowKey?.let { triggers.interrupted(it, "run interrupted before the result was confirmed") }
        val peer = run.channelPeer ?: ChannelPeer(LocalChannel.ID, "phone-owner", run.threadId)
        val scheduledChannel = scheduledLocalChannel.takeIf {
            peer.channelId == LocalChannel.ID && run.triggerWindowKey != null
        }
        val channel = scheduledChannel ?: channels(peer.channelId) ?: return
        val deliveryId = resultId(run)
        val prior = deliveryId?.let(outbox::get)
        val reply = run.reply ?: (prior?.delivery as? Delivery.Result)?.text
        if (reply != null && deliveryId != null) {
            val result = prior?.delivery as? Delivery.Result
                ?: Delivery.Result(deliveryId, run.threadId, reply, restored = true, title = tr(R.string.recovered_result))
            val state = ResultDelivery.send(outbox, channel, peer, result)
            when (state) {
                DeliveryState.Delivered -> finish(run, reply)
                else -> Unit // ResultDelivery has recorded the failure/uncertainty notice for the entire batch.
            }
        } else {
            val said = run.userText ?: run.goal
            val turnId = "interrupted:${run.id.value}"
            if (conversations.turns(run.threadId).none { it.runId == turnId }) {
                val reason = tr(R.string.recover_interrupted_turn)
                val summary = interruptedSummary(run, said)
                conversations.append(run.threadId, Turn(said, listOfNotNull(reason, summary).joinToString("\n"), "failed", runId = turnId))
            }
            outbox.deliver(channel, peer, Delivery.Notice(turnId, run.threadId,
                tr(R.string.recover_interrupted, said.take(40))))
        }
    }

    /** Read only the last recorded event record; the general interrupt reason will still be retained when the record has been cleared or cannot be read. */
    private suspend fun interruptedSummary(run: StoredRun, said: String): String? {
        val id = run.recordId ?: return null
        val events = try {
            records?.events(id).orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        if (!StopSummary.worthSaying(events, null)) return null
        val text = StopSummary.plain(said, events, null, label, appLabel, language = languageTag())
        return text.take(RECOVERY_SUMMARY_CHARS) + if (text.length > RECOVERY_SUMMARY_CHARS) "…" else ""
    }

    private fun finish(run: StoredRun, reply: String) {
        store.save(run.copy(phase = RunPhase.Ended, roundInProgress = false))
        run.triggerWindowKey?.let { key ->
            if (run.runSucceeded == false) triggers.actionFailed(key, reply) else triggers.delivered(key)
        }
    }

    private companion object {
        const val RECOVERY_SUMMARY_CHARS = 2_400
    }
}
