# 19 open PR functional domain integration designs

Date: 2026-11-25
Baseline: `main` / `7ff1703f6`
Integration branch: `integration/pr-batch-2026-11-25`

## 1. Goals and Principles

This work is not to stack 19 PR and diff in sequence, but to organize them into functional submissions with complete semantics, unified architecture, and independent review and rollback. Final integration must simultaneously satisfy:

- Complete functions: normal path, failure path, life cycle, persistence, compatibility and recovery form a closed loop.
- Clear architecture: Use the current main hierarchy and directory, and do not restore old package names, old entries, or replaced architectures.
- Scalable: Establish clear interfaces and strategies at the intersection of two or more PR, and do not diffuse the special logic of a certain service provider, system version or interface into global assumptions.
- Verifiable: first write tests that can reproduce the problem, and then implement them; each group runs relevant tests, and finally runs complete CI and necessary equipment acceptance.
- Rollbackable: Keep independent submissions by functional area, and do not compress 19 functions into one indivisible giant submission.
- Universal Android: Standard API is the main path, detects adaptation based on public capabilities, and does not introduce brand private goals for implementation.

Not within this scope: #847, #846, #836, #818, #722, #677, #308, #294, #277; do not reconstruct irrelevant modules; do not build another large framework for the sake of "beautiful architecture".

## 2. Integration method

### Selected method: Functional domain integration branch

Build isolate worktree and integration branches from latest main. Each functional domain is submitted to the integration branch after "semantic design → regression testing → complete implementation → related testing → independent code review". After all functions are completed, run a complete verification, and then merge it into main with a merge node submitted with retained functions.

Do not directly modify the contributor fork, do not click on the Merge of the original PR one by one. The original PR remains intact before the integrated version is merged; after the merge, the corresponding functions are submitted one by one and closed as integrated. Each feature commit uses `Co-authored-by` to retain the original author attribution of the actual code that was absorbed.

### No method selected

- Fix and merge one by one PR: The same intersection is repeated rebase, easily bringing temporary compromises into main.
- All squash for one commit: poor review, attribution, and rollback boundaries.
- Merging first and then refactoring will leave the intermediate version in a known defective state, which is contrary to this goal.

## 3. Overall dependencies and commit boundaries

The order is as follows; teams without dependencies can investigate and prepare tests in parallel, but commits go to the integration branch in this order:

1. #826: Title and stop summary language.
2. #297: HTML Session export.
3. #306: Override main model/group by dialogue.
4. #827, #830, #854: Settings and general buttons/recent tasks/search, respectively, retain three functional submissions.
5. #859: Capsule welt wake up.
6. #829, #849: The system TTS engine and sounds are expanded OpenAI to be compatible with voice and self-built ASR.
7. #856, #852, #853: Lock screen credentials, screen off execution, plan UI.
8. #806: Light per-call tool calls. (#808 has been closed on 2026-11-27, no regular compression and fixed input upper limit, see §4.8.)
9. #804: Full pause/resume lifecycle.
10. #803, #811: Standby in the background of the call, and then dial and interact with history.
11. #327: Feishu multi-window channels.
12. #266: ADB Reconnection and read-only read screen, decide whether to keep two submissions based on actual coupling.

#306 precedes #806 to avoid rework of model routing and dialogue coverage on old structures; #856 precedes #852/#853 to ensure that lock screen classification has only one set of semantics; #829 precedes #849 to ensure that voice configuration and timbre selection are based on the same directory model.

## 4. Design of each functional domain

### 4.1 Title and stop summary (#826)

- The language is passed into the core as an explicit parameter from the App locale and does not pretend to be the user language in the device default language.
- Compatibility paths for `null`/`system` are well defined; pseudo language tag cannot be constructed from a piece of example text.
- Title lengths are handled as per text format, retaining existing sanitization, timeouts and fallback.
- Stop summary header localization is concentrated in one function, covering full-width punctuation, existing translations and Chinese unchanged.
- Acceptance: language commands, fallback, empty titles, mixed text, each supported language test and prompt golden.

### 4.2 HTML export (#297)

