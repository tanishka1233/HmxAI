# Mobile phone seat implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Tasks of different conversations can be started and carried out at the same time at any time; only "operating mobile phones at the same time" is limited by the device capacity (seat). If there is no seat, wait at the step of picking up the phone for the first time, and indicate which conversation you are waiting for.

**Architecture:** The number of seats in the registration office `TaskCenter` has been changed from "according to equipment capacity" to a wide constant total; a new `PhoneSeats` (held by the registration office) is added to manage the holding of seats and first-come, first-served. The task is to pick up the seats in the first step of `connectPhone` and release them with `onEnded` at the end. Locking back only looks at the tasks of being seated and waiting for a seat. All `parallel` branches in chat pages and services will be run in parallel, and the serial path and `parallelTasks` switches will be deleted.

**Tech Stack:** Kotlin, kotlinx.coroutines (`CompletableDeferred`), Jetpack Compose, JUnit4 (`app/src/test` local single test).

**Spec:** `docs/design/specs/2026-11-28-phone-seats-design.md`

## Global Constraints

- Maximum total number: general devices `4`, low-memory devices `2` (`ActivityManager.isLowRamDevice`).
- Number of seats = `ParallelCapability.detect(sdk, lowRam, userMax)`: `sdk < 34` → 1; low memory → 1; otherwise `userMax.coerceIn(1, 3)`, default `2`. There is no more `secondDisplayFailed` parameter.
- The same conversation works one at a time, and the same workspace is mutually exclusive (`sameWorkspaceActive`) and does not move.
- The seat is reserved until the end of the task (waiting for the user to answer or take over).
- There is no timeout for waiting for seats, first-come-first-served basis, and can be interrupted by cancellation or suspension.
- 等座位的文案：`等「%1$s」用完手机`；取不到对话标题时 `等另一个任务用完手机`。英文 `Waiting for “%1$s” to finish with the phone` / `Waiting for another task to finish with the phone`。
- The setting item was renamed: "Tasks to simultaneously operate the mobile phone" / `Phone tasks at once`, subtitle "Tasks to operate App each use a virtual screen; tasks that only chat and check web pages are not occupied" / `Tasks that operate apps each use a virtual screen; chat and web-only tasks don't count`. All versions are displayed.
- All new and changed strings must be available in the 13 languages ​​that already have this file under `res/values*/` (follow the same method as `strings_pause.xml`).
- 代码注释、提交信息用中文；提交信息格式 `feat(task): 问题 → 改法 (#839)`。
- New code is put into `task/` existing packages, and no new top-level packages are opened.
- Branch: Newly opened `feat/phone-seats` from `main`; this plan and design document are submitted with the first one.

## Review Focus

1. The task of waiting for a seat is canceled (click stop, "Stop" on WeChat) → it is removed from the waiting queue, and others behind it can get it as usual; the seat cannot be given to the canceled waiter, causing seat leakage. (Task 1 test `cancelledWaiterDoesNotSwallowSeat`)
2. If the same task fails to pick up the mobile phone for the first time (`PhoneUnavailable`, for example, the assistant is not connected), then try again in the next step `connectPhone` → Return immediately when the seat is already held. You cannot wait for yourself to get stuck. (Task 1 test `holderTakingAgainReturnsImmediately`)
3. The mobile phone task is unlocked and ended, while another chat-only task is still running → lock it back as usual. (Task 2 test `phoneUsersIgnoreChatOnlyRuns`)
4. The user adjusts the seat from 2 to 1 in the settings. At this moment, both tasks are occupied → no seat is grabbed, and the new arrival will wait until the holding number drops below 1 to get it. (Task 1 test `shrinkingSeatsDoesNotPreemptButGatesNewTakers`)
5. The seat-occupying conversation has no title (the first sentence of the new conversation has no title yet) → Use "Wait for another task to finish using the phone" and do not display the air quotes. (Task 3 tests `seatWaitCopyFallsBackWithoutTitle`)

---

