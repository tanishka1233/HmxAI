# MAX Feasibility Executive Summary

> **Status:** decision brief only. Nothing was implemented. No source, Gradle,
> schema, CI or dependency change was made. Static inspection of `main` at
> `45deab4` and the unmerged trust branch at `8ec042f`.
>
> **Read the detail:** `docs/roadmap/MAX_POLYGLOT_ARCHITECTURE_ANALYSIS.md`,
> `docs/roadmap/MAX_CODING_AGENT_FEASIBILITY.md`,
> `docs/roadmap/MAX_REFERENCE_REPOSITORY_ANALYSIS.md`,
> `docs/roadmap/MAX_CODING_WORKSPACE_PLAN.md`,
> `docs/roadmap/MAX_SECURITY_AND_EXECUTION_ARCHITECTURE.md`,
> `docs/roadmap/MAX_UPDATED_MASTER_ROADMAP.md`.

## 0. Priority update (2026-12-10)

The product priority has changed since this summary was first written. MAX is now
a **JARVIS-first personal assistant**. The coding agent analysis below remains
valid as a long-term extension, but C1-C8 are deferred.

Current priority order: trust and verification, central assistant reliability,
memory and personalization, mobile autonomy, voice and wake word, proactive help,
security and device optimization. Coding extension points are preserved; the full
coding agent is Phase 9 in the revised roadmap.

See `docs/roadmap/MAX_UPDATED_MASTER_ROADMAP.md` and
`docs/roadmap/MAX_JARVIS_FIRST_PRODUCT_ARCHITECTURE.md` for the current plan. The
"FINAL RECOMMENDATION" in section 14 is still the correct decision for the coding
work when it is eventually scheduled.

## 1. Short answer

MAX should be a **Kotlin-first, JARVIS-like personal assistant** first: voice,
memory, mobile autonomy, web research, multi-step tasks and proactive help, all on
one loop. It should **not** become polyglot for its own sake, and it should **not**
become an unrestricted autonomous coding agent. The coding workspace remains a
bounded future extension.

The honest product promise for the assistant:

> "MAX listens, remembers what you approve, helps with the phone, and explains
> what it did. It does not run loose on your device."

For the future coding extension:

> "MAX can open a project, review a diff, run a check in a sandbox, and undo the
> change. It does not auto-apply by default."

## 2. Architecture summary

```text
Android app (Kotlin + Compose)
  Chat + Code workspace UI
  TaskService -> AgentLoop -> ToolRegistry -> capabilities
  Memory, providers, safety, evidence, run records
        |
        v
:core (Kotlin/JVM)
  Agent loop, tool contracts, policy, retrieval, verification
        |
        v
Linux sandbox (Alpine, proot, arm64)
  shell, git, python3, node, npm, curl, terminal
  seccomp + rlimits + network off by default
        |
        +-- optional: Go relay, Python CLI, GitHub Actions
```

Rules:

- New product behavior goes to Kotlin.
- New execution capability goes behind the sandbox boundary.
- New build/validation capability goes to CI or a remote runner.
- No second loop, memory, provider router or permission system.

## 3. Reusable functionality already in MAX

| Area | Reuse |
|---|---|
| Agent loop and run stages | Coding is a run profile, not a new agent. |
| Tool registry and capability contract | Add coding tools without a parallel layer. |
| Sandbox file tools | Read, search, write, run inside a bounded workspace. |
| Path gate | `SandboxPaths` and `WorkspaceFileGate` already block escapes. |
| Native launcher | seccomp, rlimits, PTY, network filter already exist. |
| Toolchains | Alpine rootfs already has git, python, node, npm. |
| Terminal | `TerminalHub` and `TerminalActivity` become the workspace terminal. |
| Subagents | `SpawnAgent` gives scoped read-only exploration. |
| Evidence and records | `EvidenceLog` and run records track what happened. |
| Redaction | `Redactor` protects logs and transcripts. |
| Memory | Project conventions can be remembered with the existing store. |
| Providers | Any configured model can drive the coding profile. |

## 4. Polyglot proposal

