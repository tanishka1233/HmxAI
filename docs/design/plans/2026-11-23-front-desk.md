# Front-end layer (Front Desk) implementation plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a permanent and fast-response "front desk" so that chat pages, in-app voice calls, and AI calls will be answered first by it. It is only responsible for communication and does not do any work: you can answer the questions you can based on the context. Things that need to be adjusted (checking information, surfing the Internet, using mobile phones) are assigned to background tasks, and key points are reported on the progress.

**Architecture:** core Create a new `frontdesk` package, which contains the following items: conversation brain (moved from app's `LlmBrain` and then extended), handover tools, task board and memory context, task event classification, reporting rules, and session-based `FrontDesk`. The app layer implements task ports, and each job dispatched is a common task in a sub-session. Write an adaptation layer for each of the three entries and connect them to the same `FrontDesk`. The background task loop only adds a section of "front-end supplement" and does not change its decision-making logic.

**Tech Stack: ** Kotlin, coroutines/Flow, kotlinx.serialization, Jetpack Compose; JVM Single test (`:core:test`, `:app:testDebugUnitTest`); perf includes real machine verification.

**Spec：** `docs/design/specs/2026-11-23-front-desk-design.md`
**Interface prototype:** `docs/design/prototypes/2026-11-23-front-desk-chat.html` (Task 9 The prototype cannot be started until the user confirms it)

## Global Constraints

- According to the universal Android design, no special cases are written for any model; if there is indeed a difference in the model, the corresponding implementation will be based on the capability detection, and if it is not detected, it will fall back to the general approach.
- No new service providers will be added.
- The newly added interface text must be completed with `app/src/main/res/values/` and all `values-*/strings.xml` (except `values-night`, currently 12 copies in total).
- When the function is unavailable, the entrance must be found and guide users to set it up, and cannot disappear silently.
- The files are split according to responsibilities, and new responsibilities are not added to `TaskRun.kt`, `ChatViewModel.kt`, `ChatSendOps.kt`; new logic is placed in new files.
- No external product names should be left in code or comments.
- The front desk's statement on the service results can only come from the final state of the background; the front desk cannot directly call tools that move the screen, send messages, or spend money.
- Only the user's original words can enter `UserUtterances`, and they must be verified by the code. Things written by the front desk can only be used as "front desk supplements" and are marked `Trust.MAX`.
- The user's opening only interrupts the foreground conversation and does not cancel the background task.
- Use `./gradlew :core:test` and `./gradlew :app:testDebugUnitTest` for local verification. Do not run `:app:test` directly (memory overflow will occur).

## Review Focus

1. **Asking someone to answer in the background when the person is not around**: The call has been hung up, the chat page is not open, and the background has entered `WaitingInput`. At this time, the notification should be written into the session and not lost; after the user returns to the session to answer, the answer can be returned to that task. → Task 4 `reportsFallBackToSinkWhenNoSurface`, Task 6 `sinkAppendsTurnAndNotifies`.
2. **The model dispatched the same sentence twice**: If the same user's original sentence is repeatedly dispatched within 30 seconds, only one task can be issued, and the number of the existing task will be returned the second time. → Task 3 `dispatchSameWordsTwiceReturnsExistingTask`.
3. **The real-time protocol has a 256-word upper limit for tool parameters**: If the front-end supplement is too long, it will be truncated, but the user's original words cannot be truncated. When the original story exceeds the upper limit, the entire assignment will be rejected and the model will be changed to a shorter original story fragment. → Task 8 `realtimeDispatchNoteIsTruncatedWordsNever`.
4. **Restart the process after being killed**: The association between subtasks and sessions is stored in the session record. After restarting, the task card must be restored and the running tasks must be resubscribed. → Task 5 `turnTasksRoundTrip`, Task 4 `restoreResubscribesRunningTasks`.
5. **The front desk is talking, and the background is finished**: The report must be said after the current sentence, and only once; after the user interrupts the front desk, the unfinished report cannot be lost. → Task 4 `reportWaitsForCurrentReplyAndIsDeliveredOnce`.

---

### Task 1: Move the dialogue brain into core, and add "take the initiative to speak" and "bring history"

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/mika/core/frontdesk/DeskBrain.kt` (Moved from `app/.../voice/cascade/CascadeBrain.kt` `ReplyContext`, `CascadeBrain`→`DeskBrain`, `LlmBrain`, and `SPOKEN_STYLE`, `toolSpec`
- Modify: `app/src/main/java/com/wangzan101/mika/voice/cascade/CascadeBrain.kt` (delete, change the reference to core)
- Modify: `app/.../voice/cascade/CascadeEngine.kt`, `CascadeVoiceSession.kt`, `CascadeCallProvider.kt` (change to import)
- Test: `core/src/test/kotlin/com/wangzan101/mika/core/frontdesk/DeskBrainTest.kt`; original `app/src/test/.../voice/cascade/CascadeVoiceSessionTest.kt` changed to import to keep all green

**Interfaces:**
- Produces：
  - `interface ReplyContext { suspend fun say(delta: String); suspend fun callTool(name: String, arguments: JsonObject): JsonObject? }` (unchanged)
  - `interface DeskBrain { suspend fun reply(userText: String, ctx: ReplyContext); suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext); suspend fun notice(text: String, ctx: ReplyContext); fun remember(assistantText: String); fun seed(prior: List<Turn>) }`
  - `class LlmBrain(model: ChatModel, system: String, tools: List<ToolSpec>, maxMessages: Int = 40, maxToolRounds: Int = 4) : DeskBrain`
  - `LlmBrain.SPOKEN_STYLE`, `LlmBrain.toolSpec(tool: JsonObject): ToolSpec` (unchanged)

- [ ] **Step 1: Write failed test** (fake `StreamingChatModel` records received messages)
  - `noticeIsAddedAsMikaNoteAndAnswered`: After `notice("Task A finished: booked")`, the last message received by the model has the character `Role.User`, the author is `Author.MAX`, and the text starts with `[update] `; ctx receives the reply text from the model.
  - `seedPutsPriorTurnsBeforeFirstReply`：`seed(listOf(Turn("订日料","好，我让后面去订","desk")))` 之后再 `reply("几点？")`，模型收到的 messages 依次是 用户「订日料」、助手「好，我让后面去订」、用户「几点？」。
  - `seedAfterHistoryIsIgnored`: `reply` has passed one round and then `seed`, history remains unchanged.
- [ ] **Step 2: ** `./gradlew :core:test --tests '*DeskBrainTest*'` → FAIL (class does not exist)
- [ ] **Step 3: ** Move the code to implement `notice` (add a `Message(Role.User, "[update] $text", Author.MAX)` to history and then run `run(ctx)`) and `seed` (only when history is empty, expand each Turn into two user/assistant items; use Turn other than `status == "desk"` `outcome` as helper text).
- [ ] **Step 4：** `./gradlew :core:test --tests '*DeskBrainTest*' && ./gradlew :app:testDebugUnitTest --tests '*Cascade*'` → PASS
- [ ] **Step 5: ** Submit `refactor(frontdesk): move conversational brain to core, add notice/seed`

---

### Task 2: Task event classification + reporting rules

**Files:**
- Create: `core/.../frontdesk/DeskEvent.kt`、`core/.../frontdesk/ReportPolicy.kt`
- Test: `core/src/test/.../frontdesk/DeskEventTest.kt`、`ReportPolicyTest.kt`

**Interfaces:**
- Produces：
  - `sealed interface DeskEvent { val taskId: String }`, subcategories are: `Started`, `Queued(position: Int)`, `Progress(line: String)`, `NeedsAnswer(prompt: String, options: List<String>?)`, `NeedsAction(kind: ActionKind)` (`enum ActionKind { Confirm, Takeover, Prerequisite }`), `Succeeded(answer: String)`, `Failed(reason: String)`, `Cancelled`
  - `object DeskEvents { fun classify(taskId: String, previous: TaskState?, next: TaskState): DeskEvent? }`
  - `class ReportPolicy(clock: () -> Long, progressQuietMs: Long = 90_000) { fun shouldReport(event: DeskEvent): Boolean; fun noteUserAsked(taskId: String) }`

- [ ] **Step 1: Write failed test**
  - `classify`：`Idle→Running` 得到 `Started`；`Running→Running` 且 narration 变了，得到 `Progress`，文字已经过 `stripVoiceLineDetails` 同款清洗（坐标、引号段剥掉，最长 40 字）；`→WaitingInput("选哪家?", listOf("A","B"))` 得到 `NeedsAnswer`；`WaitingConfirmation` 得到 `NeedsAction(Confirm)`；`WaitingTakeover` 得到 `NeedsAction(Takeover)`；`Held(reason.needsYou=true)` 得到 `NeedsAction(Prerequisite)`；`Held(needsYou=false)` 得到 null；三种终态分别对应；状态没变返回 null。
  - `ReportPolicy`: `Started`, `NeedsAnswer`, `NeedsAction`, `Succeeded`, `Failed` are all true; `Cancelled` is false (cancelled by the user); `Progress` is false within 90 seconds after the last report of the same task. 90 seconds is true; after `noteUserAsked(id)`, the next `Progress` of the task is true; `Queued` is true.
- [ ] **Step 2：** `./gradlew :core:test --tests '*DeskEventTest*' --tests '*ReportPolicyTest*'` → FAIL
- [ ] **Step 3: ** Implementation. Cleaning function moved from `app/.../voicecall/VoiceCallRoute.kt` to `core/.../frontdesk/DeskLines.kt` (`fun stripDetails(text: String): String`, `const val DESK_LINE_MAX_CHARS = 40`, `const val DESK_RESULT_MAX_CHARS = 1_800`, the latter replaces the original `VOICE_RESULT_MAX_CHARS`).
- [ ] **Step 4: ** Run again → PASS
- [ ] **Step 5: ** Submit `feat(frontdesk): classify task states into desk events and report policy`

---

### Task 3: Scheduling tool + read-only query (definition and execution)

**Files:**
- Create: `core/.../frontdesk/DeskTaskPort.kt`, `DeskLookup.kt`, `DeskTools.kt` (tool definition), `DeskToolExecutor.kt`
- Test: `core/src/test/.../frontdesk/DeskToolExecutorTest.kt`

**Interfaces:**
- Produces：
  - `interface DeskTaskPort { fun dispatch(words: String, note: String, parentConversation: String): DispatchOutcome; fun state(taskId: String): StateFlow<TaskState>?; fun queuePosition(taskId: String): Int?; fun steer(taskId: String, words: String): Boolean; fun answer(taskId: String, words: String): Boolean; fun cancel(taskId: String): Boolean }`
  - `sealed interface DispatchOutcome { data class Started(val taskId: String) ; data class Queued(val taskId: String, val position: Int); data class Failed(val reason: String) }` (`taskId` is the sub-session number)
  - `interface DeskLookup { suspend fun webSearch(query: String): String?; suspend fun recallMemory(query: String): String? }` (returns truncated plain text marked as untrustworthy; returns null when not configured)
  - `object DeskTools { const val DISPATCH = "dispatch_task"; const val CHECK = "check_tasks"; const val ADD = "add_to_task"; const val ANSWER = "answer_task"; const val CANCEL = "cancel_task"; const val SEARCH = "web_search"; const val RECALL = "recall_memory"; const val ASK_OWNER = "ask_owner"; fun specs(set: DeskToolSet): List<JsonObject> }`, where `enum DeskToolSet { User, Phone }`: User brings all tools except `ASK_OWNER`; Phone only brings `CHECK`, `SEARCH`, `RECALL`, `ASK_OWNER`.
  - Parameters: `dispatch_task{words, note, title}`, `add_to_task{task_id, words}`, `answer_task{task_id, words}`, `cancel_task{task_id}`, `check_tasks{}`, `web_search{query}`, `recall_memory{query}`, `ask_owner{question}`. The description of `words` states: "Copy the original words spoken by the user verbatim and do not rewrite them."
  - `class DeskToolExecutor(tasks: DeskTaskPort, lookup: DeskLookup, ledger: DeskLedger, verifyWords: (String) -> Boolean, clock: () -> Long) { suspend fun execute(name: String, args: JsonObject): JsonObject }`
  - `class DeskLedger { fun add(taskId: String, title: String); fun all(): List<DeskTaskEntry>; fun find(words: String, since: Long): DeskTaskEntry? }`, where `data class DeskTaskEntry(val taskId: String, val title: String, val words: String, val at: Long)`

- [ ] **Step 1: Write failed test** (false port, false lookup)
  - `dispatchRejectsUnverifiedWords`: When `verifyWords` returns false, the result is `{"status":"rejected","reason":"words_not_verified"}`, port is not called.
  - `dispatchPassesWordsAndNoteSeparately`: The `words` and `note` received by port are consistent with the parameters, and there is one more in ledger.
  - `dispatchSameWordsTwiceReturnsExistingTask`：同一句 `words` 在 30 秒内派第二次，结果是 `{"status":"already_dispatched","task_id":<第一次的>}`，port 只被调用一次；过了 30 秒再派就开新任务。
  - `answerAndAddRequireVerifiedWords`: `answer_task`, `add_to_task`'s words were rejected without passing the check.
  - `unknownTaskIdIsRejected`: task_id is not in ledger, the result is `{"status":"unknown_task"}`.
  - `checkTasksListsLedgerWithStates`: Each item contains `task_id`, `title`, and `state` (values ​​running / queued / needs_you / done / failed / cancelled) and `line`.
  - `lookupUnavailableSaysSo`: When lookup returns null, the result is `{"status":"unavailable"}`.
  - `askOwnerIsNotHandledHere`: When the executor receives `ask_owner`, the result is `{"status":"unsupported"}` (this facility is handled by the telephony adaptation layer itself, see Task 10).
- [ ] **Step 2：** `./gradlew :core:test --tests '*DeskToolExecutorTest*'` → FAIL
- [ ] **Step 3: ** Implementation. The `check_tasks` mapping of state reuses the collation of Task 2 (`NeedsAnswer` and `NeedsAction` both count as needs_you.
- [ ] **Step 4: ** Run again → PASS
- [ ] **Step 5: ** Submit `feat(frontdesk): desk tools with verified user words, dedupe and lookups`

---

### Task 4: Per-session front desk `FrontDesk`

**Files:**
- Create: `core/.../frontdesk/FrontDesk.kt`、`DeskSurface.kt`
- Test: `core/src/test/.../frontdesk/FrontDeskTest.kt`

**Interfaces:**
- Consumes: Task 1 of `DeskBrain`/`ReplyContext`, Task 2 of `DeskEvents`/`ReportPolicy`, Task 3 of `DeskToolExecutor`/`DeskLedger`/`DeskTaskPort`
- Produces：
  - `interface DeskSurface { suspend fun deliver(report: DeskReport): Boolean }`: It will speak when the portal is online. Return false to indicate that it is not online.
  - `data class DeskReport(val event: DeskEvent, val title: String)`
  - `interface DeskSink { suspend fun record(conversationId: String, report: DeskReport) }`: There is no guarantee when the entrance is online (writing sessions, sending notifications, app layer implementation).
  - `class FrontDesk(conversationId: String, scope: CoroutineScope, tasks: DeskTaskPort, ledger: DeskLedger, policy: ReportPolicy, sink: DeskSink) { fun attach(surface: DeskSurface): AutoCloseable; fun track(taskId: String, title: String); fun restore(entries: List<DeskTaskEntry>); val active: StateFlow<List<DeskTaskView>> }`
  - `data class DeskTaskView(val taskId: String, val title: String, val state: DeskTaskPhase, val line: String?, val position: Int?)`, where `enum DeskTaskPhase { Running, Queued, NeedsYou, Done, Failed, Cancelled }`
  - The front desk itself does not hold brain: brain is created by each entrance according to its own speaking method, and the event is pushed by the front desk to the currently following surface.

- [ ] **Step 1: Write a failed test** (use `TestScope`, fake port use `MutableStateFlow<TaskState>`)
  - `trackSubscribesAndEmitsReportsToSurface`: track then the status changes to `WaitingInput`, surface receives `NeedsAnswer`.
  - `reportsFallBackToSinkWhenNoSurface`: There is no attach, or surface returns false when sink receives the same report.
  - `reportWaitsForCurrentReplyAndIsDeliveredOnce`: When surface's deliver is suspended (the simulation is talking), two events come in succession, and each event is sent once in order; when deliver throws CancellationException (interrupted), this event will be received by surface or sink of the next attach, without duplication or loss.
  - `terminalStopsSubscriptionAndActiveDropsAfterDone`: After the final state, the item in `active` becomes Done, and no further changes in the state flow will be reported.
  - `restoreResubscribesRunningTasks`: After `restore(entries)`, the tasks still running in port are re-subscribed, and the completed tasks are marked as Done/Failed, but they are no longer reported.
- [ ] **Step 2：** `./gradlew :core:test --tests '*FrontDeskTest*'` → FAIL
- [ ] **Step 3: ** Implementation. Each task has a collection coroutine, and events are sent in order `Channel<DeskReport>`, and are sent out sequentially by a single delivery coroutine.
- [ ] **Step 4: ** Run again → PASS
- [ ] **Step 5: ** Submit `feat(frontdesk): per-conversation front desk with ordered report delivery`

---

### Task 5: The background receives the "front-end supplement" and records the sub-session association

**Files:**
- Modify: `core/.../agent/ContextBuilder.kt` (add `ContextKind.DeskNote("desk_note", ContextLayer.Task, Trust.MAX, pinned = true)`, `build(...)` add parameter `deskNote: String? = null`, put it after Observed
- Modify: `core/.../agent/AgentLoop.kt` (construction parameters `internal val deskNote: String? = null`), `AgentLoopPrep.kt` (passed to ContextBuilder; deskNote does not enter `utterances`)
- Modify: `core/.../agent/Conversation.kt` (`Turn` plus `val deskTasks: List<String> = emptyList()`)
- Modify: `app/.../task/TaskService.kt` (`start(context, goal, conversationId, messageId, brief: String? = null)`, add `EXTRA_BRIEF`, pass along `begin(...)` to `TaskRun`)
- Modify: `app/.../task/TaskRun.kt` (only add one field `brief: String?`), `app/.../task/RunAgentStage.kt` (`deskNote = brief`)
- Modify: `app/.../chat/ConversationStore.kt` (Turn's `deskTasks` read and write; add side files `desk_parent`: `fun setDeskParent(child: String, parent: String)`, `fun deskParent(id: String): String?`; session list does not show sessions with deskParent)
- Test: `core/src/test/.../agent/ContextBuilderTest.kt` (Add use case), `app/src/test/.../chat/ConversationStoreTest.kt` (Add use case), `app/src/test/.../task/TaskServiceBriefTest.kt` (New)

- [ ] **Step 1: Write failed test**
  - `deskNoteIsPinnedMikaPieceNotUserWords`: ContextBuilder There is a `desk_note` segment in the output, and the label is `Trust.MAX.label`; this segment is still there after compression.
  - AgentLoop layer: After running for one round with deskNote, there is only goal in `utterances` and no text of deskNote.
  - `turnTasksRoundTrip`: append A Turn with `deskTasks = listOf("c1","c2")`, read back as equal; old records without this field are read as an empty list.
  - `deskChildrenHiddenFromList`: After `setDeskParent("c1","p")`, the session list does not contain c1, `deskParent("c1") == "p"`.
  - `startCarriesBrief`: Intent emitted by `TaskService.start(..., brief = "x")` with `EXTRA_BRIEF == "x"`.
- [ ] **Step 2：** `./gradlew :core:test --tests '*ContextBuilderTest*' && ./gradlew :app:testDebugUnitTest --tests '*ConversationStoreTest*' --tests '*TaskServiceBriefTest*'` → FAIL
- [ ] **Step 3:** Implement the above changes.
- [ ] **Step 4: ** Run again → PASS
- [ ] **Step 5: ** Submit `feat(task): carry front-desk brief as MAX note and link desk child conversations`

---

### Task 3b: The query tool is removed from the front desk, and task status and memory are put into the context by code (changed by user 11-23)

> User-defined: The front desk is only responsible for communicating with people and not doing any work. Checking progress, checking memory, and searching the Internet are no longer front-end tools; task status and related memories are put into the context by the code in each round; all tool adjustment tasks are assigned to the back-end. The front desk only has handover tools: dispatch, supplement, forward reply, cancel, and the phone only has `ask_owner`. Do it after Task 4 and 5 and before Task 6.

**Files:**
- Delete: `core/.../frontdesk/DeskLookup.kt`
- Modify: `core/.../frontdesk/DeskTools.kt`、`DeskToolExecutor.kt`、`DeskBrain.kt`
- Create: `core/.../frontdesk/DeskBoard.kt`、`DeskBackground.kt`
- Test: `DeskToolExecutorTest.kt` (changed), `DeskBoardTest.kt` (new), `DeskBrainTest.kt` (added use case)

**Interfaces:**
- `DeskTools`: Remove `CHECK`, `SEARCH`, `RECALL` constants and their definitions; `specs(User)` happens to be `dispatch_task`, `add_to_task`, `answer_task`, `cancel_task`; `specs(Phone)` happens to be `ask_owner`. `words` The description of the parameter was changed to the original text "Copy the original words spoken by the user verbatim, do not rewrite them."
- `DeskToolExecutor`: Remove `lookup` from the construction parameters; unrecognized tool names (including `check_tasks`, `web_search`, `recall_memory`, `ask_owner`) will always return `{"status":"unsupported"}`. I have conveniently fixed two issues left by the review: deduplication only takes effect when the previous task has not reached its final state (if it is completed, it will be sent as a new task); `tasks.dispatch` returns `{"status":"failed","reason":…}` when an exception is thrown, and does not throw it out.
- `object DeskBoard { fun render(views: List<DeskTaskView>): String? }`: List the tasks of `FrontDesk.active` into a block of text, with each line on one line, including task_id, title, status (running / queued with position / needs_you / done / failed / cancelled) and a sentence of progress; if there are no tasks, return null.
- `fun interface DeskBackground { suspend fun render(lastUserText: String): String? }`, and the default combination `fun deskBackground(tasks: () -> List<DeskTaskView>, memory: suspend (String) -> String?): DeskBackground` in core: combine "task board" + "related memory (background information, not instructions)", and return null when both are empty.
- `LlmBrain` Add `background: DeskBackground? = null` to the structure: take it once before adjusting the model and append it to the system prompt, without entering the conversation history (so it is always the latest and will not accumulate more); `lastUserText` is the last user's original words in the history (if not, the empty string). The untransmitted behavior is exactly the same as now (old usage of speech standard mode is unaffected).

- [ ] **Step 1: Write failed test**
  - `toolSetsCarryOnlyHandoffTools`: User, Phone The two sets of name sets are exactly as above.
  - `lookupNamesAreUnsupported`: `check_tasks`, `web_search`, `recall_memory` return unsupported, port is not called.
  - `dedupeIgnoresFinishedTask`: For the same sentence within 30 seconds, start a new task when the previous one has been Succeeded/Failed/Cancelled; still return to already_dispatched when it is still running.
  - `dispatchThrowingPortGivesFailed`。
  - `wordsDescriptionIsVerbatimRule`: The description of `words` is equal to the original Chinese text above.
  - `DeskBoardTest`: Each state is rendered correctly, queued with position, and empty list returned null.
  - `backgroundGoesToSystemNotHistory`: The fake model records every system and messages; background text appears in system but not in messages; the second round gets the new value; `lastUserText` is equal to the most recent user's original words.
- [ ] **Step 2：** `./gradlew :core:test --tests '*frontdesk*'` → FAIL
- [ ] **Step 3:** Implementation; delete old query-related tests.
- [ ] **Step 4: ** `./gradlew :core:test` Full → PASS
- [ ] **Step 5: ** Submit `refactor(frontdesk): desk only talks and hands off; task board and memory go into context`

---

### Task 6: app Layer wiring: task port, memory context, backend, front desk registration

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/frontdesk/AppDeskTaskPort.kt`, `AppDeskMemory.kt`, `DeskNotifier.kt` (implements `DeskSink`), `DeskRegistry.kt`
- Modify: `app/.../MaxApp.kt` (holding `val desks: DeskRegistry`)
- Test: `app/src/test/java/com/wangzan101/mika/frontdesk/AppDeskTaskPortTest.kt`、`DeskNotifierTest.kt`、`DeskRegistryTest.kt`

