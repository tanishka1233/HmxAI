# MAX Updated Master Roadmap (JARVIS-First)

> **Status:** roadmap revision only. No implementation phase was started. No
> source, Gradle, schema, CI or dependency change was made. Static inspection of
> `main` at `45deab4` and the unmerged trust branch at `8ec042f`.
>
> **Priority:** JARVIS-first personal assistant. Coding agent deferred.
>
> **Companion documents:**
> `docs/roadmap/MAX_JARVIS_FIRST_PRODUCT_ARCHITECTURE.md`,
> `docs/roadmap/MAX_MOBILE_AUTONOMY_PLAN.md`,
> `docs/features/MAX_VOICE_OSS_INTEGRATION_PLAN.md`,
> `docs/roadmap/MAX_MEMORY_AND_PERSONALIZATION_PLAN.md`,
> `docs/roadmap/MAX_ANDROID_INTERACTION_PERMISSIONS_PLAN.md`,
> `docs/roadmap/MAX_PROACTIVE_ASSISTANCE_PLAN.md`,
> `docs/roadmap/MAX_SELF_DEVELOPMENT_ARCHITECTURE.md`,
> `docs/roadmap/MAX_FUTURE_CODING_AGENT_ARCHITECTURE.md`.

## 1. Strategic change

MAX is now a **JARVIS-like personal AI assistant for Android first**.

Long-term vision:

```text
MAX = Personal AI Assistant
    + Autonomous Mobile Agent
    + Future Multi-Language Coding Agent
```

The coding agent remains in the roadmap but is not the immediate product
priority. Phase 0-6 records are preserved; a new JARVIS-first phase is added on
top.

## 2. Verified current state

| Phase | Documented state | Actual state | Evidence |
|---|---|---|---|
| Phase 0 | Complete | Complete | Prior token guardrails and prompt baseline |
| Phase 1 | Complete | Complete | CI run 48242746968 |
| Phase 2 | Implemented, BM25-only | Implemented; embeddings not wired | CI run 48535463312 |
| Memory recall fix | Merged | Merged into `main` | CI run 48555203084 |
| Phase 3 | "Not started" in old doc | **Partial** on `feature/max-phase-3-trust` at `8ec042f` | R19/R20/R22 done; R21/R23/R24 pending |
| Phase 4 | Not started | Not started | Proactive/trigger/cost/skills |
| Phase 5 | Not started | Not started | Voice/wake word |
| Phase 6 | Not started | Not started | Backup/TLS/tiering/retention |

Correction: Phase 3 is partial, not "not started". The branch is unmerged and
must not be reported as shipped on `main`.

## 3. JARVIS-first priorities

The required priorities map to milestones as follows:

| Priority | Milestone | Scope | Depends on |
|---|---|---|---|
| A. Trust and verification | J1 | Finish R21, R23, R24; merge trust | Phase 3 branch |
| B. Central agent and mobile autonomy | J2, J3 | Profile hardening, setup health, recovery, reliability | J1 |
| C. Memory and retrieval | J4 | Personalization, lifecycle, multilingual eval | J1 |
| D. Android tool execution | J3 | Permission health, adapters, action guards | J1, J7 |
| E. Voice, wake word, on-device | J5 | Wake word, neural VAD, offline TTS, speaker ID | J1, J2 (J4 optional for personalization) |
| F. Proactive and reliability | J6, J8 | Precision dashboard, triggers, daily brief, recovery | J4, J7 |
| G. Security, permissions, optimization | J7 | Tiers, audit, revocation, low-RAM tuning | J1 |
| H. Future coding extension points | J9 | Preserve architecture; no C1-C8 build | J2, J7 |
| I. Full coding agent | J10 | C1-C8, deferred | J9, trust, workspace |

## 4. Phase 7 — JARVIS-first assistant (new)

### Milestones

