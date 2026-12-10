# MAX Memory and Personalization Plan

> **Status:** planning only. No memory schema, prompt, store or test was changed.
> Static inspection of `main` at `45deab4`.
>
> **Related:** `docs/roadmap/MAX_JARVIS_FIRST_PRODUCT_ARCHITECTURE.md`,
> `docs/roadmap/MAX_SELF_DEVELOPMENT_ARCHITECTURE.md`,
> `docs/roadmap/MAX_UPDATED_MASTER_ROADMAP.md`.

## 1. Goal

MAX should feel like it knows the user: stable preferences, people, routines,
projects, language habits and recent context. It must do this with consent,
privacy and honest retrieval, not by hoarding everything.

## 2. What already exists

| Component | Role | Status |
|---|---|---|
| `MemoryStore` | Add, update, forget, approve, pin, clear | Implemented |
| `MemoryIndex` | BM25 lexical retrieval with multilingual token handling | Implemented |
| `MemoryContext` | Relevant / Full / Auto injection with budgets | Implemented |
| `MemoryExtractor` | LLM extraction with user grounding and validation | Implemented |
| `MemoryMaintenance` | Dedupe, contradiction demotion, unused decay | Implemented |
| `SensitiveFilter` | Blocks sensitive content | Implemented |
| `ProfileStore` | User profile facts | Implemented |
| `TaskMemoryStore` | Episodic task memory | Implemented |
| `TaskMemoryIndex` | Episodic ranking | Implemented |
| `TaskMemoryRecorder` | Records task outcomes | Implemented |
| `EncryptedMemoryFile` | At-rest encryption | Implemented |
| `TaskMemoryFile` | At-rest task memory | Implemented |
| Hybrid embedding hooks | Optional semantic retrieval | Partial, not wired |
| Memory evaluation | Precision/recall golden set | Implemented for deterministic cases |

This is a mature base. The plan closes quality, lifecycle and personalization
gaps; it does not rewrite the store.

## 3. Gaps

1. **Semantic recall.** Retrieval is lexical; paraphrases and cross-language
   questions can miss. The hybrid interface exists but no embedding provider is
   wired.
2. **Personalization model.** Persona, profile, memory and task memory are
   separate; there is no single explainable "what MAX knows about me" view.
3. **Lifecycle.** Limited TTL, PII purge and contradiction resolution; growth is
   not bounded by policy.
4. **Token pressure.** `Auto` full injection can consume a large share of the
   context when memory fits.
5. **Multilingual retrieval.** Han handling exists; Hindi/Hinglish and mixed
   scripts need dedicated evaluation.
6. **Explainability.** The user cannot always see why a memory was recalled or
   correct it in place.
7. **Evaluation.** Deterministic golden sets exist; live paraphrases, negation
   and cross-lingual cases need broader coverage.
8. **Self-improvement hooks.** There is no safe loop that detects memory quality
   regressions and proposes fixes.

## 4. Target memory model

```text
Personal profile (stable, explicit)
  name, languages, timezone, reply style, accessibility needs

Preferences (stable, editable)
  likes/dislikes, routines, do-not-disturb, privacy choices

People and projects (entities)
  contacts, relationships, active projects, aliases

Episodic task memory (bounded)
  what was attempted, outcome, apps/sites, lessons

Working context (short-lived)
  current task, recent screen, recent messages

Retrieval policy
  pinned -> relevant -> recent -> explicit full
  always budgeted, always explainable
```

Every item has: source, confidence, created/updated time, sensitivity class,
consent state, and an edit/forget action.

## 5. Implementation phases

### M1 — Retrieval quality

- Keep BM25 as the always-available path.
- Wire the existing hybrid interface to an optional embedding provider only when
  it is free/local or the user configures one; never require a paid service.
- Add query rewriting for Hinglish/Hindi/mixed language.
- Add a reranker only if it improves the golden set without blowing latency.

