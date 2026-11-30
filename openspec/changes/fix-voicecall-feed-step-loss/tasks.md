## 1. Repair the step source of VoiceCallFeed (first round: baseline difference; after 2026-11-24 upstream reconstruction: switch to the full process steps)

- [x] 1.1 (First round, submitted with db9877ff) `VoiceCallFeed.onTask` was changed to "Longest Overlapping Suffix Difference" to complete
  All new lines - upstream 2026-11-24 After refactoring (onTasks/DeskTaskView model) this API no longer exists.
- [x] 1.2 (ported) `VoiceCallFeed.steps(view)` changed to
  `(view.steps.map { it.text } + view.recent + listOfNotNull(view.line)).distinct()`，
  The card step is based on the entire history of the snapshot and is immune to the collector's merge; `withTask` removes overlaps and merges with `ignored`
  Baseline semantics unchanged; removed `newSince` differential auxiliary for old models.
- [x] 1.3 Update `VoiceCallFeed` Related documentation comments are consistent with the implementation.

## 2. Unit testing (VoiceCallFeedTest, migrated to onTasks API with upstream refactoring)

- [x] 2.1 The output exceeds the recent window (3 items) between two collections: the intermediate step of rolling out of the window is still from
  The snapshot is steps completed (lost before repair).
- [x] 2.2 When the task is first uploaded, the snapshot has taken progress: the card is directly opened with the full steps (before the repair, there was only recent+line).
- [x] 2.3 Regression: Repeated snapshots do not generate steps; multiple rows in a single snapshot are all collected, and the final rows are also included (existing use cases in the upstream
  Continue to pass).

## 3. Verification

- [x] 3.1 (First round) `./gradlew :app:testDebugUnitTest --tests '*VoiceCallFeedTest*'` All green.
- [x] 3.2 (First round) Local full `:core:test :core:cliTest :app:testDebugUnitTest` passed.
- [x] 3.3 (Transplantation round) rebase Rerun the above test after reaching the latest main; rebase events and results appended
  `evidence/evidence.md`。
