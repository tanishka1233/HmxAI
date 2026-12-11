# MAX Master Implementation Status

Last updated: 2026-12-11

This document is the permanent checkpoint for the MAX roadmap. It records what is
implemented, what is verified, what is unverified, and where the evidence lives. A
phase is marked complete only when its acceptance criteria are supported by tests or
CI evidence. Device-only measurements are reported separately and are never inferred
from CI.

## Repository state

| Item | Value |
|---|---|
| Default branch | `main` |
| Default branch at Phase 1 merge | `04b5c67e4e9a2a67de6d04d1ac61c59c8c537b24` |
| Phase 1 branch | `feature/max-phase-0-token-optimization` |
| Phase 1 final CI | <https://github.com/tanishka1233/HmxAI/actions/runs/48242746968> |
| Phase 1 core tests | 4,624 tests, 0 failures, 2 skipped |
| Phase 2 branch | `feature/max-phase-2-memory` |
| Phase 2 final CI | <https://github.com/tanishka1233/HmxAI/actions/runs/48535463312> (`40671981bba1aeab808503a78a6ad657ebbf4266`) |
| Memory recall fix branch | `fix/memory-recall-preferences` |
| Memory recall fix CI | <https://github.com/tanishka1233/HmxAI/actions/runs/48555203084> (`eaf73eeab85cb10227fccde6f73148010a5bb6fc`) |
| JARVIS-first docs branch | docs/jarvis-first-roadmap |
| JARVIS-first docs CI | <https://github.com/tanishka1233/HmxAI/actions/runs/48626074919> (`fab6940`) |

The Phase 1 branch was fast-forwarded into `main` after its acceptance run passed.
No force-push was used. The pre-existing local reports under docs/features are
preserved locally; the voice plan was updated for the JARVIS-first priority, and
the other local reports are intentionally left as they were.

## Phase status

| Phase | Result | Evidence |
|---|---|---|
| Phase 0 | Complete (prior work) | Token guardrails and prompt baseline committed before Phase 1 |
| Phase 1 | Complete | CI run 48242746968; chat 7,553 / phone 17,042 / web 15,352 / all 24,944 tokens; R05 tool reduction 35.96% / 43.55% / 40.70% / 44.47%; R12 hard compactions 7 -> 0 |
| Phase 2 | Implemented (BM25-only retrieval; embedding adapter not wired) | CI run 48535463312 green; R14 hybrid interface + BM25 fallback, R15 dedupe/conflict/decay, R16 episodic ranking, R17 multilingual + ambiguous-save confirmation, R18 >=90% write precision and recall@3 |
| Phase 3 | Implemented on branch (R19-R24; not merged) | CI run 48698962107 green; R19 grounding/citations, R20 second-opinion verifier, R21 confidence note, R22 nightly golden gate, R23 run-wide loop detection, R24 tool-result normalization; device verification pending |
| Phase 4 | Not started | Proactive feedback, trigger reliability, cost-aware routing, skill versioning |
| Phase 5 | Not started | Hands-free wake word, multilingual voice, neural VAD, offline TTS, speaker verification |
| Phase 6 | Not started | Encrypted backups, remote TLS, device tiering, retention controls |
| Phase 7 | Not started (planned) | JARVIS-first J1-J10; see the updated master roadmap |
| Phase 8 | Not started (planned) | Self-development S0-S4, staged; see the self-development architecture |
| Phase 9 | Deferred | Coding agent C1-C8; extension points only |

## Phase 1 acceptance evidence

### Prompt budgets

| Profile | Phase 0 baseline | Target | Measured | Result |
|---|---:|---:|---:|---|
| chat | 10,246 | 8,000 | 7,553 | Pass |
| phone | 25,088 | 18,000 | 17,042 | Pass |
| web | 22,437 | 16,000 | 15,352 | Pass |
| all | 37,001 | 28,000 | 24,944 | Pass |

`PromptBudgetGate` enforces `min(product target, baseline x 1.05)`. Full tool
guidance remains available through `tool_help`; compact schemas preserve required
fields, types, and bounds.

### Recommendations