| ID | Milestone | Type | Evidence required |
|---|---|---|---|
| J1 | Complete Phase 3 trust | Core | R21 UX, R23 loop detection, R24 schema validation; CI green |
| J2 | Assistant core hardening | Core + app | Profiles, budgets, typed errors, run timeline; tests |
| J3 | Mobile autonomy reliability | App + core | Setup health, launch verification, recovery ladder; device smoke |
| J4 | Memory and personalization | Core + app | Profile view, lifecycle, multilingual eval; golden set |
| J5 | Voice and wake word | App + native | Wake word opt-in, VAD gate, offline TTS; device metrics |
| J6 | Proactive assistance | App + core | Precision dashboard, trigger reliability, daily brief |
| J7 | Security and permissions | App + core | Tier registry, audit, revocation, no new permissions |
| J8 | Reliability and recovery | Core + app | Error taxonomy, retries, takeover UX, crash recovery |
| J9 | Coding extension points | Docs + core seams | No C1-C8 build; interfaces and policy only |
| J10 | Full coding agent | Core + app | C1-C8, deferred |

### Phase 7 acceptance criteria

- A user can talk to MAX, get a correct answer, and see evidence when it matters.
- MAX remembers approved preferences and can explain recall.
- MAX can launch and operate supported apps with a clear permission state.
- Wake word is opt-in, on-device before any cloud call, and easy to disable.
- Proactive suggestions are bounded, explainable and easy to mute.
- No destructive action happens without confirmation.
- No new dangerous permission is required for the assistant core.
- Low-RAM devices remain usable.

## 5. Phase 8 — Self-development (new, staged)

Self-development is a controlled lifecycle, not a new runtime. See
`docs/roadmap/MAX_SELF_DEVELOPMENT_ARCHITECTURE.md`.

| Stage | Scope | Can start |
|---|---|---|
| S0 Observe | Gap detection and records only | After J1 |
| S1 Research | Research notes, license/security comparison | After J1 |
| S2 Development | Isolated workspace changes + tests | After J9 |
| S3 Validation | Automated regression and security gates | After S2 |
| S4 Integration | Gated merge, registry update, rollback | After S3 |

S0 and S1 are safe before the coding workspace because they do not modify code.
S2-S4 depend on the coding workspace and the security gates.

## 6. Phase 9 — Future coding agent (deferred)

C1-C8 remain defined in `docs/roadmap/MAX_CODING_AGENT_FEASIBILITY.md` and
`docs/roadmap/MAX_CODING_WORKSPACE_PLAN.md`, but are **not scheduled** now.

Preconditions:

1. J1 trust complete.
2. J2 assistant core stable.
3. J7 security gates in place.
4. J9 extension points documented and reviewed.
5. Device stability and low-RAM evidence.

## 7. Dependency graph

```text
Phase 3 trust (R19/R20/R22 done; R21/R23/R24 pending)
        |
        +--> J1 trust completion
                 |
                 +--> J2 assistant core hardening
                 |        |
                 |        +--> J3 mobile autonomy
                 |        +--> J4 memory/personalization
                 |        |        |
                 |        |        +--> J5 voice/wake word
                 |        |        +--> J6 proactive
                 |        |
                 |        +--> J7 security/permissions
                 |                 |
                 |                 +--> J8 reliability/recovery
                 |                 +--> J9 coding extension points
                 |                          |
                 |                          +--> J10 coding agent (deferred)
                 |
                 +--> S0 observe / S1 research
                          |
                          +--> S2 development (after J9)
                                   |
                                   +--> S3 validation
                                            |
                                            +--> S4 integration
```

Phase 4-6 historical items map into J3-J8 where still relevant. They are not
discarded; they are re-sequenced under the JARVIS-first priorities.

Dependency note: J5 voice depends technically on J2 only. The order below places
J4 before J5 so that personalization is ready when voice ships; J5 can run in
parallel with J4 if the voice work is the critical path. J6 proactive does depend
on J4 and J7 because it uses memory and permissions.

## 8. Implementation order

