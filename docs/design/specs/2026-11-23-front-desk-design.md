# Front desk layer (Front Desk) design

Date: 2026-11-23 · Status: The direction has been determined, waiting for user review of the full text

## 1. Why do it?

Now MAX receives a sentence and hands it over to the background task loop (`AgentLoop` / `TaskRun`), and waits until the result is obtained before delivering it. Just dialogue words are enough, but the following three points are no longer enough:

- **In-app voice calls are slow to respond, and I can’t even chat while doing errands. ** After the speech model is adjusted `mika_request`, VoiceCallRoute.execute (deleted) will hang until the task enters the final state; only one request is accepted at a time; the user cancels the task as soon as he opens his mouth (`onBargeIn → cancelTask`); when the task requires an answer, just say "Go to the task page". The "thinking" in the standard mode (listening → thinking → speaking) uses the main model or the lightweight model, and the playback is started after the whole sentence is synthesized, with a delay of one paragraph and one paragraph.
- **While typing to chat, the user can only stare at the task progress. ** Each message directly enters the task loop. There is no layer in the middle to first receive the user and then dispatch the work. Whether to interrupt or queue, the user needs to manually switch (`FollowUpMode`).
- **AI When answering a call, the model in the call cannot call the background. ** It only has a dial-key tool, and the task information is read-only. There is no way to look back on things on the phone, and the user cannot send it a call midway.

What users want: There is a permanent and fast-responsive "front desk" responsible for talking to people; it assigns work to the background and occasionally reports on the progress.

## 2. Positioning (determined by the user)

- **The front desk is the unified entrance of MAX. ** Chat, in-app voice calls, and AI calls are all answered by the front desk first. The three places have the same front desk, but the people they face and the way they speak are different.
- **The front desk is only responsible for communicating with people, not doing any work (modified by user 11-23). ** What it does is chat, come up with ideas, respond, and relay progress. What it needs to know (the record of this session, related memories, and the current status of each task) is put into the context by the code in each round, and the front desk does not check it by itself. All tasks that require the use of tools, including Internet searches, reading web pages, checking information, and using mobile phones (opening App, clicking the screen, sending messages, changing things, and spending money) are all sent to the background. The front desk only has the tools to "communicate with users and handover with the backend": assign tasks, supplement, forward answers, cancel, and add additional users to ask for instructions on the phone.
- **Building method selection A:** Independent front-end layer, the back-end uses the existing task system. I didn’t choose “Let AgentLoop also serve as the front desk” because it was too heavy and couldn’t reply quickly; I also didn’t choose “Let AgentLoop serve as the main task in the front desk and the background as a subagent” because the main task would occupy the task life cycle and the virtual screen, conflicting with “always online”.

## 3. Target/non-target/anti-target

**Target**
1. Every time the user says something, the front desk will quickly give the first reaction (the text stream starts to be output and the voice starts to play). The goal is to speak within 1–2 seconds for text and 2–3 seconds for speech (target values, not hard thresholds).
2. While the backend is running, users can continue chatting with the front desk, assign new jobs, add or change requirements, or cancel. Speaking itself no longer cancels the task.
3. Multiple background tasks can be mounted in a session at the same time, subject to the existing parallel upper limit (`ParallelCapability`). If the upper limit is exceeded, the queue will be queued, and the front desk will tell the user which position in the queue.
4. The key nodes in the background are handled by the front desk: it has been started, it is stuck, it requires your answer or confirmation, it is finished. The rest of the details are left in the mission card.
5. When the backend needs someone to answer (`WaitingInput`), the frontend will ask the user in the conversation and then hand back the answer. Confirmation and takeover (`WaitingConfirmation` / `WaitingTakeover`) still use existing cards and security gates; the front desk is only responsible for reminders and directions, and does not replace user consent.
6. Chat, voice calls, and phone calls share the same front-end implementation, and only one layer of adaptation is written for each.

**Non-target (not done this time)**
- Active tasks, scheduled triggers, WeChat channels, remote MCP entrances (`startTrigger` / `startChannel` / `startMcp`). They will go directly to the backstage as usual for the time being, and will decide whether to go to the frontstage later.
- A revamp of the background task loop itself. Only add event exits and interfaces where needed, without changing its decision-making logic.
- Security policy redesign. Confirm that gates and risk classifications remain the same as the existing ones.