- Migrate only true P2 increments, into current Export registry, snapshots, and asset pipelines.
- HTML Backends keep default escaping, URL scheme whitelisting, strict CSP; WebView default off JS, file/content access with DOM storage.
- Preview navigation, AssetLoader root directory, cancellation and destruction cleanup are processed centrally, and old P1 are not copied.
- Acceptance: Malicious Markdown/URL/ file name, attachment, cancellation, destruction, selected snapshot and current full language.

### 4.3 Conversation-level model coverage (#306)

- The dialog settings store is the only persistence source for dialog overrides; the default means follow the global.
- `TaskEnvironment` Generates an immutable snapshot at the beginning of the run; modifications during the run only affect the next task.
- Branch conversations copy the coverage snapshot of the source conversation when they are created, and are not linked with the source conversation thereafter; scheduled and channel tasks read the current coverage of the conversation to which they belong each time they are started.
- The Light/Vision of SameAsMain points to the actual main model in which the dialogue is effective, instead of bypassing the dialogue and overwriting it back to the global main model; when the override is deleted or invalid, it falls back to the global model.
- Acceptance: New dialog, running switch, restart, branch, timing, override deletion and model chip.

### 4.4 Settings and buttons (#827, #830, #854)

- #827 Prioritize using local layout to solve the problem of capsule and card buttons; when it is necessary to modify the global button component, maintain the original default visual contract, and enable long text capabilities through explicit parameters.
- #830 Use public `ActivityManager.AppTask.setExcludeFromRecents`; the status of setting writing, system call and UI must be consistent, and failure cannot silently display success. Reapply on startup and recovery.
- #854 Search items are a stable data model, and matching, sorting, highlighting and navigation are separated; only real openable pages are registered, and existing visibility is followed when capabilities are unavailable.
- The three features remain submitted independently, and search, recent tasks and capsule styles are not mixed into one "settings improvement".
- Acceptance: Vietnamese and all languages, long text, large font, small screen, deep navigation, return scroll position, recent task hiding/restoration.

### 4.5 Capsule Awakening (#859)

- The capsule appearance identity includes the running identity, rather than just comparing visual fields such as Running/Failed.
- Before and after the screen is turned off, when the service instance is replaced, when task A ends and task B starts, the collapse/expand status is determined by the same state machine.
- Test cleanup and preference recovery do not affect each other. shell cleanup failure cannot pollute subsequent tests.
- Acceptance: Same appearance but different run, welt auto-hiding, wake-up, service reconstruction and transparency restoration.

### 4.6 Speech engine, timbre and endpoint (#829, #849)

- Engine package names, sound names, recognition languages, and models ID are of different types, and do not require a global string to imply multiple states.
- System TTS engine selection is injected via existing Voice catalog/adapter; engine enumeration and patch queries have timeouts, releases and default engine fallbacks.
- The timbre setting results must be checked; model switching and unvoiced timbres are performed in transaction order: the corresponding timbre can be modified only after the model switch is successful, and the old model and timbre will be retained if it fails.
- OpenAI Compatible endpoints support http/https, explicit base path, and non-default ports; default ports are normalized in comparison to ID. query, fragment, userinfo are all rejected and do not guess their semantics. Legally saved configurations retain their original ID and credential mappings; illegal configurations that must be fixed use explicit, testable migrations and do not silently point Key to another endpoint.
- STT/TTS/Realtime Save models and timbre configurations respectively. The adapter reads them according to their capabilities and does not extend Realtime restrictions to ordinary TTS.
- The new service provider still performs the mainstream credibility review of the project; this group mainly expands the existing protocol and does not introduce a three-party aggregation platform.
- Acceptance: engine failure, timbre failure, model switching and writing failure, HTTP LAN, with path/port address, Key reading, language recognition, resource release and real machine synthesis.

### 4.7 Lock screen, screen off execution and plan (#856, #852, #853)

