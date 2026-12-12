package com.hmx.assistant.core.run

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RunProfileTest {
    private fun spec(capabilities: Set<String>? = null, readOnly: Boolean = false) =
        RunSpec(RunId("r"), "goal", "thread", capabilities = capabilities, readOnly = readOnly)

    @Test fun labelIsInferredFromEnabledToolsOnly() {
        assertEquals("chat", RunProfile.of(emptyList()).wire)
        assertEquals("chat", RunProfile.of(listOf("web_search", "memory_search")).wire)
        assertEquals("phone", RunProfile.of(listOf("phone_tap", "screen_read")).wire)
        assertEquals("web", RunProfile.of(listOf("web_navigate", "web_read")).wire)
        assertEquals("all", RunProfile.of(listOf("phone_tap", "web_read", "sandbox_run")).wire)
    }

    @Test fun chatKeepsTheDefaultCapabilitySet() {
        val original = spec()
        assertSame(original, RunProfile.Chat.applyTo(original))
    }

    @Test fun chatDoesNotWidenAnExistingRestriction() {
        val restricted = spec(capabilities = setOf("web"), readOnly = true)
        val applied = RunProfile.Chat.applyTo(restricted)
        assertEquals(setOf("web"), applied.capabilities)
        assertTrue(applied.readOnly)
    }

    @Test fun conditionCheckIsReadOnlyWebAndSandbox() {
        val applied = RunProfile.ConditionCheck.applyTo(spec())
        assertEquals(setOf("web", "sandbox"), applied.capabilities)
        assertTrue(applied.readOnly)
    }

    @Test fun applyingAProfileNeverClearsAnExistingReadOnlyFlag() {
        val applied = RunProfile.Chat.applyTo(spec(readOnly = true))
        assertTrue(applied.readOnly)
        assertNull(applied.capabilities)
        assertFalse(RunProfile.Chat.readOnly)
    }

    @Test fun applyingAnExplicitProfileKeepsOtherSpecFields() {
        val original = spec().copy(stepBudget = 7, tokenBudget = 1_000)
        val applied = RunProfile.ConditionCheck.applyTo(original)
        assertEquals("r", applied.id.value)
        assertEquals("goal", applied.goal)
        assertEquals(7, applied.stepBudget ?: -1)
        assertEquals(1_000L, applied.tokenBudget ?: -1L)
    }
}
