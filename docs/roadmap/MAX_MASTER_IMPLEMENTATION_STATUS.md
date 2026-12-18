# MAX Master Implementation Status

Last updated: 2026-12-13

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
| Provider routing merge | `3d32853` on `main`; CI <https://github.com/tanishka1233/HmxAI/actions/runs/48923447806> |
| Memory parity merge | `1613b45` on `main`; CI <https://github.com/tanishka1233/HmxAI/actions/runs/48924860429> |
| JARVIS-first feature branch | `feature/max-jarvis-next-phase` (J1 trust merged, J2 timeline/profiles/budget spend, prompt and runtime trims) |
| Latest JARVIS-branch CI | <https://github.com/tanishka1233/HmxAI/actions/runs/49056031138> (`a9263a0`) |

The Phase 1 branch was fast-forwarded into `main` after its acceptance run passed.
No force-push was used. The pre-existing local reports under docs/features are
preserved locally and intentionally not rewritten by roadmap work.

## Phase status

| Phase | Result | Evidence |
|---|---|---|
| Phase 0 | Complete (prior work) | Token guardrails and prompt baseline committed before Phase 1 |
| Phase 1 | Complete | CI run 48242746968; chat 7,553 / phone 17,042 / web 15,352 / all 24,944 tokens; R05 tool reduction 35.96% / 43.55% / 40.70% / 44.47%; R12 hard compactions 7 -> 0 |
| Phase 2 | Implemented (BM25-only retrieval; embedding adapter not wired) | CI run 48535463312 green; R14 hybrid interface + BM25 fallback, R15 dedupe/conflict/decay, R16 episodic ranking, R17 multilingual + ambiguous-save confirmation, R18 >=90% write precision and recall@3 |
| Phase 3 | Implemented, device verification pending | Grounding/citations, second-opinion verification, unconfirmed-answer note, nightly golden evaluation, run-wide repeat-loop detection and tool-result schema normalization merged as `3d8bc4b`; CI <https://github.com/tanishka1233/HmxAI/actions/runs/48926220897> |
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

## Internal chat vs capsule provider split (2026-12-11)

Device report: with Gemini 2.5 Flash selected, an internal chat sentence answered with
"ChatGPT quota used up", while the same sentence sent from the Home Screen capsule worked.

Root cause, from code tracing (no device attached, so the exact user configuration is not proven):

* The chat page and the capsule did not share one route. The capsule starts a task:
  `CapsuleInputOps` -> `TaskService.start` -> `TaskRun.execute` -> `ConversationStore.runMainChoice`
  -> `TaskModelSnapshot.capture`, which resolves the conversation's main model (or the global main
  model) plus the main fallback chain.
* The chat front desk built its brain from the Call Mode Think selection instead:
  `MaxApp` -> `deskModel` -> `resolveDeskModelList`, keyed on `VoiceSelections.think` (`Light`
  by default, `Main`, or an explicit `Own` configuration) and the call-only
  `thinkUseFallbackChain`. The same function feeds voice calls through `CascadeEngine`. The Call
  Mode copy describes that setting as the model for voice and AI phone calls and call summaries,
  not for the chat page. Binding it to an explicit ChatGPT model therefore made chat replies use
  ChatGPT while the capsule task used Gemini.
* Independently, the front-desk fallback wrapper returned only the last member's error. A
  transient Gemini failure followed by a ChatGPT backup failure surfaced "ChatGPT quota used up"
  even though the request was addressed to Gemini. The task path already had the correct rule
  (primary error plus a chain summary), the front desk did not.

Changes on `feature/provider-routing-chat-vs-capsule`:

* Front-desk model resolution now takes a surface: chat follows the main role, the conversation's
  own model choice and the main fallback chain, exactly like a task started from that
  conversation; voice calls keep the Call Mode Think selection and its call-only chain.
* The front-desk fallback wrapper now reports the primary failure and lists every tried member,
  and hands task/daily budget errors through unwrapped, matching `ModelCaller`.
* Privacy-safe route diagnostics record the entry point (internal chat, capsule, task), role,
  group id when the route is a model group, provider id/name, model, endpoint host only, whether
  the conversation choice or global settings were used, the number of configured backups, fallback
  use and its normalized reason, the backups actually tried (model and normalized reason), outcome,
  HTTP status and a normalized error category. Keys, authorization headers, query strings, prompts,
  replies and screen contents are never recorded.
