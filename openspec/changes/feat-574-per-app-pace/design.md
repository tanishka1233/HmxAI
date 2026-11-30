# Design: Operational cadence is overridden by application (#574)

## Context

Current link (explore conclusion):

```
设置›干活时›操作节奏（单选 快/标准/像人） FeatureFlags.operatingPace()（prefs "operating_pace"）
  └─ TaskRun.kt:699  pace = evalHooks.operatingPace ?: 设置值
       ├─ pace.appPacing() → AppPacing 实例（FAST→Off；STANDARD→正常两套 limits；HUMAN→全 CAREFUL limits）
       │    └─ PhoneCapability → AppDwell(pacing, pace=lambda)
       │         pace lambda = PlacePace.of(catalog.appPace(pkg))  ← App 知识 APP.md `pace: careful`
       │         CAREFUL → careful limits（停更久、按字数读、屏数上限 24、打字更慢）
       └─ pace.typing(placePace) → TypingPacing
```

Pain points: The careful list (8 built-in App) is invisible to the user and cannot be changed; when the global "fast" is `AppPacing.Off`, the careful judgment will be invalid; a single App cannot slow down/speed up independently.

Precedent: `AppAccessStore` (JSON file + StateFlow) is a per-app stored precedent; `AppAccessScreen` is a per-app list page precedent (`launchableApps` column App + search + ListRow/MaxDialog); `SettingsScreen` uses `SettingsPage` to enumerate routing subpages.

## Goals / Non-Goals

**Goals：**
- Each App can be independently set to fast/standard/human; if it is not covered, it will follow the global; the built-in careful list becomes the initial content of the list (visible and can be modified or deleted).
- The three things of staying, typing, and the upper limit of the number of screens of the mobile phone are analyzed according to the "effective gear"; the evaluation hook is prioritized and determined.
- The changes focus on core rhythm engine participation in app settings/wiring, and the web page (sitePace) does not change.

**Non-Goals：**
- No more detailed dimensions by task type/time period/network environment (issue can be specified later).
- Do not change the web page PagePacing/site careful Judgment.
- The rhythm of the gesture itself is not changed (GesturePacing The three levels are all human-like and orthogonal to this setting).

## Decisions

### D1: Effective gear analysis - "override value?: global", the snapshot timing is consistent with the global

Parsed once when the task starts: `effective(pkg) = overrides[pkg] ?: global`. Consistent with the global gear "effective from the next task", changing settings during a task will not affect the current task. When the evaluation hook is set to the gear overrides, it is considered empty (deterministic).

### D2: all three gears semantics are used per-app analysis, AppPacing instances are no longer deformed according to the global gears

The instances are unified `AppPacing.human(random)` (normal limits + careful limits in two sets), and the global gear is only entered into `effective()`:
- effective=FAST → The App does not stay (the engine's off), type Instant, and does not set an upper limit regardless of the screen;
- effective=STANDARD → PlacePace.NORMAL (normal limits);
- effective=HUMAN → PlacePace.CAREFUL (careful limits + reading time + slower typing).

Keeping the `AppPacing.Off` fast path when all members are FAST (global FAST and no overrides) behaves the same as today.
The alternative (preserving instance transformations of `OperatingPace.appPacing()`) is rejected: global HUMAN + single App override STANDARD cannot be expressed by a set of instances limits.

### D3: The upper limit of the number of screens is decoupled from "slow" - the upper limit only follows "cover as human"

Current situation: When global HUMAN is used, all App use CAREFUL limits, but only knowledge-careful App are subject to the screen counting limit. If effective=HUMAN are all mapped to PlacePace.CAREFUL, the global HUMAN will cause all App to suddenly be subject to the 24-screen upper limit (behavior regression). Therefore core split "tempo speed" and "screen restriction or not" into two input parameters:
- Rhythm: `AppTempo` (new three-state FAST/NORMAL/CAREFUL, only phone domain; `PlacePace` remains unchanged in two states and continues to be used on the web page side);
- Screen limit: `capped: (String) -> Boolean`, given by app layer to `overrides[pkg] == HUMAN`.

seed After capped only comes from user overrides, built-in 8 App presets HUMAN → the behavior is consistent with today's STANDARD; deleting presets means there is no upper limit (in line with "delete = follow the global").

### D4: storage SharedPreferences (JSON string), lazy seed

`FeatureFlags` Added `app_pace_overrides` (`{"pkg":"HUMAN",...}` JSON) to the same prefs file. When reading for the first time (the value is empty), `GuideCatalog.carefulApps()` (new query) is written and returned, and the knowledge is no longer searched during subsequent runs. The list is expected to be <20 items, prefs is enough; there is no AppAccessStore file storage (that one has a complex classifications structure, not here). Write operation `commit()` (consistent with the existing writing of FeatureFlags).

### D5: core Wiring remains compatible with default behavior

`TaskTools`/`PhoneCapability` The per-app pace parameter default values are still from App knowledge parsing (`AppTempo.of(skills?.appPace(pkg))`, capped have the same origin), core single test/CLI default path remains unchanged; `TaskRun` explicitly passes in the per-application parsing results. `AppDwell.pace` parameter type `(String) -> PlacePace` changed to `(String?) -> AppTempo` (FAST is expressed within the engine and no longer needs to be independent off lambda).

### D6: UI——Set subpage + add dialog box

`SettingsPage` Add `AppPace` and enter from the new entrance under the `DuringWorkScreen` operation rhythm group. The subpage reuses the form of AppAccessScreen: overwrite items ListRow (label + gear, click the four options Quick/Standard/Human/Delete), "Add" into MaxDialog (launchableApps + search, exclude covered items). New strings complete all 11 language directories.

## Risks / Trade-offs

- [App Knowledge will be added in the future careful App will no longer automatically enter the list of existing users] → issue The author explicitly accepts ("There will no longer be exceptions that users cannot override"); newly installed users will still seed have the latest list.
- [prefs JSON Handwritten/damaged parsing failed] → Parsing failure will be handled as empty (the next read will be seed again) without crashing.
- [AppDwell/AppPacing Signature changes affect existing single tests] → Synchronous changes to AppPacingTest/AppDwellTest use case semantics (tempo/capped), core full testing.
- [M3 RadioRow On some ROM adb cannot be clicked (AGENTS known pitfalls)] → Real machine verification is based on direct writing prefs + task behavior evidence, supplemented by UI screenshots.

## Migration Plan

No existing data migration: prefs No key is the first time seed. Rollback = Undo the commit, the extra keys in prefs are not read by anyone, and have no side effects.

## Open Questions

None - issue The acceptable range of simplification has been given, and this design covers its complete requirements (three levels, can be added, modified and deleted, built-in presets).
