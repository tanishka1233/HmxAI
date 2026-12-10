# MAX Polyglot Architecture Analysis

> **Status:** research and decision record only. No application source, Gradle file,
> database schema, CI workflow or dependency was changed.
>
> **Basis:** repository `tanishka1233/HmxAI`, branch `main`, commit `45deab4`
> (2026-12-10). Static inspection only: no Gradle build, no Android build, no
> device test and no dependency download was performed for this document.
>
> **Related documents:** `docs/roadmap/MAX_CODING_AGENT_FEASIBILITY.md`,
> `docs/roadmap/MAX_SECURITY_AND_EXECUTION_ARCHITECTURE.md`,
> `docs/roadmap/MAX_UPDATED_MASTER_ROADMAP.md`.
>
> **Priority note (2026-12-10):** the product is now JARVIS-first. This
> Kotlin-first, boundary-based language decision still applies unchanged; no new
> runtime language is justified by the JARVIS-first scope.

## 1. Executive decision

MAX should stay **Kotlin-first**. The project is already polyglot at its
boundaries, and that boundary design is better than adding new languages to the
Android app itself.

| Proposal | Decision | Reason |
|---|---|---|
| Kotlin remains the Android app and orchestration language | **APPROVE** | Compose, Android lifecycle, existing agent loop and tool contracts are all Kotlin. |
| Keep Java only for platform interop and generated/AIDL surfaces | **APPROVE WITH MODIFICATIONS** | No new product logic in Java; use it only where Android requires it. |
| Keep C/C++ for the existing sandbox launcher and native boundary | **APPROVE** | The launcher already enforces seccomp, resource limits, PTY and network isolation. |
| Use Python for sandbox automation, evaluation and repository tooling | **APPROVE WITH MODIFICATIONS** | Run it inside the Linux sandbox or CI, not embedded in the app process. |
| Add Rust to the Android app | **REJECT for now** | No measured hot path that Kotlin plus the existing C launcher cannot handle; adds NDK, toolchain, ABI and supply-chain cost. |
| Add TypeScript or a web dashboard/backend | **REJECT for now** | MAX has no server product; the optional relay is Go and the app is local-first. |
| Embed a JavaScript runtime for app logic | **REJECT** | Existing JavaScript is page automation inside the browser; a second runtime adds size and attack surface. |
| Use SQL for retrieval/index storage where measured | **APPROVE WITH MODIFICATIONS** | SQLite is already available through Android; use it only if a measured retrieval gap justifies an index. |
| Keep Bash for the user terminal, scripts and CI | **APPROVE** | It is already the execution surface; it is not an app implementation language. |
| Build a second orchestration stack in another language | **REJECT** | It would duplicate `AgentLoop`, tools, memory, providers and safety. |

## 2. What the repository already contains

MAX is not a Kotlin-only codebase today. The important distinction is **where**
each language runs.

| Layer | Language | Evidence in the repository | Runs where |
|---|---|---|---|
| Android app | Kotlin + Jetpack Compose | `app/src/main/java`, `app/build.gradle.kts` | Android app process |
| Shared domain/core | Kotlin/JVM | `core/src/main/kotlin`, `core/build.gradle.kts` | App process (JVM library) |
| Sandbox launcher | C | `app/src/main/cpp/mikarun/mikarun.c` | Android native process |
| Sandbox runtime | Alpine Linux userland | `app/src/main/assets/runtime/rootfs.tar.xz`, `tools/sandbox/build-runtime.py` | proot process tree |
| Sandbox tooling | Python, Node, npm, git, curl, shell | `core/src/main/kotlin/com/hmx/assistant/core/cap/sandbox/SandboxPackages.kt` | Linux sandbox |
| User terminal | Shell over PTY | `app/src/main/java/com/hmx/assistant/terminal/TerminalHub.kt` | Linux sandbox |
| Browser automation | JavaScript in page context | `core/src/main/kotlin/com/hmx/assistant/core/cap/web/PageScripts.kt` | WebView page |
| Optional relay | Go | `companions/relay/main.go` | User-hosted server |
| Companion/CLI and plugin build | Python | `companions/mika/pyproject.toml`, `plugins/build.py` | Developer/CI machine |
| Persistence | SQL via Android SQLite | `app/src/main/java/com/hmx/assistant/task/RemoteTaskReceipts.kt` | App process |
| CI and release tooling | Bash/YAML/Python | `.github/workflows/ci.yml`, `tools/` | GitHub Actions |

The current release artifact is already large: the local arm64 release APK from
the `main` build is about 131 MB, and the universal APK about 143 MB. Any new
runtime must be justified against that baseline, not against an empty app.

## 3. Language-by-language analysis

### 3.1 Kotlin

- **Current role:** UI, Android services, task orchestration, agent loop, tools,
  memory, providers, safety, browser, voice, sandbox adapters.
