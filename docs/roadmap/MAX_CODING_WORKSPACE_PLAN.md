# MAX Coding Workspace Plan

> **Status:** planning document only. No UI, activity, navigation, Gradle or
> resource file was changed. Static inspection of branch `main` at `45deab4`.
>
> **Related:** `docs/roadmap/MAX_CODING_AGENT_FEASIBILITY.md`,
> `docs/roadmap/MAX_REFERENCE_REPOSITORY_ANALYSIS.md`,
> `docs/roadmap/MAX_SECURITY_AND_EXECUTION_ARCHITECTURE.md`.

## 1. Recommendation in one sentence

Add a **focused coding workspace inside the existing MAX app**, layered on the
project/sandbox model that already exists, instead of building a separate IDE app
or cloning a desktop IDE.

Decision: **APPROVE WITH MODIFICATIONS** — hybrid workspace, mobile-first, with a
read-only start and diff review before any write.

## 2. What exists today

| Area | Current state | Consequence |
|---|---|---|
| Chat | Full agent chat with tools, memory, approvals. | The workspace entry point should live beside chat. |
| Projects | `ProjectStore` and `WorkspaceResolver` bind a conversation to a project workspace. | A workspace already has an owner and a sandbox path. |
| Files | File library, device browser and a read-only viewer. | Reuse the viewer and file APIs; add editing. |
| Terminal | `TerminalHub` and `TerminalActivity` provide a real PTY in the sandbox. | Reuse it as the workspace terminal panel. |
| Sandbox | Alpine rootfs with git/python/node, path gate and native launcher. | Build/test/edit run in the existing sandbox. |
| Diff | No code diff or patch review UI. | New, but small if scoped to unified diff. |
| Editor | No code editor with save/conflict handling. | New, start read-only then add editing. |

## 3. Workspace shape

### Phone

Single column, bottom navigation between surfaces:

1. **Files** — project tree, recent files, search.
2. **Editor** — one file, line numbers, syntax highlight, save/approve.
3. **Changes** — diff list, per-file review, accept/reject.
4. **Checks** — latest command/test output, pass/fail, re-run.
5. **Terminal** — existing PTY, opened as a sheet.

A small top bar shows the project name, branch (if git), model, and sandbox
status (network off/on, command budget).

### Tablet / foldable

Two panes: tree + editor, with Changes/Checks/Terminal as a bottom sheet or side
panel. Do not build a three-column desktop clone.

### Entry points

- From a chat message: "Open in workspace" for a file or project.
- From the project menu: "Code workspace".
- From a file: "Edit" (if the file is inside a writable workspace).
- From a failed check: "Open failing test".

The workspace is **not** a second app and has no separate account, provider or
memory. It shares the active conversation's project and sandbox.

## 4. Screen plan

| Screen | Purpose | First version | Later |
|---|---|---|---|
| Workspace home | Project, branch, recent files, changed files, recent runs. | Read-only summary. | Quick actions. |
| File tree | Navigate the project with ignore rules. | Lazy tree, search. | Rename/move with approval. |
| Editor | View and edit a text file. | Read-only + copy. | Edit, save, conflict check. |
| Changes | Review the agent's diff. | Unified diff, per-file collapse. | Accept/reject hunks, checkpoint rollback. |
| Checks | See build/test/lint results. | Raw output with pass/fail guess. | Structured parser, re-run. |
| Terminal | Run commands directly. | Existing terminal. | Workspace-scoped session. |
| Run history | See what the agent did. | List of runs and files touched. | Rollback from a checkpoint. |

## 5. Reuse map

Reuse, do not duplicate:

- Project/workspace binding: `WorkspaceResolver` and `ProjectStore`.
- File access and path safety: `SandboxPaths` and `WorkspaceFileGate`.
- File viewing: `FileViewerActivity` as the base for the read-only mode.
- Terminal: `TerminalHub` and `TerminalActivity`.
- Agent execution: `AgentLoop`, `ToolRegistry`, `SpawnAgent`.
- Evidence and change tracking: `EvidenceLog` and run records.
- Redaction: `Redactor` for previews and logs.
- Approvals: the existing confirmation path, extended with a command tier.

