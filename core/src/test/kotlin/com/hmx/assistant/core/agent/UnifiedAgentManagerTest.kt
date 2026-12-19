package com.hmx.assistant.core.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UnifiedAgentManagerTest {
    private fun registry() = AgentRegistry(BuiltInAgents.all)

    @Test fun builtInsFormOneSharedEcosystemAcrossBothModes() {
        val reg = registry()
        val chat = reg.forMode(AssistantMode.Chat)
        val coding = reg.forMode(AssistantMode.Coding)
        assertEquals(BuiltInAgents.all.map { it.id }.toSet(), chat.map { it.id }.toSet())
        assertEquals(chat.map { it.id }, coding.map { it.id })
        assertNotNull(reg.get(BuiltInAgentIds.OPENCODE))
        assertNotNull(reg.get(BuiltInAgentIds.ASSISTANT))
        assertTrue(reg.get(BuiltInAgentIds.ASSISTANT)!!.supportsCapabilities(setOf("delegation", "memory")))
    }

    @Test fun registryRejectsCrossSourceIdConflictsAndAllowsSameSourceUpdates() {
        val reg = AgentRegistry()
        val builtIn = BuiltInAgents.openCode
        assertTrue(reg.register(builtIn) is AgentRegistration.Registered)
        val conflict = builtIn.copy(name = "Other", source = "untrusted")
        assertTrue(reg.register(conflict) is AgentRegistration.Conflict)
        val update = builtIn.copy(version = "2")
        val result = reg.register(update)
        assertTrue(result is AgentRegistration.Registered && result.replaced)
        assertEquals("2", reg.get(builtIn.id)!!.version)
        assertFalse(reg.unregister(builtIn.id, "untrusted"))
        assertTrue(reg.unregister(builtIn.id, builtIn.source))
        assertNull(reg.get(builtIn.id))
    }

    @Test fun manualSelectionAndCatalogDistinguishInstalledAndCompatible() {
        val reg = registry()
        val manager = AgentManager(reg, installed = { it.id != BuiltInAgentIds.OPENCODE })
        val candidate = manager.catalog(AssistantMode.Coding).first { it.definition.id == BuiltInAgentIds.OPENCODE }
        assertFalse(candidate.installed)
        assertTrue(candidate.compatibleWithMode)
        assertEquals("not-installed", candidate.unavailableReason)

        val request = AgentTaskRequest("c1", "implement parser", AssistantMode.Coding, requestedAgentId = BuiltInAgentIds.OPENCODE)
        val plan = manager.plan(request)
        assertTrue(plan is AgentPlan.Rejected && plan.reason == "not-installed")

        val installed = AgentManager(reg)
        val selected = installed.plan(request) as AgentPlan.Selected
        assertEquals(BuiltInAgentIds.OPENCODE, selected.definition.id)
        assertTrue(selected.manual)
    }

    @Test fun automaticDelegationMatchesSpecialistButDoesNotOverDelegateSmallTalk() {
        val manager = AgentManager(registry())
        val coding = manager.plan(AgentTaskRequest("c1", "Fix this bug and run tests", AssistantMode.Coding)) as AgentPlan.Selected
        assertEquals(BuiltInAgentIds.OPENCODE, coding.definition.id)
        assertEquals(BuiltInAgentIds.RESEARCHER, (manager.plan(
            AgentTaskRequest("c1", "Research this topic and cite sources", AssistantMode.Chat)
        ) as AgentPlan.Selected).definition.id)
        val plain = manager.plan(AgentTaskRequest("c1", "Hello, how are you?", AssistantMode.Chat)) as AgentPlan.Selected
        assertEquals(BuiltInAgentIds.ASSISTANT, plain.definition.id)
        assertFalse(plain.manual)
        val disabled = manager.plan(
            AgentTaskRequest("c1", "Fix this bug and run tests", AssistantMode.Coding, allowAutomaticDelegation = false)
        ) as AgentPlan.Selected
        assertEquals(BuiltInAgentIds.ASSISTANT, disabled.definition.id)
    }

    @Test fun modeRestrictionAndMissingCapabilityAreRejected() {
        val reg = AgentRegistry(BuiltInAgents.all)
        reg.register(AgentDefinition(
            id = "chat-only", name = "Chat only", description = "", role = "specialist",
            capabilities = setOf("chat"), modes = setOf(AssistantMode.Chat), source = "test",
        ))
        val manager = AgentManager(reg)
        val wrongMode = manager.plan(AgentTaskRequest("c1", "hello", AssistantMode.Coding, requestedAgentId = "chat-only"))
        assertTrue(wrongMode is AgentPlan.Rejected && wrongMode.reason == "incompatible-mode")
        val missing = manager.plan(AgentTaskRequest("c1", "hello", AssistantMode.Chat, requiredCapabilities = setOf("video-editing")))
        assertTrue(missing is AgentPlan.Rejected && missing.reason == "missing-capability")
    }

    @Test fun selfDelegationAndCyclesArePrevented() {
        val manager = AgentManager(registry())
        val self = manager.plan(
            AgentTaskRequest("c1", "continue", AssistantMode.Coding, requestedAgentId = BuiltInAgentIds.OPENCODE),
            parentAgentId = BuiltInAgentIds.OPENCODE,
        )
        assertTrue(self is AgentPlan.Rejected && self.reason == "self-delegation")

        val cycle = manager.plan(
            AgentTaskRequest("c1", "research", AssistantMode.Chat, requestedAgentId = BuiltInAgentIds.RESEARCHER),
            activeChain = listOf(BuiltInAgentIds.RESEARCHER, BuiltInAgentIds.ASSISTANT),
        )
        assertTrue(cycle is AgentPlan.Rejected && cycle.reason == "delegation-cycle")

        val auto = manager.plan(
            AgentTaskRequest("c1", "write a draft", AssistantMode.Chat, allowAutomaticDelegation = true),
            parentAgentId = BuiltInAgentIds.WRITER,
        ) as AgentPlan.Selected
        assertEquals(BuiltInAgentIds.ASSISTANT, auto.definition.id)
    }

    @Test fun runRecordsLifecycleAuditTokensAndLatency() = runTest {
        var now = 1_000L
        val manager = AgentManager(registry(), clock = { now }, idFactory = { "run-1" })
        val executor = AgentExecutor { plan, _, _ ->
            now = 1_500L
            assertEquals(BuiltInAgentIds.OPENCODE, plan.definition.id)
            AgentExecutionResult("patched 2 files", succeeded = true, inputTokens = 120, outputTokens = 30)
        }
        val snapshot = manager.run(
            AgentTaskRequest("c1", "fix the bug", AssistantMode.Coding, requestedAgentId = BuiltInAgentIds.OPENCODE),
            executor,
        )
        assertEquals(AgentRunStatus.Completed, snapshot.status)
        assertEquals("run-1", snapshot.runId)
        assertEquals(500L, snapshot.latencyMs)
        assertEquals(120, snapshot.inputTokens)
        assertEquals(30, snapshot.outputTokens)
        assertEquals("patched 2 files", snapshot.resultPreview)
        assertEquals(listOf("started", "completed"), manager.audit.value.map { it.event })
        assertEquals(AgentRunStatus.Completed, manager.status("run-1")!!.status)
        assertEquals(listOf("run-1"), manager.recentRuns("c1").map { it.runId })
    }

    @Test fun rejectedAndFailedRunsAreAuditedWithErrors() = runTest {
        val manager = AgentManager(registry())
        val rejected = manager.run(
            AgentTaskRequest("c1", "x", AssistantMode.Coding, requestedAgentId = "missing"),
            AgentExecutor { _, _, _ -> error("not called") },
        )
        assertEquals(AgentRunStatus.Rejected, rejected.status)
        assertEquals("unknown-agent", rejected.reason)

        val failed = manager.run(
            AgentTaskRequest("c1", "research", AssistantMode.Chat, requestedAgentId = BuiltInAgentIds.RESEARCHER),
            AgentExecutor { _, _, _ -> throw IllegalStateException("network down") },
        )
        assertEquals(AgentRunStatus.Failed, failed.status)
        assertEquals("network down", failed.error)
        assertEquals(listOf("rejected", "started", "failed"), manager.audit.value.map { it.event })
    }

    @Test fun promptInjectionKeepsDefaultChatUnchangedAndAddsSelectedModeAndAgent() {
        val base = "BASE SYSTEM PROMPT"
        assertEquals(base, AgentPrompts.inject(base, AssistantMode.Chat, null))
        val coding = AgentPrompts.inject(base, AssistantMode.Coding, null)
        assertTrue(coding.startsWith(base))
        assertTrue(coding.contains("Mode: Coding"))
        val specialist = AgentPrompts.inject(base, AssistantMode.Chat, BuiltInAgents.researcher)
        assertTrue(specialist.contains("Selected agent: Researcher"))
        assertTrue(specialist.contains("web-search"))
        assertFalse(specialist.contains("Mode: Coding"))
        val explicitDevice = AgentPrompts.inject(base, AssistantMode.Coding, BuiltInAgents.deviceOperator)
        assertTrue(explicitDevice.contains("Mode: Coding"))
        assertTrue(explicitDevice.contains("Selected agent: Device Operator"))
        assertTrue(explicitDevice.contains("device-control"))
    }

    @Test fun managerResolvesKnownUninstalledAgentWithoutCallingItUnknown() {
        val reg = AgentRegistry(BuiltInAgents.all.filterNot { it.id == BuiltInAgentIds.OPENCODE })
        val manager = AgentManager(
            reg,
            installed = { it.id != BuiltInAgentIds.OPENCODE },
            resolve = { id -> reg.get(id) ?: BuiltInAgents.all.firstOrNull { it.id == id } },
        )
        val plan = manager.plan(AgentTaskRequest("c1", "fix bug", AssistantMode.Coding, requestedAgentId = BuiltInAgentIds.OPENCODE))
        assertTrue(plan is AgentPlan.Rejected && plan.reason == "not-installed")
    }

    @Test fun cancellationIsCooperativeAndRecorded() = runTest {
        val manager = AgentManager(registry(), idFactory = { "cancel-me" })
        val entered = CompletableDeferred<Unit>()
        val never = CompletableDeferred<AgentExecutionResult>()
        val executor = AgentExecutor { _, _, _ ->
            entered.complete(Unit)
            never.await()
        }
        val id = manager.start(
            backgroundScope,
            AgentTaskRequest("c1", "research", AssistantMode.Chat, requestedAgentId = BuiltInAgentIds.RESEARCHER),
            executor,
        )
        runCurrent()
        assertTrue(entered.isCompleted)
        assertEquals(AgentRunStatus.Running, manager.status(id)!!.status)
        assertTrue(manager.cancel(id))
        advanceUntilIdle()
        assertEquals(AgentRunStatus.Cancelled, manager.status(id)!!.status)
        assertEquals("cancelled", manager.audit.value.last().event)
    }
}
