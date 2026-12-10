# MAX Mobile Autonomy Implementation Plan

> **Status:** planning only. No Android service, accessibility action, tool or
> permission was changed. Static inspection of `main` at `45deab4`.
>
> **Related:** `docs/roadmap/MAX_JARVIS_FIRST_PRODUCT_ARCHITECTURE.md`,
> `docs/roadmap/MAX_ANDROID_INTERACTION_PERMISSIONS_PLAN.md`,
> `docs/roadmap/MAX_UPDATED_MASTER_ROADMAP.md`.

## 1. Goal

Make MAX reliably operate an Android phone for real, multi-step tasks, under
explicit permissions, with visible progress and honest failure. "Autonomy" means
bounded, recoverable execution, not an invisible script running wild.

## 2. What already exists

| Area | Existing implementation | Status |
|---|---|---|
| App launch/listing | `phone_launch_app`, `phone_list_apps`, `LaunchApp` | Implemented |
| Screen reading | accessibility service, virtual display, screen snapshots | Implemented |
| Actions | tap, type, scroll, swipe, back/home, gestures | Implemented |
| Find/collect/extract | `phone_find`, `phone_collect`, `phone_extract` | Implemented |
| Multi-step sequences | `phone_run`, `do_each`, `phone_query` | Implemented |
| Waiting/event handling | `phone_wait`, `phone_event`, pacing and dwell | Implemented |
| Dialogs/login | `phone_dialog`, `phone_sms_login`, splash handling | Implemented |
| System actions | alarm, timer, calendar, share, open link | Implemented |
| Shell/Shizuku/root | device shell ports, helper setup | Implemented, opt-in |
| Safety | confirmation gate, irreversible detector, operation guards | Implemented |
| Evidence | `EvidenceLog`, screen snapshots, run records | Implemented |

This is a strong base. The plan improves reliability and user trust rather than
adding another autonomy stack.

## 3. Gaps that matter

1. **Setup friction.** Accessibility, notification access, overlay, battery
   optimization and shell permissions are scattered; users do not know what is
   missing or why.
2. **OEM variance.** Some devices restrict background launch, accessibility or
   virtual displays; behavior differs by vendor.
3. **App variance.** Flows change between app versions; selectors and pacing
   need per-app adapters and fallbacks.
4. **Recovery.** Popups, login walls, captchas, permission dialogs and network
   errors are handled ad hoc in places; there is no single recovery ladder.
5. **Observability.** A failed run does not always show the exact step, screen
   and decision in a user-readable way.
6. **Autonomy precision.** No accept/dismiss or success-rate dashboard; the user
   cannot tune how much MAX does alone.
7. **Permission tiers.** Confirmation exists, but there is no single visible
   "what MAX may do now" model.

## 4. Architecture

Mobile autonomy is a **phone run profile** over the existing loop:

```text
User request
  -> AgentLoop (phone profile)
  -> phone capability tools
  -> phone port (accessibility / virtual display / shell)
  -> action + snapshot + evidence
  -> guard / confirmation
  -> next step or recovery
```

No new agent loop, no separate background service that plans on its own. The only
background entry points are existing services that start a normal run.

### Ports and adapters

- **Accessibility port:** read screen, click, type, scroll, global actions.
- **Virtual display port:** isolated rendering when needed.
- **Shell port:** opt-in device shell, Shizuku or root, for actions accessibility
  cannot do.
- **App adapter layer:** per-app launch, deep link, selector hints and pacing.
- **Recovery ladder:** one ordered strategy for common blockers.

## 5. Implementation phases

### M1 — Setup and permission health

- One screen that checks accessibility, notification access, overlay, battery
  optimization, microphone, and shell/Shizuku/root status.
- Plain-language "what is missing, what it enables, how to fix it".
- Deep links to the correct system settings.
- Re-check on return; no silent failure.

Acceptance: a new user can reach a green "ready" state without reading docs; the
app explains every red item.

### M2 — Reliable launch and deep link