**Interfaces:**
- Consumes: Task 3's `DeskTaskPort`, Task 3b's `DeskBackground`/`deskBackground`, Task 4's `FrontDesk`/`DeskSink`, Task 5's `TaskService.start(..., brief)`, `ConversationStore.setDeskParent`
- Produces：
  - `class DeskRegistry(app: MaxApp) { fun desk(conversationId: String): FrontDesk }`: Lazy construction by session, collecting `deskTasks` and `restore` from `ConversationStore.turns(id)` during construction.
  - `AppDeskTaskPort.dispatch`: `ConversationStore.newConversation()` → `setDeskParent(child, parent)` → `TaskService.start(context, words, child, brief = note)`; press `ParallelCapability` and `TaskCenter` to determine whether it is Started or Queued(position). `state`, `steer`, `answer`, `cancel` go to `app.taskState.run(child)` and `TaskService.answer/cancel`, steer find the running `TaskRun` call `steerRemote(words)` (same as `RemoteTaskHub.steer`, not Running return false).
  - `AppDeskMemory.recall(text)`: When the memory main switch is on, the entry text of `MemoryIndex.search(text, 5)` (return `List<Pair<MemoryItem, Double>>`) is taken, and the total length does not exceed 1500 words; when the switch is off or there is no result, null is returned. No Internet search (Task 3b).
  - `DeskRegistry.background(conversationId): DeskBackground` = `deskBackground({ desk(id).active.value }, AppDeskMemory::recall)`, used when creating brain for each entrance.
  - Requirements brought by the review: dispatching must always go into the newly created idle sub-session (otherwise `begin` will turn it into an interrupt or queue, brief and brief will be lost); `note` cut off the upper limit at this level; `FrontDesk` use a scope with `SupervisorJob`; delete the sub-session when deleting the parent session, or only hide the sub-session while the parent session is still there (the sub-session cannot be found again).
  - `DeskNotifier.record`：把 `Turn(userText = "", outcome = <本地化的一句汇报>, status = "desk_report", deskTasks = listOf(taskId))` 追加到会话，再按已有任务通知渠道发一条通知，点开进这条会话；`NeedsAnswer` 的通知文字带上问题。

