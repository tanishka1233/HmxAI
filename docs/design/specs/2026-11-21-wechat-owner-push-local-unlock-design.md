# WeChat result push + native task unlocking opt-in design

Date:2026-11-21
Status: Pending approval
Research manuscript: In-session research notes (intensive reading of two feature branches, including guardrail list and defect list; notes are not stored in the database, and all conclusions have fallen into this specification)

## Intention and why

Two small but valuable features, both plugged into the existing base:

1. **WeChat results are actively pushed**: The WeChat channel delivery layer (binding, Outbox, and deduplication) is already in place, but the tool entrance on the model side is missing - when the user explicitly says "Send me WeChat when finished" in the task, the model can actively push the results to the bound machine owner's WeChat.
2. **Local task unlocking opt-in**: Unlocking authorization is currently only available for scheduled/WeChat source tasks; there is no authorization path for local (interface initiated) tasks. About 70% of the similar work of fork (lockback obligations, guard notifications, interaction counts) has just been merged into main in a better form today ([TaskRelock with WAIT_IDLE grace), and there are only ~90 lines to be added.

## target

- F1:Ui When the source task is used and the start task text contains a clear intention of "Send me WeChat", the model can use `wechat_send_owner(text)` to push the text to the currently bound owner for private chat; if the conditions are not met, the tool will not appear in the supply at all.
- F2: There is an additional "Run local tasks when the screen is locked" switch that is turned off by default in the settings, which is independent of the existing "unlock remote tasks" switch; after it is turned on, Ui/ trigger tasks can be unlocked by turning on the screen with local encrypted credentials.
- All new strings 11 languages;prompt Gold samples are regenerated synchronously.

## non-target

- The model is not allowed to select the recipient (the delivery target is always the currently bound owner’s private message).
- No image/file push (fork only text).
- The existing semantics of the remote unlock switch are not changed; the two switches do not affect each other.
- Automatically retry without unlocking failure (credential security: stop on failure, switch to manual).

## Counter target

- Retry injection based on any form of clear text, display, or failure.
- Push tool that appears without clear intention (to prevent models from sending out on their own initiative).
- Repeated delivery (summary deduplication; never automatically resend when delivery result is uncertain).
- The TaskRelock/ lockback system that was just combined today is reinventing the wheel - it must be reused.

## constraint

- General AOSP; no brand exception; no traces of external projects appear in code/comments/documents.
- The tool description is `core/src/main/resources/prompts/tools/`; the gold sample `-PupdateSnapshots` is regenerated (including `*PromptLayoutTest*`).
- Each new string is available in 11 languages.

## design

### F1 WeChat results are automatically pushed

- **New tool `wechat_send_owner(text)`**(core New file `WechatOwnerCapability.kt` + `prompts/tools/wechat_send_owner.md`): Risk.Write, the tool description clearly states "Successful delivery = WeChat has received it, which does not mean it has been read; the same text will not be sent repeatedly in the same run."
- **Existence gating (not runtime check)**: The tool will only enter the supply if ① the task source is Ui (excluding scheduled/subtask/WeChat sources) and ② the start-up task text passes the "clear engine-directed sending" gate. Gate: The fork version only has Chinese mode (English tasks can never be matched, which is equivalent to being bad for non-Chinese users) and the length window swallows long sentences - **Our version is at least bilingual mode in Chinese and English and does not do length truncation** (my decision to fix the fork defect).
- **Sending side** (app New file `WechatOwnerSender.kt`): Re-verify binding when sending (enable + account + owner context token + existing private chat thread); change binding during operation → unavailable, report truthfully. Outbox Summary deduplication is guaranteed to be idempotent; add TOCTOU `accepts` before sending. Review (main already has the image path but not the text path, so you can easily add it).
- **Change points**: `AgentTool`/`TaskTools` registration, `WechatStore`(boundOwnerPeer query), `WechatChannel`, `TaskRun` (supply gate), `ChatViewModel` (the fact passed to the task), `strings_tools.xml` ×11.
- Scale: ~200 lines of new code + ~160 lines of testing.

### F2 Local task unlock opt-in

- **Configuration path**: `DeviceAccessConfig/DeviceAccessStore` Add `localEnabled` (default false), which is independent from the remote switch and does not affect each other; `DeviceAccess.unlockLocal` uses the same encrypted credential database (revision number verification, never displayed).
- **Authorization determination**: `taskUnlockAuthorization` Add Ui branch - Ui/ The trigger task obtains the authorization to light up the screen and unlock when the switch is turned on; any one of the two switches for the trigger task can be used (the interface copy must clearly explain the relationship between the two switches).
- **Guard (all reuse the system integrated today)**: Before unlocking, you must be able to run without any obstacles and guard notifications can be sent (the lockback task can stand, otherwise the unlock will be refused); permissions are reviewed before each step, and revoked midway to stop before entering credentials; `beginLocalAttempt` Put the "Blocked" mark before entering the credentials - never automatically retry after failure/cancellation/crash; only the unlocking performed by us will lock back the task (the user immediately removes the guard if it is not locked, and does not report a false alarm - fork There is a false alarm defect here, our `clearUnlockGuardIfSafe` behavior is correct, keep it); all tasks such as locking back are completed, and the user moves the home screen and gives up the seat to wait for idle time (fork is an alarm at the touch, our WAIT_IDLE Strictly better, keep).
- **Settings UI**: independent switch + description copy; failed/interrupted boot string (5 keys × 11 languages, lockback string already exists).
- **Behavior changes (to be discussed in the update description)**: Ui After the task has an authorization path, the unlocking failure changes from "Task Failed" to "Waiting for user to manually unlock" (go to recoverUnlockFailure).
- Scale: ~90 lines of changes + ~120 lines of testing.

## Verify

- JVM:`:core:test :app:testDebugUnitTest` All green (including new tests: Chinese and English pros and cons of the gate, Ui gate control existence, deduplication and non-reissue, localEnabled authorization matrix, unlocking failure and switching to manual).
- Gold sample: `*PromptSurface*` + `*PromptLayoutTest*` is regenerated.
- Real machine (requires the user to be present): ① "Send XX results to me on WeChat" end-to-end; ② switch on → the local task lock screen will automatically light up and run → automatically lock back when finished; ③ switch off → the local task will not be unlocked. The real machine results backfill this document.

## Risks and Mitigation

| Risk | Mitigation |
|---|---|
| Model abuse push to harass the machine owner | Existential gating (tools without clear intention do not exist) + target fixation is not optional + deduplication |
| Credential leakage/retry injection | Enter the first-drop blocking mark and stop on failure; reuse the existing encryption library without adding new paths |
| Explicit intent missing matches in languages other than Chinese and English | Gate pattern table is extensible; missing matching = tool does not appear (conservative direction, no accidental opening) |
| Semantic confusion between the two switches | The text on the settings page clearly states the relationship; any trigger task can be used |
