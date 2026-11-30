package com.hmx.assistant.core.agent

import com.hmx.assistant.core.model.ChatModel
import com.hmx.assistant.core.model.Message
import com.hmx.assistant.core.model.ModelReply
import com.hmx.assistant.core.model.Part
import com.hmx.assistant.core.model.StopReason
import com.hmx.assistant.core.model.ToolSpec
import com.hmx.assistant.core.run.RunId
import com.hmx.assistant.core.run.RunInbox
import com.hmx.assistant.core.run.RunSpec
import com.hmx.assistant.core.run.record.RunEvent
import com.hmx.assistant.core.run.record.RunSink
import com.hmx.assistant.core.screen.uistate.ScreenSnapshot
import com.hmx.assistant.core.screen.uistate.UiElement
import com.hmx.assistant.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import com.hmx.assistant.core.assembly.toolDispatcher

private class Named(override val name: String, private val inner: FakeModel) : ChatModel by inner {
    val requests get() = inner.requests
    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = inner.complete(system, messages, tools)
}

private class Events : RunSink {
    val list = mutableListOf<RunEvent>()
    override fun event(e: RunEvent) { list += e }
}

private var seq = 0
private fun call(name: String, args: String = "{}") = Part.ToolCall("l${++seq}", name, args)
private fun tools(vararg calls: Part.ToolCall) = ModelReply(calls.toList(), StopReason.ToolUse, null)
private fun finish() = com.hmx.assistant.core.testing.answerReply("done")

/** There is an operation button on the screen; each time a new sequence number is read, the routing test will not be interrupted by the end of no new data. */
private class SendScreen(private val label: String = "发送", private val inner: FakeScreen = FakeScreen()) : com.hmx.assistant.core.screen.uistate.ScreenPort by inner {
    private var reads = 0
    override suspend fun snapshot() = ScreenSnapshot("s1", "com.x",
        listOf(
            UiElement("@e1", "button", label, 500, 500, listOf(400, 450, 600, 550), null, true, false, false),
            UiElement("@e2", "text", "读取 ${++reads}", 500, 700, listOf(400, 650, 600, 750), null, false, false, false),
        ), 1080, 2400)
}

class AgentLoopLightTest {
    private val on = SpeedFlags(lightSteps = true)

    private fun loop(main: ChatModel, light: ChatModel, sink: RunSink = RunSink.NONE, screen: com.hmx.assistant.core.screen.uistate.ScreenPort = FakeScreen()) =
        AgentLoop(main, toolDispatcher(screen), "BASE", sink = sink, flags = on, router = ModelRouter(main, light))

    @Test fun cleanStepsGoToLightAndAreRecorded() = runTest {
        // The main model in step 1; the front desk in step 2 App has only seen it once, the main model; the two steps from step 3 are the same as App, no errors → lightweight
        val main = Named("main", FakeModel(tools(call("phone_observe")), tools(call("phone_observe")), finish()))
        val light = Named("light", FakeModel(tools(call("phone_observe")), finish()))
        val sink = Events()
        val r = loop(main, light, sink).run("t")
        assertTrue(r is TaskState.Succeeded)
        // Step 4 If the lightweight model wants to submit results, ask the main model instead
        assertEquals(2, light.requests.size)
        assertEquals(3, main.requests.size)
        val replies = sink.list.filterIsInstance<RunEvent.ModelReply>()
        assertEquals(listOf("main", "main", "light", "light_rejected", "main"), replies.map { it.role })
        assertEquals(listOf("main", "main", "light", "light", "main"), replies.map { it.model })
    }

    // The reply without calling is the final answer and is only given by the main model: the lightweight model will ask the main model instead.
    @Test fun lightAnswerIsAskedAgainOfMain() = runTest {
        val main = Named("main", FakeModel(tools(call("phone_observe")), tools(call("phone_observe")), finish()))
        val light = Named("light", FakeModel(com.hmx.assistant.core.testing.answerReply("LIGHT_ANSWER")))
        val sink = Events()
        val r = loop(main, light, sink).run("t")
        assertTrue(r is TaskState.Succeeded)
        assertEquals(1, light.requests.size)
        assertEquals(3, main.requests.size)
        assertTrue(sink.list.any { it is RunEvent.State && it.name == "light_to_main" && it.detail == "no_tool" })
        assertEquals(listOf("main", "main", "light_rejected", "main"), sink.list.filterIsInstance<RunEvent.ModelReply>().map { it.role })
        // After the reassignment, the history seen by the main model does not have the unexecuted reply.
        val asked = main.requests.last()
        assertTrue(asked.flatMap { it.parts }.filterIsInstance<Part.Text>().none { "LIGHT_ANSWER" in it.text })
        assertEquals(asked.size, light.requests.single().size)
    }