| Language | Role | Decision |
|---|---|---|
| Kotlin | App, UI, orchestration, tools, memory, providers | **APPROVE** (primary) |
| Java | Platform interop only | **APPROVE WITH MODIFICATIONS** |
| C | Existing sandbox launcher / OS boundary | **APPROVE** |
| Python | Sandbox automation, evaluation, developer tooling | **APPROVE WITH MODIFICATIONS** |
| Bash | Execution and CI, not app logic | **APPROVE** |
| SQL | Measured storage/index option only | **APPROVE WITH MODIFICATIONS** |
| Rust | No measured need; new NDK/Cargo/FFI cost | **REJECT for now** |
| TypeScript/JavaScript | No hosted product; new runtime surface | **REJECT for app logic** |
| Any second orchestration stack | Duplicates everything | **REJECT** |

## 5. Coding agent proposal

- Plan mode: read-only explore, repo map, search, git status/diff.
- Act mode: write/patch/run with approval and budgets.
- Read before write; hash-checked edits.
- Diff review before apply; checkpoint before multi-file apply.
- Checks parsed from real output; no guessed success.
- Step, time, command and diff budgets.
- Sandbox only; network off by default.
- Verifier pass flags unsupported claims.

Decision: **APPROVE WITH MODIFICATIONS** — bounded assisted coding, not
unrestricted autonomy.

## 6. Workspace recommendation

Build an **in-app hybrid workspace**, mobile-first:

- Files, Editor, Changes, Checks, Terminal.
- Phone: single column with sheets.
- Tablet: two panes.
- Read-only first, then editing, then patch/rollback.
- Reuse the project/sandbox/terminal model; no separate app.

Decision: **APPROVE WITH MODIFICATIONS**. Reject a separate IDE app and a desktop
IDE clone.

## 7. Reference repository comparison

| Repository | License | Strength | Decision |
|---|---|---|---|
| aether-aiagent/aether | MIT | Repo map, patch tools, diff UI, terminal, IDE | **APPROVE WITH MODIFICATIONS** (patterns) |
| muzhou07/DroidAgent | MIT | Small, clean, plan/action, tool policy | **APPROVE** (patterns) |
| tokenarc/open-jarvis | MIT | Overlay/accessibility UX | **DEFER** |
| Mavaebrook/HandleIT-Android | LGPL-3.0 | Large tool catalog/terminal | **DEFER** (concepts only) |
| Tanmay-1122/Zero-Assist | MIT | Command tiers, approval, audit, verification | **APPROVE WITH MODIFICATIONS** (concepts) |

No project is copied. Aether is the main coding/workspace reference. HandleIT
source must not enter the Apache-2.0 application because of LGPL-3.0.

## 8. License report

- MIT sources (Aether, DroidAgent, open-jarvis, Zero-Assist): compatible with
  attribution and notice retention.
- Apache-2.0 assets inside Aether (for example TypeScript): compatible; keep
  notices.
- LGPL-3.0 (HandleIT): do not copy source into the app; ideas/UX only.
- Rust engine in Zero-Assist is MIT but rejected for build/size/maintenance, not
  license.
- Any adapted code goes into a NOTICE file with source, commit, author and
  license.
- New dependencies require a license and provenance review first.

## 9. Security design summary

- Five tiers: observe, workspace write, sandbox execute, network, device/root.
- Network and device/root are off by default.
- Command risk policy: safe/build/write/destructive/privilege/network/obfuscated/
  unknown; unknown asks.
- Sandbox isolation, path gate, seccomp, rlimits, PTY.
- Secrets redacted; secret files excluded from context and repo map.
- Audit log records decision, tier, command, exit, duration, files, hashes.
- Checkpoint + rollback for multi-file changes.
- No new exported component, dangerous permission or background daemon.
- Prompt injection treated as untrusted input; no auto-execution of file
  instructions.

Decision: **APPROVE**.

## 10. Feasibility

| Capability | Feasibility | Note |
|---|---|---|
| Read/search/understand a repo | High | Existing sandbox + new repo map. |
| Single-file edit with review | High | Hash-checked write exists. |
| Multi-file patch with review | Medium | Needs patch, diff UI, checkpoint. |
| Run tests/builds | Medium | Toolchains exist; parsing and limits needed. |
| Fully autonomous long tasks | Low | Phone, model and safety limits. |
| Unrestricted device coding | Very low | Rejected. |

## 11. Top risks

1. Scope creep into a full IDE.
2. A weak model producing plausible but wrong patches.
3. Sandbox escape or destructive command.
4. Prompt injection from repository content.
5. Secret leakage into logs or model context.
6. Large repositories causing memory or thermal pressure.
7. False "tests pass" claims.
8. License contamination from LGPL source.
9. Shipping on CI confidence without device evidence.

