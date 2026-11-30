package com.hmx.assistant.ui

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.hmx.assistant.core.trigger.TriggerDefinition
import com.hmx.assistant.core.trigger.editedTrigger
import com.hmx.assistant.core.trigger.toPlanDraft
import com.hmx.assistant.task.LocalScheduleAdmin
import com.hmx.assistant.task.TriggerRuntime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import com.hmx.assistant.settings.ui.models.edit

/** Model management host → native ownership verification → persistence and rescheduling period; tool resolution is also covered by core contract testing. */
@RunWith(AndroidJUnit4::class)
class ScheduleEditDeviceTest {
    @Test fun adminEditsTheSamePersistedPlanAndCannotEditAnotherConversation() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val id = UUID.randomUUID().toString()
        val owner = "schedule357-$id"
        val original = TriggerDefinition(id, owner, "old", System.currentTimeMillis() + 86_400_000,
            calendarTime = "08:00", calendarZone = "Asia/Shanghai", enabled = false)
        try {
            TriggerRuntime.schedule(context, original)
            val admin = LocalScheduleAdmin(context)
            val result = admin.edit(owner, id) { current ->
                editedTrigger(current.toPlanDraft().copy(content = "new", clock = "08:00,20:00"),
                    current, id, owner, System.currentTimeMillis())
            }
            assertNotNull(result)
            val saved = TriggerRuntime.list(context).single { it.id == id }
            assertEquals(owner, saved.threadId)
            assertEquals("new", saved.goal)
            assertFalse(saved.enabled)
            assertEquals(listOf("08:00", "20:00"), saved.calendarClocks())
            val reopened = com.hmx.assistant.task.FileTriggerStore(java.io.File(context.filesDir, "triggers-v3.json"))
            assertEquals(saved, reopened.get(id))
            val foreign = admin.edit("other", id) { error("must not edit a foreign plan") }
            assertNull(foreign)
            assertNull(TriggerRuntime.edit(context, owner, id) { it.copy(threadId = "other") })
            assertEquals(saved, TriggerRuntime.list(context).single { it.id == id })
        } finally {
            TriggerRuntime.remove(context, id)
        }
    }
}
