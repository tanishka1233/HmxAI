## Why

The service step card on the call page will lose steps. Upstream 8bd0d661 modified `VoiceCallFeed.onTask(busy, lines)` every callback
Only the **last item** of `lines` is added to the card, and the production party delivers it through StateFlow. If the collector cannot keep up, the intermediate values will be merged and lost.
Of the multiple rows of new states accumulated between the two callbacks, only the last row can be added (the first round of this change has been fixed according to the "baseline difference").

2026-11-24 Upstream bbf2872d/17a30645/19c8ff89 Reconstruct this piece as a whole: `VoiceCallFeed` to
`onTasks(views: List<DeskTaskView>)`, the card step takes `(view.recent + view.line).distinct()` and then
There are steps in the card to recombine. After reconstruction, the new states of multiple rows in a single snapshot can all be uploaded, but residual gaps are left:
`recent` is a rolling window with only 3 items (`DESK_RECENT_LINES`). If the task output between two `desk.active` collections
If there are more than 3 different progress lines, the intermediate steps of rolling out of the window will still be lost; and each `DeskTaskView` snapshot comes with the ** full process
`steps` History** (up to `DESK_STEPS_MAX`=60 steps, `FrontDesk.updateView` accumulated one by one) has not been
`VoiceCallFeed` is used.

## What Changes

The card step source of `VoiceCallFeed` was changed from "`recent + line` (≤4 lines of window)" to "Snapshot of the entire text of `steps`
+ `recent + line` The complete history of any snapshot makes the steps on the card immune to the merge of the collector - no matter how many steps are lost in the middle
snapshot, the next snapshot received still carries the entire process. The package transplants the single test of the old API to the new API of `onTasks`, adding new coverage:
Intermediate steps will still be filled in from the entire history when the window rolls out. Existing progress will be carried over when the task is first uploaded. Repeated snapshots will not generate steps.

## Capabilities

### New Capabilities

- `voicecall-task-steps`: The status line collection contract of the service step card on the voice call page - each new occurrence in the snapshot
  All status lines must become steps (all lines in a single snapshot are collected, recent lines when the window rolls out are filled in from the whole process steps, and there are no new lines
  No steps are generated).

### Modified Capabilities

(None - `openspec/specs/` There are currently no voicecall related specifications. This repair is based on the new capabilities.)