* R05: concise tool discovery summaries; full guidance retained on demand.
* R07: cache aggregation and unknown-cache semantics covered by tests. Live
  provider cache-hit improvement remains unverified because no provider telemetry is
  available in CI.
* R09: deterministic knowledge ranking with a stable tie-break; knowledge layer
  budget remains 2,500 tokens.
* R12: deterministic same-fixture benchmark, 7 baseline hard compactions versus 0
  with early pruning.

## Known limitations carried forward

* Provider cache-hit improvement is not measured.
* Wake-word latency, false accepts, false rejects, battery use, RAM, thermal
  behavior, and real-device multilingual accuracy require physical-device testing.
* No paid services may be created; tests use synthetic data and existing providers.
* CI cannot prove on-device audio quality or model licensing beyond recorded
  metadata.

## Update rule

After each milestone: record commits, CI run URLs, tests added, measured values, and
known gaps here before starting the next milestone.


## Phase 2 progress (feature/max-phase-2-memory)
- R14 (foundation): added hybrid memory retrieval interface in `MemoryIndex` (BM25 + optional semantic cosine via RRF fusion) with BM25-only fallback when embeddings are unavailable. Added optional embedding adapter/cache support (`MemoryEmbeddingSupport`, `MemoryEmbeddingCache`) for cached provider embeddings; no provider wired (no paid/real-provider CI dependency).
- R15 (foundation): added deterministic maintenance (`MemoryMaintenance`) for dedupe, contradiction demotion (conflicting preference/fact becomes pending), and unused-old-memory decay to pending; hooked into memory search/context prep.
- R16: improved `TaskMemoryIndex` ranking (token/BM25-style scoring over goal/conclusion/apps/sites/step labels, recency tie-break) for better episodic task-memory retrieval.
- R17: multilingual request detection now covers Hinglish (romanized Hindi) save requests and negations (`yaad rakhna`, `yaad mat rakhna`), plus indirect/ambiguous phrasings (`bear it in mind`, `jot it down`, `dhyaan rakhna`, `ten en cuenta`, `toma nota`, `имей в виду`, `염두에 두`, `留意一下`). For ambiguous wording the loop tells the model to ask once with `ask_user` before `memory_save` instead of saving silently; explicit "keep that in mind" is now recognized as a clear request. "What do you remember about me?" injects the full budget-capped memory instead of relevance search (which shares no words with stored facts), and "나에 대해 뭐 기억해?" is treated as a question, not a save. Explicit save requests get a one-turn `memory_save` hint, and model-facing memory-search observations are English (previously Chinese, which primed Chinese replies).
- R18: deterministic multilingual golden set now requires >=90% write precision and >=90% recall@3 for accepted cases; update/forget/conflict/decay coverage lives in `MemoryExtractor` scenarios, `MemoryMaintenanceTest` and `MemoryContext` tests.
- Verification: CI run https://github.com/tanishka1233/HmxAI/actions/runs/48535463312 green on `40671981bba1aeab808503a78a6ad657ebbf4266` (core JVM tests, app debug unit tests + `assembleDebug` + signed release APK, relay Go, cli Python). The follow-up commit is documentation-only.
- Not proven: live provider embedding cache-hit improvement; real-device voice/wake-word/battery/RAM/thermal measurements; on-device confirmation of the memory-recall and reply-language fixes (no adb device attached during this milestone).

## Memory recall fix after device report (2026-12-10)

Device evidence: "The user likes tea." was stored and visible in Memory, but a new chat asking
`mujhe kya pasand hai yaad hai` (and `did you know what I like`) answered that nothing was
remembered. Saying `see in memory` then made the model call `memory_search` and it answered
"Your memory says you like tea." Root causes: the product path used relevance-only injection,
the stored fact was English while the question was Hinglish (no shared keywords), the recall-all
phrase list did not cover the wording, the model was not told that stored memory existed when
nothing matched, and `memory_search` returned an empty list on zero keyword overlap.

Changes on `fix/memory-recall-preferences`:
- Product default changed to `MemoryContext.Mode.Auto`: the whole budget-capped memory is
  injected whenever it fits, so recall no longer depends on the exact wording. Relevance search
  is only the fallback for very large memories; the explicit full-memory switch still forces full.