    @Test fun lightCoordinateAndLocatedTapsGoToMain() = runTest {
        for (args in listOf("""{"x":500,"y":500}""", """{"ref":"@v1"}""", """{"x":900,"y":900}""")) {
            val main = Named("main", FakeModel(tools(call("phone_observe")), tools(call("phone_observe")), tools(call("end_not_done", """{"message":"不点"}"""))))
            val light = Named("light", FakeModel(tools(call("phone_tap", args))))
            val sink = Events()
            loop(main, light, sink, SendScreen()).run("t")
            assertTrue(args, sink.list.any { it is RunEvent.State && it.name == "light_to_main" && it.detail == "phone_tap" })
            assertTrue(args, sink.list.filterIsInstance<RunEvent.ToolResult>().none { it.tool == "phone_tap" })
        }
    }

    @Test fun confirmationBlockedStepForcesMain() = runTest {
        // In step 2, the main model click "Submit order" was blocked by the confirmation level: after two steps, the main model, and in step 5 it was the turn of the lightweight model.
        val main = Named("main", FakeModel(tools(call("phone_observe")), tools(call("phone_tap", """{"ref":"@e1","snapshotId":"s1"}""")),
            tools(call("phone_observe")), tools(call("phone_observe")), finish()))
        val light = Named("light", FakeModel(tools(call("phone_observe")), finish()))
        val sink = Events()
        loop(main, light, sink, SendScreen("提交订单")).run("t")
        assertEquals(listOf("main", "main", "main", "main", "light", "light_rejected", "main"),
            sink.list.filterIsInstance<RunEvent.ModelReply>().map { it.role })
        assertTrue((sink.list.filterIsInstance<RunEvent.ToolResult>().first { it.tool == "phone_tap" }).resultJson.contains("confirmation_required"))
    }

    @Test fun permanentLightErrorsTurnRoutingOffIncludingTheDailyBudget() = runTest {
        for (error in listOf(
            com.hmx.assistant.core.model.ModelError.Auth(),
            com.hmx.assistant.core.model.ModelError.DailyBudgetExceeded("轻量服务商", 10_000, 10_000),
        )) {
            val main = Named("main", FakeModel(*Array(6) { tools(call("phone_observe")) }, finish()))
            val light = Named("light", FakeModel(error))
            val sink = Events()
            val r = loop(main, light, sink, SendScreen()).run("t")
            assertTrue("$error: $r", r is TaskState.Succeeded)
            assertEquals(1, light.requests.size)
            assertEquals(1, sink.list.filterIsInstance<RunEvent.ModelReply>().count { it.role == "light_rejected" })
        }
    }

    @Test fun taskBudgetExhaustionDoesNotFallBackFromLightToMain() = runTest {
        val main = Named("main", FakeModel(tools(call("phone_observe")), tools(call("phone_observe")), finish()))
        val light = Named("light", FakeModel(com.hmx.assistant.core.model.ModelError.TaskBudgetExceeded(5, 5)))
        val end = loop(main, light).run("t")
        assertTrue("$end", end is TaskState.Failed && end.kind == FailKind.TokenLimit)
        assertEquals(1, light.requests.size)
        assertEquals("不能用主模型继续消耗同一任务预算", 2, main.requests.size)
    }

    @Test fun otherModelsThinkingAndOpaqueAreNotSentAcross() = runTest {
        val mine = Part.ToolCall("m1", "phone_observe", "{}", opaque = "sigM")
        val theirs = Part.ToolCall("x1", "phone_observe", "{}", opaque = "sigL")
        val main = Named("main", FakeModel(ModelReply(listOf(Part.Thinking("tm"), mine), StopReason.ToolUse, null),
            tools(call("phone_observe")), tools(call("phone_observe")), tools(call("phone_observe")), finish()))
        val light = Named("light", FakeModel(ModelReply(listOf(Part.Thinking("tl"), theirs), StopReason.ToolUse, null), finish()))
        loop(main, light).run("t")
        // Step 3: Lightweight model; Step 4: It has to hand over the results and ask the main model instead: Remove the thinking and private data for the lightweight model, and the main model remains as it is
        val toMain = main.requests[2].filter { it.role == com.hmx.assistant.core.model.Role.Assistant }.flatMap { it.parts }
        assertTrue(mine in toMain && Part.Thinking("tm") in toMain)
        assertTrue(theirs.copy(opaque = null) in toMain && Part.Thinking("tl") !in toMain)
        val toLight = light.requests.first().filter { it.role == com.hmx.assistant.core.model.Role.Assistant }.flatMap { it.parts }
        assertTrue(mine.copy(opaque = null) in toLight && toLight.none { it is Part.Thinking })
    }