* Tests: the chat route and the capsule snapshot resolve the same primary and fallback members
  for the same Gemini selection even when Call Mode points at ChatGPT; a conversation override is
  honoured and an unusable override falls back to the global main model like a task; chat without
  a main model stays unconfigured even when Call Mode has one; route records keep only the host
  and normalized categories; the fallback wrapper reports the primary error instead of the last
  backup's quota error.

Device verification (2026-12-12): the user installed the CI-built APK on a physical Android device
and confirmed that internal chat and capsule provider routing now resolve the same model, and that
the spurious "ChatGPT quota used up" reply for a Gemini request is gone. The exact Call Mode/Light
configuration was not captured, but the reported split no longer reproduces.

Evidence: CI run <https://github.com/tanishka1233/HmxAI/actions/runs/48835205050> green on
`1082472fdcc4850f18ddb49f886e771637fd64e4` (core JVM, app debug unit tests plus debug and signed
release APKs, relay Go, cli Python). Earlier green run
<https://github.com/tanishka1233/HmxAI/actions/runs/48832541207> covered `f322974`. Branch
`feature/provider-routing-chat-vs-capsule`, commits `888d3e9`, `968dce5`, `c9d3d13`, `5e52a58`,
`e4238c8`, `a82d24d`, `f322974`, `1082472`. Merged to `main` on 2026-12-12.

## Memory recall parity with the reference assistant (2026-12-11)

Branch `feature/memory-recall-mika-parity` (commits `1178ce8`, `a4e9061`) makes recall
wording-independent and handler-parity complete:

* Unicode tokenizer (Latin, Devanagari, accents; CJK scripts split as their own tokens) and a
  literal `lookup` for user-driven search/edit, so a query no longer has to share ASCII words
  with the stored sentence.
* Full memory injection scales with the model's context window instead of a fixed tiny budget;
  relevance search remains the fallback for very large memories.
* Rejecting a pending memory change restores the previous approved content instead of deleting
  it; confirmations accept Hindi, Hinglish and Devanagari wording.
* Tests cover Devanagari/accented tokens, Hindi recall, literal lookup, window-scaled injection,
  reject/revert, and the confirmation patterns.

Evidence: CI run <https://github.com/tanishka1233/HmxAI/actions/runs/48742888690> green
(core JVM, app debug unit tests plus debug and signed release APKs, relay Go, cli Python).
On-device recall with the new APK is still required.

## Default-branch merge checkpoint (2026-12-12)

Both approved branches were merged into `main` with merge commits, preserving history
(no force-push, no reset, no unrelated changes):

* `feature/provider-routing-chat-vs-capsule` merged as
  `3d32853faba7251a8d3f1bce0af1495748adbb63`; post-merge CI run
  <https://github.com/tanishka1233/HmxAI/actions/runs/48923447806> green on all four jobs.
  The user had already installed the CI APK and confirmed on a physical Android device that
  internal chat and capsule routing agree and the spurious ChatGPT-quota reply is gone.
* `feature/memory-recall-mika-parity` merged after a separate review as
  `1613b455f3bb66c32a474e935b01239e45fda762`; post-merge CI run
  <https://github.com/tanishka1233/HmxAI/actions/runs/48924860429> green on all four jobs.
  The review confirmed the two commits are based directly on `main`, touch no provider-routing
  files, keep the encrypted store and existing memory APIs, and add tests for Devanagari,
  Hinglish, literal lookup, window-scaled injection and reject/revert. Nothing in the diff
  adds storage, network or telemetry beyond the existing local memory store.

## J1 Phase 3 trust validated on the JARVIS branch (2026-12-12)

`feature/max-phase-3-trust` was merged into `feature/max-jarvis-next-phase` (feature-to-feature,
not into `main`) because it had been implemented on an older base. Merge commit
`3d8bc4b421326ef08767f1d5949332907e85075e`; CI run
<https://github.com/tanishka1233/HmxAI/actions/runs/48926220897> green on all four jobs.
It brings R19 grounding/citations, R20 second-opinion verification, R21 unconfirmed-answer note,
R22 nightly golden evaluation workflow, R23 run-wide repeat-loop detection and R24 tool-result
schema normalization. Device verification of J1 behavior is still pending.

## J2 assistant core hardening: run timeline (2026-12-12)

First J2 increment on `feature/max-jarvis-next-phase`: `RunTimeline` is a core read model over the
existing redacted run events. It projects each step (plan, action, control gate) with target,
result, failure flag and tool duration, plus a failure explanation with a next step derived from
the typed `FailKind`. `RunRecords.timeline()` builds it and falls back to summary metadata for old
records. It is not a second runtime and adds no storage, network, logging or new permission.
Tests cover action result/duration, rejected light-model replies, guard and unknown failures,
cancellation (not a failure), clipping, control gates, and the legacy-summary fallback.