New components (proposed names, not yet created):

- A workspace activity/host that owns navigation between the surfaces.
- A file tree model with ignore rules and lazy loading.
- An editor state holder with dirty tracking and hash-based conflict detection.
- A diff model and diff renderer for unified patches.
- A check-result parser with a small set of adapters (Gradle, npm, pytest, generic).
- A checkpoint store that snapshots changed files before a multi-file apply.

## 6. Editing model

1. Open file read-only and show its hash.
2. Enter edit mode explicitly.
3. On save, send the original hash. If the file changed on disk, refuse and show
   the conflict instead of overwriting.
4. For agent edits, show the diff first, then apply atomically.
5. Before a multi-file apply, create a checkpoint of the affected files.
6. Offer "revert this change" from the Changes screen.

This preserves the existing hash-checked write behavior and adds a visible,
reversible path.

## 7. Mobile UX rules

Following the project's design guidance:

- Calm, dense, professional layout; no decorative gradients or glass panels.
- Monospace for code, a clear sans for UI; consistent spacing scale.
- Strong hierarchy: project, file, change, result.
- Touch targets at least the platform minimum; no tiny icon-only actions.
- Dark and light themes; code colors must pass contrast.
- No nested cards; use dividers and surface levels.
- Motion only for state change (save, apply, run finished); no idle animation.
- Works on small screens and with large font settings.
- Do not force a desktop IDE layout onto a phone.

## 8. Performance plan

| Risk | Mitigation |
|---|---|
| Large file tree janks | Lazy children, background listing, cap visible nodes. |
| Huge file in editor | Hard size cap; open with "view large file" mode. |
| Diff of a large patch | Virtualize lines; collapse unchanged regions. |
| Long command output | Keep head/tail, store full output in the run record. |
| Memory pressure | Release editor buffers when leaving; no repo-wide cache. |
| Battery/thermal | No background indexing; checks run on demand. |

## 9. Security touchpoints

- Workspace writes obey the sandbox path gate; no path escapes.
- The editor cannot open files outside the project root.
- Secrets in files are not previewed into model context automatically.
- Commands run under the existing launcher policy; the UI shows network and
  approval state before a run.
- A "read-only workspace" switch exists for reviewing untrusted code.

See `docs/roadmap/MAX_SECURITY_AND_EXECUTION_ARCHITECTURE.md` for the full model.

## 10. Delivery order

| Step | Deliverable | Depends on | Risk |
|---|---|---|---|
| W1 | Workspace host + file tree + read-only viewer reuse | Nothing | Low |
| W2 | Read-only diff view for agent changes | W1, diff model | Low |
| W3 | Editor with hash-checked save | W2 | Medium |
| W4 | Checks panel + structured result parser | W1 | Medium |
| W5 | Patch apply + checkpoint + rollback | W2, W3 | Medium |
| W6 | Accept/reject hunks and run history | W5 | Medium |

Do not start W3 before W2 is usable; review is more valuable than editing on a
phone.

## 11. What is explicitly out of scope

- A full desktop IDE, debugger, or language-server IDE experience.
- Extensions/marketplace.
- Multi-window desktop mode.
- A separate coding app with its own account or billing.
- Cloud sync of code.
- Running arbitrary device-level commands from the workspace.

## 12. Decisions

| Proposal | Decision |
|---|---|
| Add an in-app coding workspace | **APPROVE WITH MODIFICATIONS** |
| Reuse the project/sandbox/terminal model | **APPROVE** |
| Start read-only and add diff review first | **APPROVE** |
| Add hash-checked editing and checkpoints | **APPROVE** |
| Build a separate IDE app | **REJECT** |
| Clone a desktop IDE layout on phones | **REJECT** |
| Full debugger and extension marketplace | **DEFER** |