    @Test fun lightIrreversibleTapIsAskedAgainOfMain() = runTest {
        val tapSend = """{"ref":"@e1","snapshotId":"s1"}"""
        val main = Named("main", FakeModel(tools(call("phone_observe")), tools(call("phone_observe")), tools(call("end_not_done", """{"message":"不发"}"""))))
        val light = Named("light", FakeModel(tools(call("phone_tap", tapSend))))
        val sink = Events()
        loop(main, light, sink, SendScreen()).run("t")
        assertEquals(1, light.requests.size)
        assertTrue(sink.list.any { it is RunEvent.State && it.name == "light_to_main" && it.detail == "phone_tap" })
        assertTrue(sink.list.filterIsInstance<RunEvent.ToolResult>().none { it.tool == "phone_tap" })
    }

    @Test fun screenshotsNeverGoToTextOnlyLight() = runTest {
        val main = Named("main", FakeModel(tools(call("phone_observe")), tools(call("phone_observe")), tools(call("phone_observe")), finish()))
        val light = Named("light", FakeModel())
        // Pictures of the main model: observe Attached are screenshots. The lightweight model will not be connected unless you look at the pictures.
        val seeing = object : ChatModel by main {
            override val capabilities = main.capabilities.copy(vision = true)
        }
        AgentLoop(seeing, toolDispatcher(FakeScreen(), visionEnabled = true), "BASE", flags = on,
            router = ModelRouter(seeing, light)).run("t")
        assertEquals(0, light.requests.size)
    }

    @Test fun lightErrorFallsBackToMain() = runTest {
        val main = Named("main", FakeModel(tools(call("phone_observe")), tools(call("phone_observe")), finish()))
        val light = Named("light", FakeModel(com.hmx.assistant.core.model.ModelError.Network()))
        val r = loop(main, light).run("t")
        assertTrue(r is TaskState.Succeeded)
        // If an error occurs in the lightweight model, there will be no retry. In this step, the main model will be asked directly.
        assertEquals(1, light.requests.size)
        assertEquals(3, main.requests.size)
    }

    @Test fun light503FallsBackImmediately() = runTest {
        val main = Named("main", FakeModel(tools(call("phone_observe")), tools(call("phone_observe")), finish()))
        val light = Named("light", FakeModel(com.hmx.assistant.core.model.ModelError.Server(503)))
        val r = loop(main, light).run("t")
        assertTrue(r is TaskState.Succeeded)
        // 503 is not resent to the lightweight model. This step is taken over by the main model.
        assertEquals(1, light.requests.size)
        assertEquals(3, main.requests.size)
    }

    @Test fun light429FallsBackImmediatelyWithoutConsumingTaskWaitBudget() = runTest {
        val main = Named("main", FakeModel(tools(call("phone_observe")), tools(call("phone_observe")), finish()))
        val light = Named("light", FakeModel(com.hmx.assistant.core.model.ModelError.RateLimited(300_000)))
        val r = loop(main, light).run("t")
        assertTrue(r is TaskState.Succeeded)
        assertEquals(1, light.requests.size)
        assertEquals(3, main.requests.size)
    }

    // At the step where the user interrupts, the goal must be re-understood: give the main model, not the lightweight model; then divide the work as usual
    @Test fun stepAfterUserSteerGoesToMain() = runTest {
        val main = Named("main", FakeModel(tools(call("phone_observe")), tools(call("phone_observe")), tools(call("phone_observe")), finish()))
        val light = Named("light", FakeModel(tools(call("phone_observe")), finish()))
        val inbox = RunInbox()
        // Step 3: The user interrupts when the lightweight model is reading the screen: the model request is not sent while the request is in progress, and the request will not be cancelled.
        val screen = object : com.hmx.assistant.core.screen.uistate.ScreenPort by FakeScreen() {
            private var sent = false
            override suspend fun snapshot(): ScreenSnapshot {
                if (!sent && light.requests.size == 1) { sent = true; inbox.steer("m1", "STEER_WORDS") }
                return ScreenSnapshot("s${light.requests.size}", "com.x", emptyList(), 1080, 2400)
            }
        }
        val sink = Events()
        val end = AgentLoop(main, toolDispatcher(screen), "BASE", sink = sink, flags = on, router = ModelRouter(main, light))
            .run(RunSpec(RunId("r1"), "t", "thread-1"), inbox)
        assertTrue("$end", end is TaskState.Succeeded)
        assertEquals(listOf("main", "main", "light", "main", "light_rejected", "main"),
            sink.list.filterIsInstance<RunEvent.ModelReply>().map { it.role })
        fun List<Message>.saidSteer() = flatMap { it.parts }.filterIsInstance<Part.Text>().any { "STEER_WORDS" in it.text }
        assertTrue("插话之后的那一步问的是主模型", main.requests[3].saidSteer())
        assertTrue(!light.requests[0].saidSteer())
    }
}