Each has a named mitigation in the security and roadmap documents.

## 12. Updated roadmap and implementation order

1. Finish Phase 3: R21 confidence UX, R23 loop detection, R24 schema validation;
   merge the trust branch through review.
2. C1 read-only repo map.
3. C2 read-only workspace UI.
4. C3 read-only diff review.
5. C4 hash-checked editing.
6. C5 checks panel.
7. C6 patch apply + checkpoint + rollback.
8. C7 bounded coding run profile.
9. C8 coding eval set.
10. Revisit Phase 4-6 items that were waiting on trust evidence.

Read-only value ships first; write access only after review, checks and rollback.

## 13. Rejected features

- Second agent runtime or orchestration stack.
- Unrestricted host/device shell for coding.
- Auto-apply by default.
- Full desktop IDE, debugger, extension marketplace.
- Cloud code sync or hosted backend.
- Copying LGPL source.
- Adding new dangerous permissions or exported components for coding.
- Rust/TypeScript/JavaScript runtime in the app without measured need.

## 14. FINAL RECOMMENDATION

### The ten questions

**1. Should MAX adopt a polyglot architecture?**
Only at its existing boundaries. Kotlin stays the app and orchestration language;
C stays the native process boundary; Python stays in the sandbox and CI. Do not
add new runtime languages. **Decision: APPROVE WITH MODIFICATIONS.**

**2. Which languages should be used, and for what?**
Kotlin for app/UI/orchestration; C for the launcher; Python for sandbox/CI/tooling;
Bash for execution; SQL only when measured. Rust, TypeScript and an embedded
JavaScript runtime are rejected for now. **Decision: APPROVE the boundary model;
REJECT new runtimes.**

**3. Should MAX build an autonomous multi-language coding agent?**
Yes, but bounded: plan/act modes, read-before-write, diff review, checks,
checkpoints, budgets, sandbox only, network off by default. No unrestricted
autonomy. **Decision: APPROVE WITH MODIFICATIONS.**

**4. Should MAX have a dedicated coding workspace?**
Yes, as an in-app hybrid workspace, not a separate IDE app. Start read-only, add
editing and rollback in stages. **Decision: APPROVE WITH MODIFICATIONS.**

**5. Which reference repositories should be integrated or reused?**
Aether for coding/workspace/diff/repo-map patterns; DroidAgent for plan/action and
tool policy; Zero-Assist for permission tiers/approval/audit concepts. open-jarvis
and HandleIT are deferred to UX/concept inspiration only. **Decision: APPROVE
WITH MODIFICATIONS.**

**6. What is the license position?**
MIT sources are compatible with attribution. LGPL-3.0 source must not be copied
into the Apache-2.0 application. Apache-2.0 assets keep their notices. Rejected runtimes
are rejected for engineering reasons, not license. **Decision: APPROVE the
license policy.**

**7. What security and execution model should MAX use?**
Five tiers, deny-by-default for network/root, a command risk policy with
ask-on-unknown, sandbox isolation, redaction, audit, checkpoints and rollback. No
new exported components or dangerous permissions. **Decision: APPROVE.**

**8. Is this feasible on a phone?**
Read-only and single-file work: high. Multi-file patch and test runs: medium with
the proposed controls. Long autonomous and device-level coding: low and out of
scope. **Decision: APPROVE the bounded scope; REJECT the unbounded scope.**

**9. What is the implementation order?**
Finish trust (R21/R23/R24), then read-only repo map, workspace UI, diff review,
editing, checks, patch/rollback, bounded run profile, coding eval set.
**Decision: APPROVE.**

**10. What should MAX not build?**
No second agent runtime, no unrestricted shell, no auto-apply by default, no full
IDE/debugger/marketplace, no cloud code sync, no LGPL source copy, no new
permissions for coding. **Decision: REJECT these features.**

### Overall verdict

**APPROVE WITH MODIFICATIONS.**

MAX should proceed with a Kotlin-first, sandbox-bounded coding workspace and a
bounded coding run profile, after the trust layer is finished. It should not
become a polyglot platform or an unrestricted autonomous coder.

The next action is **user review and approval of these documents**. No
implementation starts until that approval is explicit.