- Recall questions are recognised in more Hinglish/English/Devanagari wordings
  (`mujhe kya pasand hai yaad hai`, `meri pasand kya hai`, `did you know what I like`,
  `what's my favourite ...`, `see in memory`, ...). This list is only a fast path, not the
  general mechanism.
- When stored memory exists but nothing was injected, the model is told memory exists and must
  call `memory_search` before claiming it remembers nothing.
- `memory_search` with no keyword match now returns the most recent stored items with
  `fallback: true`; those items are never recorded as edit candidates, so accidental edits are
  still blocked.
- Tests: recall patterns (including the exact device phrases), loop-level full injection and
  wording-independent hint, and search fallback.

Evidence: CI run <https://github.com/tanishka1233/HmxAI/actions/runs/48555203084> green on
`eaf73eeab85cb10227fccde6f73148010a5bb6fc` (all four jobs). On-device re-test with the new APK
is still required; CI cannot prove the model's reply.

## Coding / polyglot research workstream (2026-12-10)

Research only. No source, Gradle, schema, CI or dependency change was made; no
implementation phase was started. These documents record the analysis and the
proposed decisions for user review:

- `docs/roadmap/MAX_POLYGLOT_ARCHITECTURE_ANALYSIS.md` — Kotlin-first decision;
  C stays the native boundary; Python stays in the sandbox/CI; Rust, TypeScript
  and an embedded JavaScript runtime are rejected for now.
- `docs/roadmap/MAX_CODING_AGENT_FEASIBILITY.md` — bounded coding run profile
  reusing `AgentLoop`, `ToolRegistry`, the sandbox tools, `SpawnAgent` and
  `EvidenceLog`; read-before-write, diff review, checks, checkpoints.
- `docs/roadmap/MAX_REFERENCE_REPOSITORY_ANALYSIS.md` — Aether (MIT) is the main
  coding/workspace reference; DroidAgent (MIT) for plan/action and tool policy;
  Zero-Assist (MIT) for permission tiers/audit concepts; open-jarvis (MIT)
  deferred; HandleIT (LGPL-3.0) concepts only, no source copy.
- `docs/roadmap/MAX_CODING_WORKSPACE_PLAN.md` — in-app hybrid workspace (files,
  editor, changes, checks, terminal), read-only first, mobile-first.
- `docs/roadmap/MAX_SECURITY_AND_EXECUTION_ARCHITECTURE.md` — five permission
  tiers, command risk policy, sandbox isolation, network off by default,
  redaction, audit, checkpoint/rollback.
- `docs/roadmap/MAX_UPDATED_MASTER_ROADMAP.md` — now JARVIS-first; coding C1–C8
  is deferred to a later phase, with dependency graph and implementation order.
- `docs/roadmap/MAX_FEASIBILITY_EXECUTIVE_SUMMARY.md` — overall verdict
  "APPROVE WITH MODIFICATIONS" and the ten-question final recommendation.

Important corrections to this checkpoint:

- Phase 3 is **implemented on a branch**, not merged: `feature/max-phase-3-trust`
  at `9bf111f` contains R19, R20, R21, R22, R23 and R24, with CI run
  48698962107 green. Device verification is still pending.
- Phase 2 is complete for BM25-only retrieval; provider embeddings are still not
  wired.
- None of the coding proposals is implemented or device-verified. The next step
  is explicit user approval, not code.

Still unverified on device: the memory-recall fix from `45deab4` (new chat
recalling a stored preference), the J1 loop-detection and confidence-note
behavior, and all coding-workspace behavior. No adb device was attached during
this research.

## J1 trust completion (2026-12-11)

Phase 3 trust work (R19-R24) is implemented on `feature/max-phase-3-trust` and
is not merged into `main`:

- `8ec042f` — R19 grounding/citations, R20 second-opinion verifier, R22 nightly
  golden gate.
- `29d3acf` — R21 confidence UX, R23 run-wide loop detection and R24 tool-result
  schema normalization.