- Launch by package, cold/warm, with a post-launch wait and verification.
- Deep link with URL policy and fallback to package.
- Detect "wrong app opened", "splash ad", "permission dialog", "app not installed".
- Record launch latency and failure reason.

Acceptance: supported apps open and are verified on multiple OEMs; failure is
reported with a next action.

### M3 — Action primitives and guards

- Normalize tap/type/scroll/wait into guarded primitives with preconditions.
- Verify the target element still matches the snapshot; reject stale refs.
- Enforce pacing, step budget, repeated-action detection.
- Never type into a password field without explicit handling.

Acceptance: stale refs and off-screen targets fail safely; no duplicate sends.

### M4 — App adapters

- A small, versioned adapter per supported app: launch, key screens, selectors,
  pacing, known blockers.
- Adapter selection by package and version; fallback to generic accessibility.
- Do not hardcode a single app's flow into the core loop.

Acceptance: adding an app does not change the core; adapters are testable and
removable.

### M5 — Recovery ladder

One ordered ladder for blockers:

1. Re-read the screen.
2. Dismiss known popup/ads.
3. Handle permission/login dialog.
4. Retry the last action once with fresh state.
5. Try an alternate route (deep link, search, back).
6. Ask the user with a clear takeover card.
7. Stop and report honestly.

Acceptance: captcha/login/permission blockers produce a takeover, not a loop;
recovery is logged.

### M6 — Observability and replay

- A run timeline: step, action, target, screen hash, result, duration.
- Redacted screenshots and evidence references.
- A user-readable failure reason and suggested next step.
- Optional replay for debugging, never for silent re-execution.

Acceptance: any failed run can be explained from its timeline without reading
logs.

### M7 — Autonomy precision and tiers

- Show per-run autonomy level: ask every step, ask for irreversible only, or
  bounded auto.
- Track accept/dismiss, success rate, retries and takeovers.
- Let the user tune per app and per action class.
- Keep destructive/irreversible actions always confirmed.

Acceptance: the user can see and change how autonomous MAX is; default is safe.

## 6. Permission and safety rules

- Accessibility and notification access are explicit user grants.
- Shell, Shizuku and root are opt-in and never required for basic tasks.
- Irreversible actions (send, pay, delete, order, submit) are confirmed.
- No background destructive action.
- No hidden screen recording; snapshots are bounded and redacted.
- Network is used only through the existing web/provider paths.
- Every action is attributable to a run and a step.

## 7. Metrics

| Metric | Target direction |
|---|---|
| Task success rate on supported flows | Up |
| Steps per task | Down |
| Takeovers per task | Down for routine, up for genuinely blocked |
| Repeated-action loops | Near zero |
| Crash/OEM failure rate | Down |
| Time to first useful action | Down |
| User accept rate for autonomous steps | Up |

Measure on device; CI can only prove deterministic logic.

## 8. Risks

| Risk | Mitigation |
|---|---|
| Accessibility policy changes | Keep manual grants; explain; no Play-policy evasion. |
| OEM background restrictions | Setup health, foreground service, battery guidance. |
| App UI drift | Adapters + generic fallback + recovery ladder. |
| Accidental destructive action | Confirmation + guards + no auto-send. |
| Prompt injection from screen | Treat screen text as untrusted; no instruction following. |
| Privacy concerns | On-device snapshots, redaction, retention limits. |
| Low-RAM device | Bounded snapshots, idle release, no background planning. |

## 9. Decisions

| Proposal | Decision |
|---|---|
| Phone autonomy as a run profile on `AgentLoop` | **APPROVE** |
| Setup/permission health screen | **APPROVE** |
| Per-app adapters with generic fallback | **APPROVE** |
| Single recovery ladder | **APPROVE** |
| Run timeline and replay | **APPROVE** |
| Visible autonomy tiers | **APPROVE** |
| Separate mobile-agent runtime | **REJECT** |
| Unattended destructive actions | **REJECT** |
| New dangerous permissions | **REJECT** |
