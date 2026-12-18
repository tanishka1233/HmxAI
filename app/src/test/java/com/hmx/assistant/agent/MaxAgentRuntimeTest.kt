package com.hmx.assistant.agent

import com.hmx.assistant.core.agent.AgentPlan
import com.hmx.assistant.core.agent.AgentTaskRequest
import com.hmx.assistant.core.agent.AssistantMode
import com.hmx.assistant.core.agent.BuiltInAgentIds
import com.hmx.assistant.core.agent.BuiltInAgents
import com.hmx.assistant.opencode.OpenCodeInstallState
import com.hmx.assistant.opencode.OpenCodeModel
import com.hmx.assistant.opencode.OpenCodeServerState
import com.hmx.assistant.opencode.OpenCodeUiState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MaxAgentRuntimeTest {
    private fun model(id: String, name: String, free: Boolean) =
        OpenCodeModel(id = id, modelID = id, providerID = "opencode-zen", name = name, free = free, context = 128_000L)

    @Test fun openCodeRegistersDynamicallyOnlyWhenInstalledAndExposesStatusSeparately() {
        val state = MutableStateFlow(OpenCodeUiState())
        val runtime = MaxAgentRuntime(openCodeState = { state.value })

        assertNull(runtime.registry.get(BuiltInAgentIds.OPENCODE))
        val initial = runtime.catalog(AssistantMode.Chat, null)
        assertTrue(initial.available)
        assertNull(initial.selectedId)
        assertEquals("MAX Assistant", initial.selectedName)
        assertNull(initial.statusNote)
        val notInstalled = initial.options.first { it.id == BuiltInAgentIds.OPENCODE }
        assertFalse(notInstalled.installed)
        assertTrue(notInstalled.compatible)
        assertEquals("not-installed", runtime.catalog(AssistantMode.Coding, BuiltInAgentIds.OPENCODE).statusNote)
        val rejected = runtime.manager.plan(
            AgentTaskRequest("c1", "fix the bug", AssistantMode.Coding, requestedAgentId = BuiltInAgentIds.OPENCODE)
        )
        assertTrue(rejected is AgentPlan.Rejected && rejected.reason == "not-installed")

        val free = model("big-pickle", "Big Pickle", free = true)
        val paid = model("paid-model", "Paid Model", free = false)
        state.value = OpenCodeUiState(
            install = OpenCodeInstallState(installed = true, version = "1.2.3", installedAt = 42L),
            server = OpenCodeServerState.Running("1.2.3"),
            models = listOf(free, paid),
            model = paid,
            tokensIn = 120L,
            tokensOut = 30L,
            cost = 0.25,
        )

        // The manager refreshes dynamic registration before planning even if no catalog call happened yet.
        val selected = runtime.manager.plan(
            AgentTaskRequest("c1", "fix the bug", AssistantMode.Coding, requestedAgentId = BuiltInAgentIds.OPENCODE)
        )
        assertTrue(selected is AgentPlan.Selected)
        assertEquals(BuiltInAgentIds.OPENCODE, (selected as AgentPlan.Selected).definition.id)
        assertNotNull(runtime.registry.get(BuiltInAgentIds.OPENCODE))
        assertEquals("1.2.3", runtime.registry.get(BuiltInAgentIds.OPENCODE)!!.version)

        val ui = runtime.catalog(AssistantMode.Coding, BuiltInAgentIds.OPENCODE)
        assertTrue(ui.selectedInstalled)
        assertTrue(ui.selectedCompatible)
        assertEquals("OpenCode", ui.selectedName)
        assertNull(ui.statusNote)
        val openCode = ui.options.first { it.id == BuiltInAgentIds.OPENCODE }
        assertTrue(openCode.installed)
        assertTrue(openCode.compatible)
        assertTrue(openCode.serverRunning)
        assertEquals(2, openCode.availableModels)
        assertEquals(1, openCode.freeModels)
        assertEquals("Paid Model", openCode.selectedModel)
        assertEquals(120L, openCode.tokensIn)
        assertEquals(30L, openCode.tokensOut)
        assertEquals(BuiltInAgents.all.map { it.id }.toSet(), ui.options.mapNotNull { it.id }.toSet())
        assertTrue(ui.options.filter { it.id != null }.all { it.compatible })

        // Removing the installation unregisters OpenCode instead of leaving a stale installed entry.
        state.value = OpenCodeUiState()
        val afterUninstall = runtime.catalog(AssistantMode.Chat, null)
        assertNull(runtime.registry.get(BuiltInAgentIds.OPENCODE))
        assertFalse(afterUninstall.options.first { it.id == BuiltInAgentIds.OPENCODE }.installed)
        val gone = runtime.manager.plan(
            AgentTaskRequest("c1", "continue coding", AssistantMode.Coding, requestedAgentId = BuiltInAgentIds.OPENCODE)
        )
        assertTrue(gone is AgentPlan.Rejected && gone.reason == "not-installed")
    }

    @Test fun catalogKeepsAutomaticModeAndInstalledAgentChoicesSeparate() {
        val runtime = MaxAgentRuntime(openCodeState = {
            OpenCodeUiState(
                install = OpenCodeInstallState(true, "1.2.3", 1L),
                server = OpenCodeServerState.Stopped,
                models = emptyList(),
            )
        })
        val chat = runtime.catalog(AssistantMode.Chat, null)
        val coding = runtime.catalog(AssistantMode.Coding, null)
        assertEquals(AssistantMode.Chat, chat.mode)
        assertEquals(AssistantMode.Coding, coding.mode)
        assertNull(chat.selectedId)
        assertNull(coding.selectedId)
        assertEquals(chat.options.map { it.id }, coding.options.map { it.id })
        val openCode = coding.options.first { it.id == BuiltInAgentIds.OPENCODE }
        assertTrue(openCode.installed)
        assertFalse(openCode.serverRunning)
        assertEquals(0, openCode.availableModels)
        assertNull(openCode.selectedModel)
        // No model/provider credentials are claimed from installation alone.
        assertEquals(0L, openCode.tokensIn)
    }
}
