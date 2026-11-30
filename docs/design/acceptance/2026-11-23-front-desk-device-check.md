# Front desk (chat / voice call / AI phone)·Real machine acceptance record

Date:2026-11-23
Scope: `front-desk` branch (see `docs/design/specs/2026-11-23-front-desk-design.md` for design, `docs/design/plans/2026-11-23-front-desk.md` Task for plan 11).
Usage: If it can be run automatically, run `LiveRunTest#runDesk` on a real machine, and the result will be `[x]`; if you want someone to speak or a real call, mark "Waiting for real machine", and leave the steps to the owner clearly. **Failure to pass any item will be deemed as failure of this version. **

Test environment: Android 14 test machine; installed perf package (same as the release version, not debuggable, pre-compiled: `./gradlew :app:assemblePerf` → `adb install -r` → `adb shell cmd package compile -f -m speed com.hmx.assistant`). The foreground and background tasks use the main model that has been configured on the mobile phone (the light model is set to "Follow the main model"); the task parallel switch is turned off, so the upper limit of parallelism is 1.

Security constraints: Only perform harmless and reversible tasks on the real machine (open the settings page, check the weather, open the calculator and take a look); do not send messages, do not call real people, do not pay, do not delete things, do not change accounts and system settings.

## how to run

```bash
# 装测试包(不要用 connectedAndroidTest:它会卸载 App、清掉主人的数据)
./gradlew :app:assembleDebugAndroidTest
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

# 一个场景:deskScript 的各步用 || 隔开
#   say:<话>        在聊天页打字发出,等前台这一轮回完
#   wait:running|queued|needsyou|idle|tasks=N|report
#   home            退到桌面(之后的汇报应走兜底:写回会话 + 通知)
#   sleep:<秒> / notifications
adb shell am instrument -w -r -e class com.hmx.assistant.acceptance.LiveRunTest#runDesk \
  -e deskRun desk-chat -e deskWaitSec 240 [-e deskParallelMax 1] \
  -e deskScript "'say:...||wait:running||...'" \
  com.hmx.assistant.test/androidx.test.runner.AndroidJUnitRunner
# 结果:App 外部文件目录 acceptance/<deskRun>/ 下的 result.txt、log.txt、每步截图 step-NN.png
```

Each round in `result.txt` records `firstWordMs` (sent to the first word), `firstTaskMs` (sent to the first thing sent), reply, what was sent, tool tag; `saved*` is the saved round of this conversation (the report written back is `desk_report`).

## 1. Chat page

- [x] Assign a task to open App ("Open the system settings and tell me what the first two menu items on the home page are called"): reply to the front desk, hang up the task card, and the card is "doing"
  - Opening time: Order dispatching rounds 2.4–3.4 s (2.5 s for this item; repair the previous one 4.3 s). The design goal is that the text will be opened within 1–2 seconds (target value, not a hard threshold). **Order dispatching rounds exceeded**: The front-end model first calls the order dispatching tool, and then prints the words after getting the result. This back and forth takes about approximately 10 seconds on the current main model. 1.6–2.5 s. Rounds 1.2–2.1 s, which only responds but does not place orders, are within the target.
  - Conclusion: **Passed (Accepted)**. If the opening of a single round is sent beyond the target, it will be accepted according to the target value instead of the threshold. See "Issue Found" 4.
- [x] When the task is running, it asks about the need to connect to the Internet ("By the way, help me check what the weather is like in Beijing today"): The front desk sends out and says "Queue/Checking", and the second card is "Queue · 1st"
- [x] Asked "Where is that done?": The front desk answered according to the task board (loading/weather ranked 1st), **no tools were called**
- [x] said "Change to 3": the front desk supplies the item running, and the small label above the reply "has been added to the "View the first two items on the home page of settings""; at the end of the task, press 3 items to report
  - Note: The small label says "Added to "<task title>"", and the plan says "Added", which means the same thing.