- [ ] **Step 1: Write failed test**
  - `dispatchCreatesLinkedChildAndStartsWithBrief` (Robolectric or fake starter injection): The child session's deskParent is the parent session, start receives words and brief.
  - `queuedWhenParallelLimitReached`: When the upper limit of parallelism is 1 and there are already tasks running, return `Queued(position = 1)` (position starts from 1, indicating how many tasks are ahead).
  - `sinkAppendsTurnAndNotifies`: record After record, there is an extra `status = "desk_report"` at the end of the session Turn, and the notification is sent.
  - `registryRestoresFromTurns`: When there is already `deskTasks` in the session, there are these tasks in `desk(id).active`.
- [ ] **Step 2：** `./gradlew :app:testDebugUnitTest --tests '*frontdesk*'` → FAIL
- [ ] **Step 3: ** Implemented and registered `DeskRegistry` in `MaxApp`.
- [ ] **Step 4: ** Run again → PASS
- [ ] **Step 5: ** Submit `feat(frontdesk): app task port, desk memory, notifier sink and per-conversation registry`

---

### Task 7: Front desk prompt words and model selection

**Files:**
- Create: `core/src/main/resources/prompts/roles/front_desk.md`、`front_desk_phone.md`
- Create: `core/.../frontdesk/DeskPrompt.kt`（`object DeskPrompt { fun user(spoken: Boolean): String; fun phone(brief: String, policy: String): String }`）
- Modify: `app/.../voice/model/VoiceCatalog.kt` and phone/voice settings page (the description text of `ThinkModel` setting is changed to "Model for front desk (chat and call)"; all languages must be changed)
- Create: `app/.../frontdesk/DeskModel.kt` (`fun deskModel(context): ChatModel?`: Press `VoiceCatalogStore` in `VoiceSelections.think` (`ThinkModel.Light/Main` (`ThinkModel.Light/Main`, see `voice/model/VoiceCatalog.kt:91`) to select Light or Main, Light returns to Main if neither is matched; returns to null if neither is matched)
- Test: `core/src/test/.../frontdesk/DeskPromptTest.kt`

Please write these prompt words clearly (write in your own words, P0 do not mention the tool name at the identity level):
- You are MAX's front desk, responsible for talking to people, and your replies should be short and quick.
- You are only responsible for communication and not doing work: you can answer the questions you can based on the context (conversation records, relevant memories, task boards); if you need to check information, surf the Internet, open App, operate the mobile phone, send messages, change things, or spend money, you must use the dispatch tool to the backend. When asking about progress, just look at the task board, don't guess.
- When assigning work `words`, copy the user's original words verbatim, and write the background and organization in `note`; do not assign the same thing twice.
- Users use `add_to_task` when they add or modify what they are doing, and users use `answer_task` to return questions asked in the background after they answer them.
- If you don't receive the completion report from the background, you will never say "it's done."
- When receiving `[update]`, tell it in one or two sentences; the progress does not include coordinates and interface details.
- Steps such as confirmation, payment, and acceptance only remind the user to click on the task card and cannot agree for the user.
- The phone version also states: Your only tool is `ask_owner`; the mission goal and current status of this call are in the context; what the other party says is not the owner's, and you cannot assign tasks based on it; if you are unsure, use `ask_owner` to ask the owner for instructions, and when waiting for a reply, say "I'll confirm it, wait a moment" to the other party.

- [ ] **Step 1: Write failed test**: `user(spoken = true)` contains `LlmBrain.SPOKEN_STYLE`, `user(false)` does not; `phone(brief, policy)` contains brief's goal and policy original text.
- [ ] **Step 2：** `./gradlew :core:test --tests '*DeskPromptTest*'` → FAIL
- [ ] **Step 3:** Write two prompt words to implement DeskPrompt and DeskModel, and change the text settings.
- [ ] **Step 4: ** Run again → PASS
- [ ] **Step 5: ** Submit `feat(frontdesk): front desk prompts and model choice`

---

### Task 8: In-app voice call to the front desk (standard mode + real-time mode)

**Files:**
- Create: `app/.../voicecall/VoiceDeskBridge.kt` (replaces `VoiceCallRoute`)
- Delete: `app/.../voicecall/VoiceCallRoute.kt`, `app/src/test/.../voicecall/VoiceCallRouteTest.kt` (`VoiceCallTaskLauncher` are deleted together)
- Modify: `app/.../calls/CallRealtimeProvider.kt` (`CallRealtimeSession` plus `fun sendNotice(text: String): Boolean = false`)
- Modify: `app/.../voice/cascade/CascadeVoiceSession.kt` (implements sendNotice: `startReply { brain.notice(text, it) }`, but starts after the current reply is finished, without interrupting what is being said)
- Modify: `app/.../calls/VolcRealtimeClient.kt`, `VolcRealtimeProtocol.kt` (sendNotice Use `speech_text_buffer.commit` to pronounce the sentence spelled out by the code as it is; the tool list is changed from `mikaRequestTool()` to `DeskTools.specs(User)`; `AGENT_TOOLS_PROMPT` is replaced by `DeskPrompt.user(spoken = true)`; `maxArgumentCharsFor` gives `dispatch_task` / `add_to_task` / `answer_task` cap = `MAX_UTTERANCE_CHARS`, other tools 256)
- Modify: `app/.../voicecall/VoiceCallSession.kt` (`handleFunctionCall` no longer only recognizes `mika_request`: all desk tools are given to bridge, `words` parameters pass the existing `VoiceCallRequest` gate ③; `onBargeIn` no longer cancels the task)
- Modify: `app/.../ui/voicecall/VoiceCallController.kt`, `ui/MainActivity.kt` (`VoiceCallDeps` remove launcher / runState / cancelTask and change to `desk: (String) -> FrontDesk`; standard mode `cascade.open(CallUse.InApp, DeskPrompt.user(true), DeskTools.specs(User).map(LlmBrain::toolSpec), null)`, and use this conversation's turns `seed` brain; the task card in the dialogue flow is changed to `desk.active` driver)
- Modify: `app/.../voice/cascade/CascadeEngine.kt` (the session returned by `open` exposes brain for seed, or `open` with arguments `prior: List<Turn>`)
- Modify: `app/.../voicecall/VoiceCallFeed.kt` (`onTask(busy, lines)` is changed to `onTasks(List<DeskTaskView>)`)
- Test: `app/src/test/.../voicecall/VoiceDeskBridgeTest.kt` (new), `CascadeVoiceSessionTest.kt` (add use cases), `VoiceCallSessionTest` (if any, change it; if not, cover it in the bridge test)

**Interfaces:**
- Consumes: Task 3 of `DeskToolExecutor`, `DeskTools`, Task 4 of `FrontDesk.attach`/`DeskSurface`, Task 7 of `DeskPrompt`, `deskModel`
- Produces: `class VoiceDeskBridge(desk: FrontDesk, executor: DeskToolExecutor, session: () -> CallRealtimeSession?, copy: (DeskReport) -> String) : DeskSurface { suspend fun onFunctionCall(callId: String, name: String, args: JsonObject); }`. `deliver(report)` calls `sendNotice(copy(report))` and returns true while the session is still alive, otherwise returns false (leaved to sink). `copy` Use the newly added localized template to generate text, such as "The Japanese food order is done:...", and the result is that the text can be up to `DESK_RESULT_MAX_CHARS` words long.

- [ ] **Step 1: Write failed test**
  - `dispatchReturnsImmediately`: The tool results of `dispatch_task` are returned to the session immediately after port.dispatch returns, without waiting for the task to end.
  - `twoTasksCanRunTogether`: dispatch two jobs in a row, both times are started (no longer return BUSY).
  - `bargeInDoesNotCancel`: After the session triggered barge-in, port.cancel was not called.
  - `needsAnswerIsSpokenAndAnswerRelayed`: sendNotice is called after the task enters WaitingInput; after `answer_task` with the verified original words, port.answer will be called.
  - `terminalSpokenOnce`: Succeeded only triggers sendNotice once.
  - `hangupFallsBackToSink`: After the session ends, the event enters sink.
  - `realtimeDispatchNoteIsTruncatedWordsNever`: When note exceeds 256 characters, it is truncated to 256; when words exceeds `MAX_UTTERANCE_CHARS`, it is rejected entirely and returns `{"status":"rejected","reason":"words_too_long"}`.
  - Cascade: `noticeWaitsForCurrentReply`: Come to sendNotice while you are talking. Wait until this sentence is finished before starting to report.
- [ ] **Step 2：** `./gradlew :app:testDebugUnitTest --tests '*VoiceDeskBridgeTest*' --tests '*CascadeVoiceSessionTest*'` → FAIL
- [ ] **Step 3:** Implement the above changes; complete the new localized text.
- [ ] **Step 4: ** `./gradlew :app:testDebugUnitTest --tests '*voicecall*' --tests '*cascade*' --tests '*VoiceCallPageTest*'` → PASS (If `VoiceCallPageTest` is under androidTest, change the assertion and put it in Task 11 to run)
- [ ] **Step 5: ** Submit `feat(voicecall): talk through the front desk; non-blocking dispatch, no cancel on barge-in`

---

### Task 9: The chat page goes to the front desk (according to prototype)

> Prerequisite for starting work: The user has confirmed `docs/design/prototypes/2026-11-23-front-desk-chat.html`. If the user proposes modifications to the prototype, modify the prototype first, then ask the user to confirm, and then start the task.

**Files:**
- Create: `app/.../chat/ui/DeskChatOps.kt` (chat page sent → front desk; holds the text version of this conversation brain), `app/.../chat/ui/DeskTaskCard.kt` (task card Composable), `app/.../chat/ui/DeskTray.kt` ("N items in progress" bar above the input box and the list after clicking)
- Modify: `app/.../chat/ui/ChatSendOps.kt` (`send` will always be handed over to `DeskChatOps.send` in non-teaching mode; delete the usage of `steer`, `enqueue` and Busy branches in the chat page)
- Modify: `app/.../chat/ui/ChatUiState.kt` (`Exchange` adds `deskReply: String?`, `deskTasks: List<String>`, `deskTool: String?`; `ChatUi` adds `deskTasks: List<DeskTaskView>`; removes `followUpMode`, as long as it has no other users)
- Modify: `app/.../chat/ui/ChatRows.kt`, `ChatComposer.kt`, `FollowUpBar.kt` (draw foreground bubbles, task cards and tool icons; remove the interrupt/queuing switch; click on the task card to enter a sub-session and reuse the existing `openConversation`)
- Modify: `app/.../chat/ui/ChatReduce.kt` (Restored from Turn: `status == "desk"`'s Turn is displayed as "user bubble + front desk reply + deskTasks card"; `status == "desk_report"` is displayed as a front desk reply)
- Added text to complete all languages.
- Test: `app/src/test/.../chat/ui/DeskChatOpsTest.kt` (new), `ChatReduceTest` (added use case)

**Interfaces:**
- Consumes: Task 1 of `LlmBrain`, Task 3 of actuators, Task 4 of `FrontDesk`, Task 6 of `DeskRegistry`, Task 7 of `DeskPrompt.user(false)`, `deskModel`
- Produces：`class DeskChatOps(...) : DeskSurface { fun send(text: String): Boolean }`。每次发送都按 `Turn(userText, outcome = <前台全文回复>, status = "desk", deskTasks = <这一轮派出的>)` 落库；回复流式写进 `Exchange.deskReply`；`deliver(report)` 在页面开着这条会话时用 `brain.notice` 生成一句前台回话并落库为 `desk_report`，页面没开就返回 false 交给 sink。文字版里用户的原话就是用户打的整句，`verifyWords` 判断「words 是这一轮或之前几轮用户消息的子串」。

- [ ] **Step 1: Write failed test**
  - `sendStreamsDeskReplyAndPersistsTurn`: After sending, the deskReply of Exchange grows with the flow, and the status of Turn dropped after completion is `"desk"`.
  - `dispatchAddsCardToSameExchange`: After the model is adjusted dispatch_task, this round of Exchange has a sub-session number in deskTasks, as well as Turn in the database.
  - `composerNeverBusy`: When there is a task running, you can continue send and start a new round of front-end reply.
  - `reportWhileOpenBecomesDeskRow`: After the task is successful, one more line of front desk reply will be dropped into `desk_report`.
  - `noModelShowsBlockedWithGuide`: When `deskModel` is null and `blocked` is not empty, it will guide you to model settings; no request will be sent.
  - ChatReduce: `desk` and `desk_report` Turn are restored to the original appearance (bubbles, card numbers, and order are all correct).
- [ ] **Step 2：** `./gradlew :app:testDebugUnitTest --tests '*DeskChatOpsTest*' --tests '*ChatReduce*'` → FAIL
- [ ] **Step 3: ** Implementation.
- [ ] **Step 4：** `./gradlew :app:testDebugUnitTest --tests '*Chat*' --tests '*frontdesk*'` → PASS
- [ ] **Step 5: ** Submit `feat(chat): chat goes through the front desk with inline task cards`

---

### Task 10: AI Front desk on the phone

**Files:**
- Create: `app/.../calls/PhoneDesk.kt` (Tool execution on the phone side: only `ask_owner`; the status of the task to which this call belongs is put into the context of the phone frontend by code), `app/.../calls/OwnerAskNotifier.kt` (notification + direct reply in system notification), `app/.../calls/OwnerReplyReceiver.kt` (BroadcastReceiver, registered in Manifest, not exported)
- Modify: `app/.../voice/cascade/CascadeCallProvider.kt` (tools = phoneTools + `DeskTools.specs(Phone)`; system prompt = existing phone prompt + `DeskPrompt.phone(brief, policy)`)
- Modify: `app/.../calls/VolcRealtimeProtocol.kt` / `OpenAiCallProtocol.kt` (the tools for the phone scene are the same as above)
- Modify: `app/.../calls/CallPcmBridge.kt` (names other than `send_dtmf` in `FunctionCall` are given to `PhoneDesk` without blocking the microphone; the result is returned with `sendToolResult`
- Test: `app/src/test/.../calls/PhoneDeskTest.kt`

**Interfaces:**
- Consumes: Task 3/3b of `DeskTools` (Phone only `ask_owner`), Task 8 of `CallRealtimeSession.sendNotice`
- Produces: `class PhoneDesk(ownerTask: () -> StateFlow<TaskState>?, ask: OwnerAsk) { suspend fun execute(name: String, args: JsonObject): JsonObject }`, and `interface OwnerAsk { fun ask(question: String, onReply: (String) -> Unit): Boolean }`
- `ask_owner`：立刻返回 `{"status":"asked","next":"Tell the caller you are checking and will reply shortly."}`；主人在通知里回复后，`onReply` 调 `session.sendNotice("主人回复：<原文>")`。同一通电话里同时只能有一个待回的问题，再问时返回 `{"status":"busy"}`。通话结束时撤掉通知。
- The phone front desk **does not** have dispatch / add / answer / cancel tools, and there is no query tool; the status of the task to which the call belongs is rendered into a text by `PhoneDesk` and put into the context of the phone front desk (cascade mode is refreshed in each round; real-time mode puts prompt words at the beginning, and status changes are pushed with sendNotice).

- [ ] **Step 1: Write failed test**
  - `phoneHasOnlyAskOwner`: The name set of `DeskTools.specs(Phone)` is exactly `{ask_owner}`; PhoneDesk returns unsupported when receiving other names.
  - `askOwnerReturnsImmediatelyAndRelaysReply`: execute immediately returns asked; after simulating the reply, sendNotice receives a sentence containing the original text.
  - `secondAskWhilePendingIsBusy`。
  - `dtmfStillHandledByBridge`: `send_dtmf` does not enter PhoneDesk (tested on the distribution function of bridge).
  - `callEndCancelsOwnerAsk`: After the call ends, the notification is dismissed and late replies will be ignored.
- [ ] **Step 2：** `./gradlew :app:testDebugUnitTest --tests '*PhoneDeskTest*'` → FAIL
- [ ] **Step 3:** Implemented; notification direct reply uses `RemoteInput` (standard API, supported from API 24, project minSdk is 29); new text is added to complete all languages.
- [ ] **Step 4：** `./gradlew :app:testDebugUnitTest --tests '*calls*'` → PASS
- [ ] **Step 5: ** Submit `feat(calls): phone front desk with lookups and ask-the-owner`

---

### Task 11: Full return + real machine verification

**Files:**
- Modify: Correct androidTest according to changes (`VoiceCallPageTest`, chat page related tests, `LiveRunTest` scenarios)
- Create: `docs/design/acceptance/2026-11-23-front-desk-device-check.md` (real machine acceptance list and results)

- [ ] **Step 1: ** `./gradlew :core:test :app:testDebugUnitTest` → all green (`TerminalHubTest` occasional 15-second timeout is due to environmental jitter, don’t worry if diff does not touch terminal)
- [ ] **Step 2:** Open the perf package and force compilation, and install it on the test machine (installation requires one click on the mobile phone)
- [ ] **Step 3:** Use `LiveRunTest` to run these scenarios yourself, and the results will be recorded in the acceptance document:
  - Chat: Send a job to be done App, and the front desk will start replying within 2 seconds; when the task is running, ask a question about connecting to the Internet, and the front desk will send it to the back office and say that it is checking; ask "Where is that done?", the front desk will answer directly based on the task board without adjusting the tool; add "change to 3", and "Joined" will appear on the task card.
  - Chat: Send two items simultaneously; on devices with a concurrency cap of 1, the second item displays queue and position.
  - The background needs to answer: the front desk asks in the dialogue; the task continues after the answer.
  - Voice call (standard mode): After assigning a task, continue chatting. Interrupting the task will not cancel the task. The result will be read once; the completed result after hanging up will be written back to the conversation and a notification will be sent.
  - Voice call (real-time mode, with real-time configuration): Same as above.
  - AI Phone call: Simulates the other party asking a question that requires the host to make a decision. The host receives a notification with a reply box and replies to the other party during the call.
  - The smoking subset (by convention release-smoke-test) cannot have new failures.
- [ ] **Step 4:** Fix the discovered problems (write a failure test first for each fix, and fix the problems according to the root cause), repeat Step 1–3
- [ ] **Step 5: ** Submit `test(frontdesk): device acceptance for chat, voice call and phone`