- Credential identification remains purely functional and conservatively classified: PIN, passwords, SIM PIN, pattern separate; resources ID are just one piece of evidence and do not override the declared literal password type with "numeric keypad next to it".
- `TaskGate` Clearly distinguish the lock screen policies of phone and web/sandbox: web/sandbox tasks can be started and continued when the screen is locked/off; phone tasks must first meet the unlock policy, otherwise they will wait for the user and do not blindly operate after the screen is locked.
- Non-security lock screen is only available when the user has authorized unattended unlocking wake/dismiss; PIN/ password must have valid credentials and corresponding authorization, and will wait for the user after bounded retries upon failure; pattern, SIM PIN and unclassifiable credential interfaces are always returned to the user and are not automatically attempted.
- CPU Wake up using owned lease: tasks, background workflows and alarm dispatch are held separately and released after all are completed; retained web pages cannot unintentionally extend the task CPU lease.
- Barrier-free late binding, wake/dismiss retries have uniform bounded waits, and do not use temporary delay accumulation everywhere.
- The schedule editor's draft is the only source of truth: hidden conditions cannot be equal to closed but still saved; relative times use now on click; 12/24 hour clock, time zone and across years use the same formatting strategy.
- Credentials Dialog own window must have security flag set; switch failure to be visible; new scheduled chats can still be opened while not yet materialized.
- Acceptance: PIN/ password/SIM, lock screen web/phone, Doze, process reconstruction, wake lock release, credential screenshot prevention, hidden conditions, relative time, New Year time zone and real instrumentation.

### 4.8 Light Tool call (#806); no regular compression and fixed input upper limit (#808 closed)

- Forced tool call and output upper limit are single call options and are not placed on the entire Light client; plain text Light calls are not affected.
- Provider Explicitly declare forced-tool/max-token capabilities and downgrade when not supported; 400/422 fallback Do not swallow real errors.
- Retries merged twice usage; `task_progress` Fake calls are verified separately from the first actual action; privileged/ Final summary/interjection review routing remains consistent.
- 2026-11-27 Decision: No regular compression every 15 steps of #808, no uniform 100k input limit, #808 has been closed. Reason: Regularly rewriting the history will change the request prefix, making provider's prompt cache invalid; MAX keeps the request prefix and only appends it, and only compresses it by size when it is close to the context window. This behavior remains unchanged. The existing round-by-round folding (`compactionEveryRounds`) and size-triggered compression remain as they are.
- Each real request requires recalculation of the changed prompt transform, overflow retry and normal retry without mixing stale state.
- Acceptance: all provider, unsupported forced tools, plain text Light, retries usage, and combinations with #306.

### 4.9 Pause and resume (#804)

- Persistent paused is the only authoritative state, the current engine state is just a projection; Shizuku, watchdog, repair, pairing and notifications all read the same policy.
- Each asynchronous handoff point rechecks paused, including connections that have passed initiation guard but not yet committed Binder.
- Pause covers running tasks, helper, auxiliary functions, wireless debugging and automatic recovery; recovery retains pairing materials and does not turn pause into unbinding.
- Cancel the currently executing and queued side effect tasks during the pause; the new scheduled trigger is recorded as not being executed due to the pause and will not be rerun after resumption. New messages in the channel return to a clear paused state and do not form a hidden queue that will be automatically executed after resumption. Restoration only reopens subsequent new jobs.
- UI The copy only promises the ability to actually suspend, and does not describe lifecycle suspension as bank-level security isolation.
- Acceptance: Pause during connection, late handoff, transmission mode switching, process restart, auxiliary function and wireless debugging recovery.
- The computer side (CLI / MCP / HTTP) will respond to the mobile phone's request through `PauseFlag.refuseRemote()` `PauseFlag.refuseRemote()` and reply to `UNAVAILABLE` with a pause statement; the conversation page and suspension capsule (including the front-end model) will stop and prompt at the sending location.
- TODO: The desktop supporting program (`companions/`) is currently read-only (`CompanionApi` only GET), and there is no write entry to block; when adding a write entry in the future, you must go to `refuseRemote()`, so that the desktop side also receives the same pause statement, instead of failing silently.

### 4.10 Call (#803, #811)

