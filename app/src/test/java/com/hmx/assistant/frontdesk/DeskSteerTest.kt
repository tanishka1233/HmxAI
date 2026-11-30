package com.hmx.assistant.frontdesk

import com.hmx.assistant.task.SteerNote
import com.hmx.assistant.task.SteerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The front desk adds the subtask by inserting locally ([com.hmx.assistant.task.TaskRun.steer]), and does not add remotely:
 * Remote addition requires the task to have an external number of MCP. The sub-task sent by the front desk does not have it, so you will never be able to make up for it by taking that route.
 * Really TaskRun requires a running task service to be built, JVM test cannot be built, here you can judge whether to accept or not by the direction noted down by TaskRun.steer.
 */
class DeskSteerTest {
    private class Steers(private val outcome: SteerState) {
        val notes = mutableListOf<SteerNote>()
        fun steer(text: String, id: String) { notes += SteerNote(id, text, outcome) }
    }

    @Test fun receivedByInboxIsAccepted() {
        val run = Steers(SteerState.Received)
        assertTrue(steerLocally("顺便看明天", run::steer) { run.notes })
        assertEquals("顺便看明天", run.notes.single().text)
    }

    @Test fun deferredToNextIsAccepted() {
        val run = Steers(SteerState.Next)
        assertTrue(steerLocally("顺便看明天", run::steer) { run.notes })
    }

    @Test fun cancelledBecauseStoppedIsRefused() {
        val run = Steers(SteerState.Cancelled)
        assertFalse(steerLocally("顺便看明天", run::steer) { run.notes })
    }

    @Test fun missingNoteIsRefused() {
        assertFalse(steerLocally("顺便看明天", { _, _ -> }) { emptyList() })
    }
}
