package com.hmx.assistant.core.selfdev

import java.util.UUID

/**
 * Structured request for a controlled self-development change. The controller never runs shell commands or touches
 * Android permissions; it only permits an isolated, user-approved, validated, auditable, reversible patch.
 */
data class SelfDevelopmentRequest(
    val id: String = UUID.randomUUID().toString(),
    val summary: String,
    val branch: String,
    val baseCommit: String,
    val isolationPath: String,
    val files: Map<String, String>,
    val validationCommands: List<String>,
    val rollbackPlan: String,
    val touchesSigningOrCredentials: Boolean = false,
    val bypassesAndroidPermissions: Boolean = false,
    val installsUntrustedSoftware: Boolean = false,
    val spendsMoney: Boolean = false,
    val hidesActionsFromUser: Boolean = false,
    val exfiltratesData: Boolean = false,
    val changesProductionDirectly: Boolean = false,
)

data class SelfDevelopmentDecision(val allowed: Boolean, val code: String, val detail: String)

sealed interface SelfDevelopmentStatus {
    data object Proposed : SelfDevelopmentStatus
    data object Approved : SelfDevelopmentStatus
    data object Applied : SelfDevelopmentStatus
    data object Validated : SelfDevelopmentStatus
    data object RolledBack : SelfDevelopmentStatus
    data class Rejected(val decision: SelfDevelopmentDecision) : SelfDevelopmentStatus
}

data class ValidationOutcome(val passed: Boolean, val evidence: String)

data class SelfDevelopmentRecord(
    val request: SelfDevelopmentRequest,
    val status: SelfDevelopmentStatus,
    val audit: List<SelfDevelopmentAudit>,
)

data class SelfDevelopmentAudit(val atMs: Long, val event: String, val detail: String)

/** Injected isolated checkout used by the controller; real deployments bind this to a temporary worktree. */
interface IsolatedWorkspace {
    val branch: String
    fun read(path: String): String?
    fun write(path: String, content: String)
    fun restore(path: String, original: String?)
    fun remove(path: String)
}

/** Guardrails evaluated before any patch can be applied. */
object SelfDevelopmentGuard {
    private val PROTECTED_BRANCHES = setOf("main", "master", "trunk")

    fun evaluate(request: SelfDevelopmentRequest): SelfDevelopmentDecision {
        if (request.summary.isBlank()) return SelfDevelopmentDecision(false, "missing-summary", "A change summary is required")
        if (request.branch.isBlank() || request.branch.lowercase() in PROTECTED_BRANCHES || request.branch.startsWith("refs/heads/main")) {
            return SelfDevelopmentDecision(false, "protected-branch", "Self-development must use a dedicated feature branch, never main/master")
        }
        if (request.isolationPath.isBlank()) {
            return SelfDevelopmentDecision(false, "not-isolated", "An isolated workspace/worktree path is required")
        }
        if (request.baseCommit.isBlank()) {
            return SelfDevelopmentDecision(false, "missing-base", "A base commit is required for audit and rollback")
        }
        if (request.files.isEmpty()) {
            return SelfDevelopmentDecision(false, "empty-change", "At least one file change is required")
        }
        for (path in request.files.keys) {
            if (path.startsWith("/") || path.contains("..") || path.contains('\\')) {
                return SelfDevelopmentDecision(false, "unsafe-path", "File path must stay inside the isolated workspace: $path")
            }
        }
        if (request.validationCommands.isEmpty() || request.validationCommands.any { it.isBlank() }) {
            return SelfDevelopmentDecision(false, "missing-validation", "A validation plan is required before applying changes")
        }
        if (request.rollbackPlan.isBlank()) {
            return SelfDevelopmentDecision(false, "missing-rollback", "An explicit rollback plan is required")
        }
        if (request.touchesSigningOrCredentials) {
            return SelfDevelopmentDecision(false, "signing-or-credentials", "Self-development cannot change signing keys or credentials")
        }
        if (request.bypassesAndroidPermissions) {
            return SelfDevelopmentDecision(false, "permission-bypass", "Self-development cannot bypass Android permissions or security boundaries")
        }
        if (request.installsUntrustedSoftware) {
            return SelfDevelopmentDecision(false, "untrusted-install", "Self-development cannot install untrusted software or packages")
        }
        if (request.spendsMoney) {
            return SelfDevelopmentDecision(false, "paid-spend", "Self-development cannot trigger automatic paid spending")
        }
        if (request.hidesActionsFromUser) {
            return SelfDevelopmentDecision(false, "hidden-action", "Self-development must remain visible and auditable to the user")
        }
        if (request.exfiltratesData) {
            return SelfDevelopmentDecision(false, "exfiltration", "Self-development cannot send user data outside the workspace")
        }
        if (request.changesProductionDirectly) {
            return SelfDevelopmentDecision(false, "production-write", "Self-development must not alter production or published branches directly")
        }
        return SelfDevelopmentDecision(true, "allowed", "Isolated, validated, reversible change may be proposed")
    }
}

