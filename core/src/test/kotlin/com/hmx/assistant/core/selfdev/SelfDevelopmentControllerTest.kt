package com.hmx.assistant.core.selfdev

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfDevelopmentControllerTest {
    private class FakeWorkspace(
        override val branch: String,
        val files: MutableMap<String, String> = linkedMapOf(),
    ) : IsolatedWorkspace {
        override fun read(path: String): String? = files[path]
        override fun write(path: String, content: String) { files[path] = content }
        override fun restore(path: String, original: String?) {
            if (original == null) files.remove(path) else files[path] = original
        }
        override fun remove(path: String) { files.remove(path) }
    }

    private fun request(
        branch: String = "feature/self-dev-test",
        files: Map<String, String> = mapOf("core/Example.kt" to "new"),
        validation: List<String> = listOf("./gradlew :core:test"),
    ) = SelfDevelopmentRequest(
        summary = "Improve prompt selection", branch = branch, baseCommit = "abc123",
        isolationPath = "/tmp/opencode/worktrees/self-dev", files = files,
        validationCommands = validation, rollbackPlan = "git worktree remove + branch reset to abc123",
    )

    @Test fun proposalRequiresIsolationBranchValidationAndRollback() {
        val controller = SelfDevelopmentController(clock = { 1L })
        assertTrue(controller.record(
            controller.propose(request(branch = "main")).request.id
        )!!.status is SelfDevelopmentStatus.Rejected)
        assertTrue(controller.propose(request(validation = emptyList())).status is SelfDevelopmentStatus.Rejected)
        assertTrue(controller.propose(SelfDevelopmentRequest(
            summary = "x", branch = "feature/x", baseCommit = "abc", isolationPath = "/tmp/w",
            files = mapOf("a" to "b"), validationCommands = listOf("test"), rollbackPlan = "",
        )).status is SelfDevelopmentStatus.Rejected)
        val safe = controller.propose(request())
        assertTrue(safe.status is SelfDevelopmentStatus.Proposed)
        assertEquals("proposed", safe.audit.single().event)
    }

    @Test fun guardBlocksSecurityCredentialSpendExfiltrationAndUntrustedInstallChanges() {
        val guard = SelfDevelopmentGuard
        assertFalse(guard.evaluate(request().copy(touchesSigningOrCredentials = true)).allowed)
        assertFalse(guard.evaluate(request().copy(bypassesAndroidPermissions = true)).allowed)
        assertFalse(guard.evaluate(request().copy(installsUntrustedSoftware = true)).allowed)
        assertFalse(guard.evaluate(request().copy(spendsMoney = true)).allowed)
        assertFalse(guard.evaluate(request().copy(hidesActionsFromUser = true)).allowed)
        assertFalse(guard.evaluate(request().copy(exfiltratesData = true)).allowed)
        assertFalse(guard.evaluate(request().copy(changesProductionDirectly = true)).allowed)
        assertFalse(guard.evaluate(request(files = mapOf("../escape.kt" to "x"))).allowed)
        assertFalse(guard.evaluate(request(files = mapOf("/etc/hosts" to "x"))).allowed)
        assertTrue(guard.evaluate(request()).allowed)
    }

    @Test fun applyNeedsExplicitUserApprovalAndMatchingIsolatedBranch() {
        val controller = SelfDevelopmentController(clock = { 10L })
        val record = controller.propose(request())
        val workspace = FakeWorkspace("feature/self-dev-test", mutableMapOf("core/Example.kt" to "old"))
        assertEquals(SelfDevelopmentStatus.Proposed, controller.apply(record.request.id, workspace, userApproved = false).status)
        assertEquals("old", workspace.files["core/Example.kt"])
        val wrong = controller.propose(request())
        val wrongBranch = controller.apply(wrong.request.id, FakeWorkspace("main"), userApproved = true)
        assertTrue(wrongBranch.status is SelfDevelopmentStatus.Rejected)
        assertEquals("old", workspace.files["core/Example.kt"])
        val applied = controller.apply(record.request.id, workspace, userApproved = true)
        assertEquals(SelfDevelopmentStatus.Applied, applied.status)
        assertEquals("new", workspace.files["core/Example.kt"])
        assertTrue(applied.audit.any { it.event == "applied" })
    }

    @Test fun failedValidationRollsBackAndAuditsEvidence() {
        val controller = SelfDevelopmentController(clock = { 20L })
        val record = controller.propose(request())
        val workspace = FakeWorkspace("feature/self-dev-test", mutableMapOf("core/Example.kt" to "old"))
        controller.apply(record.request.id, workspace, userApproved = true)
        val rolled = controller.validate(record.request.id, ValidationOutcome(false, "unit tests failed"))
        assertEquals(SelfDevelopmentStatus.RolledBack, rolled.status)
        assertEquals("old", workspace.files["core/Example.kt"])
        assertTrue(rolled.audit.last().detail.contains("unit tests failed"))
    }

    @Test fun successfulValidationKeepsPatchAndManualRollbackRestoresFiles() {
        val controller = SelfDevelopmentController(clock = { 30L })
        val record = controller.propose(request(files = mapOf("core/Example.kt" to "new", "core/New.kt" to "added")))
        val workspace = FakeWorkspace("feature/self-dev-test", mutableMapOf("core/Example.kt" to "old"))
        controller.apply(record.request.id, workspace, userApproved = true)
        val validated = controller.validate(record.request.id, ValidationOutcome(true, "CI green"))
        assertEquals(SelfDevelopmentStatus.Validated, validated.status)
        assertEquals("new", workspace.files["core/Example.kt"])
        assertEquals("added", workspace.files["core/New.kt"])
        val rolled = controller.rollback(record.request.id, "user requested undo")
        assertEquals(SelfDevelopmentStatus.RolledBack, rolled.status)
        assertEquals("old", workspace.files["core/Example.kt"])
        assertFalse("core/New.kt" in workspace.files)
        assertEquals("rolled-back", rolled.audit.last().event)
    }
}
