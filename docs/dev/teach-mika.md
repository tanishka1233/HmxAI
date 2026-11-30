# teach MAX

Manual demonstration is input, and the product is a set of knowledge-based skills to be confirmed: applicable scenarios, entry clues and preconditions, strategies, reasons explained by users, and what can be seen when successful. No coordinate macros are recorded, nor is a demonstration replayed into step-by-step clicks.

Separate from "learning from completed tasks". `RunLearning` / `LearnGate` / The experience route only digests runs that MAX have done themselves. The demonstration collection does not write that route, nor does it change the route for playback.

## entrance

The name is "Teach MAX".

- In the panel opened by "+" in the dialogue input field.
- On the free card after the suspension capsule is expanded. The entrance is in the arrow above the input field, which is closed by default; click the arrow to display "Teach MAX", and click to close it again. The "Learning" floating layer during learning is not here, and the pause and end will not be put away.

The entrance when the task is stuck is not available in this version. The demonstration cannot be started while a task is running; a new task will not be started while the demonstration is in progress (collecting or paused), and the next item that has been queued will remain in the queue and will not be taken out for execution.

## Collect

Write or confirm a sentence of goals before you begin. You can pre-fill the words in the input box that haven't been spoken yet, but you can't just guess a sentence and start by yourself. First screen description: The steps only stay on the local machine; when generating a draft, if a model is configured, the **desensitization summary** will be sent to the current model. When there is no model, it is only organized locally. Don't say "exists on this machine" as "cannot connect to the Internet".

The data is collected only after the user clicks "Start Demonstration". Collection MAX is not operating the phone. There is a barrier-free floating layer at the top of the screen that says "Studying" or "Paused", and it can be paused, continued and ended. It uses the same window as the floating capsule and does not apply for notification permissions or "display on top of other applications". There can be notifications, but it is not the only outlet; it can also be stopped without notification permission. If this floating layer cannot be added, recording will not start. If the floating layer disappears midway, or the accessibility is turned off, the demonstration will be changed to stopped and will no longer be recorded, and the reason will be explained. It will not be collected when it is paused, not yet started, or when the application is restarted. After restarting, if the collection or pause last time was stopped, it will be recorded as stopped, and the user must click to continue again before collecting; when continuing, this floating layer must also be added first. When you switch to other applications or return to MAX, the floating layer is still there, and you do not need to stop on a certain page through the interface.

Events come from clicks, long presses, text changes, scrolling, and window switching that are already available in accessibility. Applications disabled in application access are not remembered. Continuous scrolling, continuous text changes in the same input box, and short-term repeated click merging. It is not assumed that an event is an action. Do not save full-screen images, videos, or full screen text.

Passwords, verification codes, card numbers, etc. will not be written into procedures, logs or skills; targets or corrections that hit sensitive filters will not be recorded. Steps without reliable nodes are marked as insufficient information and no coordinates are compiled. MAX Discard its own interface events to avoid contaminating the trajectory of the suspended layer. An entrance that has not been reached once cannot be written as "does not exist".

## Reviews and drafts

After the demonstration, you can change key steps and delete accidental touches. Only when the information is insufficient, you can’t explain what you ordered, and the window doesn’t recognize you, you ask for additional information. Sources are divided into observed, user-specified, and model-specified inferences.

The draft takes the existing five sections and `SkillDrafter.validate`, `source: demonstrated`, and the status is pending confirmation. If `skill_save` is not called, it will not be in the directory before being accepted, and the model cannot be read. After accepting, it is still a trial: the text indicates that the trial run has not been successful; if the entrance or preconditions are not visible in the current interface, the application will stop and return to normal viewing and inquiry.

After giving up, rejecting the draft, deleting the skill, or accepting it, the local track will be deleted. Only the merged steps remain in the trajectory, not the original events.

## Not done in this version

It will not be played back automatically before saving, so it will not be paid, sent or placed for verification. Do not write unverified as a successful test run.
