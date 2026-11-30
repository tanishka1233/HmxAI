# Mobile phone seat: Unlimited chatting, only limited tasks of operating the mobile phone at the same time

Date: 2026-11-28 · Related: #839

## why

In the release version, "one task is running, and all others are locked": other dialogues in the sidebar cannot be clicked, the new button does not respond, and sending messages in other dialogues can only wait for the previous one to be completed. The root cause is that the restriction is on the wrong layer——
What is really limited are the resources to operate the phone (virtual screen, focus, memory), but now the quota is calculated according to "task", and pure chatting, web browsing, and running sandbox tasks also occupy the only quota.

Goal: Chatting, switching conversations, viewing, and creating new ones can be done at any time. Tasks of different conversations can be carried out at the same time; only "operate the mobile phone at the same time App" is limited by the device capacity. If it is not enough, wait at the step where the mobile phone is used, and explain clearly what you are waiting for.

## What it looks like now (confirmed by reading the code)

- The mobile phone is connected only after it is used: the mobile phone is not connected at the beginning of the task, and the built-in assistant and virtual screen are connected only when App is operated for the first time (`task/RunPhoneStage.kt`'s `LazyPhoneScreen` / `LazyAgentDisplay`). The task of not touching the mobile phone does not build the screen from beginning to end.
- The mobile phone layer already has resource-level waiting and mutual exclusion: when the second screen fails to be built, the task enters `Held(queued(WAITING_DISPLAY))` and waits for the other screens to be released before building again; two tasks of the same App cannot be started at the same time (`TaskRegistry.reserve`); clipboard lock and main screen takeover queue (`ResourceScheduler`).
- Two "calculated by task" gates:
  1. Registration quota: `TaskRegistry.tryStart` in `running.size < limit().max`; `TaskService.limit()` is always 1 when the switch `parallelTasks` is turned off. The switch can only be turned on in the developer options of the debug version and performance version.
  2. Chat page serial mode: When `ChatSession.parallel()` is false, `ChatViewModel` will directly apply the task status of the service to the current page regardless of the conversation (`taskState.collect { … live.onState(s) }`), so only switching and new creation can be locked when busy (`canSwitch()`). When parallelism is turned on, the path followed by dialogue is followed (`shownTask` + `ChatLiveFollow.follow/unpark/parkLive`). Switching away, switching back, and creating a new one are all supported.

## Goal/Do Not Do/Counter Goal

target
- Tasks of different conversations can be opened and carried out at the same time at any time; switching, viewing, and creating new chat pages are always available.
- "Operation of mobile phone" is limited by seats, and the number of seats is determined by equipment capacity; when there are no seats, the task stops at the place where the mobile phone is used for the first time, and the interface and notification state "Waiting for another task to use up the mobile phone."
- The release version and debug version behave the same, and the `parallelTasks` experimental switch is removed.

Don't do it
- Run two things at the same time in the same conversation (still one at a time, and the subsequent words will still be queued).
- Task mutual exclusion rules in the same workspace (same project) do not change (`sameWorkspaceActive`).
- Ask the person waiting for the task to lend out the seat (decided: keep it forever, see below).
- Separate small patches such as "read-only browsing when busy" - no longer needed after this design is completed; PR #928 (click the grayed-out entry pop-up prompt) will be closed and not merged.

Anti-target (technically, being able to run is considered a failure)
- Two tasks compete for the same screen or the same focus, confusing each other.
- After the phone is unlocked by a task, it is still locked because other tasks that do not touch the phone are still running.
- The task is stuck in waiting silently, and the user cannot tell what it is waiting for.
- After users of the release version are upgraded, the existing single task processes (message sending, takeover, confirmation, notification) will be rolled back.

## Plan comparison

A. **Seats are hung in the "Build a virtual screen" step (adopted)**: The registration office only leaves an upper limit for the total number of seats; you need to operate App for the first time and pick up seats when preparing to build a screen. If you can't get them, wait. Reuse existing lazy screen building and `WAITING_DISPLAY` waiting; the interface follows a unified parallel path.
The changes are centralized and the behavior is intuitive; the price is that for the parallel interface path to become the default for all users, it needs to be seriously returned to the real machine.

B. Before registration, judge whether you can use a mobile phone in the task before deciding whether to take up a quota: At the beginning of the task, you don’t know whether you can use a mobile phone (it is decided halfway through the model). If you guess wrong, you will either block the chat by mistake or be over-sent. Not adopted.

C. Keep the existing quota based on tasks, and only increase the default upper limit of the release version: pure chat will still be blocked by tasks of operating mobile phones, and Android 14 and below will still be one at a time, which does not solve the problem. Not adopted.

## Design (determined part)

**Registration Office**
- `limit()` Stop looking at `parallelTasks`: The upper limit of the total number is a constant, such as 4 (low memory device 2), just to prevent the memory and request volume from getting out of control; when the upper limit is reached, it will still enter the capacity queue, and the status will read "The simultaneous tasks are full, waiting for one of them to be completed."
- The rules for the same conversation and the same workspace remain unchanged.

**Mobile Seat**
- Number of seats = device capabilities: 1 for Android 14 or below or low memory (the virtual screen has no independent focus/memory is tight); for the rest, press "Simultaneous Operation of Mobile Phone Tasks" in the settings, 1–3, default 2. That is, the current `ParallelCapability.detect`, the meaning has been changed from "number of tasks" to "number of seats".
- **The timing of taking the seat: the first step in the task when the mobile phone is touched** (Judgment by the implementer: proposed during the builder's inspection). `AndroidSelfPort` Only navigate and send notifications in MAX's own interface, without touching the phone screen or occupying a seat (read the code to confirm when writing a plan). Any tool that accesses the mobile phone through `LazyPhoneScreen` is counted - opening App, system commands, event tools - that is, taken before the first step of `connectPhone`, passing the mobile phone level (`onPhone` branch of `TaskGate`, including unattended unlocking) and building a virtual screen. In this way, unlocking, actions on the home screen, and screen creation are all within the seat. For Android 14 and below (seat 1), two tasks will not activate the home screen at the same time. Cost: A task that only runs one system command will also occupy seats until the end, accept it.
- Checking and accounting are done in the same lock in the registry (the same way as `reserve(pkg)`) to prevent the two tasks from passing the check at the same time. Seats are noted in the register (who holds, who is in, etc.) and are no longer inferred using `displayId >= 0`.
- Unable to get a seat: Post `Held(queued(…))`, and write down which conversation is occupied, such as "Waiting for "<conversation title>" to finish using the phone." Clicking this line on the notification, capsule, or chat page can jump to that conversation (the implementer's judgment: there is no time limit for waiting, so people need to know where to handle it). Hang up and wait. When a seat is released, press Wait to wake up. After getting it, go down as usual. There is no timeout for waiting (the same as waiting for takeover), and it can be canceled and interrupted normally.
- **The seat is reserved until the end of the task** (determined by the user): The task stops and waits for the user to answer, and the seat is not left when waiting for the user to take over - the App and progress on the screen are all on this screen. The seats are put together when the screen is released (mission end).
- The second screen failed to build: no more process-level permanent latch (`secondDisplayFailed`). This time, follow the existing logic and wait for other screens to be released and build again; subsequent tasks will be attempted according to the number of seats as usual, and if they fail once, they will wait again.

**The lockback only looks at tasks using mobile phones** (Judgment by the implementer: proposed during the builder's inspection)
- Now after the task is to unlock the phone, you have to wait until "all tasks" in the registry are completed (`TaskRelockOps` to `runsRemain` to unlock it again. In the past, there was only one task at a time, and the two were equivalent; if it remains the same after parallelization, a long chat task will keep the phone unlocked, which is a security regression.
- Instead, only look at tasks that hold seats or are waiting for seats: when they are finished, they will be locked back as usual. Pure chat tasks do not extend the unlocking time.
- The screen is always on (`KeepAwake`). Each task is taken and placed by itself. It can only be taken for a while when it is handed over to the next one in the capacity queue. It will not be extended across tasks or changed (read the code to confirm when writing the plan).

**All other places that rely on switches must be pressed in "Parallel"**
- `TaskRun.parallel` Always true: Check whether other tasks are in use before opening App (`checkOtherTasks`), refresh notifications when the takeover queue changes, and use individual numbers instead of shared `ID_RESULT` for result notifications.
- Chat page: `ChatSession.parallel()` Always be true and delete the serial branch - the serial path of `switchTo`/`openConversation`/New/`act`, the section "Wait until the previous task is completed before starting" in `ChatSendOps`, the section in `ChatViewModel` that does not distinguish between dialogue statuses collect; `canSwitch()` Always true, there will no longer be grayed-out entries in the side and top columns.
- Settings: Remove "Conducting different conversations at the same time" in the developer options; change the "Simultaneous Tasks" on the "Task Running" page to "Simultaneously Operating Tasks on the Phone". All versions are displayed. When the device capability is insufficient, the reason is still written and locked at 1. The `parallelTasks` field in `FeatureFlags` is deleted (ignored when reading old storage).

## Leave it to the implementer to decide

- A specific value for the total cap (4 / low memory 2 is recommended).
- The implementation method of seat waiting (lock + conditional waiting, or the existing polling `delay` writing method) and the details of the wake-up sequence, as long as it is first-served, can be cancelled.
- How to display picture-in-picture, capsule, and notifications when waiting for a seat - just use the existing `Held(queued(…))` display.
- Adjustments to related tests after serial path removal.

## Risk and Verification

- The biggest risk is that the parallel interface path was only used in the debug version and performance version before, but now it has become the default for everyone. The acceptance must be covered on the real device: the complete process of a single task (message, question and answer, confirmation, takeover, cancellation, notification, picture-in-picture) is not rolled back; two conversations, one chatting, and one operating the phone are carried out at the same time; when both need the phone, the second one stops at "Waiting for "..." to finish using the phone", and the first one is automatically connected after finishing; the same is true for devices with seat 1; the mobile phone task is unlocked when the screen is locked, and the phone is locked as usual even if the other chat task is still running after finishing.
- The test machine at hand is Android 14, and the path with seat 1 needs to be simulated by setting the seat to 1; there is no real machine below Android 14, and the unit test covers `detect` and seat assignment.
