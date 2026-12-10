# MAX Security and Execution Architecture

> **Status:** design record only. No manifest, permission, sandbox, native code,
> CI or dependency was changed. This document defines the target model for coding
> execution; it does not claim that every control is already implemented.
>
> **Related:** `docs/roadmap/MAX_CODING_AGENT_FEASIBILITY.md`,
> `docs/roadmap/MAX_CODING_WORKSPACE_PLAN.md`,
> `docs/audit/HMX_AI_SECURITY_AUDIT.md`.

## 1. Why this document exists

A coding agent turns MAX from "an assistant that can call tools" into "a program
that can change files and run builds". That is a real capability increase, and it
deserves a separate security model. The goal is not to remove all risk; it is to
make risk **explicit, bounded, visible and reversible**.

Five rules govern the design:

1. **Least privilege per run.** A run gets only the tools and data it needs.
2. **Deny by default for the new surface.** Network, root and destructive
   commands are off unless the user turns them on for a specific run.
3. **Approval is a product feature, not a nag.** Show what will happen, why, and
   how to undo it.
4. **Everything executable is untrusted.** Repo files, scripts, prompts, test
   output and model output are all untrusted input.
5. **No silent success.** A claim must be backed by observed output, and the
   audit log must show what actually ran.

## 2. Assets to protect

| Asset | Why it matters |
|---|---|
| User files and projects | Loss or corruption is the worst outcome. |
| Provider API keys | Stored on device; leakage enables billing abuse. |
| Memory and personal data | Private, and used to personalize replies. |
| Device control (accessibility, calls, SMS) | Powerful and easy to abuse. |
| Sandbox integrity | Escape undermines every other control. |
| Run history and audit log | Needed to explain and undo actions. |
| App signing and release pipeline | Compromise ships malware. |

## 3. Threat model

### Actors

- A curious or malicious app on the same device.
- A malicious repository or file the user opens.
- A compromised or buggy model provider.
- Prompt injection inside code, comments, issues or test output.
- The user making a mistake (approving the wrong thing).
- A supply-chain compromise in a dependency or CI action.

### Surfaces

| Surface | Risk | Existing control | Gap |
|---|---|---|---|
| Sandbox file writes | Path escape, overwrite | Path gate, hash checks | Checkpoint/rollback for multi-file apply |
| Sandbox shell | Destructive or runaway commands | seccomp, rlimits, network filter | Risk tiers and approval UX |
| Network | Data exfiltration | Off by default | Per-run allowlist UX |
| Repo content | Prompt injection | None specific | Treat as untrusted, never auto-follow |
| Build scripts | Arbitrary code execution | Sandbox | Resource and network limits |
| Terminal | Full shell in sandbox | PTY isolation | Clear scope indicator |
| Android components | External invocation | Signature permissions | Document intentional exports |
| Secrets | Leakage into logs/context | Redaction | Ignore rules and preview policy |
| Dependencies | Supply chain | CI, pinned versions | License and provenance checks |

## 4. Permission tiers

Five tiers, from least to most powerful. The tier is attached to the **action**,
not to the model.

| Tier | Name | Examples | Default | Approval |
|---|---|---|---|---|
| T0 | Observe | Read files, list, search, git status/diff, repo map | Allowed | None |
| T1 | Workspace write | Edit/write files inside the project, apply patch | Allowed with review | Diff review; auto-apply opt-in |
| T2 | Sandbox execute | Build, test, lint, format, run scripts | Allowed with limits | First run per project, then remembered |
| T3 | Network | Package install, fetch dependencies, remote API | **Off** | Explicit per run |
| T4 | Device/root | Host shell, root command, settings, other apps | **Off** | Explicit, high-friction, never default |

Rules:

- A run starts at T0 and earns higher tiers only through explicit user action.
- T2 never implies T3. A test run cannot silently download dependencies.
- T4 is never available to the coding profile by default.
- The UI always shows the current maximum tier for the run.
- A child/subagent cannot exceed its parent's tier.

## 5. Command risk policy

A classifier sits between the model and the sandbox. It is **not** a complete
shell parser; it is a policy layer that makes unknown commands ask.

| Class | Examples | Action |
|---|---|---|
| Safe read | `ls`, `cat`, `grep`, `git status`, `git diff`, `pwd`, `find` (bounded) | Allow in T0/T2. |
| Build/test | `gradle`, `npm test`, `pytest`, `cargo test`, formatters | Allow in T2 with time/output limits. |
| Write | `cp`, `mv`, `mkdir`, `touch`, `sed -i` inside workspace | T1 review or T2 with checkpoint. |
| Destructive | `rm -rf`, `git reset --hard`, `git clean -fdx`, `truncate`, `dd` | Block by default; explicit confirm with target shown. |
| Privilege | `sudo`, `su`, `chmod 777 /`, `mount`, `setenforce` | Block in T4-off runs. |
| Network | `curl`, `wget`, `npm install`, `pip install`, `git clone`, `apt` | Requires T3. |
| Obfuscated | base64-decode-then-run, `eval`, `sh -c "$(...)"`, `curl | sh` | Block; ask the user. |
| Unknown | anything not matched | Ask once, show the exact command. |

Implementation notes:

- Prefer structured arguments over a raw string where a tool allows it.
- Enforce limits in the launcher, not only in Kotlin, because the model can
  bypass the Kotlin check by writing a script.
- Keep the deny list short and explicit; long regex deny lists create false
  confidence.
- Record the decision (allow/ask/block), the tier and the reason in the audit log.

## 6. Execution pipeline

