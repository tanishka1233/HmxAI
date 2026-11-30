# Evidence collection timeline (real machine: Huawei Mate X2, TET-AN50, API 31, 2026-11-21)

| time | operation | result |
|---|---|---|
| 17:32 | `./gradlew :app:assembleDebug` Build debug package with changes | BUILD SUCCESSFUL |
| 17:33 | Verification before packaging: The latest running record is 2026-11-20 (no active tasks), screenshot confirms that the front desk is empty, chat homepage | Safe and operable |
| 17:33 | `adb install -r app-debug.apk` | Success; First launch the "Language Preference" guide, click "Don't set it up yet" to keep the original settings |
| 17:34 | Sidebar › Settings › Task running | A new row "Sandbox time limit for each task" appears after "Maximum running time of scheduled tasks", the value is the default **30 minutes** (Screenshot 01) |
| 17:34 | Click this line | Pop-up window title + description text + four radio options: 30 / 60 / 120 / 240 minutes (Screenshot 02) |
| 17:35 | Select "240 minutes" | The row value is written back as **240 minutes** (Screenshot 03); `run-as … cat shared_prefs/feature_flags.xml` displays `sandbox_budget_limit_minutes" value="240"` |
| 17:36 | Re-select "30 minutes" | prefs Return to `value="30"`, restore the device to default state, and exit settings |

The default behavior remains unchanged and guard mathematics (default/custom file rejection timing, message minutes, capTimeout clamping) are covered by `SandboxGuardTest` (core, 5 cases) and `FeatureFlagsSandboxBudgetTest` (app, 1 case); four sets of local full-scale tests are shown below.

## Local test (2026-11-21)

- `./gradlew :core:test`: All green (including 5 new cases of SandboxGuardTest)
- `./gradlew :core:cliTest`：OK
- `python3 -m unittest discover -s tools/i18n`: 12 cases OK; `python3 tools/i18n/translations.py check`: 3718 resources / 12 languages passed
- `python3 -m unittest discover -s tools -p 'test_pull_logs.py'`：OK
- `./gradlew :app:testDebugUnitTest`: All green (a 15s timeout flake in the first round TerminalHubTest.deletingProjectClosesSharedProjectTerminal, both individual reruns and the entire group of reruns are green, which has nothing to do with this change - the use case budget of 2s → 15s is a timing-sensitive item that the maintainer just adjusted in 3b513b1e)
- `./gradlew :app:assembleDebug :app:compileDebugAndroidTestKotlin` (consisting of CI app): Pass
- `./gradlew :core:relayTest` (Go group): BUILD SUCCESSFUL

## Device use cases

Not running (this change does not involve device use cases; the local machine instrumentation is unavailable due to barrier-free binding suspension, see AGENTS.md - the ROM state must be verified for two consecutive rounds and can only be cleared by restarting and the PIN lock adb cannot be unlocked).
