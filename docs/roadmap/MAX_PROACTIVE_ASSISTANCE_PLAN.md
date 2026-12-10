# MAX Proactive Assistance Plan

> **Status:** planning only. No service, trigger, notification filter or budget
> was changed. Static inspection of `main` at `45deab4`.
>
> **Related:** `docs/roadmap/MAX_JARVIS_FIRST_PRODUCT_ARCHITECTURE.md`,
> `docs/roadmap/MAX_MEMORY_AND_PERSONALIZATION_PLAN.md`,
> `docs/roadmap/MAX_ANDROID_INTERACTION_PERMISSIONS_PLAN.md`.

## 1. Goal

MAX should help before being asked, but only when the signal is strong, the user
consented, the cost is bounded, and silence is the default for weak signals. A
proactive assistant that is wrong often is worse than no proactive assistant.

## 2. What already exists

| Component | Role | Status |
|---|---|---|
| `NoticeListenerService` | Reads notifications with user grant | Implemented |
| `NoticeRecord` | Normalized notification record | Implemented |
| `NoticeTriage` | Batched relevance triage | Implemented |
| `NoticeInbox` | Inbox and digests | Implemented |
| `NoticeFilter` / `NoticeDedup` | Filtering and deduplication | Implemented |
| `NoticeLearn` / `LearnRunner` | Learned notification model | Implemented |
| `DigestPool` / `ContactPool` / `TopicPool` | Learned context pools | Implemented |
| `TriggerDefinition` / `TriggerStore` | Scheduled/recurring triggers | Implemented |
| `ProactiveRuntime` | Background proactive execution | Implemented |
| `ProactiveBudget` | Token/call budget | Implemented |
| `ProactiveLockWatch` | Lock-screen/watch behavior | Implemented |
| `RequestSlot` / `TriageRunner` | Request scheduling and triage | Implemented |
| Capsule/overlay | Surface for suggestions | Implemented |
| Quiet hours, consent, dedup | User controls | Implemented |

Status: **implemented foundation, partial product**. The mechanics exist; the
precision, explainability and user control need work.

## 3. Gaps

1. No precision dashboard (accept/dismiss, false positives, ignored suggestions).
2. Triage is a single-model judgment with no independent check or calibration.
3. No long-horizon goal/plan store beyond tasks and triggers.
4. Background work competes with foreground work for provider rate limits.
5. No clear "why now?" explanation attached to a suggestion.
6. Memory and proactive are not fully connected; personalization is shallow.
7. No wake-word entry to proactive follow-up.
8. Evaluation is thin for proactive quality.

## 4. Principles

- **Consent first.** No notification access, no proactive notifications.
- **Silence is fine.** A day with no suggestion is a valid outcome.
- **Explain "why now".** Every suggestion names the signal and the action.
- **One suggestion at a time.** No pile-ups.
- **No destructive action.** Proactive runs cannot send, pay, delete, order or
  submit, and cannot use P3/P4 permissions.
- **Bounded cost.** Per-day token/call budget, quiet hours, dedup.
- **Easy off.** One switch, per-category controls, snooze.

## 5. Architecture

```text
Signals
  notifications | calendar | time | location (opt-in) | task state | memory
        |
        v
  NoticeTriage / TriggerDefinition  (relevance + timing)
        |
        v
  ProactiveRuntime (budget, quiet hours, dedup, priority)
        |
        v
  AgentLoop (proactive profile, read-only + notify tools)
        |
        v
  Suggestion -> capsule/notification -> accept/dismiss -> learn
```

No separate proactive agent loop. `ProactiveRuntime` schedules a normal run with
a restricted profile.

## 6. Implementation phases

### P1 — Precision and consent dashboard

- Show accepted, dismissed, ignored and muted suggestions.
- Show why each was surfaced and which signal was used.
- Per-category controls and a global off switch.
- Track false positives explicitly.

Acceptance: the user can see and tune proactive quality without reading logs.

### P2 — Trigger reliability

- Audit `TriggerDefinition` execution windows, retries and failure streaks.
- Handle Doze, reboot, exact-alarm revocation and OEM kills.
- Priority between proactive and foreground work.
- No duplicate delivery after a restart.

Acceptance: scheduled suggestions fire reliably or report why not.

### P3 — Daily brief and context

- A concise daily brief from calendar, tasks, notifications and memory.
- Timezone/locale aware; multilingual.
- One card, not a feed.
- User can ask follow-up in the same thread.

Acceptance: brief is useful on a normal day and silent when there is nothing.

### P4 — Context-aware suggestions

- Use memory and recent tasks only when the user enabled that class.
- Suggest a next step, not a generic tip.
- Require a measurable trigger (time, place, event, task state).
- Do not infer sensitive traits.

Acceptance: suggestions are specific, explainable and dismissible.

### P5 — Learning and controls

- Learn from accept/dismiss/mute, not from hidden behavior.
- Decay stale preferences.
- Let the user pin or ban a category.
- Never learn from a disabled class.

Acceptance: controls change behavior within one cycle.

### P6 — Evaluation

- Deterministic tests for filters, dedup, quiet hours, budget.
- Offline replay of notification sequences.
- Metrics: accept rate, false positive rate, suggestions per day, tokens per
  suggestion, battery impact.
- Device-only metrics reported separately.

Acceptance: a regression in precision or budget fails the gate.

## 7. Metrics

| Metric | Target |
|---|---|
| Suggestion accept rate | Up |
| False positive rate | Down |
| Suggestions per day | Bounded, user-tunable |
| Tokens per suggestion | Bounded by budget |
| Duplicate deliveries | Zero |
| Destructive proactive actions | Zero |
| Battery impact | Within device budget |

## 8. Risks

| Risk | Mitigation |
|---|---|
| Notification fatigue | Silence default, dedup, quiet hours, one-at-a-time |
| Wrong/creepy inference | Consent, class controls, no sensitive traits |
| Battery drain | Budget, batching, no always-on model calls |
| OEM kills | Setup health, foreground service rules, retries |
| Prompt injection via notification | Treat content as untrusted, no instruction following |
| Rate-limit contention | Priority scheduler, separate proactive budget |
| Privacy leak | On-device filtering, redaction, retention |

## 9. Decisions

| Proposal | Decision |
|---|---|
| Proactive runs use the existing loop with a restricted profile | **APPROVE** |
| Precision/consent dashboard | **APPROVE** |
| Trigger reliability and priority scheduling | **APPROVE** |
| Daily brief and context-aware suggestions | **APPROVE WITH MODIFICATIONS** |
| Learning from accept/dismiss only | **APPROVE** |
| Proactive destructive actions | **REJECT** |
| Proactive use of P3/P4 permissions | **REJECT** |
| Separate proactive agent runtime | **REJECT** |
| Always-on cloud audio/notification analysis | **REJECT** |