- **Real advantage:** first-class Android and Compose support; coroutines;
  existing contracts and tests; no FFI boundary for the core product.
- **Android fit:** native.
- **Build and size:** already paid for.
- **Security:** JVM memory safety; Android Keystore access; existing redaction
  and confirmation paths.
- **Verdict:** **primary language; keep.**

### 3.2 Java

- **Current role:** platform interop only where Android or generated code
  requires it; AIDL surfaces.
- **Real advantage:** none for new product logic; interoperability with older
  Android APIs.
- **Android fit:** native.
- **Build and size:** negligible.
- **Maintenance:** two-language style drift; avoid unless forced.
- **Verdict:** **interop only; no new Java modules.**

### 3.3 Python

- **Current role:** companion/CLI, plugin build, translation tooling, sandbox
  scripts, evaluation helpers.
- **Real advantage:** excellent for test generation, data wrangling, evaluation
  and quick automation; the sandbox already ships Python.
- **Android fit:** good **inside** the Linux sandbox; poor as an embedded app
  runtime.
- **Build and size:** an embedded Python runtime adds tens of MB per ABI and a
  second package/ABI lifecycle. The sandbox path already exists and costs no
  additional app runtime.
- **Security:** Python code is untrusted; it must stay inside the sandbox with
  network off by default.
- **Maintenance:** low at the boundary, high if embedded.
- **Verdict:** **APPROVE for sandbox, CI and tooling; REJECT for app core.**

### 3.4 Rust

- **Real advantage claimed:** memory safety and performance for parsers, diffs,
  sandbox policy or audio.
- **Actual need:** not demonstrated. The current sandbox launcher is a small C
  program that already uses seccomp, rlimits, PTY and network isolation. The
  heavy parsing and UI work is Kotlin. No profiling evidence shows a Kotlin/C
  bottleneck.
- **Android fit:** possible with the NDK and cross-compilation, but adds a
  second native toolchain, ABI packaging, panic/FFI rules and a Cargo supply
  chain.
- **Build and size:** a small Rust library can add a few MB per ABI; an async
  runtime adds more. The current APK is already large.
- **Security:** Rust removes some memory-safety bugs but adds a new dependency
  graph and FFI boundary; it does not remove the need for the existing policy
  layer.
- **Maintenance:** high for a small team.
- **Verdict:** **REJECT for the current roadmap. Revisit only with a measured
  hotspot and a written performance target.**

### 3.5 C and C++

- **Current role:** sandbox launcher, proot loader, native libraries.
- **Real advantage:** direct access to Linux process controls, seccomp, PTY and
  resource limits that Android Java APIs do not expose.
- **Android fit:** already proven in this repository (arm64).
- **Build and size:** already configured; small compared with a new runtime.
- **Security:** memory-unsafe; keep the surface small, reviewed and isolated.
- **Verdict:** **keep the existing boundary; do not expand it without a
  specific OS-level need.**

### 3.6 TypeScript and JavaScript

- **Current role:** JavaScript only inside the browser page automation layer.
- **Real advantage claimed:** web dashboard, backend services, editor tooling.
- **Actual need:** MAX has no hosted dashboard and no server-side product. A
  dashboard would create account, hosting and privacy work that conflicts with
  the local-first design.
- **Android fit:** a JavaScript runtime (for example QuickJS) is possible but
  adds size, a new sandbox question and a second tool-call bridge.
- **Build and size:** a JS engine plus bundled libraries can add several MB to
  tens of MB, depending on scope.
- **Security:** a new script runtime is a new attack surface and a new
  permission boundary.
- **Verdict:** **REJECT for app logic. Keep page JavaScript as-is.**

### 3.7 SQL

- **Current role:** Android SQLite for receipts; JSON files for most stores.
- **Real advantage:** FTS and indexed retrieval for large memory, repository or
  run-history corpora; transactions and migrations.
- **Android fit:** excellent (platform SQLite).
- **Build and size:** negligible.
- **Security:** local database; still needs encryption/retention rules for
  sensitive content.
- **Maintenance:** schema migrations and backup/restore must be designed.
- **Verdict:** **APPROVE only as a storage technique when a measured retrieval
  or scale problem appears. Do not rewrite existing JSON stores speculatively.**

### 3.8 Bash

- **Current role:** user terminal, sandbox commands, CI scripts, build helpers.
- **Real advantage:** universal on Linux/Android sandbox; excellent for
  reproducible developer and CI tasks.
- **Android fit:** already available in the sandbox.
- **Security:** arbitrary shell is the highest-risk surface; keep it inside the
  sandbox and behind the command policy described in the security document.
- **Verdict:** **APPROVE for execution and CI; not an app language.**

## 4. Communication mechanisms