Second J2 increment: `RunProfile` makes the run profile an explicit, code-defined bundle
(`wire`, allowed capability provider ids, read-only) over the existing `RunSpec`. The trigger
condition check now applies one ConditionCheck profile instead of repeating `setOf("web",
"sandbox")` and `readOnly = true` at the call site, and the usage estimator reuses
`RunProfile.of(toolNames)` instead of a duplicated tool-name classification. Chat keeps the
default capability set and never widens an existing restriction. This adds no runtime, prompt,
permission or tool behavior. Tests cover label inference, default preservation, restriction
preservation and spec-field preservation.

Third J2 increment: a failed run read through `history_read` now carries a compact `failure`
(kind, reason, next step) and the last timeline points (step, kind, label, target, result,
duration). Successful runs keep their previous output, so the token cost is only paid when
explaining a failure. Tests cover a guard failure with its action target and duration.

## Universal prompt trim: step label declared once (2026-12-12)

Fourth increment, on `feature/max-jarvis-next-phase`, commits
`137c56304db4864e68393ea859a8851b7e4f4e1f` (code) and
`107edfdfa63e0ada346708922cdb3cf63b437cc6` (goldens). Every tool schema used to repeat the same
55-byte `reason` description ("Step label.") on 78 of 99 surfaces. The field is still declared on
every non-owned tool as a bare optional string, so a strict `additionalProperties: false` schema
stays self-consistent and the model still sees that it can send the label, but the meaning is
stated once in `principles.md` next to the progress-note rule. Tools whose own field is named
`reason` (for example `hand_to_user`) keep their specific description and enum; `Args.allowed`
still accepts the optional label everywhere. `BatchRunner.spec` emits the same bare field for
`do_steps`. No tool behavior, permission, confirmation or redaction path changed.

Measured fixed surface, same `everything` combo as `PromptSurfaceTest`:

| Layer | Before (bytes/tokens) | After (bytes/tokens) | Reduction |
|---|---|---|---|
| chat | 30,226 / 7,553 | 29,633 / 7,405 | 593 B / 148 tok (2.0%) |
| phone | 68,221 / 17,042 | 66,844 / 16,698 | 1,377 B / 344 tok (2.0%) |
| web | 61,446 / 15,352 | 60,209 / 15,043 | 1,237 B / 309 tok (2.0%) |
| all | 99,848 / 24,944 | 97,715 / 24,411 | 2,133 B / 533 tok (2.1%) |

The saving applies to the system-prompt-plus-tools block sent on every model call, so it is paid
back on each step of every task. All four layers stay below the `PromptBudgetGate` proposed targets
(8,000 / 18,000 / 16,000 / 28,000).

Snapshot regeneration path: prompt-facing changes touch `prompt-surface`, `loop-snapshots` and
`prompts/golden`, none of which could be regenerated without a local Gradle build. `ci.yml` now
accepts a `workflow_dispatch` boolean input for golden regeneration (dispatch with
`-f update_goldens=true`); it runs `:core:test` with
`-PupdateSnapshots` and `UPDATE_GOLDEN=1`, then uploads the three resource directories as an
artifact for review and commit. Run <https://github.com/tanishka1233/HmxAI/actions/runs/48950050736>
produced the committed goldens; its `core (JVM)` job was green, while the `app (Android)` job hit
two unrelated timing-sensitive tests (`WebDownloadsTest.perTaskQuotaAndTimeout`,
`CapsulePreviewTest.unchangedFramesAreNotPushed`) that passed on the verification run.

Verification: CI run <https://github.com/tanishka1233/HmxAI/actions/runs/48951204504> on
`107edfd` is green on `core (JVM)`, `app (Android)`, `relay (Go)` and `cli (Python)`. Core tests
cover the bare-field schema, the removal of the repeated sentence from every tool definition, and
that the instructions still name the optional label. Loop snapshots changed only in the system
length/hash and tools hash lines; no message, outcome or verification line moved.

Limitations: no device run for this change, so model use of the bare `reason` field (and therefore
the user-visible step labels) is not yet confirmed on hardware. The prompt-budget measurement is
an estimate, not provider usage. The first `app` failure above is recorded as flaky rather than
fixed.

Next task: apply the same measurement-then-trim method to the remaining schema-heavy tools
(`do_steps`, `do_each`, `web_interact`) only where guidance already exists in the capability
sections, or move to the runtime context path (estimate reuse, adaptive command-output clipping)
which needs no prompt goldens.