- Background standby uses a public JobScheduler/ notification/permission mechanism. User-enabled status is retained across reboots and temporary loss of permissions, and can be automatically re-armed when permissions are restored; explicit stopping cancels subsequent automatic recovery until the user enables it again. Complete exit follows existing exit semantics and does not implicitly resurrect.
- Notification routing only expands the existing settings page and does not create a second set of background state machines.
- Dial pad cursor/selection, deletion, clear undo, and history filtering are UI state logic and do not change SIM, outbound call review, and lock screen outbound call boundaries.
- Acceptance: Doze, restart, permission change, explicit stop, real dialing, selection backspace, clear undo and filter reset.

### 4.11 Feishu multiple windows (#327)

- Reuse the current `Channel`, Outbox, RunInbox, TaskCenter with persistent deduplication without creating a second executor.
- Window selection is only routing information; reply, append, and cancel simultaneously check the owner, window, and run number. Expiration nonce does not apply to new tasks.
- Other sources such as local/scheduled are read-only. Only windows created by Feishu are allowed to be controlled by Feishu; payment and takeover are still returned to the mobile phone.
- Old binding migration maintains the ownership of the original channel: the session originally created by Feishu is migrated to a default window owned by Feishu and retains the selection; sessions from local or other sources are read-only and do not gain control of Feishu due to binding migration. After the default window is deleted, the old buttons and controls are rejected, and the user must explicitly create or select a new window.
- Migration of old bindings, clear card text, private chat restrictions, and no resending of unknown results remain clear.
- Acceptance: multi-window parallel/queuing, expiration button, delete window, owner boundary, network cut, lock screen, restart, real card callback.

### 4.12 ADB Reconnection and read-only screen reading (#266)

- ADB server Port, stale endpoint Post-bounded scan, candidate verification uses the current `core/src/main/kotlin/com/hmx/assistant/core/device/adb/` and does not restore old packages.
- Read-only read screens shell UID and UiAutomation expose capabilities, mask passwords, limit nodes and depth, and do not suppress accessibility services.
- The two capabilities only retain one submission when the shared connection life cycle is really necessary, otherwise they submit separately.
- Acceptance: non-default server, bounded scan after rejection, USB unplugging, virtual screen display id, password non-disclosure and continuous telemetry.

## 5. Testing and Review Thresholds

Before each feature is submitted:

1. Use regression testing to reproduce the original PR problem; first confirm that the test fails on the old implementation.
2. Run affected core/app/CLI/relay tests, resource checks and builds.
3. Conduct independent code reviews to check correctness, architecture, project rules and irrelevant changes; review discovered problems after they are fixed.
4. Update the corresponding architecture/user documentation and do not retain outdated dependency instructions.

Before final integration:

- Runs a full local validation equivalent to GitHub CI.
- Device tests that can be automated must be actually executed, not just compiled; real device/external service acceptance that cannot be executed must be clearly listed as unverified and cannot be declared complete.
- When there is no acceptance evidence for the real paths of lock screen, voice, pause, call, Feishu, ADB, they will not be directly merged into main.
- Final review of the complete commit sequence and cumulative diff to confirm there are no entrained artifacts, keys, old directory fallbacks, or extraneous formatting.

## 6. Current verification resources and limitations

- A connectable Android device has been detected and can be used to test build acceptance; actual installation and use cases that will change system settings need to explain the impact first, use test data, and do not read or use real credentials.
- This machine currently does not have `go`, and relay construction and testing cannot be started temporarily; the tool must be completed and run before integration, and it will not be counted as passed.
- Available credentials for real model services, third-party TTS, SIM/ calls, and Feishu test tenants have not yet been confirmed. You can use local fake services and instrumentation to complete the completed part first; when there is no evidence of the real external path, explicitly leave it as unverified and do not forge the acceptance conclusion.

## 7. Merge, Signature and Rollback

- Feature commits remain atomic; commit messages describe behavior, architecture, and validation, and include `Co-authored-by` of actual contributors.
- The final merge commit submitted using the reserved function will not be used in full squash.
- After integration, close the 19 original PR, and comment on the corresponding function submission; do not close it during the integration.
- When any function needs to be rolled back, revert the corresponding function will be submitted first to avoid affecting other capabilities in the same batch.
- If main progresses during integration, periodically rebase integrate branches and rerun affected tests; do not resolve conflicts by force overwriting main.