- [x] Send two items at the same time (parallel upper limit 1, `deskParallelMax=1`): the second item displays "queuing · No. 1", and the front desk says "queuing first, waiting"; after the first item is completed, the second item automatically starts, and both items are completed
- [x] The background wants to answer ("Help me open a small tool that comes with the phone App Take a look, which one to open, and ask me first after starting to do it"): the card changes to "You need to deal with it", and the front desk asks "Which one do you want to open?" in the chat; after returning to "Calculator", the front desk transfers it to the task (small label "Replied to "...""), and the task then opens the calculator and reports it.
- [x] The task is completed when the page is no longer available (return to the desktop): report write-back session (save as `desk_report` in one line) concurrent notification (Ruling H)
- [x] When the page is not available, there is only one notification** after each task is completed (the one at the front desk). When the queued task is started, no notification** is sent ("Started" is only written back to the session). The text of the notification is plain text without symbols such as `**` (see "Discovered Issues" 2 and 3; press Run to judge and then retest desk-notify3)
- [x] When the page is not available, the background stops and asks the user (same as the sentence "The background wants to answer", send it and return to the desktop): in the notification bar, there is only the task's own "need your answer" (with a reply box and two option buttons "Calculator" and "Clock"), and the front desk's questions are only written back to the session (`desk_report` One line "Asking you:..."), **There is no second notification** (see "Issues Found" 6, retest desk-ask-away)
- [x] Retest after repair: At the moment when the task service has just been dispatched and the task service has not taken over, the card no longer flashes "queuing" first, and the front desk no longer says "still queuing" (see "Issues Found" 1)

## 2. Voice call · Standard mode (listen → think → speak)

**Waiting for real machine (the owner needs to be present to speak). ** It is not possible to speak for the owner on a real machine; the following links have been covered by the single test (`VoiceDeskBridgeTest`: the order is returned immediately, two items are run at the same time, the background asks and forwards the answer in the call, the final state is only said once, and handed to the bottom after hanging up; `CascadeVoiceSessionTest`, `VoiceCallSessionTest`: interrupting only interrupts the playback; the interface was tested on the real machine by `VoiceCallPageTest` 12/12).

step:
1. First select "Standard" in "Settings › Model › Voice › Calling Method" (use the selected model for listening, thinking, and speaking), then enter the call page from the handset button next to the input field on the chat page, and wait for "Connected".
2. Say "Open settings and check the Android version number."
   - [ ] The front desk will speak within 2-3 seconds and say that they have been dispatched; a task card will appear on the call page.
3. While the task is running, it continues to say "How is the weather in Beijing today?"
   - [ ] The front desk responded as usual (sent the second item or said it was checking), without getting stuck or waiting for the first item.
4. When the front desk was talking, he just said "wait a minute".
   - [ ] The front desk immediately stopped broadcasting; both tasks were **not canceled** (cards are still being processed).
5. Wait until the task is completed.
   - [ ] As a result, I only said it once during the call.
6. Send one more thing (such as "Open the calculator and take a look") and hang up immediately after speaking.
   - [ ] The task continues after hanging up; after completion, the result is written back to the session that initiated the call (`desk_report` line), and a notification is received.

## 3. Voice call · Real-time mode (when real-time configuration is available)

**Waiting for a real phone (the owner needs to be present to speak; the mobile phone must be equipped with real-time voice first). ** The steps are exactly the same as in Section 2, except that in step 1, change to "Real-time (Advanced)" in "Settings › Model › Voice › Call Method". See another article (Ruling P): When the real-time protocol does not prompt for input, the model calls the tool again to retrieve the results——
- [ ] When the background wants to answer, the model asks it during the call; after the host answers, the task can be continued in time (note the approximate number of seconds from the answer to the task continuation).
- Passed: Every item in steps 2-6 of Section 2 is true in real-time mode, and in the above step, the model asked a question, and the task continued after the owner answered (the seconds are recorded as actual).

## 4. AI Telephone