**Anti-target (technically you can run, but if you do this you will fail)**
- The front desk is slow: too many tools or contexts are brought in, and it takes five or six seconds to reply to a sentence.
- The front desk is chatty: every step of the progress is announced, interrupting the user, or reading out the coordinates and interface details.
- The front desk pretended that it was done: before the final status was reached in the back office, the front desk said "it has been sent/ordered". The front desk's statement on the service results can only come from the final state of the back office.
- The front desk bypasses the background: the front desk can directly adjust the screen, send messages, and spend money.
- Make three sets: write a "dispatch-wait-report" logic for each of chat, voice, and phone calls.

## 4. Structure

```
 用户 / 对方
    │  文字或语音
 ┌──▼───────────────────────────┐
 │ 入口适配层（Surface）          │  聊天页 · 语音通话（标准/实时）· AI 电话
 └──┬───────────────────────────┘
    │  用户的话 ↓   前台要说的话 ↑
 ┌──▼───────────────────────────┐
 │ 前台 FrontDesk（core）         │  一个轻量对话循环
 │  - 会话记录（就是这条会话）     │
 │  - 上下文：记忆、任务状态（代码放）│
 │  - 调度工具：派活/查进度/补充/  │
 │    取消/转达回答               │
 │  - 汇报策略：哪些后台事件要说   │
 └──┬──────────────▲────────────┘
    │ 派活/补充/取消 │ 后台事件（开始/卡住/要回答/终态）
 ┌──▼──────────────┴────────────┐
 │ 后台：现有 TaskService/TaskRun │  每个派出的活是一个任务
 └──────────────────────────────┘
```

### 4.1 Foreground loop

- Placed in core, it is a new lightweight loop that does not reuse `AgentLoop`. The underlying parts are directly reused: model adjustment (`ModelCaller`), failure switching (`Failover`), context compression, language judgment (`ReplyLanguage`), and prompt word layering.
- There are two types of input: a sentence from the user, or a background event. Both will trigger a round of replies from the front desk; background events can be judged as "don't tell".
- The maximum number of tool adjustments per round (there is an upper limit, similar to `LlmBrain.maxToolRounds`). Tool calls do not block the background: the dispatch tool returns immediately after dispatching, without waiting for the task to end.
- **Life cycle (defined by the user)**: The front desk follows the session and does not follow a certain call. It resides in the application layer, with one frontend per session. During the call, the front desk can see the chat history before this conversation (after compression). After hanging up, the dispatched job will continue to run; the subsequent "I want you to answer" and the final result will be written back to this conversation by the front desk and a notification will be sent. The chat page also uses this front desk.
- When the user speaks again while replying in the front desk, the round in the front desk will be invalidated (the voice will be stopped), but the background tasks that have been dispatched will not be affected.

### 4.2 Front-end tools

**No query tools (modified by user 11-23)**: The front desk does not have tools such as online search, memory check, and progress check.
- Task status: In each round, the code puts the current status of each task in this session (number, title, in progress/queuing position/requires you to process/ended, one sentence of progress) into the context of the front desk, and the front desk looks at it and says.
- Memory: Every time the user speaks, the code retrieves the relevant memory according to this sentence and puts it into context (marked as background information, not instructions).
- Those who want to check information or surf the Internet are assigned to the backend.

The **scheduling tool** is only used to communicate with users and the backend:

| Tools | What to do | Fall into existing mechanisms |
|---|---|---|
| Dispatch | Write a complete task target and hand it to the background, and immediately return the task number | `TaskService.start(...)`, the same as VoiceCallTaskLauncher (deleted) |
| Supplementary instructions | Pass the user's new words to an ongoing task | `SteerCoordinator.steer` |
| Cancel | Cancel a task | `TaskService.cancel(runKey)` |
| Relay the answer | Hand back the user's answer to the background question | Existing `WaitingInput` answer entrance |

