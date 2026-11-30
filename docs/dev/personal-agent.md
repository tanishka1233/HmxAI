# Personal Assistant Mode (First Edition)

A fixed entrance is located above "New Conversations" in the sidebar and opens a long-term retained personal main conversation. "Open personal assistant on startup" can be turned on in settings. Chat inherits the main model in the model settings, and execution tasks inherit approval, takeover, resource queuing, and run recovery from MAX. Take the initiative to contact us for follow-up.

## message and execution

- `core/personal/PersonalAgent.kt` is a testable coordinator that uses the existing ChatModel protocol. The model call comes from the host model source, and the usage is recorded as usual.
- The main chat uses a separate receiving queue and does not occupy TaskCenter execution quota. New text is immediately recorded in the main session, and the next batch is consumed after the current reply is processed; continuous input will not automatically become a background task interruption.
- Models provide delegate_task, revise_task, cancel_task, remember, recall_history. Delegate only when the action request is clear; modify the corresponding task only when the supplement is clear; keep chatting for general discussions.
- Save the task with independent conversationId before delegating, and then call TaskService. Background tasks can be queued due to resource constraints, and the main chat can still be replied to.
- Revise and stop accepting taskId which only accepts personal assistant registration. The main chat does not take the equipment tool directly. Take over, confirm, and answer by opening the original task page through the task card.
- Deduplication is delegated repeatedly in the same round, and a startup failure clearly indicates failure; process restart does not automatically replay actions that may have been performed.
- PersonalRuntime Recover progress and results from task status and original dialogue results. The final state and the delivery mark are placed at the same time, and repeated refreshes will not result in repeated transmission. Delayed generation of stop commits updates the same message.

## continuity and storage

`files/personal/main-v1.json` Use Android AtomicFile atomic writes to save original messages, task correspondences, summaries, and coverage boundaries. This main session will still be used after reopening or restarting, and the summary will not delete the original text. If the read fails, the original file backup will be retained and a prompt will be displayed.

Longer history is organized into rolling summaries, recent intervals are retained for pick-up, and history is limited by model context budget. recall_history Search by keyword from the complete original text. Navigate directly to the latest messages when opening a chat, rendering older messages on demand. The first read will still parse the entire local log file.

Long-term facts and preferences are stored in existing encrypted memory, respecting the master switch. Writing is allowed only when the user explicitly requests to remember it, with the true source of the original words attached, and continues to be filtered for sensitive information. Model settings and memory management reuse existing pages.

After the process is killed, the unfinished main chat reply will be marked as interrupted when it is opened next time, and the round with action will not be automatically retried. Execution tasks continue to use the existing recovery mechanism; there is no commitment to stay online or to continue running from the device midway.

## native interface

- PersonalAgentScreen Use floating avatar and original chat input box, support press and hold to speak and keyboard to send. Assistant replies are rendered using Markdown and support tables.
- Nodding the icon opens mission, memory and skill pop-ups. The execution progress is concentrated under the avatar. Click on the progress to open the task details.
- When performing a mobile task, the mobile phone screen is displayed on the right side of the avatar. Click to zoom in, and the bottom progress bar is on the far right by default. Drag to the left to rewind, drag to the far right or click "Return to real time" to continue following the task. Replay of completed tasks can be opened from the task details.
- Playback uses a low frame rate JPEG sequence with at least 500 milliseconds between samples. The files are saved in the application private directory, and the total limit of all playbacks is 100 MB. Prioritize the oldest non-recording playbacks.
- Route.Personal and fixed sidebar entrance; original independent dialogue retained.
- Go to the original task page for task details to view the complete process, approve or take over; return to the personal assistant and it will still be the original main session.
- Stop targeting acts on the selected task, and other execution controls follow the state actually supported by the task page.
- The newly added interface copywriting is mainly in Chinese; multilingual copywriting and streaming display can be polished later.

## Verify

Core test coverage: normal chat and history continuation, chatting after delegation, revised attribution, duplicate delegation deduplication, unknown taskId rejection, continuous input, restart without replay, model-free error reporting truthfully, stop without false positive success, summary without deletion of the original text, stop delegation without repeated delivery.

There are also regression tests for ChatViewModel, playback storage, preview and dragging timeline. Script model testing, simulator interaction and real model real machine experience are respectively accepted.