/**
 * Deterministic controller for the controlled self-improvement loop: propose -> explicit user approval -> apply in an
 * isolated workspace -> validate -> keep or roll back. Every transition is audited.
 */
class SelfDevelopmentController(
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val records = LinkedHashMap<String, SelfDevelopmentRecord>()
    private val workspaces = HashMap<String, IsolatedWorkspace>()
    private val originals = HashMap<String, Map<String, String?>>()

    fun propose(request: SelfDevelopmentRequest): SelfDevelopmentRecord {
        val decision = SelfDevelopmentGuard.evaluate(request)
        val status = if (decision.allowed) SelfDevelopmentStatus.Proposed else SelfDevelopmentStatus.Rejected(decision)
        val record = SelfDevelopmentRecord(
            request = request,
            status = status,
            audit = listOf(SelfDevelopmentAudit(clock(), if (decision.allowed) "proposed" else "rejected", decision.detail)),
        )
        records[request.id] = record
        return record
    }

    fun record(id: String): SelfDevelopmentRecord? = records[id]

    /** Apply only after explicit user approval and only to the isolation branch requested. */
    fun apply(id: String, workspace: IsolatedWorkspace, userApproved: Boolean): SelfDevelopmentRecord {
        val record = records[id] ?: error("Unknown self-development request $id")
        if (record.status !is SelfDevelopmentStatus.Proposed) return record
        if (!userApproved) {
            // Keep the proposal pending so it can still be approved later; only record the denied apply attempt.
            return record.withStatus(SelfDevelopmentStatus.Proposed, "approval-required", "explicit user approval missing")
        }
        if (workspace.branch != record.request.branch) {
            return record.withStatus(SelfDevelopmentStatus.Rejected(
                SelfDevelopmentDecision(false, "branch-mismatch", "Workspace branch must match the isolated request branch")
            ), "rejected", "workspace branch ${workspace.branch} did not match ${record.request.branch}")
        }
        val before = record.request.files.keys.associateWith { workspace.read(it) }
        try {
            record.request.files.forEach { (path, content) -> workspace.write(path, content) }
        } catch (e: Exception) {
            restore(workspace, before)
            return record.withStatus(SelfDevelopmentStatus.RolledBack, "apply-failed", e.message ?: "workspace write failed")
        }
        workspaces[id] = workspace
        originals[id] = before
        return record.withStatus(SelfDevelopmentStatus.Applied, "applied", "applied ${record.request.files.size} file(s) on ${record.request.branch}")
    }

    /** Record validation evidence. Failed validation rolls the workspace back automatically. */
    fun validate(id: String, outcome: ValidationOutcome): SelfDevelopmentRecord {
        val record = records[id] ?: error("Unknown self-development request $id")
        if (record.status !is SelfDevelopmentStatus.Applied) return record
        if (outcome.passed) {
            return record.withStatus(SelfDevelopmentStatus.Validated, "validated", outcome.evidence.take(240))
        }
        val workspace = workspaces[id]
        val before = originals[id].orEmpty()
        if (workspace != null) restore(workspace, before)
        return record.withStatus(SelfDevelopmentStatus.RolledBack, "validation-failed", "validation failed; rolled back: ${outcome.evidence.take(200)}")
    }

    /** Roll back manually at any time after apply. */
    fun rollback(id: String, reason: String = "manual rollback"): SelfDevelopmentRecord {
        val record = records[id] ?: error("Unknown self-development request $id")
        if (record.status !is SelfDevelopmentStatus.Applied && record.status !is SelfDevelopmentStatus.Validated) return record
        val workspace = workspaces[id]
        if (workspace != null) restore(workspace, originals[id].orEmpty())
        return record.withStatus(SelfDevelopmentStatus.RolledBack, "rolled-back", reason)
    }

    private fun restore(workspace: IsolatedWorkspace, before: Map<String, String?>) {
        before.forEach { (path, original) ->
            if (original == null) workspace.remove(path) else workspace.restore(path, original)
        }
    }

    private fun SelfDevelopmentRecord.withStatus(status: SelfDevelopmentStatus, event: String, detail: String): SelfDevelopmentRecord {
        val updated = copy(status = status, audit = audit + SelfDevelopmentAudit(clock(), event, detail))
        records[request.id] = updated
        return updated
    }
}