When dispatching tasks, the goal must be written completely (bring the context of the foreground dialogue), because the background task cannot see the foreground dialogue.

**Who counts as the author of the target (my decision)**: The background treats the task target as the user's original words (`UserUtterances`), and the memory reference check and `skill_save` all rely on it; the voice safety gate ③ also requires that the request must be a substring written by the user in turn. Therefore, the dispatch tool must be divided into two fields:
- `用户原话`：用户说过的原句，可以是多句，由代码从前台会话里按编号取，不让模型改写。只有这一段进 `UserUtterances`，也只有它要过闸③。
- `前台补充`：前台写的背景和整理，进任务上下文时明确标成「前台的说明，不是用户原话」。

The same rules apply when relaying `WaitingInput`'s answers: what is handed back must be the user's original words. In this way, the existing trust boundary is not loose at all. The interface between `TaskService.start` and task assembly needs to be changed.

### 4.3 Background events → foreground

- The frontend subscribes to each task's own `TaskState` according to the task number, just like the original VoiceCallRoute (deleted), and never subscribes to the global status stream.
- State changes are first classified into several types of events in the code: **started, stage progress (throttling), stuck and asking you to handle it, asking you to answer, success, failure, cancellation**, and then handed over to the front desk.
- **The reporting strategy is a code rule and is not left to the model to make on-the-spot decisions. ** Start, answer to be answered, processed to be processed, and final status must be reported; stage progress is not reported by default, and will only be reported when the user asks or there is no news for a long time. The front desk model is responsible for putting the matters to be reported into words.
- The progress text follows the `stripVoiceLineDetails` type of cleaning: the coordinates are removed, and the details in quotation marks are not catchy.

### 4.4 One session hangs multiple tasks

- `TaskCenter.byConversation` now defaults to one session per task. Every job dispatched by the front desk must be distinguishable from the session where the front desk is located, and can be hung back to this session. **The practice is left to the implementation**: You can open a sub-session for each task and hang it on the foreground session (the original VoiceCallRoute is to create a new session), or you can extend TaskCenter to allow multiple tasks in one session. No matter which way, the chat page must be able to hang the cards of each task back to the foreground conversation.
- The parallel upper limit follows `ParallelCapability`. If the queue is exceeded, the queue information will be announced to the front desk.

### 4.5 Entrance adaptation

- **Chat page**: If the bubble in the conversation becomes the foreground, background tasks will be interspersed in the conversation in the form of task cards. Click on them to see the existing task details and progress. The manual switch to "interrupt/queue" has been removed, and the decision is made by the front desk instead. **The interface must first produce a local HTML prototype and be implemented after user confirmation. **
- **In-app voice call**: `LlmBrain` in standard mode is replaced by the front desk; the original VoiceCallRoute blocking dispatch is removed and replaced by the front desk scheduling tool. **Real-time mode (third-party real-time speech model, user-defined)**: The real-time model itself is the front desk, responsible for speaking and making judgments. core All front-end scheduling tools are opened to it (dispatch, supplement, cancel, transfer); task progress is pushed to it through system messages, and related memories are put into its prompt words at the beginning; the original `mika_request` and "remain silent, only forward the original words" prompt words (`AGENT_TOOLS_PROMPT`) are replaced by the prompt words of the front-end role. The event classification and reporting strategy is still the same code in core. Background events are pushed back to the real-time model in the form of tool results or system messages according to the capabilities of each protocol. The acceptance checklist for real-time mode is exactly the same as for standard mode. When the user opens his mouth, he only interrupts the front desk and does not cancel the task.
- **Confirmation and takeover during the call (my decision)**: I will not add a confirmation card to the call page this time. The front desk says "This step requires you to click on your phone." The user switches to the task card to handle it, and the call is maintained in the background by the existing front desk service (`VoiceCallService`). During the acceptance check, make sure that the audio and calls will not be lost after switching out; the confirmation card embedded in the call page will be placed later, and the prototype will be produced first.
- **AI Telephone**: You are dealing with a third party, please see 5.1 for the rules.

### 4.6 Model and speed

