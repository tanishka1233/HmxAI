# Task: Operational cadence per application override (#574)

## 1. core: The rhythm engine supports three-state and screen-limited separation by application.

- [x] 1.1 Add `AppTempo` (FAST/NORMAL/CAREFUL, `of("careful")` analysis), put `core/cap/phone`; `AppPacing.noteAction`/`capReached`'s pace input parameter is replaced with tempo + capped Judgment (FAST does not record the stay; only capped screen counting/limiting), keep Off fast path
- [x] 1.2 Replace `pace: (String) -> PlacePace` of `AppDwell` with `tempo: (String?) -> AppTempo` + `capped: (String) -> Boolean`; `before` is directly equivalent to FAST.
- [x] 1.3 `PhoneCapability`/`TaskTools` Transparently transmit new parameters, the default value is still from App Knowledge analysis (`AppTempo.of(skills?.appPace(pkg))`, capped have the same origin)
- [x] 1.4 `OperatingPace` Added typing rhythm assistance by pressing tempo (FAST→Instant, CAREFUL→CAREFUL typing); `GuideCatalog` Added `carefulApps()` (built-in pace=careful of App package name list)
- [x] 1.5 core Single test: AppPacing/AppDwell's FAST is not equal, CAREFUL+capped counts the screen and limits the screen, NORMAL does not count the screen; GuideCatalog.carefulApps returns 8 built-in package names; rewrite existing use cases affected by signatures

## 2. app: Cover storage and task wiring

- [x] 2.1 `FeatureFlags` Add `appPaceOverrides()` (prefs JSON, when empty seed `GuideCatalog.carefulApps()`→HUMAN and place the order), `setAppPace(pkg, OperatingPace?)`; if analysis fails, press empty to restart seed
- [x] 2.2 Added pure function analysis `effective(pkg)=overrides[pkg]?:global`, `capped(pkg)=overrides[pkg]==HUMAN`, and all-member FAST judgment (for single testing and TaskRun to share)
- [x] 2.3 `TaskRun` Three connections: `appPacing` (all members FAST→Off otherwise human(random)), `appPace` (tempo/capped (press analysis), `typing` (press effective); when the evaluation hook is set to a gear, overrides is regarded as empty
- [x] 2.4 app Single test: analysis function coverage/global/upper limit/all branches, seed first placement and damage rollback

## 3. UI: Set entry and apply sub-page

- [x] 3.1 `SettingsPage` Add `AppPace` routing; `DuringWorkScreen` Add "Press Application Settings" entry line under the operation rhythm group
- [x] 3.2 `AppPaceScreen`: Coverage item list (label + gear), four-selection dialog box (fast/standard/like person/delete), add dialog box (launchableApps + search, exclude overwritten)
- [x] 3.3 New string completion values and all 11 language directories

## 4. Verification and closing

- [x] 4.1 Local full test: `./gradlew :core:test :core:cliTest :app:testDebugUnitTest`
- [x] 4.2 Real machine verification: global speed + a certain App covering the image of a person, the App step interval is obvious/the rest is fast; the task under the file change is not accidentally affected by the screen upper limit; evidence collection evidence/
- [x] 4.3 Submit (Chinese submission information), push fork, establish PR association #574, etc. CI passed