## Universal performance: fixed-surface reuse and text scan (2026-12-13)

Fifth increment, on `feature/max-jarvis-next-phase`, commits
`a932fedad35d2514830491d4fe9793e6d25b35c2` (code) and
`b871881` (regenerated goldens, layout guard, performance report). It changes no tool behavior,
permission, confirmation, redaction or storage path.

Implementation summary:

- `ModelCaller` computed the system-prompt-plus-tool token estimate inside every attempt. Those
  inputs cannot change between attempts of one tool offer, so the value is now reused until the
  prompt string or the tool-list object changes (a group expansion or a new task). The need-based
  model pool uses the same value. A scan counter records the work.
- `TokenEstimate` counts ASCII bytes directly. ASCII can never be a wide script, so the code-point
  lookup and the Unicode script/block checks are skipped; the result is unchanged.
- `prompts/tools/do_steps.md` drops wording already carried by the step fields and the `batch`
  capability section (examples, per-field wait explanations) while keeping every rule: local step
  checks, same-screen requirement (`mixed_surface`), refs visible before the batch, judging steps,
  unchanged-screen caution, and reading the result before claiming success.

Measured fixed surface, same `everything` combo as `PromptSurfaceTest` (after the step-label
increment):

| Layer | Before (bytes/tokens) | After (bytes/tokens) | Reduction |
|---|---|---|---|
| chat | 29,633 / 7,405 | 29,633 / 7,405 | none (`do_steps` not offered) |
| phone | 66,844 / 16,698 | 66,435 / 16,596 | 409 B / 102 tok (0.6%) |
| web | 60,209 / 15,043 | 59,800 / 14,940 | 409 B / 103 tok (0.7%) |
| all | 97,715 / 24,411 | 97,306 / 24,309 | 409 B / 102 tok (0.4%) |

Cumulative against the branch baseline: chat −148 tokens (2.0%), phone −446 (2.6%), web −412
(2.7%), all −635 (2.5%), all below the `PromptBudgetGate` targets.

Runtime measurements from the same CI run: on a 116,890-byte ASCII corpus (40 scans, best of 3
after warmup) the ASCII scanner took 5,111,754 ns against 566,688,431 ns for the code-point
scanner, 110.86x faster. The equivalence test covers Chinese, kana, Hangul, full-width punctuation,
emoji surrogate pairs and mixed text. `ModelCallerOverheadTest` proves one full fixed-surface scan
per tool offer and none on subsequent calls; a group expansion or a new task adds exactly one.
These are scanner/work-counter measurements, not end-to-end latency.

Tests: `ModelCallerOverheadTest.fixedSurfaceIsScannedOncePerToolOffer`,
`TokenEstimateTest.asciiFastPathMatchesCodePointScanner`,
`TokenEstimateTest.asciiScannerIsFasterThanCodePointScanner`, and
`PromptLayoutTest.batchedStepGuidanceStaysConcise` (1.2 KB ceiling plus the rules the fields do not
carry). Evaluation: CI run <https://github.com/tanishka1233/HmxAI/actions/runs/49050097288> on
`a932fed` is green on `core (JVM)`, `app (Android)`, `relay (Go)` and `cli (Python)`, with golden
regeneration enabled; the `regenerated-goldens` and `core-test-results` artifacts were produced.
Loop snapshots changed only in the tools hash line of the batch scenario; no message, outcome or
verification line moved.

Limitations: no device run, so end-to-end latency, battery and provider cache-hit changes are not
measured; the token figures are app-side estimates, not provider usage. The `do_steps` wording is
shorter but keeps all rules, with golden coverage only.

Next task: remove repeated history estimation per step (incremental prefix sums) or trim the
remaining schema-heavy tools (`do_each`, `web_interact`) where the capability text already carries
the guidance. The full before/after table lives in
`docs/roadmap/MAX_UNIVERSAL_PERFORMANCE_REPORT.md`.

## J2 assistant core hardening: budget spend (2026-12-13)

Sixth J2 increment, on `feature/max-jarvis-next-phase`, commit
`a9263a00dba8ce4624926d29ca361cc7973b675f`. A run that stops at its step, token or time limit can
now be explained with the figures the run itself recorded instead of a generic sentence.

`RunTimeline` gains an optional `spend` (highest step reached, metered input+output tokens, run
time, and the limits from the task-started event). It is derived only from events the run already
wrote: no new field, storage, model call, network access or permission. Records without a
task-started event and without model-call accounting keep a null spend, so old runs are unchanged.
The next-step line for a token or step or time stop names the actual numbers when they exist
("used 5200 of its 5000 token budget", "8-step limit", "after 300 s") and falls back to the
previous wording otherwise.

