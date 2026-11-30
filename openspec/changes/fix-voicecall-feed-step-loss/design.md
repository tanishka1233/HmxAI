## Context

Link after upstream 2026-11-24 reconstruction (bbf2872d/17a30645/19c8ff89):

- `FrontDesk.updateView` (`core/.../frontdesk/FrontDesk.kt`) maintained one by one according to the task status flow
  `views: StateFlow<List<DeskTaskView>>`: `recent` for each task are the last 3 different progress lines
  (`DESK_RECENT_LINES`=3, rolling elimination), `steps` is every step in the whole process
  (`DeskStep(text, atMs)`, up to `DESK_STEPS_MAX`=60, appended at the end).
- `VoiceCallController` in `callScope` `desk.active.collect { feed.onTasks(it) }`——
  StateFlow When the collector cannot keep up, the intermediate snapshots will be merged and lost.
- `VoiceCallFeed.onTasks`/`withTask` (`VoiceCallFeed.kt`): Card step
  `steps(view) = (view.recent + listOfNotNull(view.line)).distinct()`, click on the steps already in the card
  `!in` Remove overlap and merge. Multiple rows can be collected in a single snapshot; however, the `recent` window only has 3 rows, and the task output is between two collections.
  When there are more than 3 different progress lines, the lines that rolled out of the window no longer appear in any collected snapshots and are permanently lost on the card -
  Although the `steps` field of each snapshot always carries the full history.

## Goals / Non-Goals

**Goals:**
- The card step is immune to "the collector merges and loses the snapshot": the entire process `steps` that comes with the snapshot shall prevail, no matter how many times it is lost
  Intermediate snapshot, the steps on the card are consistent with the front-end ledger.
- When a task is added to the card for the first time (it is already in progress when the call starts, or the first snapshot is collected after the order is dispatched), the card directly brings the existing
  All progress.
- Retain the existing behavior: multiple rows in a single snapshot `recent + line` are still stuck; repeated snapshots do not generate steps;
  The baseline semantics of `ignored` that have been closed and the old tasks are not stuck remain unchanged.

**Non-Goals:**
- Do not change the `recent`/`steps` maintenance of `FrontDesk` (the window behavior is the display contract of the front desk, and the card side uses the entire history
  i.e. immune to merging).
- The collection wiring of `VoiceCallController` will not be changed, the number of step cards will not be capped, and the rendering style will not be changed.

## Decisions

1. **The source of the step is changed to "steps takes priority throughout the whole process, recent + line takes care of everything". **
   `steps(view) = (view.steps.map { it.text } + view.recent + listOfNotNull(view.line)).distinct()`。
   `distinct()` maintains the order of first appearance, `steps` itself is appended in order of occurrence, and the order is naturally correct; `recent + line`
   Leave it as a cover to cover `steps` unrecorded forms (such as `line` that are not in the moving stage. Downstream `withTask`
   `card.steps + seen.filter { it !in card.steps }` Remove duplicates and keep the logic unchanged.
2. **Do not make differences on the card side. ** The baseline difference of the old solution is designed for "snapshot with window only"; after the snapshot has the entire history,
   The difference degenerates into a redundant state (the baseline failure also needs to be dealt with), and it is simpler and stronger to directly remove all overlaps.
3. An upper limit of 60 steps for **`DeskTaskView.steps` is acceptable. ** For extremely long tasks with more than 60 steps, the oldest step will be in the foreground.
   The choice of the ledger itself only needs to be consistent between the card and the ledger.

## Risks / Trade-offs

- The first time you add the card, all the steps will be taken: extremely long tasks will have full steps the moment you add the card (the old implementation only takes ≤4 lines). This is
  A direct corollary of "no missing steps", and UI only displays the latest two steps, so there is no visual burden when the card is full.
- `view.steps` If the semantics are changed by the upstream in the future (such as changing it to a summary), `recent + line` will still have the bottom line and the behavior will degenerate into
  The current situation will not be worse.
