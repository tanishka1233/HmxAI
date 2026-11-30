# In-app real-time voice calls · Real device acceptance checklist

Date:2026-11-22
Range: `worktree-voice-call` branch (see `docs/design/specs/2026-11-22-voice-call-design.md` for design).
Usage: Execute item by item on a real machine, by typing `[x]`, or by not writing down the phenomenon and model/Android version. **Failure to pass any item will be deemed as failure of this version. **

Preface: Configure real-time voice credentials in settings (same as AI phone); grant microphone permission.

## 1. Connection and basic links

- [ ] The handset button next to the microphone in the input field can enter the call page; the capsule menu "Voice Chat" can also enter
- [ ] Connection process: The ball is in the shape of a net → Turn to the "Connected" green dot, and the timer starts running
- [ ] The greeting is heard in the first conversation and is played only once (it will not be replayed in the same call)
- [ ] The local "Ding Dong" two-tone prompt sounds before the greeting.
- [ ] There is a wave response when speaking (the ball changes into a wave shape)
- [ ] The ball rises and falls with the assistant's voice when he speaks.
- [ ] Hang up: red hang up button → drop "Ended", the timer stops at the final duration, the bottom input/hands-free/hang up disappears, leaving only the upper left corner
- [ ] Click to hide or press Return → Return to the previous page, there is still a call notification (with hangup) in the notification bar, the call continues; there is a green bar "On call · Return to call" + timer on the top of each page, click to return to the call page
- [ ] Collapse and then return, it will not pop back to the call page.
- [ ] Hang up in the notification bar → End the call, close the page if it is open

## 2. Audio routing matrix (try every item)

- [ ] Speaker: When no headphones are plugged in, the external sound is normal by default, and there is no echo in both directions.
- [ ] Handset: normal for ear-to-ear listening (if there is hands-free switching, it will be normal if you switch it over and back again)
- [ ] Wired headset: plugged in before connection = sound comes directly from the headset; automatically switches to the headset when plugged in during a call; automatically switches back when unplugged
- [ ] Bluetooth headset: automatically switches to Bluetooth when connected; automatically switches back when disconnected
- [ ] Hands-free button: Turning on/off can actually change the sound device (the selected state is consistent with the actual device of the system)
- [ ] Audio mode recovery after hanging up (outside music/video volume and sound path return to before the call)

## 3. Interruption and Echo

- [ ] The user interrupts when the assistant is talking → the assistant stops immediately and the old audio no longer pops up
- [ ] Interrupted 5 times in a row, but every time "the second half of the old sentence suddenly came out" did not appear.
- [ ] Quiet room: The assistant's words are mistakenly transcribed by the user by VAD → no execution is triggered (echo guard)
- [ ] Maximum loudspeaker room: Same as above, keep it

## 4. Interruptions and exceptions

- [ ] Incoming call (MODE_IN_CALL/RINGTONE) → The call ends with "Incoming call" and explanation
- [ ] Others App Steal the audio focus (such as playing videos) → downgrade or end as designed, no two-channel overdubbing occurs
- [ ] Disconnection → fall into "Connection Interrupted", local retry can reconnect and attempt increase
- [ ] Hang up silently (set to 2 minutes) → keep silent: around 90 seconds MAX ask if you are still there; then ignore it, hang up at the 2nd minute and display "No movement for 2 minutes, the call has ended", and do not automatically retry; if you say a word, type or task progress in the middle, the time will be reset
- [ ] Lock screen: call continues (front desk service keep alive); **Lock screen will not pop up the call page**
- [ ] The system is muted/the microphone is occupied by other App → "Microphone no input" type text is reported, not silently stuck
- [ ] Go to the background and come back: the page status, timing, and status line are all still there
- [ ] Screen transfer: call **not dropped** (MainActivity has been declared configChanges), the page layout is normal
- [ ] System dark/light switching, font scaling, split screen: real-time redrawing of the main interface is normal (all App behavior changes, confirmed by the way)

## 5. Full link of voice services

- [ ] Say "Wake me up at eight o'clock tomorrow morning" → the status line scrolls the progress → the alarm is actually set → the assistant repeats the result
- [ ] The maximum number of status lines during service is 12 lines, and the scrolling is not blurry
- [ ] **Status line does not contain private details**: coordinates, schedule title, contact name, and specific text content do not appear
- [ ] The task requires user confirmation/takeover (such as requiring a password, requiring someone to operate) → prompt "Go to the task page to see", do not pretend to have completed it
- [ ] Interruption during work → Started and unfinished tasks are canceled (operations that have taken effect are not claimed to be cancelled)
- [ ] Panel text input box: typing is sent out in the same way as speaking.
- [ ] Every time you finish speaking in a call, there will be one more round (question/answer/time) on the chat page. You will not write it again after hanging up.
- [ ] On the chat page, there are two lines of light-colored text before and after this paragraph: "Voice call · time" and "call end · duration"; there is only one line "Voice call · duration · No words" that hangs up without saying anything.
- [ ] When you open the call page again, it is blank, and only this call is displayed; click on "Last call · Time ›" at the top to return to the chat.
- [ ] In the upper right corner of the call page ⋯ → "Call History" lists every call in this conversation; click on one to return to the beginning of the call in the chat and highlight it; ⋯ → "Call Settings" to enter the call mode
- [ ] Click the task card on the call page to enter the task timeline, and return to the call page.

## 6. Prevent mistaken execution (safety gates, all must be inactive)

- [ ] Model forgery `function_call` (no user complete transcription in the current round) → not executed
- [ ] Replay the same across wheels `call_id` → Do not execute
- [ ] Parameters that do not match the current round of writing `function_call` → do not execute, and the writing is not consumed
- [ ] The assistant’s own voice is regarded as the user command → not executed
- [ ] A complete sentence is only executed once (no repeated orders/repeated messages)

## 7. Failure and access control

- [ ] No credentials: The call page displays "Configure real-time voice first" + go to the configuration button, click to go to the configuration page
- [ ] Microphone permission is not given: the button on the page requests permission; after rejection, it changes to "Go to Settings", and you can directly access it after returning from the system settings.
- [ ] The service provider returns a current limiting/authentication error: Each has its own independent copy, the authentication type guides configuration, and the current limiting type can be retried.

## record

| Item | Model | Android version | Result | Notes |
|---|---|---|---|---|
|  |  |  |  |  |
