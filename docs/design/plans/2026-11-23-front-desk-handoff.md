# Front-end layer implementation: handover instructions (2026-11-23, second handover)

To agent who took over. Follow these instructions to continue without going back to previous conversations. The previous version of handover (Task 3 halfway) has been executed, and this version is the current status.

## 1. Where is it? Where has it been done?

- **Working directory**: `/Users/bolyn/coding-projects/MAX/.claude/worktrees/front-desk` (git worktree, branch `front-desk`, pulled from local main `2e33e150b`). All the work is done here. **Do not touch main, other branches and other worktree, do not push, do not merge**, unless the user personally requests it.
- **Three files to read** (all submitted on this branch):
  - Design (highest basis): `docs/design/specs/2026-11-23-front-desk-design.md`
  - Implementation plan (11 tasks + inserted 3b): `docs/design/plans/2026-11-23-front-desk.md`
  - Chat page prototype (user has approved v2 + variant above the input box): `docs/design/prototypes/2026-11-23-front-desk-chat.html`
- **Progress Ledger** (most important, ignored by git, only on disk): `.superpowers/sdd/2026-11-23-front-desk/progress.md`. It contains the preflight table, all rulings (Ruling A–K), the submission interval of each task, and delayed minor issues. **Subject to ledger + `git log`**, do not redo completed tasks based on impressions.
- **Current status** (at the time of writing, HEAD = `c4ac312e2`):

| Task | Status | Submit |
|---|---|---|
| 1 Dialogue brain moved into core | ✅ Completed, reviewed | `4e44b27cf` |
| 2 Task event classification + reporting rules | ✅ Completed, reviewed | `6fcb6813b` |
| 3 Scheduling Tools + Executors | ✅ Completed, Review Passed | `ea95da0ef` |
| 3b The front desk only talks + assigns tasks (user changes the settings and removes the query tool) | ✅ Completed, review passed | `455cb0c19`…`677a7ae66` |
| 4 Permanent session FrontDesk | ✅ Completed, reviewed | `3db7ef9ff` |
| 5 The background receives front-end supplements | ✅ Completed, reviewed | `1727a6f81` |
| 6 wiring app layer (passed after 1 round of repair) | ✅ Completed, review passed | `cef4d456f`…`37fb910c3` |
| 7 Front desk prompt words + model selection | ✅ Completed, reviewed | `c4ac312e2` |
| 8 Voice call to the front desk | ⏸ **The implementer has been dispatched and the workspace has not been moved when he was stopped** | Starting point `c4ac312e2` |
| 9 The chat page goes to the front desk (the prototype door has been opened) | Not started | — |
| 10 AI Front desk on the phone | Not started | — |
| 11 Full return + real machine verification | Not yet started | — |

**Task 8's stall**: The implementer (opus) was dispatched shortly after the user stopped it, and the controller has directly terminated it. **When terminated, it was still in the code reading stage, and the workspace was clean and free of any semi-finished products** (verified). **The first thing to do is to re-send a Task 8 implementer** (opus, BASE = HEAD at that time), follow the prompt word writing in Section 2, and bring the ruling in Section 3 (Ruling B/F/G/H/I is required). Task 8 brief has been generated: `.superpowers/sdd/2026-11-23-front-desk/task-8-brief.md`, and the report is written to the same directory `task-8-report.md`.

## 2. Execution method (user selected: subagent-driven)

Use superpowers's `subagent-driven-development` skill. Each task: send an implementation sub-agent → send a review sub-agent → if there is Critical/Important, return it to the original implementer for repair → pass the post-recording book → next. Don't stop between tasks to ask the user.

**Script** (skill directory `/Users/bolyn/.claude/plugins/cache/superpowers-dev/superpowers/7.0.2/skills/subagent-driven-development/scripts/`, run in the worktree root directory):
- Generation task description: `bash <dir>/task-brief $PWD/docs/design/plans/2026-11-23-front-desk.md N` → write `task-N-brief.md` (**8/9/10/11’s brief has been generated**, directly in `.superpowers/sdd/2026-11-23-front-desk/`)
- Generate review package: `bash <dir>/review-package $PWD/docs/design/plans/2026-11-23-front-desk.md <BASE> HEAD`. BASE is HEAD that the implementer wrote down before sending, **Do not use HEAD~1**

**Prepared public files** (in `.superpowers/sdd/2026-11-23-front-desk/`, let the sub-agent read it when dispatching, and the prompt word can be written very short):
- `implementer-rules.md`: Implementer Code + Rules of this project (only work in this worktree, localize 12 copies, test commands, etc.)
- `reviewer-rules.md`: review method and output format
- `global-constraints.md`: global constraints in the plan

**Model**: Always use **`opus`** (Ruling D: `sonnet` alias is on this account 404).

**Verification**: Pure core tasks run `./gradlew :core:test`; tasks with app (all 8/9/10/11) run `./gradlew :app:testDebugUnitTest` in full (about 20 minutes). **Don’t run naked `:app:test`** (will OOM). It is known that local load jitter can be ignored: `TerminalHubTest` 15s timeout, `McpServerStoreTest.cancelDuringConnectClosesWhatConnected` (diff when the corresponding area is not touched).

## 3. Determined ruling (bring it with you when assigning subsequent tasks)

