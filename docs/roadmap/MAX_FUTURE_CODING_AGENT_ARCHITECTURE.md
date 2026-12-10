# MAX Future Coding Agent Architecture

> **Status:** deferred architecture record only. No coding feature was
> implemented. C1-C8 are **not** scheduled in the current JARVIS-first plan.
> Static inspection of `main` at `45deab4`.
>
> **Detail:** `docs/roadmap/MAX_CODING_AGENT_FEASIBILITY.md`,
> `docs/roadmap/MAX_CODING_WORKSPACE_PLAN.md`,
> `docs/roadmap/MAX_SECURITY_AND_EXECUTION_ARCHITECTURE.md`,
> `docs/roadmap/MAX_REFERENCE_REPOSITORY_ANALYSIS.md`.

## 1. Decision

The coding agent remains part of the long-term vision, but it is **not the
current product priority**. MAX should preserve the architecture that makes it
possible and avoid building a second execution or orchestration system.

Current priority: JARVIS-first personal assistant, mobile autonomy, voice, memory,
proactive help and reliability.

Coding extension: planned, bounded, and only after the trust, workspace and
security foundations are done.

## 2. What is already reusable

| Need | Existing asset |
|---|---|
| Orchestration | `AgentLoop`, run stages, cancellation, budgets |
| Tools | `ToolRegistry`, `Capability`, capability groups |
| Sandbox | Alpine rootfs, native launcher, `SandboxPaths`, `WorkspaceFileGate` |
| Terminal | `TerminalHub`, `TerminalActivity` |
| File viewing | `FileViewerActivity` |
| Project binding | `ProjectStore`, `WorkspaceResolver` |
| Evidence | `EvidenceLog`, run records, `Redactor` |
| Subagents | `SpawnAgent` |
| Providers | shared model router and adapters |

The future coding agent is a **run profile** plus coding tools, not a new app or
runtime.

## 3. Preserved extension points

1. **Capability group:** a coding capability group that exposes file, search,
   patch, git and check tools only for the coding profile.
2. **Run profile:** plan mode (read-only) and act mode (write, approval, checks).
3. **Write path:** reuse the hash-checked write behavior; add patch application.
4. **Workspace:** reuse the project/conversation sandbox; add a code surface.
5. **Security tiers:** reuse the observe/write/execute/network/device model; the
   coding profile never gets device/root by default.
6. **Evidence:** every check result and diff is attributable to a run.
7. **Subagents:** scoped read-only exploration only.

## 4. Not built now

- Repository map.
- Code editor and diff review UI.
- Patch/apply tool and checkpoints.
- Structured check runner.
- Coding run profile and budgets.
- Coding evaluation set.

These are the C1-C8 milestones in `docs/roadmap/MAX_UPDATED_MASTER_ROADMAP.md`,
kept as a future phase.

## 5. Preconditions before coding work starts

1. Phase 3 trust is complete and merged: confidence UX, loop detection, tool
   schema validation.
2. The JARVIS-first assistant is stable on device.
3. The workspace and permission plans are implemented enough to host a code
   surface safely.
4. The security model (tiers, command policy, audit, checkpoint) is in place.
5. A licensing review is complete for any reference-derived code.

## 6. What must not happen

- A second agent loop or coding runtime.
- A coding IDE that distracts from the assistant priority.
- Unrestricted device shell for coding.
- Auto-apply by default.
- Copying LGPL source into the Apache-2.0 application.
- New dangerous permissions or exported components for coding.
- Rust or a JavaScript runtime without a measured requirement.

## 7. Relationship to self-development

Self-development (see `docs/roadmap/MAX_SELF_DEVELOPMENT_ARCHITECTURE.md`) depends
on the coding workspace for safe code changes. That is another reason to keep the
extension points clean now and implement the workspace later, after the assistant
core is stable.

## 8. Decisions

| Proposal | Decision |
|---|---|
| Preserve coding extension points | **APPROVE** |
| Keep coding out of the current priority | **APPROVE** |
| Implement C1-C8 now | **REJECT** |
| Build a separate coding app/runtime | **REJECT** |
| Start coding work before trust/security gates | **REJECT** |
| Revisit after JARVIS-first milestones | **DEFER** |
