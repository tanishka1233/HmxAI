# fix-voicecall-feed-step-loss Evidence collection timeline

Date: 2026-11-23. The device is not connected (USB is not plugged in). This round of verification is JVM single test level, without real machine walkthrough.

## Positioning (code review)

- Defect introduction: 8bd0d661 "The voice call page is revised to a conversation flow" (Incorporated on 2026-11-23, not released yet).
- `VoiceCallFeed.onTask` (change lines 44–70): only replace `lines.lastOrNull()` with `lines != taskBaseline`
  Add as one step. When multiple rows of new state are accumulated between callbacks, all but the last row are lost.
- Trigger mechanism: `VoiceCallRoute.lines` is StateFlow; `VoiceCallController:312` is used
  `combine(route.busy, route.lines)` is collected in `callScope` of `Dispatchers.Default`. StateFlow
  Merge and discard intermediate values ​​for collectors that cannot keep up (official document semantics), audio/protocol/status collection competes with the pool during the call,
  `combine` After the collection coroutine missed a `_lines` update within the rescheduling window, `onTask` one callback carries multiple rows.
- Contract basis: `VoiceCallFeed` type document "Service:...add one step for each new line of status that appears."

## Red and green control (JVM single test,:app:testDebugUnitTest --tests VoiceCallFeedTest)

The new test is run on the old implementation first (`git stash` drops the fix for VoiceCallFeed.kt):

```
VoiceCallFeedTest > front eviction in the rolling window keeps the diff on new lines FAILED
VoiceCallFeedTest > steps are not lost when several status lines land in one update FAILED
8 tests completed, 2 failed
```

Fully restart after recovery and repair:

```
BUILD SUCCESSFUL in 6m 15s
```

test-results XML Confirm that all 8 use cases are executed (including 3 new ones):
partial user speech…/ a repeated update with no new lines adds no step / the feed keeps only
the latest items / blank text is ignored / a task card collects new status lines… / front
eviction in the rolling window… / steps are not lost when several status lines land in one
update / assistant draft grows in one bubble…

## Full verification

- `./gradlew :core:test :core:cliTest :app:testDebugUnitTest` → BUILD SUCCESSFUL（6m 5s）。
- `./gradlew :app:assembleDebug` → BUILD SUCCESSFUL (1m 30s, product 153,099,186 bytes).
- relayTest (Go) and i18n/python checks are not run locally and are left to PR CI; this change does not touch the string and protocol layers.
  Expectations are irrelevant.

## Not done

- Real phone call walkthrough (without equipment). Step card rendering `steps.forEachIndexed` has no progressive animation dependency, UI behavior
  The change is only "when multiple lines appear simultaneously in one callback", there is no change in the interaction surface.

## 2026-11-25 rebase Transplantation (after upstream reconstruction)

### event

- PR #822 Based on a40f6a98; upstream 2026-11-24 bbf2872d/17a30645/19c8ff89 Refactor VoiceCallFeed to
  `onTasks(List<DeskTaskView>)` model, PR becomes dirty (the same issue as PR #833 of kkkaqi is also dirty).
- rebase to origin/main (6d364993), VoiceCallFeed.kt conflict: old API `onTask(busy, lines)` no longer exists.

### Residual defect characterization (code review)

- New model `steps(view) = (view.recent + listOfNotNull(view.line)).distinct()`: Multiple rows in a single snapshot are now available
  Collect them all; but the `recent` window only has 3 items (`DESK_RECENT_LINES`), and the task output between two `desk.active` collections
  When there are more than 3 different progressions, the rows that rolled out of the window no longer appear in any collected snapshots and are permanently lost on the card.
- `DeskTaskView.steps` The entire history (≤60 steps) is maintained item by item by `FrontDesk.updateView` and carried with each snapshot.
  But VoiceCallFeed is not used.

### Repair

- `steps(view)` is changed to `(view.steps.map { it.text } + view.recent + listOfNotNull(view.line)).distinct()`;
  Delete the old model `newSince` difference; openspec planning product (proposal/design/tasks/spec) and change it to the new plan simultaneously.

### Verify

- `./gradlew :app:testDebugUnitTest --tests '*VoiceCallFeedTest*'` → BUILD SUCCESSFUL (9 use cases are all green,
  3 new items including transplantation: `a step that scrolled out of the recent window is still kept from the full history`,
  `a task first seen mid-run seeds its card with the steps it already has`、
  `a repeated update with no new lines adds no step`）。
- Full `:core:test :core:cliTest :app:testDebugUnitTest`: 3 failed - `StringResourcesTest.otherLanguagesMatchEnglish`
  (values-ja is missing key), `VolcRealtimeAgentToolsTest.aNoticeEndsSpokenOnlyWhenItsResponseFinishes`,
  `DocsConsistencyTest.docsMentionOnlyThingsThatExist` (architecture.md refers to the non-existent NeedStatusCard).
  The three also failed in the clean origin/main (6d364993) workspace, and the upstream main itself check-runs is
  app/cli/core Three items failure - all main are red and have nothing to do with this branch (this branch diff only VoiceCallFeed,
  Its tested with openspec documentation).
- `:core:cliTest` Rerun alone → BUILD SUCCESSFUL.

### real machine

- Not done (this round is a conflict resolution transplant, and the semantics of the changes are the same as those in the first round: there are extra completed step lines on the card, and the rendering path remains unchanged).
