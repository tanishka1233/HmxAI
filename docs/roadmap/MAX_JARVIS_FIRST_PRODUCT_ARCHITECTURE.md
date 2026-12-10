# MAX JARVIS-First Product Architecture

> **Status:** roadmap and architecture revision only. No source, Gradle, schema,
> CI or dependency change was made. Static inspection of `main` at `45deab4`.
>
> **Priority decision:** MAX is a **JARVIS-like personal assistant first**. The
> coding agent is preserved as a future extension, not the current product focus.
>
> **Related:** `docs/roadmap/MAX_UPDATED_MASTER_ROADMAP.md`,
> `docs/roadmap/MAX_MOBILE_AUTONOMY_PLAN.md`,
> `docs/features/MAX_VOICE_OSS_INTEGRATION_PLAN.md`,
> `docs/roadmap/MAX_MEMORY_AND_PERSONALIZATION_PLAN.md`,
> `docs/roadmap/MAX_ANDROID_INTERACTION_PERMISSIONS_PLAN.md`,
> `docs/roadmap/MAX_PROACTIVE_ASSISTANCE_PLAN.md`,
> `docs/roadmap/MAX_SELF_DEVELOPMENT_ARCHITECTURE.md`.

## 1. Product vision

MAX is one personal assistant that can:

- talk naturally, in English, Hindi, Hinglish and other languages;
- remember the user and personalize over time;
- understand and operate the phone within explicit permissions;
- research on the web and answer with evidence;
- plan and execute multi-step tasks;
- help proactively without becoming noisy;
- accept text, voice, screenshots and files, and reply in text, voice and images;
- recover from failure instead of pretending success.

Long-term, the same platform can host an autonomous mobile agent and a coding
agent. Those are **profiles**, not separate products or runtimes.

## 2. One central orchestration

```text
Inputs
  text | voice | screenshot | file | notification | schedule | wake word
        |
        v
  Front door / Task frame (FrontDesk, TaskService, PersonalAgent)
        |
        v
  AgentLoop  <---- one loop, one policy, one evidence path
        |
        +--> run profile (chat | phone | web | voice | proactive | coding)
        +--> capability groups (tools) selected for the profile
        +--> skills (instructions/procedures, loaded on demand)
        +--> subagents (bounded child runs, same loop)
        |
        v
  ToolRegistry -> Capability tools -> execution runtime
        |                               (sandbox, accessibility, web, device)
        v
  Memory, providers, permissions, audit, evidence, usage
```

Rules:

1. **One loop.** Every specialist uses `AgentLoop`. No second orchestration
   runtime, no Python/Rust agent loop, no separate "voice brain".
2. **One tool layer.** Every action is a capability tool registered in
   `ToolRegistry`.
3. **One permission layer.** Every risky action goes through the same
   confirmation and risk policy.
4. **One memory layer.** Chat, voice, mobile and proactive read the same memory.
5. **One provider layer.** Model routing and failover are shared.
6. **One evidence layer.** Claims are backed by `EvidenceLog` and run records.

## 3. Tools, skills, subagents or modules?

This is the key design question. The answer is: **use each for what it is good
at, and do not turn any of them into a second orchestrator.**

| Mechanism | What it is | Use for | Limit |
|---|---|---|---|
| Tool | A typed action with a schema and a result | Any concrete action: launch app, tap, search, read file, speak. | One action per call; no hidden planning. |
| Capability group | A set of tools opened per run profile | Phone, web, sandbox, memory, voice, proactive. | Only controls tool visibility, not a new loop. |
| Skill | A written procedure/instruction loaded into context | Repeatable workflows, app recipes, personal routines. | No code execution; validated and versioned. |
| Subagent | A bounded child run using the same loop | Parallel research, scoped exploration, independent check. | Read-only by default; cannot exceed parent permissions. |
| Module | Kotlin code package for infrastructure | Memory, providers, voice, permissions, audit. | Not user-facing capability; no prompt logic. |

### Specialist mapping

| Specialist | How it is implemented | Not |
|---|---|---|
| Personal Assistant | Chat profile + persona + memory + front desk | A separate agent |
| Mobile Agent | Phone capability group + accessibility/shell ports | An autonomous OS process |
| Research Agent | Web capability group + knowledge + read-only subagent | A separate crawler runtime |
| Voice Agent | Voice input/output adapters around `AgentLoop` + wake service | A separate voice LLM loop |
| Memory System | Module: store, index, context, extractor, task memory | An agent |
| Automation Agent | Triggers + schedules + proactive runtime + capability tools | A background agent loop |
| Future Coding Agent | Sandbox profile + workspace + coding tools | A second IDE runtime |

## 4. Runtime profiles

A profile is a declarative bundle: prompt layer, allowed capability groups, step
budget, confirmation policy and output style. It is not a new engine.

