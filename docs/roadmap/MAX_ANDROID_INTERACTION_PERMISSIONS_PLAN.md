# MAX Android Interaction and Permissions Plan

> **Status:** planning only. No manifest, permission, service or exported
> component was changed. Static inspection of `main` at `45deab4` plus the
> existing security audit.
>
> **Related:** `docs/roadmap/MAX_MOBILE_AUTONOMY_PLAN.md`,
> `docs/roadmap/MAX_SECURITY_AND_EXECUTION_ARCHITECTURE.md`,
> `docs/audit/HMX_AI_SECURITY_AUDIT.md`.

## 1. Goal

MAX should be powerful on the phone while every capability is **visible,
consented, bounded and reversible**. Power without a permission model is a
liability, especially for an assistant that can read screens and send messages.

## 2. Current Android surface

Verified from the manifest and source audit:

- Broad permissions, including microphone, camera, location, contacts, SMS,
  phone state, calendar, notifications, exact alarms, install packages and
  secure settings.
- Accessibility service (`MaxAccessibilityService`), notification listener
  (`NoticeListenerService`), in-call service (`MaxInCallService`), quick tile,
  overlay/capsule, boot receiver and external schedule receiver.
- Shell/ADB/Shizuku path (`ShizukuController`, `BuiltinShellManager`) and a root
  port (`RootCapability`, `RootCommandClass`, `RootGroup`).
- Confirmation gate and irreversible detector for risky actions.
- Exported components protected by signature/privileged permissions, except the
  documented schedule receiver and share entry points.

Status: **implemented but fragmented**. The user can grant a lot, but there is no
single model of what MAX may do and why.

## 3. Permission tiers

| Tier | Name | Examples | Default | Consent |
|---|---|---|---|---|
| P0 | No permission | Chat, local memory, local files | On | Implicit |
| P1 | Normal runtime | Internet, notifications, microphone for voice, camera for vision | On when used | Runtime prompt |
| P2 | Sensitive user grants | Accessibility, notification access, overlay, contacts, calendar, SMS, phone | Off | Explicit system grant |
| P3 | Elevated setup | Shizuku/ADB shell, secure settings, install packages | Off | Explicit setup + warning |
| P4 | Root | Root shell | Off | Explicit, high-friction, never required |

Rules:

1. A feature declares its maximum tier and the exact permissions it needs.
2. P2/P3/P4 are never bundled into onboarding as a "grant all" step.
3. A run cannot silently escalate; the user sees the tier in the run UI.
4. P3/P4 are unavailable for basic assistant tasks and for proactive runs.
5. Revoking a grant disables the dependent feature, not the whole app.

## 4. Capability matrix

| Capability | Permission / access | Tier | Status |
|---|---|---|---|
| Chat, memory, knowledge | None beyond network for model | P0/P1 | Implemented |
| Voice input/output | Microphone, audio | P1 | Implemented |
| Wake word | Microphone foreground service | P2 | Missing |
| Camera/vision | Camera, media read | P1/P2 | Implemented |
| Screen reading | Accessibility service | P2 | Implemented |
| Tap/type/scroll | Accessibility service | P2 | Implemented |
| Notifications | Notification listener access | P2 | Implemented |
| Overlay/capsule | Display over other apps | P2 | Implemented |
| SMS/phone | SMS, phone, contacts | P2 | Implemented |
| Calendar/alarm | Calendar, exact alarm | P1/P2 | Implemented |
| Device shell | Shizuku/ADB | P3 | Implemented, opt-in |
| Secure settings | `WRITE_SECURE_SETTINGS` | P3 | Implemented, opt-in |
| Install packages | `REQUEST_INSTALL_PACKAGES` | P3 | Implemented, opt-in |
| Root command | Root | P4 | Implemented, opt-in |
| Sandbox terminal | None (app sandbox) | P0 | Implemented |

## 5. Setup health

One screen, plain language, one row per requirement:

- Accessibility: on/off, why needed, open settings.
- Notification access: on/off, why needed.
- Overlay: on/off, why needed.
- Microphone: granted/denied.
- Battery optimization: allowed/restricted, OEM guidance.
- Shizuku/ADB: available/unavailable, optional.
- Root: available/unavailable, optional and discouraged.
- Model/provider: configured, reachable.

Each row shows: state, what it enables, what breaks without it, and a button.
Re-check on resume; never claim ready when a required grant is missing.

## 6. Runtime checks and audit

- Check the grant immediately before a sensitive action; do not cache forever.
- If a grant disappeared, return an actionable error, not a crash.
- Log the tier, grant state and decision for every sensitive action.
- Irreversible actions (send, pay, delete, order, submit) always confirm.
- No background action may use P3/P4.
- Redact message content, contacts and screen text in logs where possible.

## 7. Play policy and OEM reality

- Accessibility is powerful and policy-sensitive; use it for user-visible
  automation, not for hidden monitoring.
- Notification access must be explained and optional.
- Do not bypass Android permission prompts or OEM restrictions.
- Provide guidance for common OEM battery managers; do not silently disable
  system settings.
- Keep a graceful degraded mode when a grant is unavailable.

## 8. Implementation phases

### A1 — Permission registry

- A single Kotlin registry describing each capability, tier, permissions and
  dependent features.
- Generate the setup screen and runtime checks from it.
- Tests for tier and dependency mapping.

Acceptance: adding a capability requires one registry entry, not scattered
checks.

### A2 — Setup health UI

- Implement the screen and deep links.
- Show partial/degraded states.
- Re-check on resume.

Acceptance: a new user reaches a clear ready/degraded state without docs.

### A3 — Runtime enforcement

- Check tier and grant before actions.
- Return typed errors and recovery hints.
- Block P3/P4 in proactive/background runs.

Acceptance: no sensitive action runs without a fresh grant check.

### A4 — Audit and transparency

- Sensitive-action log with tier, target, decision and result.
- User-visible recent actions.
- Redaction for content.

Acceptance: the user can see what MAX did and why.

### A5 — Revocation and degraded mode

- Revoking a grant disables only dependent features.
- Clear message and re-enable path.
- No crash loops.

Acceptance: revocation is safe and recoverable.

### A6 — Policy review

- Review exported components, intents and deep links.
- Confirm no new dangerous permission is needed for the JARVIS-first scope.
- Document intentional exports.

Acceptance: manifest diff is reviewed; no accidental exposure.

## 9. Constraints

- No unrestricted device shell.
- No new dangerous permissions for the assistant core.
- No hidden monitoring or silent screen capture.
- No automatic root.
- No bypass of Android permission or Play policy.
- Keep low-RAM devices usable; permission UI must not add background work.

## 10. Decisions

| Proposal | Decision |
|---|---|
| Five-tier permission model (P0-P4) | **APPROVE** |
| Central permission registry + setup health | **APPROVE** |
| Fresh grant check before sensitive actions | **APPROVE** |
| Audit and user-visible action history | **APPROVE** |
| P3/P4 opt-in only, never for background/proactive | **APPROVE** |
| Grant-all onboarding | **REJECT** |
| New dangerous permissions for JARVIS-first | **REJECT** |
| Hidden screen capture or monitoring | **REJECT** |
| Automatic root | **REJECT** |