### Task 1: `PhoneSeats` Seat allocation

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/task/PhoneSeats.kt`
- Test: `app/src/test/java/com/wangzan101/mika/task/PhoneSeatsTest.kt`

**Interfaces:**
- Produces:
  - `class PhoneSeats(private val count: () -> Int)`
  - `suspend fun take(owner: String, onWait: (holders: List<String>) -> Unit)`：已持有直接返回；有空座立即占下；否则调一次 `onWait(当前持有者按占座先后)` 后挂起排队，轮到时返回。被取消时从队里移出（`finally` 里同一把锁内处理），若座位已交给它则转交下一位。
  - `fun release(owner: String)`: Release the seat (no holding or reporting an error), and give the vacant seat to the waiting person on a first-come, first-waiting basis until the number of seats held reaches `count()`.
  - `fun holders(): List<String>`、`fun waiting(): List<String>`、`fun holds(owner: String): Boolean`
  - All queries and modifications are within `synchronized(this)`; wakeup uses one `CompletableDeferred<Unit>` per waiter.

- [ ] **Step 1: Write failed test** (`runTest` + `launch`, advance with `advanceUntilIdle()`

```kotlin
@Test fun takesFreeSeatImmediately()            // count=2: take("a"), take("b") 都不调 onWait;holders()==["a","b"]
@Test fun thirdWaitsUntilRelease()              // count=2: c 调 onWait(["a","b"]) 后挂起;release("a") 后 c 返回;holders()==["b","c"]
@Test fun waitersAreServedInOrder()             // count=1: b、c 依次等;release("a") → b 拿到、c 仍在 waiting()
@Test fun holderTakingAgainReturnsImmediately() // count=1: take("a") 两次,第二次不调 onWait
@Test fun cancelledWaiterDoesNotSwallowSeat()   // count=1: b、c 等;取消 b 的 job;release("a") → c 拿到;waiting() 为空
@Test fun releaseRacingCancelPassesSeatOn()     // count=1: b 等;release("a") 与 cancel(b) 同一调度轮里发生 → 最终 holders() 为空或 ["b"],且之后 take("c") 能拿到(无泄漏)
@Test fun shrinkingSeatsDoesNotPreemptButGatesNewTakers() // count 2→1 时 a、b 都占着;c 等;release("a") 后 c 仍等;release("b") 后 c 拿到
@Test fun releaseOfNonHolderIsNoop()
```

- [ ] **Step 2:** Running `./gradlew :app:testDebugUnitTest --tests '*PhoneSeatsTest'`, expected compilation failure (`PhoneSeats` does not exist).
- [ ] **Step 3:** Implement `PhoneSeats.kt` (note in the file header: the seats are for "simultaneous operation of mobile phones", see the design document).
- [ ] **Step 4:** If you run the same command again, all PASS are expected.
- [ ] **Step 5:** 提交（连同本计划和设计文档）：`feat(task): 加手机座位分配 PhoneSeats，先来先等、可取消 (#839)`

### Task 2: The registration area is changed to the upper limit of the total number + seats, and the lock is only for tasks using mobile phones.

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskRegistry.kt`（`TaskCenter`）
- Modify: `app/src/main/java/com/wangzan101/mika/task/ParallelCapability.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskQueueOps.kt:49-54`（`limit()`）
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskCenterState.kt:83-90`
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskRelockOps.kt:33`
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskService.kt` (delete `parallel` field, construct `center`
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskLaunchOps.kt:79,129` (Delete two places `parallel = …` and change outdated comments such as "The conversation page will wait for the service to be free first")
- Test: `TaskRegistryTest.kt`、`ParallelCapabilityTest.kt`

**Interfaces:**
- Consumes: `PhoneSeats`（Task 1）
- Produces:
  - `TaskCenter` constructs new parameters `seatCount: () -> Int = { 1 }` and attributes `val seats = PhoneSeats(seatCount)`.
  - `onEnded(run)` Add `seats.release(keyOf(run))` next to `resources.releaseOwner(keyOf(run))`; the canceled queue (`queued.removeAll` branch) does not involve seats.
  - `@Synchronized fun phoneUsers(ignore: R? = null): List<R>`: key in `runs()` is in `seats.holders()` or `seats.waiting()`, and is not `ignore`.
  - `object TaskCapacity { const val TOTAL = 4; const val LOW_RAM = 2; fun max(lowRam: Boolean): Int }`, placed in `ParallelCapability.kt`.
  - `ParallelCapability.detect(sdk: Int, lowRam: Boolean, userMax: Int): ParallelLimit` (delete the fourth parameter and `SECOND_DISPLAY_FAILED`, string `parallel_second_display_failed`).
  - `TaskService.limit(): ParallelLimit = ParallelLimit(TaskCapacity.max(lowRam), null)`; new `TaskService.seatLimit(): ParallelLimit` = `detect(...)` and write `taskState._parallelLimit`; `center` passes `seatCount = { seatLimit().max }`.
  - `TaskCenterState` Delete `secondDisplayFailed` and `markSecondDisplayFailed()`; `_parallelLimit` is retained and the meaning is changed to the number of seats (KDoc is changed).
  - `TaskRelockOps.runsRemain()` is changed to `center.phoneUsers(ignore).isNotEmpty()`.

- [ ] **Step 1: Write/modify failed tests**
  - `TaskRegistryTest`: `overLimitQueues` and other existing quotas are reserved for testing (still use `limit`, which means the total number); new
    - `phoneUsersIgnoreChatOnlyRuns`: a, b are both Started; `seats.take(a.key)`; `phoneUsers()` == `[a]`; `phoneUsers(ignore = a)` is empty.
    - `endingRunReleasesItsSeat`: seatCount=1, a takes a seat, b waits for a seat (`launch`); `onEnded(a)` and b get a seat.
  - `ParallelCapabilityTest`: Delete the "Second screen failed" use case, and change the remaining three parameters; add `TaskCapacity.max(false) == 4`, `max(true) == 2`.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests '*TaskRegistryTest' --tests '*ParallelCapabilityTest'`, expected compilation failure.
- [ ] **Step 3:** Press Interfaces to change the code. The `TaskRun` structure still receives `parallel` parameters to Task 3 and then deletes them - in this task `TaskService.center` passes `true`.
- [ ] **Step 4:** The same command PASS; `./gradlew :app:compileDebugKotlin` passes.
- [ ] **Step 5:** 提交：`feat(task): 任务总数改成宽的常量上限，手机座位记在登记处；回锁只等用手机的任务 (#839)`

### Task 3: When you answer the phone for the first time, pick up a seat and write down who you are waiting for when waiting for a seat.

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/agent/TaskState.kt` (`GateReason` plus `ref`)
- Modify: `app/src/main/java/com/wangzan101/mika/task/RunPhoneStage.kt` (take the seat at the beginning of `connectPhone`; fail to build the second screen branch)
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskRun.kt` (delete `parallel` construction parameters and KDoc)
- Modify: `app/src/main/java/com/wangzan101/mika/task/RunAgentStage.kt:246`, `TaskQueueOps.kt:30` (`parallel` branches run in parallel: always refreshed, always used `nextResultId()`; `ID_RESULT` will be deleted if there are no more references)
- Create: `app/src/main/java/com/wangzan101/mika/task/SeatWaitCopy.kt`
- Modify: `app/src/main/res/values*/strings_task.xml` (add `task_waiting_seat`, `task_waiting_seat_other`; delete `parallel_second_display_failed`)
- Test: `app/src/test/java/com/wangzan101/mika/task/SeatWaitCopyTest.kt`

**Interfaces:**
- Consumes: `TaskCenter.seats`（Task 2）
- Produces:
  - `GateReason(code, why, resumable, needsYou, val ref: String? = null)`: `ref` is "click to jump to which dialogue", currently only for waiting for seats.
  - `internal fun seatWaitCopy(title: String?): String` (`title.isNullOrBlank()` → `task_waiting_seat_other`, otherwise `task_waiting_seat`).
  - `connectPhone` First line (after SDK check, before `sharedShell.acquire()`):
    `service.center.seats.take(key) { holders -> publish(TaskState.Held(GateReason.queued(seatWaitCopy(title(holderConv))).copy(ref = holderConv))) }`，
    `holderConv` = `holders.first()` corresponds to `conversationId` (`service.center.byKey`) of the corresponding task, `title` uses `ConversationStore.shared(service).title(id)`. After getting it, publish the previous status (follow the writing method of `WAITING_DISPLAY`, and write down `runState._state.value` before taking your seat).
  - The branch that fails to build the screen is changed to: `if (!service.otherRunHasDisplay(this)) throw e`, no longer `markSecondDisplayFailed()`, and the rest (`WAITING_DISPLAY` waits and rebuilds) remains unchanged.
  - `AndroidScreen(checkOtherTasks = true)`。

- [ ] **Step 1: Write failed test** `SeatWaitCopyTest`: `seatWaitCopyNamesHolder` ("buy groceries" → contains "buy groceries"), `seatWaitCopyFallsBackWithoutTitle` (null and " " → equal to other copywriting). Get the string in the same way as other `tr()` single tests in the warehouse.
- [ ] **Step 2:** Running `--tests '*SeatWaitCopyTest'`, expected failure.
- [ ] **Step 3:** Press Interfaces to achieve; `./gradlew :core:test :app:compileDebugKotlin`.
- [ ] **Step 4:** `./gradlew :app:testDebugUnitTest --tests '*SeatWaitCopyTest' --tests '*TaskRegistryTest'` PASS。
- [ ] **Step 5:** 提交：`feat(task): 第一次接手机前取座位，没座位时停在「等「对话」用完手机」，第二块屏建失败不再永久退回一次一个 (#839)`

### Task 4: Click on the prompt to wait for a seat to jump to the dialogue about occupying a seat.

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/task/TaskNotifications.kt` (click intent for task notification)
- Modify: The place where the task status line is displayed on the chat page (the component that renders the `Held` status line under `chat/ui/`, find it in `grep -rn "GateReason\|\.why" app/src/main/java/com/wangzan101/mika/chat/ui`
- Modify: Click on the floating capsule (`grep -rn "openApp(" app/src/main/java/com/wangzan101/mika` to find where the dialogue opens)

**Interfaces:**
- Consumes: `GateReason.ref`（Task 3）
- Produces: `internal fun TaskState.jumpTarget(own: String): String` = `(this as? TaskState.Held)?.reason?.ref ?: own` (next to `SeatWaitCopy.kt`), used in three clicks to determine which conversation to open.

- [ ] **Step 1:** Add `jumpTargetPrefersRef` to `SeatWaitCopyTest` (Held with ref → ref; Running → own).
- [ ] **Step 2:** Run the test and expect failure.
- [ ] **Step 3:** Implement `jumpTarget` and receive three clicks; the line on the chat page can be clicked when `ref != null`, clicked `switchTo(ref)`.
- [ ] **Step 4:** Test PASS, `./gradlew :app:compileDebugKotlin` passed.
- [ ] **Step 5:** 提交：`feat(task): 点「等「对话」用完手机」跳到占着手机的那个对话 (#839)`

### Task 5: Only parallel paths are left on the chat page

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/chat/ui/ChatSession.kt:112-127` (delete `parallelOn`, `parallel()`, `refreshParallel()`, `parallelFlag`; replace `ownTask()` with `shownTask.value?.first == _ui.value.conversationId`)
- `ChatViewModel.kt:102-103`: `ChatViewModel.kt:102-103` (delete the `parallelFlag` parameter), `:355` (delete the collect regardless of the dialog state), `:356` (remove the `session.parallel()` condition), `:427` (delete `canSwitch()` and the caller's grayed out logic, the caller is simplified by "Always cuttable")
- Modify: `ChatConversationOps.kt` (`switchTo` deletes the serial rollback; `openConversation` deletes the serial code directly after `return switchTo(id)`, retaining the beginning `deskParent` and `clearUnnumberedMainChoice`; `newConversation` only leaves parallel branches; `:323` constant `store.newConversation()`)
- Modify: `ChatSendOps.kt:307-…` (delete the entire paragraph "Wait until the previous task is completed" and `pendingStart` if it is useless), `:428` (`act` only leaves the scoped path, deletes the `serial` parameters and changes all call points)
- Modify: `ChatLiveFollow.kt:240` (constant `unpark(id)`)
- Modify: `MaxApp.kt:581` (delete `parallelFlag = …`)
- Modify: `res/values*/` delete `chat_wait_previous_task` (if there are no other references)
- Modify: PR #928 The added `DrawerBusyHint.kt` is not on main and is not involved; change the `enabled` of `canSwitch()` in the side column/top column to constant true or delete the parameter (`grep -rn "canSwitch" app/src/main`)
- Test: `ChatViewModelTest.kt`、`DeskChatOpsTest.kt`

**Interfaces:**
- Consumes: None (pure interface)
- Produces: `ChatViewModel` construct is missing `parallelFlag`; `act(scoped: (String) -> Unit)`.

- [ ] **Step 1:** Modify the test: delete the use case that only tests serial behavior (`parallelFlag = { false }` in the structure, asserting "cannot switch/create when busy"); the original `parallelFlag = { true }` use case removes this parameter and retains it. Add `switchingWhileAnotherConversationRunsKeepsItsTask` (if there is already an equivalent parallel use case, it will not be added).
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests '*ChatViewModelTest' --tests '*DeskChatOpsTest'`, expected compilation failure.
- [ ] **Step 3:** Press Files to delete the serial branch.
- [ ] **Step 4:** Same command PASS; `./gradlew :app:testDebugUnitTest` full PASS.
- [ ] **Step 5:** 提交：`feat(chat): 任务进行中侧栏、新建按钮灰着点不动 → 聊天页只留按对话跟进任务的路径，切换、查看、新建随时可用 (#839)`

### Task 6: Settings and switches

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/agent/SpeedFlags.kt:10,19,51` (delete `parallelTasks`; keys in old storage are ignored when parsing)
- Modify: `app/src/main/java/com/wangzan101/mika/settings/ui/DeveloperOptionsScreen.kt:38` (delete opening line); delete string `dev_parallel`, `dev_parallel_sub`
- Modify: `app/src/main/java/com/wangzan101/mika/settings/ui/SettingsScreen.kt:193,257-262` (`parallel` is always `ParallelSetting(parallelMax, detect(sdk, lowRam, parallelMax))`, delete `runtimeLimit` related second screen judgment)
- Modify: Change `parallel: ParallelSetting?` of `DuringWorkScreen.kt` to non-null (if there is only one caller)
- Modify: `res/values*/strings_settings.xml`'s `settings_parallel` and `settings_parallel_sub` are changed to the copy in Global Constraints; `strings_task.xml`'s `parallel_needs_14` and `parallel_low_ram` are changed to say "operating mobile phones simultaneously" (Chinese: "operating mobile phones simultaneously requires Android 14 or a newer system" "This phone has a small memory and can only operate one at a time App")
- Modify: `FeatureFlags.kt:60` KDoc Change to seat meaning
- Test: Parsing test of `SpeedFlags` in `DeveloperSwitchesTest.kt` and core (if any)

- [ ] **Step 1:** Change test: `DeveloperSwitchesTest` remove `parallel-tasks`; core add `legacyParallelTasksKeyIsIgnored` (the old JSON containing `"parallelTasks":true` can be parsed, and the other fields remain the same).
- [ ] **Step 2:** `./gradlew :core:test :app:testDebugUnitTest --tests '*DeveloperSwitchesTest'`, expected failure.
- [ ] **Step 3:** Press Files to change. `grep -rn "parallelTasks" app core` should have no results.
- [ ] **Step 4:** `./gradlew :core:test :app:testDebugUnitTest :app:lintDebug` Passed.
- [ ] **Step 5:** 提交：`feat(settings): 「同时进行的任务」只在开发者开关里 → 改为所有版本都有的「同时操作手机的任务」，删除 parallelTasks 开关 (#839)`

### Task 7: Real machine return and PR

Test machine: Android 14 (`svc power stayon true` maintained, no screen lock, no input PIN). After installing the debug package, follow the table one by one, and write the result into the PR description.

- [ ] The complete process of a single task: sending messages, model questions and answers, confirmation, takeover, cancellation, result notification, picture-in-picture - the same as before the change.
- [ ] Dialogue A When operating App, switch to the dialogue B Pure chat to send messages → both sides are in progress at the same time; switch back to A to see its progress.
- [ ] During the task, you can enter other dialogues, new dialogues, new projects, or new top bar → in the sidebar.
- [ ] Set the seat to 1 in the settings: A When operating App, let B also open App → B to display "Waiting for the title of "A to finish using the phone"; click this line to jump to A; A will automatically connect after A ends.
- [ ] Stop while waiting for a seat B → B Stop immediately, A will not be affected.
- [ ] Lock screen back (the user needs to be present to cooperate with the unlock authorization, and we do not have to enter PIN): If it cannot be arranged, write "unverified" in PR, and rely on `phoneUsersIgnoreChatOnlyRuns` to cover it by single test.
- [ ] `./gradlew :app:testDebugUnitTest :core:test :app:lintDebug` All green; push `feat/phone-seats`, open PR, text states: Close #928 not merged, release version user behavior changes, not verified on real devices below Android 14.