| Profile | Capability groups | Default posture |
|---|---|---|
| Chat | general, memory, knowledge, web (on demand) | Safe, no device control. |
| Voice | same as chat, voice I/O | Low latency, short replies, barge-in. |
| Phone | phone, accessibility, device shell (opt-in) | Confirmation for irreversible actions. |
| Web research | web, knowledge, memory | Read-only, citations. |
| Proactive | general, notification context | Budgeted, quiet hours, no destructive actions. |
| Coding (future) | sandbox, files, checks | Workspace-only, diff review, network off. |

The existing run assembler already selects tools per run; the profile concept
formalizes it without adding a runtime.

## 5. Shared infrastructure (do not duplicate)

| Infrastructure | Reuse |
|---|---|
| Loop and stages | `AgentLoop`, run prep/finish stages, cancellation, retries |
| Tool registry | `ToolRegistry`, `Capability`, `ToolDef`, risk and verb metadata |
| Memory | `MemoryStore`, `MemoryIndex`, `MemoryContext`, `MemoryExtractor` |
| Providers | provider adapters, `ModelRouter`, failover, key pool |
| Permissions | confirmation gate, irreversible detector, operation guards |
| Execution | sandbox, accessibility, shell/Shizuku/root ports |
| Audit | `EvidenceLog`, run records, `Redactor`, usage ledger |
| Voice | `SpeechResolver`, `CascadeEngine`, `CascadeVoiceSession` |
| Proactive | `ProactiveRuntime`, `NoticeListenerService`, `TriggerStore` |
| Subagents | `SpawnAgent` and the child run host |

## 6. Capability status (verified against the repository)

Status vocabulary: **Implemented** = working code; **Partial** = exists with real
gaps; **Planned** = in the roadmap, not built; **Missing** = not present.

| Priority capability | Status | Evidence / gap |
|---|---|---|
| Central agent orchestration | Implemented | `AgentLoop`, `TaskService`, `RunAssembler`, capability groups |
| Persistent personal memory | Implemented (BM25) | Encrypted store, index, context, extractor; embeddings not wired |
| Natural voice conversations | Implemented (cloud-first) | STT, TTS, cascade, realtime, voice call |
| Custom wake words | **Missing** | No keyword spotter or wake service |
| English/Hindi/Hinglish/multilingual | Partial | Language directive and memory patterns; wide eval missing |
| Android device interaction | Implemented | Accessibility, virtual display, gestures, shell/Shizuku/root |
| App launching and app interactions | Implemented | `phone_launch_app`, app tools, per-app pacing |
| Permission-controlled automation | Partial | Confirmation gate and guards; no unified tier UX |
| Web research and retrieval | Implemented | Web tool group, browser, knowledge |
| Multi-step planning and execution | Implemented | `do_steps`, phone run, task list, front desk |
| Proactive assistance | Partial | Notice triage, learn, triggers, budgets; precision dashboard missing |
| Context-aware personalization | Partial | Persona and memory; no unified profile model |
| Multimodal input/output | Partial | Vision, image, video, audio, TTS; offline TTS missing |
| Reliability and recovery | Partial | Verifier, guards, failover, self-check; no confidence UX |

## 7. Polyglot extension points

Kotlin remains primary. Extensions are allowed only at clear boundaries:

| Language | Extension point | Rule |
|---|---|---|
| Kotlin | App, UI, orchestration, tools, memory, providers | Default for all product logic. |
| Python | Sandbox automation, evaluation, developer tooling | Runs in sandbox or CI, not in the app process. |
| C/C++ | Existing native launcher and OS boundary | Keep small and reviewed. |
| Bash | Sandbox shell, scripts, CI | Execution surface, not app logic. |
| SQL | Android SQLite for measured storage needs | Only with a measured scale/retrieval problem. |
| Java | Android interop only | No new product modules. |

Rust and a JavaScript/TypeScript runtime are rejected until a measured
requirement and a size/security budget exist.

## 8. Security posture

- No unrestricted device shell.
- No default destructive action.
- Confirmation for irreversible actions.
- Network off by default for new execution surfaces.
- Secrets redacted and never sent to the model by default.
- Workspace and path isolation.
- Audit and rollback.
- No new dangerous permissions for the assistant core.

## 9. Decisions

| Proposal | Decision |
|---|---|
| JARVIS-first product priority | **APPROVE** |
| One central orchestration for all specialists | **APPROVE** |
| Specialists as profiles + capability groups + skills | **APPROVE** |
| Subagents only as bounded child runs | **APPROVE** |
| Separate voice/research/mobile agent runtimes | **REJECT** |
| Coding workspace as the current priority | **REJECT / DEFER** |
| Rust or JavaScript runtime now | **REJECT** |