`history_read` includes the same figures as a small `spend` object inside its existing failure
block, so a successful read keeps its previous size and the extra tokens are paid only when
explaining a failed run. Tests cover token, step and time stops, a record without metered usage,
and the tool projection.

Verification: CI run <https://github.com/tanishka1233/HmxAI/actions/runs/49056031138> on `a9263a0`
is green on `core (JVM)`, `app (Android)`, `relay (Go)` and `cli (Python)`; no prompt or golden
changed, so the fixed surface and loop snapshots are untouched.

Limitations: the spend is only as accurate as the saved events. A run killed before it writes its
task-end or model-call event reports no duration or token figure, and the provider's own billing
can differ from the reported usage. No device run for this increment; it changes no UI, tool
behavior or device path.

Next task: remove repeated history estimation per step (incremental prefix sums) or trim the
remaining schema-heavy tools (`do_each`, `web_interact`) where the capability text already carries
the guidance, then move to the next JARVIS roadmap milestone once J1/J2 device checks are possible.

## App choice: open the app the user named (2026-12-14)

Reliability increment on `feature/max-jarvis-next-phase`, commits `151619a` (name lookup),
`eb91366` (self-contained failure text), `3e0ac94` (exact-only resolution, final code) and
`6c6c302` (regenerated goldens).

Problem: `phone_launch_app` accepted only an exact package. The model had to choose a row from a
long `phone_list_apps` result, so a neighbouring label (`Amazon` and `Amazon Business`), a clone, or
a package remembered from an older task could open the wrong app while the tool still reported
success.

Implementation:

- `phone_launch_app` now takes `name` (the app label as the user said it) or the exact `package`;
  one of them is required. The schema no longer requires `package`, and the prompt tells the model
  to pass the user's name instead of recalling a package.
- `AppLookup` resolves the query against the live installed list. Only an exact package or an
  exact label (case and spacing ignored) is opened. Two installed apps with that whole label return
  `app_ambiguous` with their packages; a partial name opens nothing and returns `app_name_not_found`
  with the closest installed labels and packages, most specific first. A `name` that points at a
  different package than the one passed is rejected as `invalid_arguments`.
- Only packages returned by the installed list can be opened: a package is never invented or
  recalled from another task. A successful name launch returns `resolved` (`name`, `package`,
  `label`); the run record and observation use the resolved package and label.
- `phone_list_apps` and the launch guidance say that a label is accepted. The two refusals have
  their own feedback entries and are treated as not executed by replay.

Safety: argument and text handling only. Same Write risk, confirmation gate, permission tiers,
audit events and resource limits; no new storage, network call, shell command or device permission.

Tests: `AppLookupTest` (exact label and package, duplicate labels, partial names never open,
suggestions, blank labels) and `LaunchAppNameTest` (name opens, ambiguity, unknown name,
name/package contradiction, package-only path, missing arguments), plus both failure texts captured
in `PromptSurfaceFeedback`.

Fixed surface after the change (`PromptSurfaceTest` layers): chat 7,447 tokens (+42), phone 16,628
(+32), web 14,982 (+42), all 24,341 (+32); all still below the `PromptBudgetGate` targets. The only
tool-surface change is the new `name` parameter; loop snapshots changed only in the tools hash line.
These are token estimates, not provider usage.

Verification: CI run <https://github.com/tanishka1233/HmxAI/actions/runs/49224775279> on `6c6c302`
is green on `core (JVM)`, `app (Android)`, `relay (Go)` and `cli (Python)`. Goldens were regenerated
by run <https://github.com/tanishka1233/HmxAI/actions/runs/49223280090> and committed from its
artifact.

Limitations: no device run, so the reported wrong-app behavior is not yet confirmed fixed on
hardware. Name resolution covers main-app labels; a clone's separate label is not resolved, so pass
its package and `user` from `phone_list_apps`. A partial name deliberately costs one extra round
trip. The wrong-element half of the report is untouched; coordinate taps and stale refs still need a
run record from a failing task.

Next task: on a device, confirm that a named app opens the intended one and that an ambiguous or
partial name opens nothing; then diagnose wrong-element taps from the run records of the same task.

## J5 hands-free "Hey MAX" (2026-12-15)

