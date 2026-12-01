package com.hmx.assistant.core.learn.replay

import com.hmx.assistant.core.action.ActionExecutor
import com.hmx.assistant.core.action.ActionRecorder
import com.hmx.assistant.core.safety.gate.ConfirmationGate
import com.hmx.assistant.core.safety.guard.OperationGuards
import com.hmx.assistant.core.run.record.RunSink
import com.hmx.assistant.core.screen.map.ScreenGraph
import com.hmx.assistant.core.screen.map.ScreenNode
import com.hmx.assistant.core.screen.map.Transition
import com.hmx.assistant.core.screen.map.TransitionEffect
import com.hmx.assistant.core.screen.uistate.ScreenPort
import com.hmx.assistant.core.assembly.toolDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayerScreenMapTest {
    private val graph = ScreenGraph("com.notes", mapOf(
        "home" to ScreenNode("home", "com.notes", anchors = mapOf("备忘录" to 1, "全部笔记" to 1)),
        "editor" to ScreenNode("editor", "com.notes", anchors = mapOf("新笔记" to 1, "完成" to 1)),
        "settings" to ScreenNode("settings", "com.notes", anchors = mapOf("设置" to 1),
            transitions = mapOf("s-h" to Transition("tap", "返回", TransitionEffect.NAVIGATED, "home", 1))),
    ))

    private fun replayer(s: ScreenPort, sink: RunSink = Events(), gate: suspend () -> Unit = {}) =
        toolDispatcher(s).also { it.captureTargets = true }.let { d ->
            Replayer(d, ActionExecutor(d, OperationGuards(), ConfirmationGate(), gate, ActionRecorder(sink)), gate = gate, sink = sink, graph = graph)
        }

    @Test fun completesWhenLandingOnExpectedScreen() = runTest {
        val s = Notes.screen()
        val out = replayer(s).run(RouteChoice(Notes.route(), listOf("今天天气不错")))
        assertEquals(ReplayOutcome.Completed(3), out)
    }

    @Test fun divergesWhenLandingOnWrongScreenAfterRetry() = runTest {
        val s = Notes.screen()
        // I clicked "New" but went to the settings page (changed=true, but landed on the wrong screen)
        s.pages["settings"] = listOf(ui("@e1", "text", "设置", listOf(0, 0, 999, 60), clickable = false))
        s.links["home" to "新建"] = "settings"
        val out = replayer(s).run(RouteChoice(Notes.route(), listOf("x")))
        assertTrue(out is ReplayOutcome.Diverged)
        val d = out as ReplayOutcome.Diverged
        assertEquals(1, d.done) // step 2 (tapping "New") does not match
        assertTrue(d.executed) // this step really was executed
        assertNotNull(d.screenMap)
        assertTrue(d.screenMap!!.contains("设置"))
        assertTrue(d.screenMap!!.contains("From this screen you can go to:")) // the handoff text includes "which screen it landed on + where to go from here"
    }
}
