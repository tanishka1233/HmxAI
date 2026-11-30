package com.hmx.assistant.core.learn.replay

import com.hmx.assistant.core.action.ActionExecutor
import com.hmx.assistant.core.action.ActionRecorder
import com.hmx.assistant.core.assembly.toolDispatcher
import com.hmx.assistant.core.safety.gate.ConfirmationGate
import com.hmx.assistant.core.safety.guard.OperationGuards
import com.hmx.assistant.core.run.Attendance
import com.hmx.assistant.core.run.RunOrigin
import com.hmx.assistant.core.run.RunProvenance
import com.hmx.assistant.core.tool.ToolDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Remote (MCP), scheduled and other non-Ui sources also operate as normal playback routes (TaskRun are connected to routes for all sources.
 * The payment steps recorded in the route are all rejected at this time in these runs (#217's approval_unavailable),
 * Replayer should treat it as a failure to return the model, rather than throwing it away directly like the time AgentLoop repaired it.
 * "unexpected refusal" collapses the entire mission (RouteReplay's contract: problems with the route will not affect the mission).
 */
class ReplayerDeniedApprovalTest {
    @Test fun deniedPaymentStepHandsBackToTheModelInsteadOfCrashing() = runTest {
        val shop = listOf(
            ui("@e1", "text", "订单确认", listOf(0, 0, 999, 60), clickable = false),
            ui("@e2", "button", "确认支付", listOf(300, 800, 700, 900), rid = "n:id/pay"),
        )
        val s = PagedScreen(mapOf("shop" to shop), start = "shop").apply { pkg = "com.shop" }
        val step = RouteStep("phone_tap", "{}",
            Selector("button", "确认支付", "n:id/pay", listOf(300, 800, 700, 900), 0, true),
            Anchors("com.shop", listOf("订单确认", "确认支付")),
            Anchors("com.shop", listOf("已支付")))
        val route = Route("r-pay", "买{1}", 1, listOf("com.shop"), emptyMap(), listOf(step), lastUsedMs = 0)
        val sink = Events()
        val d: ToolDispatcher = toolDispatcher(s).also { it.captureTargets = true }
        // Replays using provenance: remote sources from this run are always rejected (see ApprovalPolicy)
        val executor = ActionExecutor(d, OperationGuards(), ConfirmationGate(), {}, ActionRecorder(sink),
            provenance = RunProvenance(RunOrigin.Mcp, Attendance.Unattended))
        val out = Replayer(d, executor, gate = {}, sink = sink).run(RouteChoice(route, listOf("矿泉水")))
        assertTrue("denied payment step should hand back to the model, got $out", out is ReplayOutcome.Diverged)
        assertTrue("the denied tap must not run", s.taps.isEmpty())
    }

    /** Comparison: The same route takes the existing confirmation_required path in Ui/ field operation, and returns the model as usual without crashing. */
    @Test fun confirmationRequiredStepStillStopsForConfirmation() = runTest {
        val shop = listOf(
            ui("@e1", "text", "订单确认", listOf(0, 0, 999, 60), clickable = false),
            ui("@e2", "button", "确认支付", listOf(300, 800, 700, 900), rid = "n:id/pay"),
        )
        val s = PagedScreen(mapOf("shop" to shop), start = "shop").apply { pkg = "com.shop" }
        val step = RouteStep("phone_tap", "{}",
            Selector("button", "确认支付", "n:id/pay", listOf(300, 800, 700, 900), 0, true),
            Anchors("com.shop", listOf("订单确认", "确认支付")),
            Anchors("com.shop", listOf("已支付")))
        val route = Route("r-pay", "买{1}", 1, listOf("com.shop"), emptyMap(), listOf(step), lastUsedMs = 0)
        val sink = Events()
        val d: ToolDispatcher = toolDispatcher(s).also { it.captureTargets = true }
        val executor = ActionExecutor(d, OperationGuards(), ConfirmationGate(), {}, ActionRecorder(sink))
        val out = Replayer(d, executor, gate = {}, sink = sink).run(RouteChoice(route, listOf("矿泉水")))
        assertTrue("UI replay should stop for confirmation, got $out", out is ReplayOutcome.StoppedForConfirmation)
        assertTrue(s.taps.isEmpty())
    }
}
