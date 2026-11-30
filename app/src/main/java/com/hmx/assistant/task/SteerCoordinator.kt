package com.hmx.assistant.task

import com.hmx.assistant.core.agent.AgentLoop
import com.hmx.assistant.core.agent.TaskState
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.run.InputReceipt
import com.hmx.assistant.core.run.RunInbox
import java.util.UUID

/**
 * The sending and receiving, destination and withdrawal of words interrupted during a task. The entire interruption logic in the original TaskRun has been moved here.
 * The TaskRun transient field that needs to be read ([loop]/[[stopPressed]/[[mcpExternalId]) is injected through lambda to read the current value.
 */
internal class SteerCoordinator(
    private val service: TaskService,
    private val conversationId: String,
    private val state: TaskRunState,
    private val inbox: RunInbox,
    private val loop: () -> AgentLoop?,
    private val stopPressed: () -> Boolean,
    private val mcpExternalId: () -> String?,
) {
    /** The reply to which the interjection was removed will be attached to the first sentence of this batch of interjections when it is handed over to the model. */
    private val steerJoin = SteerJoin()

    /**
     * New original words of the same dialogue while the task is in progress will be handed over to the next model step; the preparation phase will also be queued first in Inbox.
     * [messageId] is the number given to this sentence by the interface, and the interface marks its destination accordingly (see [SteerNote]).
     */
    fun steer(text: String, messageId: String = UUID.randomUUID().toString()) {
        synchronized(service.taskState.shownLock) {
            state._steers.value = state._steers.value + SteerNote(messageId, text, SteerState.Pending)
            // After accepting it in the inbox, the user will be informed immediately: The request for the model at this moment has been withdrawn, and the next step will be with this sentence in mind (change it to added when it is handed over to the model)
            if (inbox.steer(messageId, text) == InputReceipt.Accepted) markSteers(setOf(messageId), SteerState.Received, from = SteerState.Pending)
            else {
                if (stopPressed()) markSteers(setOf(messageId), SteerState.Cancelled)
                else {
                    markSteers(setOf(messageId), SteerState.Next)
                    service.deferMessage(conversationId, text, messageId)
                }
            }
        }
    }

    /** Remote append only belongs to the current task; it is mutually exclusive with status publishing, and the inbox is atomically checked to see whether it has ended/cancelled. */
    fun steerRemote(text: String): String? = synchronized(state.publishLock) delivery@{
        if (state.ended || stopPressed() || mcpExternalId() == null || state._state.value !is TaskState.Running) return@delivery null
        if (loop()?.state?.value?.let { it !is TaskState.Running } == true) return@delivery null
        val id = UUID.randomUUID().toString()
        synchronized(service.taskState.shownLock) {
            // Remember the message first, and then wake up the model; consumption events may occur immediately, and Joined cannot be changed back to Received.
            state._steers.value = state._steers.value + SteerNote(id, text, SteerState.Received, remote = true)
            if (inbox.steerCurrent(id, text) != InputReceipt.Accepted) {
                state._steers.value = state._steers.value.filterNot { it.id == id }
                return@delivery null
            }
            id
        }
    }

    /** Undo the sentence inserted on the mobile phone but the model has not been taken away; the sentence that has been taken away, ended or added by the computer (rejected by the inbox) returns to false, and the destination remains unchanged. */
    fun withdrawSteer(messageId: String): Boolean = synchronized(service.taskState.shownLock) {
        if (!inbox.withdrawSteer(messageId)) return@synchronized false
        markSteers(setOf(messageId), SteerState.Withdrawn)
        true
    }

    /** Chatting on the mobile phone can be transferred to the next task; remote chatting can only be used for the current task, and any unconsumed items will be invalidated, and the source and permissions will not be changed. */
    fun handoffUnconsumed(cancelled: Boolean = stopPressed()) {
        val left = inbox.handoffUnconsumed()
        val (discard, next) = left.partition { cancelled || it.currentTaskOnly }
        markSteers(discard.map { it.messageId }.toSet(), SteerState.Cancelled)
        markSteers(next.map { it.messageId }.toSet(), SteerState.Next)
        next.forEach { service.deferMessage(conversationId, it.text, it.messageId) }
    }

    fun joinedSteers(): List<String> = joined().map { it.text }

    /** One-to-one correspondence with [joinedSteers]: the reply that is interrupted by each interruption is an empty string. */
    fun joinedInterrupted(): List<String> = joined().map { it.interrupted.orEmpty() }

    /** There is a one-to-one correspondence with [joinedSteers]: each interjection is given to the model that has already finished the reply before it is given, and the rest is an empty string. */
    fun joinedFinished(): List<String> = joined().map { it.finished.orEmpty() }

    private fun joined() = state._steers.value.filter { it.state == SteerState.Joined }

    private fun joinSteer(id: String) {
        synchronized(service.taskState.shownLock) { state._steers.value = steerJoin.joined(state._steers.value, id) }
    }

    /** Change the sentences [ids] to [to]; when giving [from], only change the ones that are still in that state (accepting and handing over the model may be reversed, and will not be changed back). */
    private fun markSteers(ids: Set<String>, to: SteerState, from: SteerState? = null) {
        if (ids.isEmpty()) return
        synchronized(service.taskState.shownLock) {
            state._steers.value = state._steers.value.map { if (it.id in ids && (from == null || it.state == from)) it.copy(state = to) else it }
        }
    }

    // liveEvents delegate for TaskRun (interjection related events)
    fun onInterrupted(detail: String) { steerJoin.interrupted(detail) }
    fun onFinished(detail: String) { steerJoin.finished(detail) }
    fun onSteerReceived(detail: String) { joinSteer(detail) }
}