First J5 milestone on `feature/max-jarvis-next-phase`, commits `c4f827c` (backend groundwork),
`105280d` (wake pack moved into the generated catalog), `230d92b` (listener, switch, strings),
`97b6ff8` (curly quotes for `values-ko`/`values-tr`), `702f9f9` (heard/not-heard hint split),
`80a72c0` (spotter constructor and recorder teardown) and `f3f22de` (recovery text, documentation).

Goal: say "Hey MAX" with the screen off and MAX starts the request. The switch is **off by default**
and can only be turned on by the user.

Implementation:

- `WakeListenService` is a microphone foreground service (`START_NOT_STICKY`) started from a visible
  MAX only — `MainActivity` and the settings page re-arm it. It owns one persistent
  `MAX is listening / Say Hey MAX` notification whose stop action turns the switch off.
- Option A: `PcmRecorder(streaming = true, unbounded = true)` hands each frame straight to
  `SherpaWakeSpotter`; nothing is buffered, written or sent before a detection, and nothing is
  persisted afterwards either.
- The spotter is the sherpa-onnx `KeywordSpotter` already inside `app/libs` (no new dependency).
  The keywords line is generated on device from the pack's own `tokens.txt` by greedy longest match
  (`▁HE Y ▁MA X`), reproducing `sherpa-onnx-cli text2token`; a vocabulary that cannot encode the
  phrase is refused instead of approximated.
- Model distribution: `WakePack` reads the pack with family `kws_zipformer` from the normal voice
  pack store, which the recognition catalog filters out by family, so it can never be chosen as a
  speech model. `tools/voice-models/packs.json` is the source of truth; downloaded only from the
  switch (user tap = consent), never from the catalog list. `VoicePackInstaller.download(…,
  register = false)` keeps it unregistered, and `VoicePackStore.cleanup` is given the id so the
  directory survives startup.
- Handoff: on a hit the service vibrates, stops its recorder, and starts the app's existing voice
  input for one utterance; the transcript goes to `TaskService.start`. When Android refuses that
  foreground start the text becomes a dismissible notification instead of being lost. While MAX's
  own interface is visible the service keeps its notification but releases the microphone, and it
  retries every 3 s when the microphone is busy.
- Failure paths have their own strings in all 13 languages: model missing (re-download via the
  switch), model unusable on this device, wake unavailable, nothing heard, task pending. `VIBRATE`
  is the only added permission (normal, no prompt); no new dangerous permission.

Tests: `WakeWordGateTest` (gate starts closed, opens for one window, reopens and expires),
`WakeKeywords` encoding test, `VoicePackCatalogTest` (five packs, wake pack not in the STT list),
`VoicePackStoreTest.cleanupKeepsPackIdsTheRecognitionCatalogCannotDescribe`,
`SherpaOnnxBackendTest.everyRecognitionPackIsSupportedAndOnlyTheWakePackIsNot`,
`FeatureFlagsWakeTest` (default off, persists), and the Python tool tests now expect the wake pack
and regenerate `catalog.json` byte for byte. `StringResourcesTest` still sees identical key sets in
all 13 locales.

Verification: CI run <https://github.com/tanishka1233/HmxAI/actions/runs/49464039973> on `f3f22de`
is green on `core (JVM)`, `app (Android)`, `relay (Go)` and `cli (Python)`. Three earlier runs on
this increment failed honestly and were fixed: raw ModelScope URLs the downloader refuses, a
straight apostrophe aapt rejects in `values-ko`/`values-tr`, and two hint strings the service asked
for that had not been added.

Limitations: **wake detection is proven on one phone; the rest is not.** On 2026-12-15 an ADB
session against the owner's CPH2579 (Android 15) caught two crashes that only a device could show:

1. `KeywordSpotter(assetManager = …)` aborted inside sherpa-onnx's native loader
   (`Read binary file: Load … failed`) as soon as the first listen ran, which is the crash loop the
   user reported; the switch stayed on so every open died again. Fixed in `7a29bd2` by building the
   spotter with `KeywordSpotter(config = config)` (the file path, never the asset manager).
2. When notifications were denied, `WakeListenService` stopped itself without ever calling
   `startForeground()`, and Android killed MAX with
   ForegroundServiceDidNotStartInTimeException — the second crash loop. Fixed in `fbd4c0d` by
   promoting before deciding anything and refusing the start in `sync()` instead; the row now names
   the microphone or notification reason, and `1f7bafe` re-arms on every visible start so a grant
   made in system settings takes effect on return.