- The frontend uses a lightweight model (`ModelRole.Light`) by default, and returns to the main model if it is not configured. Users can change it in settings (my decision).
- Voice path: reply to streaming generation, segment by sentence and immediately synthesize and play sentence by sentence (existing `SentenceSplitter`); service providers that can stream synthesis will use streaming. The problem of slow synthesis will be detected and implemented according to the service provider's ability. If it is not detected, the whole sentence will be returned to synthesis.

### 4.7 Prompt words

- Add a front-end role according to the existing layer (newly added under `prompts/roles/`). Content: MAX's identity; the boundaries of the front desk's responsibilities (only communication, no work: answer those who can answer based on the context, send out those who need to adjust tools, and do not tell the results for the back desk); how to write complete goals when assigning tasks; how to highlight key points and talk about progress. The voice scene is then superimposed `SPOKEN_STYLE`.
- After the front desk determines whether to answer it yourself or send it out, the `IntentGate` of the background task is repeated. This time, leave it unchanged and evaluate whether to turn it off after the front desk is stable.

## 5. Scope (Decided by the user: no installments, completed in one go)

Chat page, in-app voice calls, AI phone calls are all planned together. The chat page interface will be prototyped locally HTML first, and will be implemented after user confirmation.

acceptance:
- **Voice call**: You can continue chatting after assigning tasks; you can hang up two things at the same time; the task will not be canceled when the user speaks; you can ask in the call when you want to answer in the background; the final status of the task is said, and only once.
- **Chat page**: Within a second or two, you will see the front desk start to reply; background tasks are interspersed in the conversation in the form of cards; the manual interrupt/queuing switch is removed, and the front desk will judge instead; the results of completed tasks after hanging up the call will be written back to the session.
- **AI Phone**: See 5.1.

According to the project practice, first run the single test locally (`:core:test :app:testDebugUnitTest`), then install the perf package and run it on a real machine for verification (`LiveRunTest` run it yourself).

### 5.1 AI Front desk on the phone (my decision)

There is a third party on the other end of the phone, and what the other party says is not the user’s words, so:
- The telephone receptionist cannot do anything based on what the other party says. It has only one tool: **Ask User**. The goals, rules, and current status of the task to which the call belongs are put into its context by code; there is no memory retrieval or network search.
- **Ask user**: The front desk writes the question into the session to which this call belongs and sends a notification at the same time. The user answers in the conversation, and the answer is pushed back to the call as a prompt, which is relayed to the other party by the front desk. Before the user answers, the front desk says "Let me confirm, wait a moment" to the other party, or press `CallPolicy` to end.
- The existing dial key tools, maximum duration, and farewell sentences remain the same.

## 6. Constraints

- According to the universal Android design, no special cases are written for any model (CLAUDE.md).
- No new service providers will be added.
- The new interface text must be completed in all UI languages.
- When the function is unavailable, the entrance must be found and guide the user to set it up, and cannot disappear silently (for example, when the lightweight model is not configured, return to the main model and give a prompt).
- Changes to split files by responsibility, instead of piling them into already large files such as `TaskRun` / `ChatViewModel`.

## 7. Plans considered

| Plan | Choice | Conclusion |
|---|---|---|
| A Independent front-end layer, the back-end uses existing tasks | One more layer of new things, the chat page needs to be changed; but the response is fast, the back-end is almost motionless, and is shared among three places | **Choose this (user-defined)** |
| B Let AgentLoop serve as the front desk | The context, memory, and prompt words are all ready; but it is too heavy, preparation, intention judgment, and review are all on the way, and the reply is slow. It is difficult to separate the two roles together | Do not select |
| C The foreground is the resident main task, and the background is the subagent (SpawnAgent) | The structure is most similar to the existing code; but the main task will occupy the task life cycle and the virtual screen, and the subagent has to be changed to be dispatched. After the change, it is actually A putting on a heavier shell | Not selected |

## 8. Left to implementation

- The specific name and parameters of the scheduling tool.
- To multitask a session, use subsession or extend TaskCenter (4.4).
- Details of event classification and schedule throttling duration.
- The length and compression strategy of the foreground session record.
- How to inject background events into the real-time model in real-time mode (tool results or system messages) depends on the capabilities of each protocol.
