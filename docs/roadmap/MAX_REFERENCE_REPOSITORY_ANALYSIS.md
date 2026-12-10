# MAX Reference Repository Analysis

> **Status:** research record only. No code was copied, vendored or added as a
> dependency. No repository was built or executed. Findings come from the public
> GitHub API, raw license/notice files and source-tree inspection on 2026-12-10.
>
> **Related:** `docs/roadmap/MAX_CODING_AGENT_FEASIBILITY.md`,
> `docs/roadmap/MAX_CODING_WORKSPACE_PLAN.md`,
> `docs/roadmap/MAX_SECURITY_AND_EXECUTION_ARCHITECTURE.md`.

## 1. Scope and method

Five Android agent projects were inspected because they are candidates for
coding-agent, workspace, approval or sandbox ideas:

1. aether-aiagent/aether
2. muzhou07/DroidAgent
3. tokenarc/open-jarvis
4. Mavaebrook/HandleIT-Android
5. Tanmay-1122/Zero-Assist

For each repository this document records: actual license file, language mix,
activity, size/maturity signals, relevant modules, what MAX could reuse, what
must **not** be copied, license compatibility with MAX (Apache-2.0), integration
cost and a recommendation.

These are **reference** projects. MAX keeps `com.hmx.assistant`, the MAX name,
its own providers, safety layer and multilingual behavior. No reference app is
being merged or rebranded.

## 2. Summary table

| Repository | License (verified) | Main languages | Activity on 2026-12-10 | Maturity signal | MAX decision |
|---|---|---|---|---|---|
| aether-aiagent/aether | MIT | Kotlin, C/C++ | v3.0, pushed 2026-11-27 | Large app, IDE, terminal, repo map, releases | **APPROVE WITH MODIFICATIONS** (ideas + patterns) |
| muzhou07/DroidAgent | MIT | Kotlin | v1.3.1, pushed 2026-12-06 | Small, focused, clean module split | **APPROVE** (patterns only) |
| tokenarc/open-jarvis | MIT | Kotlin | last push 2026-04-25 | Star/fork ratio unusual, few tests | **DEFER** (UX ideas only) |
| Mavaebrook/HandleIT-Android | LGPL-3.0 | Kotlin, JS/TS, C++ | pushed 2026-10-30 | Very large, Git submodules, tool marketplace | **DEFER / concepts only** (license risk) |
| Tanmay-1122/Zero-Assist | MIT | Kotlin, Rust | pushed 2026-09-06 | Rust engine submodule, Termux policy/audit | **APPROVE WITH MODIFICATIONS** (policy ideas) |

## 3. aether-aiagent/aether

**Verified license:** MIT (`LICENSE`). Third-party assets are listed separately
under the Aether assets licenses folder and the editor-tools licenses folder, and
include TypeScript (Apache-2.0), llama.cpp, Lucide, Noto Sans Mono, Shizuku,
Dhizuku, Vulkan headers, KaTeX and Mermaid. Any reuse must keep those notices.

**Facts:** Kotlin Android app, roughly three thousand files, about half Kotlin.
Recent release v3.0 on 2026-11-27; active development; one open issue. Includes a
real coding surface: repository map, workspace file system, fuzzy edit and patch
tools, git and GitHub tools, secret redactor, language-server tool, code editor
screen, file screen, changes screen, visual diff viewer, terminal emulator and
SSH. Also bundles local-model and provider work.

**What MAX can reuse as ideas:**

- Repository map: rank files/symbols/imports/tests to fit a small context.
- Patch-first editing: dry-run diff, apply, review, then write.
- Diff viewer UX: per-file hunks, accept/reject, changed-file list.
- Secret redaction before model context and logs.
- A coding run profile distinct from chat, with its own tool set and budget.
- Terminal as a bottom panel in the workspace, not a separate app.

**What MAX must not do:**

- Copy the whole project or its UI. MAX has its own design language.
- Import its provider stack, local-model stack or SSH stack.
- Copy third-party assets without their notices.
- Adopt its editor runtime blindly; MAX should start with a focused editor and
  grow only on evidence.

**Integration complexity:** Medium for ideas, high for code. The useful parts
are patterns, not drop-in modules. Adapted code would need attribution and a
license notice.

**Recommendation:** **APPROVE WITH MODIFICATIONS** — use it as the primary
reference for the coding agent, repo map, diff review and workspace UX; do not
copy the project.

## 4. muzhou07/DroidAgent

**Verified license:** MIT (`LICENSE`), with `THIRD_PARTY_NOTICES.md`.

**Facts:** Kotlin + Compose, two clean modules (`app` and `agent`), v1.3.1 on
2026-12-06. Deliberately small: read files, run commands, fetch pages, call
tools. Explicit product rules: no platform, no ecosystem, single-device, local
first, no WebView for the agent, no telemetry. Plan/Action modes, a tool policy,
a shell executor, an approval sheet and a virtual file system.

**What MAX can reuse as ideas:**

- Strict "reject extra features" product test before adding coding features.
- Plan mode vs Action mode with different tool sets.
- A small, explicit tool policy per mode.
- Approval sheet for risky actions.
- Keeping the agent kernel free of UI dependencies.

**What MAX must not do:**

- Replace the MAX loop with its runner.
- Copy its UI or Chinese-only product copy.
- Adopt its workspace-lock rule without checking MAX's project model.

**Integration complexity:** Low for patterns. The codebase is small and readable,
but MAX already has equivalent orchestration.

