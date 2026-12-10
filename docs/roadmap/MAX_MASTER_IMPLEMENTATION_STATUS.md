# MAX Master Implementation Status

Last updated: 2026-12-10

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

The Phase 1 branch was fast-forwarded into `main` after its acceptance run passed.
No force-push was used. The pre-existing local reports under docs/features are
preserved locally and intentionally not rewritten by roadmap work.

## Phase status

| Phase | Result | Evidence |
|---|---|---|
| Phase 0 | Complete (prior work) | Token guardrails and prompt baseline committed before Phase 1 |
| Phase 1 | Complete | CI run 48242746968; chat 7,553 / phone 17,042 / web 15,352 / all 24,944 tokens; R05 tool reduction 35.96% / 43.55% / 40.70% / 44.47%; R12 hard compactions 7 -> 0 |
| Phase 2 | Implemented (BM25-only retrieval; embedding adapter not wired) | CI run 48535463312 green; R14 hybrid interface + BM25 fallback, R15 dedupe/conflict/decay, R16 episodic ranking, R17 multilingual + ambiguous-save confirmation, R18 >=90% write precision and recall@3 |
| Phase 3 | Not started | Grounding, second-model verification, evaluation, loop detection, tool schema validation |
| Phase 4 | Not started | Proactive feedback, trigger reliability, cost-aware routing, skill versioning |
| Phase 5 | Not started | Hands-free wake word, multilingual voice, neural VAD, offline TTS, speaker verification |
| Phase 6 | Not started | Encrypted backups, remote TLS, device tiering, retention controls |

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