**Waiting for real phone (requires owner to be present; no real number dialed). ** Auto-acceptance does not make or answer any real calls. The link is covered by the single test: `PhoneDeskTest` (only open ask_owner, the request for instructions is returned immediately, the owner replies with a prompt to be forwarded to the model instead of reading it verbatim, the request is revoked at the end of the call, and when there is no prompt for input, it will be retrieved by the next request) and `OwnerQuestionsTest` (the request falls into the owner's session, the reply in the notification reply box is recorded in the session, and the answer can be answered even when there is only a notification).

Steps (requires the cooperation of a second mobile phone of the owner or a trusted acquaintance, regarded as the "other party"):
1. Use AI to call your second mobile phone (or let it call). After the call is connected, the "other party" will ask a question that only the owner can decide, such as "Is it convenient at three o'clock tomorrow afternoon?"
   - [ ] The owner received a notification with a reply box on his mobile phone, and the original text of the question was in it; this request for instructions was also included in the corresponding conversation.
2. Reply "Convenience" in the reply box of the notification.
   - [ ] During the call, MAX tell the other party in your own words (not read word for word), so the other party can hear you.
3. Come back again in the conversation.
   - [ ] Requests that have been answered will not be forwarded again.
4. Let the "other party" ask another question that only the host can decide (for example, "What about the day after tomorrow?"). The host will not reply this time and just hang up.
   - [ ] The notification for the second request for instructions pops up as usual (the answer to the first one will no longer remain in the notification bar).
   - [ ] After hanging up, the unanswered request is revoked: its notification disappears, and there is an extra line in the conversation: "The call has ended, this question has been withdrawn, and there is no need to reply again."; if you reply in the conversation later, no call will be transferred.

## 5. Smoke subset

The plan says "according to the agreement of release-smoke-test", but the agreement with this name cannot be found in the warehouse; run according to the existing smoke problem set `eval-smoke`(`EvalRunTest -e evalSet eval-smoke`):

- [x] 2/2 completed (`smoke-settings-version` and `smoke-impossible-menu` all ended as expected), no new failures; false success 0.

## Issues found

1. **(Fixed) The newly dispatched task first displays "queuing", and the front desk then says "still queuing". ** The status before the task service takes over is `Idle`, and the task board always records `Idle` as queued; the order dispatch result is actually "Started". The card will flash "queuing", and when the front desk looks at the task board and replies, it will also say "the task is still queuing". Correction: `FrontDesk` When updating the task board, `Idle` and the port says it is not in the start queue (`queuePosition == null`), it will be recorded as being done; if it is really queued (the port has given a position), it will remain the same. Single test `FrontDeskTest.startingTaskIsNotShownAsQueued` / `idleTaskWithAQueuePositionIsQueued`.
2. **(Revised) When the page is no longer available, two notifications are received when the same task is completed, and a "Start" message is also sent when the queued task is started. ** The foreground is the only sound for the run it is following:
   - Only when a front desk is currently following **this run** and will tell the ending, the task will not send its own "Task Completed". Judgment is in `DeskRegistry.reportsEnding`: The port recognizes the run it followed according to the run number (`followedTaskOf`), and then checks to see if it is followed by the front desk that is still there (`FrontDesk.tracks`); regardless of the front desk canceled by the user (`ReportPolicy.saysEnding`), the task is sent as usual. The task service is asked by this predicate `MaxApp.deskReportsEnding`. The task package does not refer to the front package.
   - In other cases, the tasks are still sent by themselves: another task that is opened directly after typing in the sub-session, the result is sent after the process is gone (`restored`), the foreground session has been deleted, and it is not a task sent by the front desk.
   - The first version was judged by the `deskParent` mark on the sub-session, and the above ones were suppressed to zero notifications; after the reviewer pointed out, it was changed to judge by running.
   - The start, queue, and progress in the bottom path are only written back to the session, and no notification is sent; the judgment is only in `ReportPolicy.notifies`.
   - Retest (desk-notify2, after repairing the first version; desk-notify3, after pressing run judgment; two items, upper limit 1, retreat to the desktop when the second item is queued): There are only two notification bars, one for each item; "Start" starting from the second item only appears in the session.
3. **(Fixed) The pocket notice is marked with Markdown. ** The text of the notification is changed to the ready-made `MarkdownModel.toPlainText` in the application, and the mark is removed; the line written back to the conversation retains the original text, and the chat page is rendered as usual. The text of the retest notice is "...the number displayed is 405."
4. **(Known gap, accepted) The opening of the round of order placement was slow. ** Order dispatching rounds 2.4–3.4 s, target 1–2 s; see Section 1. In the design, the target value is not a hard threshold, and the item is marked as passed (accepted).
5. **(Not relevant to this branch) `ChatAttachmentsTest.rejectedAttachmentsShowTheirIndividualReasons` inherently fails on main. ** #797 Change the attachment limit text from "200 MiB" to display "200 MB" by gear, and the test is still asserting "MiB". The one with Chat Pack Device Test 65/66 is it.
6. **(Revised) When the page is not available, the backend requires the user to answer, confirm, and take over, and two notifications will be received. ** The task itself sends a message "Needing your attention" with a reply box or confirmation or takeover button, and the front desk sends another message "Asking you...". Change to the one that retains the task (the security process and buttons for confirmation and takeover are all on that one), and the front-end questions are only written back to the session. If the prerequisites are not met, the task will not send another reminder, and the front desk will still send this one. The judgment is in `ReportPolicy.notifies`. Retest desk-ask-away:Only the task "requires your answer".

## record

| Item | Model | Android version | Result | Notes |
|---|---|---|---|---|
| Chat page 10 items | Android 14 test machine | 14 | Passed | Send single wheel opening 2.4–3.4 s (Target 1–2 s, accepted), only reply to conversation wheel 1.2–2.1 s |
| Smoke subset | Android 14 test machine | 14 | Passed | eval-smoke 2/2 |
| Voice call · Standard | | | Standby for real phone | Requires owner to speak |
| Voice call · real-time | |
| AI Telephone | | | Waiting for real phone | Requires host presence, no real number dialed |
