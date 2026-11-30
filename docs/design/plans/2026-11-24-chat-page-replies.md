# Chat page reply revision implementation plan

Prototype: `docs/design/prototypes/2026-11-24-chat-page-hifi.html` (endorsed by users 11-24).

Goal: Several replies after a sentence (responses from the front desk, completed results, old-style responses) are all drawn in the same light gray block, and the results are written in full; instead of inserting cards into the conversation for things you are doing, look at the progress bar above the input box; there is a question card in the conversation when you are asked to handle it; the small virtual screen window is also the same as the things sent by the front desk.

## Several items set by users

- The small window blocks the problem card: maintain the status quo (can be dragged and closed).
- As a result, there is no "View Process" below; enter from the upper right corner ⋯ → "Things in this Conversation".
- There are pictures of two things at the same time: the small window shows the latest one; more than one thing is written on the small window during processing, and only one thing is not written.
- There is also "Call Settings" in the upper right corner ⋯ (the entrance photo in the settings).

## A Reply (`chat/ui`)

1. The front desk reply (`DeskReply`), report line, and old-style reply (the perfect form of `StatusCard`) all use the same gray block: `colors.answer` + `MaxShapes.AnswerBubble`, with the text complete Markdown; short posts are wide, and long ones are full.
2. Remove "MAX · Time · Token" (`TurnMeta`) and the row of buttons at the end (`ReplyActions`) on the answer header; the long-press menu remains the same (copy, quote, select text, branch).
3. The spacing between several replies under the same sentence is 8; when two adjacent replies are separated by more than 5 minutes, the time in the middle line (today "14:02", earlier "yesterday 21:30"/date).

## B Write the results in full and avoid paraphrasing them at the front desk

1. `DeskEvent.Succeeded.answer` will no longer be truncated; only the copy shown to the front-end model will be truncated (`DESK_RESULT_MAX_CHARS`).
2. When the chat page is open, the completed results will not go through the front-end model, and the original text will be reported in one line (`desk_report`). If it fails, the front desk will still tell you (reason + next step). If you don't say anything else, there will be a question card in the conversation.
3. The bottom line when the page is not available (`DeskNotifier`): no more lines will be written in the dialogue for the start, progress, and what you need to handle; if the task is completed, the original text will be written, but if it is not completed, the reason will be written; the notification will remain the same.
4. `front_desk.md`: When typing and chatting, there is no longer a limit of "one or two sentences" - all questions that can be answered directly are answered completely; the brevity of the voice is managed by `SPOKEN_STYLE`.

## C Progress bar and question card

1. `DeskTaskView` Add: `goal` (the original words given to the background), `startedAt`, `steps` (one sentence + time for each step, up to `DESK_STEPS_MAX`), `need` (what is being asked, options, what kind of things are asked of you), `updatedAt`. The clock is injected by `FrontDesk`. `recent` Leave it to the call page.
2. `DeskTray` Change it to the prototype: collapse a line (status point, name, step at this moment, time, `+N`, arrow); expand each section (name, stage capsule, original words, vertical steps and time; "Stop" and "View detailed process ›" at the bottom).
3. No longer draw `DeskTaskCard` in dialogue. Each item you are asked to deal with is shown at the end of the dialogue `NeedCard`: you are asked to choose (question + option, click to answer this matter directly) or you are asked to accept/confirm ("Go to deal with" to enter the dialogue of this matter, "Stop this matter").

## D The matter between the small window and the front desk

When the session received at the front desk has no tasks of its own: take the most recently moved thing among the things that are being done (doing/requiring you to deal with) and have a screen, and let the service display it (the screen will change accordingly), and the small window will be painted green/orange according to its stage; if there is more than one thing, write the name of the thing on the small window when doing it. Zoom in and out are recorded on the page and separated by things.

## E Upper right corner ⋯

Replace the pencil with ⋯ in the upper right corner of the chat page: new conversations, call records (click on one to jump to the beginning of that call), things in this conversation (list everything sent by the front desk, click on it to enter its running record, if not, enter its conversation), call settings. Remove the call page ⋯ (call records are entered from the chat page).

## F Ending

Strings in 12 languages; `./gradlew :core:test :app:testDebugUnitTest --continue`, `:app:compileDebugAndroidTestKotlin`; update the description of the front desk and chat page in `docs/dev`; only send harmless ones to the real machine to view it once; submit to main, not push.