**Recommendation:** **APPROVE** — use as a simplicity and mode-policy reference.

## 5. tokenarc/open-jarvis

**Verified license:** MIT (`LICENSE`, Copyright 2024 TokenArc).

**Facts:** Kotlin Android assistant with accessibility automation, overlay UI and
a graph-style memory. Last push 2026-04-25, ten open issues, eight watchers.
The star count is high relative to the fork count and test coverage is minimal,
so maturity claims should be treated cautiously.

**What MAX can reuse as ideas:**

- Overlay and accessibility interaction patterns for device control.
- Graph-shaped memory presentation ideas.
- Some onboarding/UX flows.

**What MAX must not do:**

- Treat popularity as proof of quality.
- Copy code with weak test coverage into a safety-sensitive path.
- Adopt its memory model without evaluating correctness and privacy.

**Integration complexity:** Medium, but confidence is low.

**Recommendation:** **DEFER** — UX inspiration only; no code, no architecture
dependency.

## 6. Mavaebrook/HandleIT-Android

**Verified license:** LGPL-3.0 (`LICENSE`). Uses Git submodules, including an
external terminal core and a nightly release repository. Large multi-language
tree with Kotlin, JavaScript/TypeScript and C++.

**Facts:** Very large, active on 2026-10-30, with tool packages, an Ubuntu-style
environment, terminal integration and a broad device-automation surface. The
submodule layout means a source copy also pulls external history and licenses.

**What MAX can reuse as ideas:**

- Tool packaging and discovery concepts.
- Terminal and environment management UX.
- How a large tool catalog is organized and presented.

**What MAX must not do:**

- Copy LGPL-3.0 source into the Apache-2.0 application. That would create a derivative
  work and change MAX's licensing obligations.
- Vendor its submodules.
- Import its marketplace or account model.

**Integration complexity:** High, and legally risky for direct reuse.

**Recommendation:** **DEFER** — concepts and UX only; no source reuse.

## 7. Tanmay-1122/Zero-Assist

**Verified license:** MIT (`LICENSE`, `NOTICE.md`). The notice states that the
repository includes an upstream Rust engine submodule (`zeroclaw`) and an Android
FFI workspace (`zeroclaw-android`), and that some internal package and native
library names are retained for compatibility.

**Facts:** Kotlin + Rust, active on 2026-09-06. Relevant pieces include a Termux
command policy, permission tiers, an approval notification, a Room-backed Termux
audit repository, a proot executor and a verification engine.

**What MAX can reuse as ideas:**

- Command risk policy expressed as explicit tiers.
- Approval notification and audit trail for shell commands.
- Treating proot execution as a first-class, audited path.
- A verification step that checks whether the claimed result actually happened.

**What MAX must not do:**

- Add the Rust engine or its FFI workspace to MAX. It is a large second runtime
  with its own build and supply chain.
- Copy package/native names that exist for compatibility.
- Replace the existing sandbox launcher.

**Integration complexity:** Medium for policy ideas, high for the Rust engine.

**Recommendation:** **APPROVE WITH MODIFICATIONS** — reuse the permission-tier,
approval and audit **concepts**; reject the Rust runtime for now.

## 8. License compatibility report

MAX is Apache-2.0. Compatibility for the way MAX would use each project:

| Source license | Copy source into MAX? | Keep notice? | Notes |
|---|---|---|---|
| MIT (Aether, DroidAgent, open-jarvis, Zero-Assist) | Yes, with attribution | Yes | Permissive; retain copyright and license text. |
| Apache-2.0 (Aether's TypeScript asset) | Yes | Yes | Compatible with Apache-2.0; keep NOTICE. |
| LGPL-3.0 (HandleIT) | **No** for app source | n/a | Copying creates a derivative and changes obligations. Use ideas/UX only. |
| Rust engine under MIT (Zero-Assist submodule) | Technically yes | Yes | Rejected for build/size/maintenance reasons, not license. |

Policy for MAX:

1. Prefer independent implementation from ideas.
2. If code is adapted, add the source, commit, author and license to a NOTICE
   file and keep the original license text.
3. Never copy LGPL source into the app.
4. Never copy third-party assets (fonts, icons, editor bundles) without their
   notices.
5. A license review is required before any dependency or vendored file is added.

## 9. What MAX should take from each

| Need | Best reference | What to take | What to leave |
|---|---|---|---|
| Coding loop and tools | Aether | Repo map, patch flow, diff review, secret redaction | Whole editor, providers, SSH |
| Simplicity and modes | DroidAgent | Plan/Action split, tool policy, approval sheet | Its runner and UI |
| Device UX | open-jarvis | Overlay/onboarding ideas | Code and memory model |
| Large tool catalog | HandleIT | Organization and packaging ideas | Source (LGPL) and marketplace |
| Shell policy and audit | Zero-Assist | Permission tiers, approval notice, audit trail | Rust engine and FFI |

## 10. Decision summary

| Proposal | Decision |
|---|---|
| Use Aether as the main coding/workspace reference | **APPROVE WITH MODIFICATIONS** |
| Use DroidAgent for plan/act and tool-policy patterns | **APPROVE** |
| Use open-jarvis for UX ideas only | **DEFER** |
| Use HandleIT concepts but no source | **DEFER** |
| Use Zero-Assist permission/audit concepts | **APPROVE WITH MODIFICATIONS** |
| Copy any reference project wholesale | **REJECT** |
| Add the Zero-Assist Rust engine | **REJECT** |