- `865c5d6` — guard precedence and normalizer refinements after the first CI run.
- `9bf111f` — a per-tool guard owns its own stop; the run-wide detector drops its
  count when a guard reacts, and successful reads/polls are never counted.

Final CI: <https://github.com/tanishka1233/HmxAI/actions/runs/48698962107> — all
four jobs green (relay Go, cli Python, app Android, core JVM). Dedicated core
tests cover the repeat-loop detector, the tool-result schema normalizer and the
unconfirmed-answer note.

Device verification is still pending. The on-device loop stop, the
"Done, but couldn't verify" card carrying a verifier reason, and the
memory-recall fix from `45deab4` have not been observed on a device.

## JARVIS-first roadmap revision (2026-12-10)

Strategic priority changed: MAX is a **JARVIS-like personal assistant first**.
The coding agent remains a future extension. This revision is documentation-only;
no source, Gradle, schema, CI or dependency change was made. It was committed to
the docs-only branch docs/jarvis-first-roadmap (`fab6940`) and its CI run
<https://github.com/tanishka1233/HmxAI/actions/runs/48626074919> passed. The
default branch was not touched.

New/updated documents:

- `docs/roadmap/MAX_JARVIS_FIRST_PRODUCT_ARCHITECTURE.md` — one `AgentLoop`, one
  tool layer, one memory, one permission layer; specialists are run profiles,
  capability groups, skills and bounded subagents, not separate runtimes.
- `docs/roadmap/MAX_MOBILE_AUTONOMY_PLAN.md` — setup health, launch verification,
  action guards, per-app adapters, recovery ladder, run timeline, autonomy tiers.
- `docs/features/MAX_VOICE_OSS_INTEGRATION_PLAN.md` — updated with the JARVIS-first
  priority section; wake word, neural VAD and offline TTS are the next voice work.
- `docs/roadmap/MAX_MEMORY_AND_PERSONALIZATION_PLAN.md` — explainable profile,
  lifecycle/privacy, multilingual retrieval, golden-set gate.
- `docs/roadmap/MAX_ANDROID_INTERACTION_PERMISSIONS_PLAN.md` — P0-P4 permission
  tiers, setup health, runtime checks, audit, revocation, no new permissions.
- `docs/roadmap/MAX_PROACTIVE_ASSISTANCE_PLAN.md` — precision dashboard, trigger
  reliability, daily brief, consent and budgets.
- `docs/roadmap/MAX_SELF_DEVELOPMENT_ARCHITECTURE.md` — observe/research/
  development/validation/integration lifecycle, budgets, rollback, hard security
  boundaries; staged S0-S4, nothing implemented.
- `docs/roadmap/MAX_FUTURE_CODING_AGENT_ARCHITECTURE.md` — C1-C8 preserved but
  deferred; extension points only.
- `docs/roadmap/MAX_UPDATED_MASTER_ROADMAP.md` — JARVIS-first Phase 7 (J1-J10),
  Phase 8 self-development (S0-S4), Phase 9 coding (deferred).

Verified capability classification (see the architecture doc for evidence):

| Capability | Status |
|---|---|
| Central orchestration | Implemented |
| Persistent memory | Implemented (BM25; embeddings not wired) |
| Natural voice conversations | Implemented (cloud-first) |
| Wake word "Hey MAX"/"MAX" | Missing |
| Multilingual understanding | Partial |
| Android device interaction | Implemented |
| App launching/interactions | Implemented |
| Permission-controlled automation | Partial |
| Web research | Implemented |
| Multi-step planning | Implemented |
| Proactive assistance | Partial |
| Context-aware personalization | Partial |
| Multimodal I/O | Partial |
| Reliability and recovery | Partial |

Next pending task per the revised roadmap: **J2 — assistant core hardening**.
J1 (Phase 3 trust, R21-R24) is implemented on `feature/max-phase-3-trust` at
`9bf111f` with CI run 48698962107 green, and is not merged. No implementation
was started in this documentation revision.

Constraints carried forward: no local Gradle/APK build; GitHub Actions only; no
push to the default branch; no unrestricted device shell; no default destructive
action; no unexpected paid service; no secret exposure; no duplicate agent
runtime; no unnecessary dependency.
