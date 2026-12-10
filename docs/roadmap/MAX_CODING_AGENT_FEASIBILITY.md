# MAX Coding Agent Feasibility

> **Status:** research and decision record only. No source, Gradle, schema, CI or
> dependency was changed. Static inspection of branch `main` at commit `45deab4`.
> No build and no device test was run for this document.
>
> **Related:** `docs/roadmap/MAX_POLYGLOT_ARCHITECTURE_ANALYSIS.md`,
> `docs/roadmap/MAX_REFERENCE_REPOSITORY_ANALYSIS.md`,
> `docs/roadmap/MAX_CODING_WORKSPACE_PLAN.md`,
> `docs/roadmap/MAX_SECURITY_AND_EXECUTION_ARCHITECTURE.md`.

## 1. Question

Can MAX become a useful autonomous coding agent on a phone, without becoming a
second product, without unrestricted shell access, and without duplicating the
agent loop, memory, providers or safety layer that already exist?

Short answer: **yes for assisted coding inside the existing sandbox; no for a
fully autonomous, unrestricted "build anything" agent on the device by default.**
The honest framing is "a careful pair programmer that can read, search, edit,
run tests in a sandbox and show a diff", not "an unattended senior engineer".

## 2. What MAX already has

The coding agent does not start from zero. These parts already exist and should
be reused, not rebuilt:

| Existing part | Role for a coding agent |
|---|---|
| `AgentLoop` and the run stage pipeline | ReAct-style loop, cancellation, confirmations, retries. |
| `ToolRegistry` and the capability contract | Add coding tools as capabilities; no parallel tool layer. |
| Sandbox file tools (`read_file`, `write_file`, `search_files`, `run_command`) | Read/search/edit/run inside the conversation workspace. |
| `SandboxPaths` and `WorkspaceFileGate` | Path and symlink escape protection; already enforced. |
| Native launcher in `app/src/main/cpp/mikarun/mikarun.c` | seccomp, rlimits, PTY, network policy for sandbox commands. |
| Alpine rootfs with `git`, `python3`, `node`, `npm`, `curl` | Real toolchain inside the sandbox, no new app runtime. |
| `TerminalHub` and `TerminalActivity` | User terminal and visible PTY; the basis for a code workspace bottom panel. |
| `SpawnAgent` | Read-only child runs for scoped exploration without polluting the main transcript. |
| `EvidenceLog` and run records | Track which files were read/written; stop self-referential "evidence". |
| `Redactor` | Mask keys and tokens in transcripts and logs. |
| Memory and task memory | Remember project conventions, not just chat facts. |
| Provider adapters | The coding agent can use any configured model. |

What does **not** exist today and would be new work:

- A project/repository screen with file tree, editor and diff review.
- Repository map generation (symbols, files, imports, tests) for context selection.
- Patch/diff-first editing tools (apply patch, unified diff, preview).
- A command risk classifier beyond the existing sandbox limits.
- A test runner with structured pass/fail extraction.
- A checkpoint/rollback flow for multi-file edits.
- A code-specific prompt profile and token budget.

## 3. Proposed coding agent architecture

```text
User request
   |
   v
AgentLoop (existing)
   |
   +--> Planner (existing model, code profile prompt)
   |       scope: repo, files, tests, constraints
   |
   +--> Explore (read-only)
   |       list_files, search_files, read_file, repo_map, git status/log/diff
   |
   +--> Edit (write, approval)
   |       write_file (hash-checked), apply_patch, move/rename, delete (explicit)
   |
   +--> Execute (sandbox)
   |       build/test/lint via run_command, timeouts, output capture
   |
   +--> Verify
   |       parse test output, compare diff, run targeted checks, report honestly
   |
   +--> Review
           show diff, ask user to accept/reject, checkpoint for rollback
```

Design rules:

1. **One loop.** No second orchestrator in Python or Rust. Coding is a run
   profile of the existing loop with extra tools and prompts.
2. **Read before write.** The agent must read a file (and get its hash) before it
   can modify it. The existing write path already supports expected hashes; keep
   that requirement.
3. **Diff before commit.** Multi-file changes are proposed as a patch and shown
   to the user. Nothing is written until the user approves, unless the user
   enabled an explicit auto-apply mode inside a throwaway workspace.
4. **Sandbox only.** Builds, tests and scripts run through the sandbox launcher,
   never as the app's own Android process and never with host shell by default.
5. **Honest verification.** "It should work" is not evidence. The agent may only
   claim a test passed if it ran and the output shows it. This matches the
   existing evidence and verifier direction.
6. **Bounded autonomy.** Every autonomous run has a step budget, a wall-clock
   budget, a command budget and a diff-size budget.

## 4. Plan and act modes

Two modes, both inside the same loop:

| Mode | Tools allowed | Writes | Use case |
|---|---|---|---|
| Plan | read-only tools, repo map, search, git status/diff | No | Understand a codebase, propose a change plan. |
| Act | plan tools plus write/patch/run | Yes, with approval tiers | Implement, test, fix. |

This mirrors the useful part of the DroidAgent design (a Plan/Action split with a
tool policy), without copying its code. The mode is a run profile, not a separate
agent implementation.

## 5. Tool set proposal

Add these as capabilities in `:core`, registered through the existing registry:

| Tool (proposed) | Risk | Purpose | Reuse |
|---|---|---|---|
| `list_folder_files` | read | Tree/listing with ignore rules. | Already exists. |
| `repo_map` | read | Ranked symbol/file map for context. | New, bounded. |
| `read_file` | read | Existing. | Already exists. |
| `search_files` | read | Existing text/regex search. | Already exists. |
| `git_status`, `git_diff`, `git_log` | read | Change awareness. | Sandbox `git`. |
| `apply_patch` | write | Unified diff application with dry-run. | New, wraps file writes. |
| `write_file` | write | Existing, hash-checked. | Already exists. |
| check runner (proposed) | execute | Build/test/lint with structured output. | `run_command` + parser. |
| `run_command` | execute | Existing sandbox shell. | Already exists. |

Do **not** add a general `eval` tool, a network fetch-and-execute tool, or a
"run as root on the device" coding path.

## 6. Context and token strategy

Coding needs more context than chat, but the phone is the constraint. The
proposal is a layered budget:

1. **Always:** user request, project root, language/build files, current diff,
   latest command output summary.
2. **On demand:** file contents the agent asked for, search snippets, repo map
   slices.
3. **Never by default:** whole repository, `node_modules`, build outputs, binary
   assets, secrets, `.git` internals.
4. **Compaction:** summarize command output, keep head and tail, store full text
   in the run record for later reads (the existing clipped-output pattern).
5. **Repo map:** deterministic ranking by path, symbol, import graph and test
   proximity; hard cap on entries and bytes.

The exact byte/token ceilings should be set as a code profile with the same
budget-gate approach already used for chat/phone/web, not hardcoded here.

## 7. Verification model

A coding run is only "done" when:

1. The intended files changed and only those files (diff check).
2. A relevant check ran, or the agent explicitly says no check exists.
3. The check output was parsed, not guessed.
4. The user saw the diff and accepted it, or auto-apply was explicitly enabled.

Optional second-opinion: a verifier pass that reads the diff and the test output
and flags unsupported claims. This extends the existing verifier direction and
does not require a second provider.

## 8. What must be true for this to be safe

- Workspace is isolated per project/conversation (already the model).
- Path gate blocks `..` and symlink escapes (already enforced).
- Commands run under seccomp and rlimits (already enforced by the launcher).
- Network is off by default; enabling it is an explicit per-run decision.
- Writes require approval unless the user opted into auto-apply in a disposable
  workspace.
- Secrets are redacted before logging and before model context.
- A checkpoint exists before a multi-file patch, so rollback is possible.
- Destructive commands (`rm -rf`, `git reset --hard`, force push, package
  installs, `sudo`) are classified and require explicit approval or are blocked.

## 9. Failure modes and mitigations

| Failure | Mitigation |
|---|---|
| Agent edits the wrong file | Read-before-write with hash; diff review. |
| Agent loops on a failing test | Step/time/command budgets; repeated-command guard already exists. |
| Agent claims success falsely | Output parsing + verifier + evidence rules. |
| Huge repository blows the context | Repo map + on-demand reads + hard caps. |
| Model is too weak for coding | Detect capability tier; recommend a stronger model; degrade to plan-only. |
| Command hangs or forks | Timeouts, process-group kill, PTY isolation, rlimits. |
| Prompt injection from repo files | Treat repo content as untrusted; never auto-execute instructions found in files. |
| Secret leak into transcript | Redaction, ignore rules, deny reads of key files. |
| Partial patch corruption | Dry-run, atomic apply, checkpoint, rollback. |
| Device thermal/RAM pressure | Small default context, background limits, cancel on low memory. |

## 10. Model requirements

The coding profile needs a model that can follow tool schemas, emit a valid patch
or edit call, and reason over a few files. It does not need a frontier model for
small, well-scoped tasks. Recommended behavior:

- Prefer models with reliable tool calling for Act mode.
- Fall back to Plan mode when the model fails schema validation twice.
- Keep the provider adapter unchanged; do not add a coding-only provider path.
- Show the model name and context estimate before a large run.

## 11. Feasibility rating

| Area | Rating | Note |
|---|---|---|
| Read/search/understand a repo | High | Sandbox and tools exist; repo map is the main new piece. |
| Single-file edits with review | High | Write path and hash checks exist. |
| Multi-file patch with review | Medium | Needs patch tool, diff UI, checkpoint. |
| Run tests/builds | Medium | Sandbox has toolchains; output parsing and time limits needed. |
| Fully autonomous long tasks | Low | Phone limits, model limits, safety limits. Keep bounded. |
| Unrestricted device-level coding | Very low | Rejected: unsafe and out of scope. |

## 12. Decisions

| Proposal | Decision | Conditions |
|---|---|---|
| Add a coding run profile to the existing loop | **APPROVE** | Reuse `AgentLoop`, tools, providers, memory. |
| Add read-only repo map and code search | **APPROVE** | Hard caps; deterministic; no embedding dependency. |
| Add diff-first multi-file editing | **APPROVE WITH MODIFICATIONS** | Dry-run, approval, checkpoint, rollback required. |
| Add a test/check runner in the sandbox | **APPROVE** | Structured output; timeouts; no network by default. |
| Autonomous auto-apply by default | **REJECT** | Only opt-in inside a disposable workspace. |
| Second coding agent in another language | **REJECT** | Duplicates the loop and safety layer. |
| Device-root coding/execution | **REJECT** | Out of scope and unsafe. |
| Full IDE replacement | **DEFER** | Start with a focused workspace, not an IDE clone. |