1. **J1** finish Phase 3 trust (R21, R23, R24), merge through review.
2. **J2** assistant core hardening (profiles, budgets, typed errors, timeline).
3. **J4** memory and personalization (needed by voice and proactive).
4. **J3** mobile autonomy reliability (setup health, launch, recovery).
5. **J5** voice and wake word (wake word, VAD, offline TTS).
6. **J6** proactive assistance (precision, triggers, daily brief).
7. **J7** security, permissions and device optimization (runs alongside; gate).
8. **J8** reliability and recovery.
9. **J9** coding extension points (no C1-C8 build).
10. **S0/S1** self-development observe/research (can run alongside J2).
11. **J10 / S2-S4** coding agent and self-development implementation, later.

Rationale: trust first, then the assistant core, then the capabilities that
depend on memory and permissions. Voice and proactive come after memory because
they need personalization and budgets.

## 9. Phase acceptance criteria

### J1 — Trust

- `cannot_verify` is visible and actionable.
- Repeated action + state is detected and recovered.
- Malformed tool results produce actionable errors.
- CI green; branch merged through review.

### J2 — Assistant core

- Profiles select tools and budgets without a second loop.
- Typed errors and recovery hints.
- Run timeline explains steps and failures.
- Token and step budgets enforced.

### J3 — Mobile autonomy

- Setup health is clear.
- Supported apps launch and verify.
- Recovery ladder handles popups, login, permission dialogs.
- No destructive action without confirmation.

### J4 — Memory

- Explainable profile view.
- TTL/purge/contradiction policy enforced.
- Multilingual recall improves without precision loss.
- Golden set gate green.

### J5 — Voice

- Wake word opt-in, on-device before cloud, easy off.
- False accept and battery targets measured on device.
- Offline TTS fallback works.
- No new binary dependency if the shipped AAR suffices.

### J6 — Proactive

- Precision dashboard shows accept/dismiss.
- Triggers reliable across reboot/Doze.
- Daily brief is useful and silent when empty.
- No proactive destructive action or P3/P4 permission.

### J7 — Security

- Tier registry and audit implemented.
- Revocation degrades safely.
- No new dangerous permission for the assistant core.
- Manifest diff reviewed.

### J8 — Reliability

- Error taxonomy covers tool, network, permission, model, device.
- Retries are bounded and explainable.
- Crash/restart recovery preserves the run.

### J9 — Coding seams

- Capability group and run profile interfaces documented.
- No C1-C8 code shipped.
- Security model applies to the future profile.

## 10. Rejected or deferred features

| Feature | Decision |
|---|---|
| Second agent runtime for voice/mobile/research | **REJECT** |
| Unrestricted device shell | **REJECT** |
| Unattended destructive actions | **REJECT** |
| Coding IDE as current priority | **REJECT / DEFER** |
| Full C1-C8 implementation now | **REJECT / DEFER** |
| Rust or JavaScript runtime now | **REJECT** |
| New dangerous permissions for the core | **REJECT** |
| Always-on cloud audio | **REJECT** |
| Silent memory collection | **REJECT** |
| Unbounded self-modification | **REJECT** |
| Automatic default-branch push/merge | **REJECT** |

## 11. Evidence and reporting rules

- A milestone is complete only with tests or CI evidence, plus device evidence
  where behavior is device-only.
- Never claim device behavior without a device run.
- Record branch, commit, CI run URL and known gaps in
  `docs/roadmap/MAX_MASTER_IMPLEMENTATION_STATUS.md`.
- Do not push to the default branch.
- Preserve existing work and uncommitted user changes.

## 12. Decision summary

| Proposal | Decision |
|---|---|
| JARVIS-first priority | **APPROVE** |
| Preserve Phase 0-6 records | **APPROVE** |
| Add Phase 7 JARVIS-first milestones | **APPROVE WITH MODIFICATIONS** |
| Finish trust before capability work | **APPROVE** |
| Memory before voice/proactive | **APPROVE** |
| Self-development observe/research first | **APPROVE** |
| Coding agent deferred | **APPROVE / DEFER** |
| Implement C1-C8 now | **REJECT** |
| Parallel unbounded implementation | **REJECT** |