On the `7a29bd2` dev build the device log showed the spotter loading without the native abort, the
microphone foreground service and its ongoing `MAX is listening` notification running, and a
"Hey MAX" played through the phone speaker changing the notification to `I heard you`; the request
recorder then opened and, with nothing spoken, the notification said `I didn't catch that` (the
stale-title bug, fixed in `fbd4c0d` so listening puts the normal title back). **`fbd4c0d` and
`1f7bafe` are CI-green but not yet device-run**: the ADB link dropped before they could be
installed, and the CI debug keystore differs per run, so the dev package has to be uninstalled
before the new one goes in.

Still unproven: wake accuracy and misses at 1 m / 3 m, screen-off behaviour, battery and RAM over an
hour, false wakes from a TV or fan, microphone arbitration during calls (a call has only been
reasoned about), the real in-app pack download (the pack was placed on the device by hand for the
device run), and the full request-to-task handoff (the detection was proven, but the request audio
was silence, so no transcript reached `TaskService`). Expected honestly: noisy places (street,
market, TV) will miss the phrase sometimes and a TV saying "MAX" can wake it; a quiet room, fan/AC
and a garage should be fine; a pocket or bag is hard. One fixed English phrase and one threshold;
no custom phrase. The notification still says "MAX is listening" while the app is in front and the
microphone is released. If notifications are denied the service refuses to listen instead of
running without its visible sign.

Device checklist (partly run) and the full design note live in `docs/dev/wake-word.md`: switch-on
download, screen-off wake and request, in-app microphone ownership, an hour of battery and no file
growth, TV/fan false-wake count, 20 phrase repetitions at 1 m and 3 m, a call in progress, switch
off, reboot (listening only starts after MAX is opened), and a cleared-data re-download.

Next task: run that checklist on an arm64 phone and record the numbers; then tune the detection
threshold from real counts rather than guesses, and decide whether a second phrase or a language
pack is worth the size.


## Unified MAX assistant modes and agents (2026-12-18)

Branch start: clean branch `feature/max-unified-agents` created from the validated
`feature/max-opencode-agents` tip `fb52f45cc3a12cb5e611fe91ea5de0a23dcf50ce`
(CI run `49953706694` green on core/app/relay/cli). This increment does not merge or rewrite
`main` or any published branch. All validation runs through GitHub Actions `ci.yml`; local
Gradle/APK execution and device signing are not used.

### Architecture implemented

- **One central agent registry and manager** (`core/.../agent/AgentDefinition.kt`,
  `AgentRegistry.kt`): structured `AgentDefinition` (id, name, description, role, capabilities,
  modes, tools, memory policy, model requirements, permissions, output preferences, version,
  source), built-ins `max-assistant`, `opencode`, `researcher`, `data-analyst`, `writer`,
  `device-operator`, and `AgentManager` for catalog/compatibility, manual and automatic
  planning, self/cycle rejection, cooperative cancellation, run status, audit, and token/latency
  telemetry. All built-ins are available in both modes; no per-agent conversation store is added.
- **App runtime integration** (`app/.../agent/MaxAgentRuntime.kt`): the installed OpenCode CLI is
  dynamically registered/updated/unregistered in the shared registry only while the existing
  installer reports installed. Discovery never starts the sandbox/server. The selector keeps
  installed vs compatible vs server-running vs available/free model count vs selected model vs
  token usage separate; paid providers are never labelled free.
- **Conversation persistence and frozen execution**: `ConversationSettings` gains `mode` and
  `agentId`, stored in the existing `<id>.settings.json` sidecar (corrupt/unknown values tolerate
  defaults; default settings delete the sidecar; branches copy both fields independently).
  Unmaterialized drafts keep pending mode/agent alongside pending main-model choices and flush
  together on first send. `TaskModelSnapshot` and `TaskRun` freeze mode/agent at task start;
  `RunPrepStages` injects `AgentPrompts` only for Coding mode or a selected/auto specialist so the
  default Chat prompt stays byte-identical. `ChatSendOps` routes Coding or explicit-agent sends
  directly to the task service instead of the front desk.
- **UI**: the drawer mode control adds exactly two primary buttons (Chat, Coding) above shortcuts,
  search, and history. The agent chip above the main-model chip opens an agent sheet with Automatic
  and all compatible agents, showing installed/compatible status plus OpenCode server, model,
  and usage facts. New strings are default-only with `translatable="false"`; existing screens,
  visual identity, and unrelated features are unchanged.
- **Shared memory boundaries** (`core/.../learn/memory/MemoryBoundary.kt`): five boundaries
  (shared preferences, conversation context, agent working, task, persistent knowledge) with
  relevance ranking, deterministic token budgets/eviction, sensitivity filtering, per-agent
  write policy, scope checks, and honest persistence reporting (`persisted` only when a durable
  callback confirms).
