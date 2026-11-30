package com.hmx.assistant.core.run.record

import com.hmx.assistant.core.agent.AgentLoop
import com.hmx.assistant.core.agent.SystemPrompt
import com.hmx.assistant.core.prompt.PromptVersion
import com.hmx.assistant.core.testing.fakeModel
import com.hmx.assistant.core.tool.FakeScreen
import com.hmx.assistant.core.tool.ToolDispatcher
import com.hmx.assistant.core.cap.web.FakeWebPort
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import com.hmx.assistant.core.assembly.toolDispatcher

/**
 * Write down the version of the prompt word for this task in the running record: the system prompt word sent to the model when each group is expanded plus a summary of the tool definition.
 * It has nothing to do with which groups are actually expanded this time (when there is only a mobile phone, it is what you see after expanding a group of mobile phones).
 */
class PromptVersionRecordTest {
    private suspend fun run(tools: ToolDispatcher): Pair<String, String> {
        val events = mutableListOf<RunEvent>()
        val m = fakeModel("main") { call("phone_observe"); answer("好了") }
        AgentLoop(m, tools, SystemPrompt.identity(), sink = object : RunSink {
            override fun event(e: RunEvent) { events += e }
        }).run("t")
        val r = m.requests.last()
        return events.filterIsInstance<RunEvent.PromptVersion>().single().hash to PromptVersion.of(r.system, r.tools)
    }

    @Test fun recordsHashOfWhatTheModelSaw() = runTest {
        val (phone, expected) = run(toolDispatcher(FakeScreen()))
        assertEquals(expected, phone)
        val (web, _) = run(toolDispatcher(FakeScreen(), web = FakeWebPort()))
        assertNotEquals(phone, web)
    }
}
