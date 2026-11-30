## ADDED Requirements

### Requirement: Overlay operation rhythm by application

Users can specify the operating rhythm gear (fast/standard/human) for a single App in the settings. When the task is running, the effective gear SHALL of each App is "the coverage value of the App, or the global gear if there is no coverage", and is parsed once at the beginning of the task (consistent with the existing semantics of the global gear "taking effect from the next task").

#### Scenario: Override takes precedence over global

- **WHEN** The global operation rhythm is "standard", and the user overwrites a certain App as "like a person"
- **THEN** In the task, the App should be executed according to the "human-like" staying and typing rhythm. The other App not covered should still be executed according to the "standard"

#### Scenario: Delete the override and return to following the global

- **WHEN** The user deletes the overlay of a certain App, and the global gear is "Fast"
- **THEN** This App will be executed by pressing "Quick" in subsequent tasks, and there will no longer be any separate rhythm

### Requirement: Built-in careful list as the initial content of the list

When initializing for the first time by application list, SHALL presets the built-in App marked `pace: careful` in App knowledge to "like a person". After initialization, the rhythm judgment of mobile phone operation SHALL only looks at the application list and global gear, and no longer queries App knowledge pace at runtime; the pace judgment of site (web page) knowledge is not affected.

#### Scenario: Use the preset built-in list for the first time

- **WHEN** By-app list has never been initialized (stored empty)
- **THEN** After initialization, built-in careful App (8 including WeChat, Xiaohongshu, Douyin, etc.) appear in the list and the gear is "Like a person", and the behavior is the same as before presetting

#### Scenario: After deleting a preset, it will no longer be pulled back by knowledge.

- **WHEN** The user deleted a preset override of careful App, and the global value is "Standard"
- **THEN** The App is enforced by global "standards" even though App knowledge still marks it careful

### Requirement: Per-application semantics of fast gears

When the effective gear of a App is "Fast", the App SHALL does not pause between actions, type once and write, and does not set an upper limit on the number of screens; when "Like a person" SHALL press careful to pause (longer, read by the number of words, type slower) and set the upper limit of the number of screens; "Standard" presses the normal pause. Global "fast" no longer causes App overridden by "human-like" to lose slowdown.

#### Scenario: Global fast coverage still slows down like human App

- **WHEN** The global operation rhythm is "fast", and a certain App overlay is "like a human"
- **THEN** The App press careful to stay and execute the typing rhythm, the other App do not stay

#### Scenario: The upper limit on the number of screens only depends on the coverage.

- **WHEN** Globally "human-like" without any coverage
- **THEN** All App press careful to stay and type, but only the App covered with "like a person" will be counted and subject to the upper limit (consistent with the current situation: the upper limit is only given to App that limits browsing speed)

### Requirement: Setting interface by application

Settings › While working › Under the operating rhythm SHALL provides the "Settings by application" entrance: the list displays the current gear of each covered App, and supports adding, modifying gears, and deleting coverage from the installed App (with search); unlisted App indicates that it follows the overall situation.

#### Scenario: Modify the gear and write it immediately

- **WHEN** The user changed a certain App from "Like a person" to "Fast" in the application list and confirmed
- **THEN** The list display is updated to "Quick". From the next task App, press "Quick" to execute

### Requirement: Evaluation hook remains deterministic

When the evaluation/acceptance hook sets the operation rhythm, SHALL ignores the application override, and all App executes according to the hook gear.

#### Scenario: Review coverage by application list

- **WHEN** The evaluation hook sets the operation rhythm to "fast", and the user presses the application list to have "like a human" overlay
- **THEN** All App in this evaluation run press "Quick" to execute