| Mechanism | Latency | Complexity | Isolation | Best use in MAX | Decision |
|---|---:|---|---|---|---|
| Kotlin/JVM module call | Lowest | Low | Same process | Core domain, tools, memory, providers | **Use as default** |
| JNI | Low | High | Same process | Existing native launcher and libraries | **Use only at the existing boundary** |
| Android IPC/AIDL | Medium | Medium | Process boundary | Android services that must survive or isolate | **Use only when Android requires it** |
| Local HTTP | Medium | Medium | Process/network | Optional relay or companion | **Keep for the relay, not core** |
| Unix socket or stdio | Low/medium | Medium | Process boundary | Sandbox commands, MCP servers | **Use for sandbox and MCP** |
| Child process in sandbox | Medium | Medium | Strong (proot, seccomp, rlimits) | Untrusted code, Python/Node/git/test runs | **Use for coding execution** |
| Cloud service | High/async | High | Remote | Heavy builds, CI, large test matrices | **Use only for non-interactive validation** |

The existing design already uses the right boundaries: Kotlin for orchestration,
a C launcher for process control, a Linux process for untrusted commands, and a
Go relay only when a user chooses remote access. A coding agent should extend
these boundaries, not replace them.

## 5. Recommended architecture

```text
+---------------------------------------------------------------+
| Android app (Kotlin + Compose)                                |
|  Chat / Code workspace UI                                     |
|  TaskService -> AgentLoop -> ToolRegistry -> Capabilities     |
|  Memory, providers, safety, evidence, run records             |
+-----------------------------+---------------------------------+
                              | in-process Kotlin calls
+-----------------------------v---------------------------------+
| :core (Kotlin/JVM)                                            |
|  Agent loop, tool contracts, policy, retrieval, verification  |
+-----------------------------+---------------------------------+
                              | SandboxPort / stdio / PTY
+-----------------------------v---------------------------------+
| Linux sandbox (Alpine, proot, arm64)                          |
|  shell, git, python3, node, npm, curl, user terminal          |
|  seccomp + rlimits + network off by default                   |
+---------------------------------------------------------------+

Optional, user-controlled:
  Go relay (remote access)     Python CLI/companion (developer machine)
  GitHub Actions (heavy build and CI validation)
```

The rule is simple: **new product behavior goes into Kotlin; new execution
capability goes behind the sandbox boundary; new build/validation capability
goes to CI or a remote runner.**

## 6. Build, size and memory comparison

The numbers below are engineering estimates for planning, not measurements.

| Option | Build complexity | APK impact | Runtime memory | Main risk |
|---|---|---|---|---|
| Kotlin only (current) | Low | Baseline | Baseline | None new |
| Existing C launcher | Already configured | Already included | Small | Native memory safety |
| Embedded Python | High (new runtime + ABI packaging) | Tens of MB | Tens of MB | Sandbox escape, packaging |
| Embedded Node | High | Tens of MB | Tens of MB | Runtime and dependency surface |
| Rust library | High (NDK + Cargo + ABI) | A few MB to tens of MB | A few MB to tens of MB | FFI, supply chain, build time |
| JavaScript engine | Medium/high | Several MB to tens of MB | Several MB to tens of MB | New script boundary |
| SQLite/FTS | Low | Negligible | Low | Migration, backup, retention |

On a phone with limited RAM, the safest place for heavy work is the existing
sandbox or a remote runner, not a second runtime in the app process.

## 7. What should not be built

- A second agent loop in Python, Rust or TypeScript.
- A second memory store in another language.
- A second provider router or permission system.
- A hosted MAX backend or account system.
- A general-purpose desktop IDE in the Android app.
- A Rust rewrite of the sandbox launcher without a security and performance
  case.
- A JavaScript plugin runtime that bypasses the existing tool and policy layer.

## 8. Validation plan for this decision

This document is a decision record, not an implementation. If a future proposal
wants to add a language, it must provide:

1. A measured bottleneck or missing capability in the current Kotlin/C/sandbox
   path.
2. A size and memory budget against the current APK and low-RAM devices.
3. A threat model for the new runtime and its communication boundary.
4. A build and release plan for the supported ABI(s).
5. A maintenance owner and an exit plan if the language is removed.
6. A test plan that includes failure, timeout, cancellation and upgrade paths.

Without those, the answer stays Kotlin-first.

## 9. Decision log

| Date | Decision | Status |
|---|---|---|
| 2026-12-10 | Kotlin remains the primary app and orchestration language | Approved |
| 2026-12-10 | C remains the native process-control boundary | Approved |
| 2026-12-10 | Python stays in the sandbox and CI, not embedded | Approved |
| 2026-12-10 | Rust, TypeScript and a JavaScript app runtime are deferred | Rejected for now |
| 2026-12-10 | SQL is a measured storage option, not a rewrite | Approved with conditions |