Acceptance: recall@3 improves on the multilingual golden set; no regression on
precision; latency and token use stay inside budget.

### M2 — Personalization model

- One profile view that merges explicit profile, approved preferences and
  pinned facts.
- Separate "stated by user", "inferred", and "observed" with labels.
- Per-item edit, pin, forget, and "why did you recall this?".
- Language and reply-style preferences drive the language directive.

Acceptance: the user can inspect and correct everything MAX uses to personalize.

### M3 — Lifecycle and privacy

- TTL per class (temporary, task, preference, identity).
- Dedupe and contradiction rules with a visible resolution.
- PII/sensitive retention policy and purge.
- Export/delete per item and per class.
- Encryption remains mandatory at rest.

Acceptance: deleting a memory removes it from store, index and future context;
retention is enforced, not aspirational.

### M4 — Multilingual retrieval

- Evaluate Hindi, Hinglish, English, Devanagari and mixed-script queries.
- Normalize transliteration where safe; do not conflate different meanings.
- Keep the reply language independent from the memory language.

Acceptance: a fact stored in one language is recalled by a question in another
when the meaning matches, without false positives.

### M5 — Evaluation and regression

- Golden sets: write precision, recall@3, contradiction, decay, negation,
  cross-language, long-memory budget.
- Deterministic CI gate; provider-backed suites manual.
- Track token cost of memory injection per profile.

Acceptance: the nightly/deterministic gate fails on regression.

### M6 — UX

- Memory screen grouped by class, with search and filters.
- "What MAX knows" summary that is honest about uncertainty.
- One-tap forget and undo.
- Clear control for proactive use of memory.

Acceptance: a non-technical user can understand and control their memory.

## 6. Personalization rules

- Personalization must be **useful, explainable and reversible**.
- Never store secrets, credentials, payment data or sensitive categories by
  default.
- Never infer sensitive traits; never present an inference as a fact.
- Do not let a proactive feature use a memory class the user disabled.
- Do not inject memory into a profile that does not need it.
- Keep the reply language separate from stored language.

## 7. Self-improving memory (design hook)

The self-development system may detect memory failures (missed recall, wrong
association, duplicate growth, budget overflow, multilingual miss). It may then:

1. record the failure with evidence;
2. propose a change in the development workspace;
3. add a regression case;
4. compare before/after on the golden set;
5. keep a rollback checkpoint;
6. require validation before integration.

It must not silently change what is stored or how consent works. See
`docs/roadmap/MAX_SELF_DEVELOPMENT_ARCHITECTURE.md`.

## 8. Metrics

| Metric | Target |
|---|---|
| Write precision | High; no unsupported facts |
| Recall@3 on accepted cases | High on golden set |
| Cross-language recall | Improving, no precision loss |
| Memory tokens per chat | Bounded |
| Duplicate rate | Near zero |
| Stale/decayed items | Bounded by policy |
| User corrections | Tracked, used for eval |

## 9. Risks

| Risk | Mitigation |
|---|---|
| Wrong memory becomes "truth" | Labels, confirmation, contradiction rules |
| Privacy leak | Sensitivity filter, encryption, retention, no secrets |
| Token blow-up | Budgets, relevant-first, full only on request |
| Multilingual false match | Evaluation, transliteration caution |
| Over-personalization | User controls, class-level opt-out |
| Silent self-modification | Dev workspace, tests, rollback, review |

## 10. Decisions

| Proposal | Decision |
|---|---|
| Keep the existing memory store and index | **APPROVE** |
| Add optional hybrid retrieval with free/local embeddings | **APPROVE WITH MODIFICATIONS** |
| Add a unified, explainable personalization profile | **APPROVE** |
| Add TTL, purge and contradiction policy | **APPROVE** |
| Add multilingual memory evaluation | **APPROVE** |
| Make embeddings mandatory or paid | **REJECT** |
| Store secrets or sensitive traits | **REJECT** |
| Silent memory self-modification | **REJECT** |