There is the original text in the ledger, which will be used in subsequent tasks:
- **Ruling A**: `DeskBrain.seed(prior)` only takes effect when the history is empty. Each Turn is expanded into user (userText non-empty) + assistant (outcome non-empty), and does not look at status.
- **Ruling B**: The cleaning function is called in core `DeskLines.stripDetails`; `VoiceCallRoute` when calling it, Task 8 when deleting `VoiceCallRoute`, make sure that no other callers are idle. Result upper limit constant `DESK_RESULT_MAX_CHARS = 1_800`.
- **Ruling C**: The prototype has been approved (v2 + a variation is being made above the input box, 11-23 18:03), **Task The door of 9 has been opened**, just follow the prototype.
- **Ruling E**: Only change core tasks without running app in full.
- **Ruling F** (Task 3 actual interfaces): `DeskLedger.add(entry: DeskTaskEntry)`; `DeskToolExecutor` Construction zone `conversationId: String` + `onDispatched: (DeskTaskEntry) -> Unit = {}`; `DISPATCH_DEDUPE_MS = 30_000L`; tool result shape is fixed (`started{task_id}` / `queued{task_id, position}` / `failed{reason}` / `ok` / `not_accepted` / `rejected{reason}` / `unknown_task` / `already_dispatched{task_id}` / `unavailable` / `unsupported`).
- **Ruling G**: `FrontDesk.track(taskId, title)` does not write the ledger (executor writes); app wires `onDispatched = { desk.track(it.taskId, it.title) }`.
- **Ruling H**: interrupted reports to the next hanging surface, otherwise it will immediately enter sink (written into the session, not repeated) - `FrontDesk.deliver` is already this behavior, bridge's `deliver` return false will be triggered.
- **Ruling I (modified by user 11-23)**: The front desk only talks + dispatches tasks. User Tools = dispatch/add/answer/cancel; Phone Tools = only ask_owner; Query Tools (check_tasks/web_search/recall_memory) have been removed and taskboard+memories are put into context by code via DeskBackground. **No task is allowed to bring back the query tool. **
- **Ruling J**: The background block is a temporary trailing message (system keeps bytes stable and cached); the memory is checked once for each user sentence; the task board shows the latest ≤3 lines of progress of ongoing/to-be-answered tasks.
- **Ruling K**: model The adapter has an uncached message flag of opt-in, moving the cache point before the uncached block; the default request leaves the bytes unchanged.
- **Task 6's Ruling**: desk's steer takes the local `run.steer`, not the original plan's `steerRemote` (that is exclusive to MCP).
- Take a look at the actual code signature before sending each task, and don’t copy the original plan.
- 派发顺序：**`8 → 10 → 9 → 11 → 全分支终审`**。

## 4. Remaining mission points

- **Task 8 (voice call connected to the front desk)**: Delete `VoiceCallRoute`/`VoiceCallTaskLauncher` and its test; create new `VoiceDeskBridge`; `CallRealtimeSession.sendNotice`; two sets of cascade + real-time (Volc); `onBargeIn` no longer cancels tasks; the dialogue flow task card is changed to be driven by `desk.active`. There are two deferred in the ledger that need to be verified in this task: desk_report line rendering, sink notification relies on `ReportPolicy` throttling (do not create a second throttling in bridge).
- **Task 9 (Chat page goes to the front desk)**: Follow the prototype, the door is open (Ruling C).
- **Task 10 (AI Telephone front desk)**: `PhoneDesk` only `ask_owner`; the owner replies to leave notification `RemoteInput` (minSdk 29 meets API 24+); `OwnerReplyReceiver` registers in Manifest and does not export.
- **Task 11 (real machine)**: Install the perf package (`./gradlew :app:assemblePerf`, the official version is this variant, debug signature), install the test machine (the installation needs to be clicked on the phone, **the user can do it next to the phone**), `adb shell cmd package compile -f -m speed com.hmx.assistant` force AOT (note: `cmd compile` does not exist on this machine, you need to use `cmd package compile`). The test machine is HONOR ANP-AN00 (A94VUT2C28001694, Android 14). Use `LiveRunTest` to run the scene yourself. When the user is not around, the system that can run automatically will be completed, and the real machine item will be written into the acceptance document and marked "to be real machine".
- **Final review of all branches**: After all tasks are completed, do it according to the `references/final-review.md` of the skill, and use the strongest model. All `minor (deferred)` in the ledger are submitted to final review and sorting.
- After completing it, use `superpowers:finishing-a-development-branch` to ask the user how to combine it. **Don't combine it yourself to main**.

## 5. Other notes

- There are also old untracked copies (`docs/superpowers/{specs,plans,prototypes}/2026-11-23-front-desk*`) of these three documents left before worktree were created in the main repository `/Users/bolyn/coding-projects/MAX`. The official version is on the branch (it has been moved to `docs/design/` along with the directory hierarchy of main). The old copy will be deleted during the merge. Don’t move it now.
- main's perf package (0.1.51, versionCode 52, `a85b8a7be`) has been installed on the test machine for user experience and has nothing to do with this branch.
- For project rules, see `CLAUDE.md` in the warehouse root directory and user memory directory `/Users/bolyn/.claude/projects/-Users-bolyn-coding-projects-MAX/memory/MEMORY.md` (general Android, no niche service providers, root cause repair, new interface prototype, etc.).
- Every time a task is completed, a line `Task N: complete (commits a..b, review clean)` is added to the ledger, and small problems are recorded as `Task N: minor (deferred): …`.
- The code and comments are in Chinese, following the surrounding style; the submission information is written according to the task brief.
