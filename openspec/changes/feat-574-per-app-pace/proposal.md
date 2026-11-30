# Operation rhythm supports setting individually by application (#574)

## Why

"Operation rhythm" only has one global level (fast/standard/human-like), and App knowledge also has a list of `pace: careful` that users cannot see and cannot change (8 built-in App): App with strict risk control are speeded up under the global "fast", and users cannot individually slow down or speed up a certain App. issue #574 requires that this hidden judgment be turned into a visible, editable, and revocable per-application list, and the unlisted App will follow the global list.

## What Changes

- Added coverage based on application operation rhythm: each App can be independently set to "Fast/Standard/Human", and the uncovered App follows the global gear; effective gear = coverage value ?: global (snapshot at the start of the task, consistent with the existing "effective from the next task").
- The 8 App built-in `pace: careful` are preset to "like people" when the list is first initialized. Afterwards, the App knowledge pace will no longer be checked when running (deleting the preset item will return to following the global, and there will no longer be exceptions that cannot be overridden by users); the pace judgment of site knowledge (web pages) remains unchanged.
- Settings › While working › A new "Settings by application" entry is added under the operating rhythm: the list displays the current gears of each App, which can be added (selected from the installed App, with search), can be changed, and can be deleted.
- core The rhythm engine supports three states by application: fast = the App does not stay, type once and write, no upper screen limit; standard/human = existing normal/careful stay and type. The upper limit on the number of screens (page_limit gate) only follows "cover as icon" - the global icon no longer implicitly adds an upper limit to all App (maintaining the status quo: the upper limit is only for App that limits browsing speed).
- The evaluation hook maintains determinism when setting the operating rhythm: ignore overrides by application and execute everything by hook gear.

## Capabilities

### New Capabilities

- `per-app-pace`: According to the application analysis operation rhythm - covering storage and initialization, effective gear/upper limit determination, synthesis rules with global gears and evaluation hooks.

### Modified Capabilities

(No existing specification catalog, not applicable.)

## Impact

- core: The pace input parameters of `AppPacing`/`AppDwell` are changed from `PlacePace` to separated by application three-state + upper limit judgment (`PlacePace` itself does not move, and the web page side is not affected); `PhoneCapability`/`TaskTools` adds corresponding transparent transmission parameters; `GuideCatalog` adds careful App List query; `OperatingPace` Added typing rhythm assistance by gear.
- app: New overlay storage (SharedPreferences), `TaskRun` three connections are changed to parsing by application, new entry in the settings page and sub-page by application, new string ×11 languages.
- Behavior changes: App covered with "Like a person" under global "Fast" will be slowed down (exactly what issue wants); App New knowledge careful App will no longer automatically enter the list of existing users (issue explicitly accepts it).
