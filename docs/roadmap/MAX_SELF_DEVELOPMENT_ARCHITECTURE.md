# MAX Self-Development Architecture

> **Status:** architecture design only. **Nothing in this document is
> implemented.** No self-modifying code, no autonomous commit pipeline and no
> second agent runtime exists. Static inspection of `main` at `45deab4`.
>
> **Related:** `docs/roadmap/MAX_JARVIS_FIRST_PRODUCT_ARCHITECTURE.md`,
> `docs/roadmap/MAX_FUTURE_CODING_AGENT_ARCHITECTURE.md`,
> `docs/roadmap/MAX_SECURITY_AND_EXECUTION_ARCHITECTURE.md`,
> `docs/roadmap/MAX_MEMORY_AND_PERSONALIZATION_PLAN.md`.

## 1. What "self-developing" means

MAX should be able to notice that it lacks a capability, research it, design the
smallest safe change, implement it in an isolated workspace, test it, validate
security and compatibility, integrate it, and record what it learned.

It should **not** be able to quietly rewrite its own safety boundaries, grant
itself permissions, read unrelated private data, or change production secrets.

This is a controlled engineering loop, not unrestricted self-modification.

## 2. Core decision

Self-development is a **special run profile plus a capability group**, hosted by
the existing `AgentLoop` and executed inside the existing sandbox/workspace.

It is not a new agent runtime. It reuses:

- `AgentLoop` for planning and tool execution;
- `ToolRegistry` and `Capability` for actions;
- the sandbox and future coding workspace for code changes;
- `MemoryStore` and task memory for learned context;
- provider routing and budgets;
- permission tiers and confirmations;
- `EvidenceLog`, run records and `Redactor` for audit;
- the existing test and CI infrastructure.

## 3. Lifecycle

```text
Signal (request / failure / gap / correction)
  -> 1. Detect and classify the gap
  -> 2. Research existing solutions and internal tools
  -> 3. Decide reuse vs extend vs build
  -> 4. Design the smallest change
  -> 5. Implement in an isolated workspace
  -> 6. Generate tests
  -> 7. Run tests and checks
  -> 8. Analyze failures and fix
  -> 9. Security, license and compatibility validation
  -> 10. Integrate through a gated path
  -> 11. Update the capability registry and docs
  -> 12. Record the lesson and metrics
```

Each step produces an artifact and a gate. No step silently skips the next.

## 4. Modes

| Mode | What it does | May change code? | Output |
|---|---|---|---|
| Observe | Detect gaps, classify, record opportunities | No | Gap record + evidence |
| Research | Compare internal tools and external repos, licenses, risks | No | Research note + options |
| Development | Create a tool/skill/module change in a workspace | Yes, isolated | Change set + tests |
| Validation | Run tests, inspect logs, fix failures | Yes, same change set | Validation report |
| Integration | Merge a validated change and update registries | Yes, gated | Integration record |

Modes are stages of one lifecycle, not separate agents. A run can move forward
only when the current gate passes.

## 5. Gap detection signals

- A user request has no matching tool or skill.
- A tool returns a repeated, actionable error.
- The model retries the same failed action.
- The user corrects the same mistake repeatedly.
- Memory recall misses or returns wrong items.
- A test fails or a check regresses.
- A performance or token budget regresses.
- A security finding appears.
- A requested integration or API is missing.
- A capability exists but is unreachable from the relevant profile.

Every signal becomes a structured gap record, not an immediate code change.

## 6. Reuse-first rule

Before building anything:

1. Search existing tools and capability groups.
2. Search existing skills and prompts.
3. Search internal modules and helpers.
4. Search compatible open-source solutions.
5. Compare license, maintenance, Android fit, size and security.
6. Prefer extending an existing capability over a new module.
7. Prefer a concept or small isolated integration over a wholesale copy.

If an existing tool can be fixed, fix it. Do not create a duplicate.

## 7. Self-creating tools and skills

### Tools

A new tool is justified only when:

- no existing tool covers the action;
- the action is a single, typed operation;
- it has a schema, risk level and permission tier;
- it has tests, including failure and permission cases;
- it is registered in the capability group that should see it.

### Skills

A new skill is a written procedure, not code. It must:

- have a clear trigger and scope;
- be versioned and reviewable;
- avoid secrets and user-specific data in the text;
- be validated against a small scenario;
- be removable without breaking the app.

### Modules

A new module is the last resort. It needs an owner, a dependency review, a size
budget and a rollback plan.

## 8. Self-improving memory

Memory improvements follow the same lifecycle with extra privacy rules:

1. Detect a measurable memory failure.
2. Record the failing case and the expected result.
3. Propose a retrieval/extraction/lifecycle change.
4. Add a regression case to the golden set.
5. Compare before/after precision, recall and token cost.
6. Keep a rollback checkpoint.
7. Validate privacy and consent behavior.
8. Integrate only if the metrics improve without privacy regression.

Forbidden: silently collecting more data, changing consent defaults, retaining
data against user settings, or hiding a memory change from the user.