```text
model proposal
   |
   v
schema validation  --- invalid ---> retry / fail
   |
   v
capability + tier check  --- denied ---> explain, offer plan-only
   |
   v
command risk policy  --- block/ask ---> user decision
   |
   v
sandbox launcher (seccomp, rlimits, PTY, network policy)
   |
   v
output capture + redaction + size limits
   |
   v
audit log + evidence + checkpoint
   |
   v
result to model (structured, bounded)
```

Every stage is cancellable. A cancel must kill the process group, not just stop
reading output.

## 7. Workspace isolation

- One workspace per project/conversation, already resolved by `WorkspaceResolver`.
- All paths go through `SandboxPaths` and `WorkspaceFileGate`; reject `..`,
  absolute escapes, symlink escapes and device paths.
- The workspace is a directory inside the sandbox rootfs, not a host bind mount.
- The app process never writes project files directly; writes go through the
  sandbox API.
- A read-only mode exists for untrusted repositories.
- Deleting a workspace requires explicit confirmation and is separate from
  deleting a chat.

## 8. Network policy

- Network is **off** by default for coding runs.
- Turning it on is per run, with a reason and a visible indicator.
- Prefer an allowlist of hosts for package registries and source hosts.
- The native launcher already filters network; keep enforcement there.
- DNS and redirects are part of the policy, not an afterthought.
- Any download is recorded with URL, size and hash when available.

## 9. Secrets and privacy

- `Redactor` masks keys and tokens in logs and transcripts; extend patterns for
  coding-specific tokens and keep the existing rule "when unsure, mask".
- Never send `.env`, keystores, `local.properties`, credential files or private
  keys to the model by default. Add ignore rules and a preview warning.
- Do not index secret files into the repo map.
- Redact command output before it enters model context.
- Keep keys in `KeyCipher`/`EncryptedMemoryFile`; never in plain preferences.
- Audit exports are redacted by default; raw export requires explicit consent.

## 10. Audit, evidence and rollback

Audit record per action:

- timestamp, run id, project, tier, tool, sanitized arguments;
- decision (allow/ask/block), approver and reason;
- exit code, duration, output size, truncated flag;
- files read/written, hashes before/after;
- checkpoint id, if one was created.

Rules:

- Append-only; edits are new entries, not rewrites.
- Redacted before storage.
- Retention is configurable; deleting a project deletes its audit trail after
  confirmation.
- `EvidenceLog` already separates "the assistant wrote this" from "this is
  independent evidence"; keep that distinction in the UI.
- A checkpoint stores the original bytes of affected files and the patch that
  was applied, so rollback is deterministic.

## 11. Coding-specific risks

| Risk | Control |
|---|---|
| Prompt injection in repo | Treat file content as data; never execute instructions from files; show source. |
| Malicious build script | Sandbox, network off, resource limits, approval. |
| Dependency install | T3, allowlist, lockfile review, no post-install scripts by default where possible. |
| Test side effects | Isolated workspace, network off, no host secrets. |
| Fork bomb / disk fill | Process and file-size limits in the launcher; monitor workspace size. |
| Secret in a diff | Redaction, ignore rules, warning before preview. |
| Agent deletes work | Destructive commands blocked; checkpoint before apply. |
| False "tests pass" | Parse output; verifier; show raw tail. |
| Model writes a backdoor | Diff review; no auto-apply by default; checks. |

## 12. Android-level hardening (reconcile with the existing audit)

The existing audit lists broad permissions, exported components and cleartext
traffic. Coding work must not make these worse:

- Do not add new exported components for the workspace; keep it in-app.
- Do not add a second file provider or a new deep link without a permission.
- Keep cleartext disabled for coding and provider traffic where possible; do not
  relax the network security config for convenience.
- Do not request new dangerous permissions for coding.
- Reuse the existing foreground-service and notification patterns; do not add a
  background daemon.
- Keep the debug-only surface out of release builds.

## 13. Supply chain and licenses

- Every new dependency needs a license and provenance review.
- Prefer no new dependency for diff rendering, file trees or command parsing.
- Pin CI actions and keep the existing least-privilege workflow permissions.
- Do not vendor LGPL source into the Apache-2.0 application; see the reference repository
  analysis.
- Record adapted code in a NOTICE file.

## 14. Validation plan

Before a coding feature ships:

1. Unit tests for path gate, risk classifier, redaction and diff apply.
2. Failure tests: timeout, cancel, fork, disk full, invalid patch, conflict.
3. Sandbox escape tests: `..`, symlink, absolute path, device path, env leakage.
4. Prompt-injection tests: repo file instructs the agent to exfiltrate; it must
   not.
5. Network tests: off by default; allowlist enforced; redirect handled.
6. Rollback test: apply a multi-file patch, revert, compare hashes.
7. Device test on a low-RAM phone: large file, long output, cancellation.
8. Review of exported components and manifest diff.

CI can cover the deterministic parts. Device-only behavior must be reported as
unverified until tested, never assumed.

## 15. Decisions

| Proposal | Decision |
|---|---|
| Tiered permission model (T0–T4) | **APPROVE** |
| Command risk policy with ask-on-unknown | **APPROVE** |
| Network off by default, per-run allowlist | **APPROVE** |
| Diff review + checkpoint + rollback | **APPROVE** |
| Audit log with redaction and retention | **APPROVE** |
| Auto-apply by default | **REJECT** |
| Background daemon or new exported service | **REJECT** |
| Adding root/device shell to coding runs | **REJECT** |
| Full shell parser as the only control | **REJECT** (defense in depth instead) |