- **Controlled self-development** (`core/.../selfdev/SelfDevelopment.kt`): guard rejects
  protected branches, path escapes, missing validation/rollback, signing/credential changes,
  permission bypass, untrusted installs, hidden actions, exfiltration, paid spending, and direct
  production changes. Controller requires explicit user approval, applies only on the matching
  isolated branch, rolls back on validation/write failure, and audits every transition.

### OpenCode and provider/model status

No installer, sandbox, loopback server, v2 client, or existing OpenCode screen was replaced.
OpenCode remains installed once from Settings and is exposed in normal conversations through the
shared registry after install. Free OpenCode Zen models continue through the existing local
OpenCode bridge (direct public Zen API calls return `429 FreeUsageLimitError`); OpenCode Go
(`https://opencode.ai/zen/go/v1`), paid Zen, Gemini, OpenRouter, and custom compatible providers
keep their normal adapters and configuration. Zen free routing applies only on the Zen base URL
and only to free models (or unknown-price `big-pickle` / `*-free` IDs). CI covers compile and
unit tests only; real-device install, server start, free-model chat, auth/quota, mode switch,
and agent persistence remain unverified until a device run is available.

### Performance and telemetry evidence

- Default Chat with no selected agent adds no prompt bytes; Coding/specialist prompts are
  appended after the existing stable base prefix, preserving prefix reuse for cached prompts.
- `AgentManager` records deterministic test evidence for lifecycle latency, input/output tokens,
  result previews, audit events, rejection, and cancellation
  (`UnifiedAgentManagerTest.runRecordsLifecycleAuditTokensAndLatency`, measured 500 ms and
  120/30 tokens in the test clock; this is telemetry plumbing evidence, not provider latency).
- Automatic planning only selects a specialist on clear intent/capability matches; small talk
  stays on MAX Assistant, and self/cycle requests reject without duplicate model/tool calls.
  The manager does not make model calls itself; execution stays in the existing task pipeline.
- Prompt/memory budgets avoid duplicate injection; `MemoryBoundaryTest` verifies deterministic
  relevance ranking and token-budget truncation/eviction.
- No device-level latency, battery, or provider-billed token measurement is claimed from CI.

### OSS research and licensing

Studied AntiGem (`https://github.com/antigem/antigem`) README/architecture and confirmed its
license is GPLv3 while MAX is Apache-2.0. Only ideas/concepts were reviewed; no AntiGem code or
assets were copied. The implemented slice follows MAX's existing Kotlin/Compose + sandbox +
loopback OpenCode integration and clean-room code, preserving the repo's existing installer and
OpenCode UI. Other provider/model endpoints and IDs were not invented; pre-existing presets and
officially supported OpenCode Zen/Go behavior are retained.

### Tests added in this increment

- Core: `UnifiedAgentManagerTest` (shared ecosystem, registry conflicts/updates, catalog
  installed/compatible distinction, manual/automatic delegation, self/cycle rejection, lifecycle
  audit/tokens/latency, prompt injection/prefix preservation, cancellation), `MemoryBoundaryTest`
  (validation, sensitivity, scope, policy, persistence honesty, budgets/ranking/eviction),
  `SelfDevelopmentControllerTest` (guard blocks, approval requirement, branch match, rollback,
  audit).
- App: `ConversationSettingsTest` (mode/agent round-trip, corrupt/unknown tolerance, default
  delete, independent branch copy), `ChatViewModelTest` (mode/agent selection and persistence on
  first send, pending draft materialization with main model, cross-conversation isolation and
  main-model change preservation), `MaxAgentRuntimeTest` (OpenCode dynamic registration only when
  installed, server/model/free/selected/usage separately exposed, unregister on removal),
  `TaskModelSnapshotTest` (frozen mode/agent independent of later conversation changes).

### Verification and blockers

Verification is the GitHub Actions `ci.yml` workflow on `feature/max-unified-agents` (core JVM,
app Android unit tests/debug assemble, relay Go, CLI Python); see the final task report for the
exact run link and commit. Device validation remains blocked: no device/ADB is connected, so
OpenCode install/server/free-Zen main chat, Chat/Coding UI buttons, agent selector persistence,
mode switch during a running task, notifications/permissions, and measured real latency/token
usage still require on-device verification. Do not infer device correctness from green CI.

Next task: run the device checklist for OpenCode install -> registry selector -> free Zen chat
-> Coding mode task -> switch conversation/mode while running -> verify frozen snapshot and
persistence; record real telemetry and fill any UX gaps found.