## 9. Autonomous loop and budgets

The loop must be bounded:

| Control | Rule |
|---|---|
| Attempt budget | Max attempts per gap (for example a small fixed number). |
| Time budget | Max wall-clock per development cycle. |
| Token budget | Max model tokens per cycle. |
| Diff budget | Max files/lines changed per change set. |
| Command budget | Max build/test commands. |
| Retry budget | Max retries per failing check. |
| Loop detection | Identical action + state repeated means stop and report. |
| Regression gate | A change must not reduce existing test results. |
| Rollback | Every change set has a checkpoint and a revert path. |
| Resource limits | No unbounded CPU, memory, disk or network. |

Stop conditions:

- budget exhausted;
- same failure repeated;
- security or license gate failed;
- required approval missing;
- validation cannot prove the benefit;
- external blocker (credentials, paid service, account).

## 10. Safety and authorization

### Hard boundaries

Self-development must never:

- disable security checks;
- remove permission boundaries;
- read unrelated private files;
- expose API keys or secrets;
- execute destructive commands without authorization;
- modify signing credentials or production secrets;
- grant root automatically;
- bypass Android permissions;
- push to the default branch;
- merge without the required gate.

### Change classes and gates

| Class | Examples | Gate |
|---|---|---|
| Low risk | Docs, tests, a new skill, prompt clarification | CI + automatic validation |
| Medium risk | New tool, capability wiring, memory tuning | CI + regression + review |
| High risk | Permissions, security, auth, provider/network, release | Explicit human approval |

The user can delegate low-risk automation, but high-risk changes always require a
human decision. This is the line between "self-developing" and "unsafe".

### Sandbox and network

- Development runs in the workspace/sandbox.
- Network is off by default; dependency installs require an explicit tier.
- Commands are classified and bounded.
- All actions are audited.

## 11. Registry and integration

Integration updates:

1. `ToolRegistry` / capability group registration.
2. Skill catalog.
3. Prompt/tool documentation.
4. Tests and golden sets.
5. Capability inventory docs.
6. `docs/roadmap/MAX_MASTER_IMPLEMENTATION_STATUS.md`.

A capability is not "integrated" until it is discoverable, permissioned, tested
and documented.

## 12. Data model (proposed)

| Record | Purpose |
|---|---|
| GapRecord | Signal, evidence, severity, affected profile |
| ResearchNote | Options, licenses, risks, recommendation |
| ChangePlan | Smallest change, files, tests, rollback |
| ChangeSet | Patch, branch, checkpoint, diff size |
| ValidationReport | Tests, checks, before/after metrics |
| IntegrationRecord | Merge/revert, registry updates, reviewer |
| LearningRecord | What worked, what failed, future guidance |

These are internal records, not user-facing memory unless the user opts in.

## 13. Metrics

| Metric | Purpose |
|---|---|
| Gap detection precision | Avoid building unnecessary things |
| Reuse rate | Avoid duplicate tools |
| Change success rate | How often a change validates |
| Regression rate | Safety of self-modification |
| Time/tokens per change | Cost control |
| Rollback rate | Stability |
| Security gate failures | Boundary health |
| User correction rate | Real-world usefulness |

## 14. Staging plan

| Stage | Scope | Status |
|---|---|---|
| S0 Observe | Detect gaps, record opportunities, no code | Planned, safe to start early |
| S1 Research | Research notes and designs, no code | Planned |
| S2 Development | Changes in an isolated workspace with tests | Depends on coding workspace |
| S3 Validation | Automated checks + regression gate | Depends on S2 and CI |
| S4 Integration | Gated merge, registry update, rollback | Depends on S3 and review policy |

S0 and S1 can be added before the coding workspace because they only produce
records. S2-S4 must wait for the workspace, trust and security gates.

## 15. Risks

| Risk | Mitigation |
|---|---|
| Infinite self-improvement loop | Budgets, loop detection, stop conditions |
| Security boundary erosion | Hard boundaries, high-risk human gate |
| Duplicate tools | Reuse-first rule and registry search |
| Bad change merged | Tests, regression, review, rollback |
| License contamination | License gate and NOTICE policy |
| Secret exposure | Redaction, sandbox, no secret reads |
| Cost blow-up | Token/command/time budgets |
| User distrust | Audit, explainability, opt-in |

## 16. Decisions

| Proposal | Decision |
|---|---|
| Self-development as a run profile on `AgentLoop` | **APPROVE** |
| Observe and research modes first | **APPROVE** |
| Development only in an isolated workspace | **APPROVE** |
| Reuse-first tool/skill creation | **APPROVE** |
| Budgets, loop detection, regression, rollback | **APPROVE** |
| High-risk human approval gate | **APPROVE** |
| Automatic security/permission changes | **REJECT** |
| Automatic default-branch push or merge | **REJECT** |
| Unbounded autonomous self-modification | **REJECT** |
| Implementing S2-S4 before the coding workspace | **DEFER** |
