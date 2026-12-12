package com.hmx.assistant.chat.ui

import com.hmx.assistant.memory.RunNotes

/** What the interface can do for the task service; it is implemented by TaskService on the real machine, and is replaced with record calls in the test. */
interface TaskActions {
    fun start(goal: String, conversationId: String)
    /** The words inserted into its dialogue while the task is in progress; [messageId] is used to follow the direction of this sentence. */
    fun steer(conversationId: String, messageId: String, text: String) = start(text, conversationId)
    /** The task is in progress and the next thing is scheduled in this dialogue; persist first, and return false on failure. [startIfIdle] If you are false, you will only place the order, and do not rush to start the task before the original story. */
    fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean = true): Boolean {
        start(text, conversationId)
        return true
    }
    /** Cancel a queue that has not yet started; return false if it has started. */
    fun cancelFollowUp(conversationId: String, messageId: String): Boolean = false
    /** When you open this conversation, take out the next item listed below it that has no tasks running and start it. */
    fun drainFollowUps(conversationId: String) {}
    fun withdrawSteer(conversationId: String, messageId: String): Boolean = false
    fun cancel()
    fun resume()
    fun takeOver()
    fun handBack()
    fun finishedMyself()
    fun skip()
    fun answer(text: String)
    /** [key] is the declaration to which the card belongs. */
    fun approve(key: Int)
    fun decline(key: Int)
    /** In parallel tasks, let the service display the task of this conversation (just display: the external status flow follows it). */
    fun show(conversationId: String) {}

    // During parallel tasks, the button in the application brings an on-screen dialogue and only acts on the task of that dialogue; it will be invalidated if it no longer has a task. The default is the same as the version without dialogue.
    fun cancelIn(conversationId: String) = cancel()
    fun resumeIn(conversationId: String) = resume()
    fun takeOverIn(conversationId: String) = takeOver()
    fun handBackIn(conversationId: String) = handBack()
    fun finishedMyselfIn(conversationId: String) = finishedMyself()
    fun skipIn(conversationId: String) = skip()
    fun answerIn(conversationId: String, text: String) = answer(text)
    fun approveIn(conversationId: String, key: Int) = approve(key)
    fun declineIn(conversationId: String, key: Int) = decline(key)
    /** Switch the current App sound of this dialogue task (restore/quiet again); if there is no task, it will not move. */
    fun togglePipSoundIn(conversationId: String) {}
}

/** The memory and skill prompt buttons on the result card are implemented by memory storage and personal skills on the real machine (reading and writing are in the background thread), and are replaced by record calls in the test. */
interface LearningActions {
    suspend fun undo(token: String): Boolean
    suspend fun approve(pendingId: String): Boolean
    /** "Don't" on a pending procedure: restore the previously approved content, or delete a brand-new entry. */
    suspend fun rejectPending(pendingId: String, token: String?): Boolean
    /** When the revocation token has expired (restarted), "Do not" directly delete the method to be approved. */
    suspend fun forget(memoryId: String): Boolean
    fun viewSkill(draftId: String)
    suspend fun restoreSkill(name: String)
    suspend fun deleteSkill(name: String)
    /** Prompt changed (remove that line after revoking or approving): Save the conversation and notify the interface. */
    suspend fun save(notes: RunNotes)
}
