# Real machine inspection and evidence collection: sandbox storage gear setting (#774 follow-up)

Device: Huawei Mate X2 (TET-AN50, API 31); package: app-debug.apk (this branch is built on main 3ad11d66).
Confirm before the walk-through: the phone screen is not locked, MAX is in the homepage project list, and there are no running tasks (screenshot of 2026-11-22 07:28, /tmp is not included in the database).

## Timeline (2026-11-22 07:29–07:32)

| moment | step | result |
|---|---|---|
| 07:29 | `adb install -r app-debug.apk` Back to Settings › Task Run | Two new lines of settings appear: "Single upload file limit = 200 MB" "Single workspace limit = 4 GB", consistent with the default file → `01-defaults-200mb-4gb.png` |
| 07:30 | Click "Single upload file limit" | Four pop-up windows 200/512/1024/2048 MB, the subtitle states the applicable scope and default value → `02-attachment-dialog-tiers.png` |
| 07:30 | Select 1024 MB | Write back the row value "1024 MB" → `03-attachment-1024mb-set.png` |
| 07:31 | Click "Single Workspace Limit" | Four pop-up windows 4/8/16/32 GB → `04-workspace-dialog-tiers.png` |
| 07:31 | Select 16 GB | Row value written back "16 GB" → `05-workspace-16gb-set.png` |
| 07:31 | `run-as … cat shared_prefs/feature_flags.xml` | `attachment_file_limit_mb=1024`, `workspace_limit_gb=16` Place the order |
| 07:32 | The two rows are restored to 200 MB / 4 GB | The row value and prefs are returned to the default (`attachment_file_limit_mb=200`, `workspace_limit_gb=4`) → `06-restored-defaults.png` |

## Conclusion

- The default behavior has zero change: when not set, the two lines display 200 MB / 4 GB, which is consistent with the existing hard-coded value.
- Gear selection, row value echo, prefs disk placement, restoration of default full link normality (row value echo is evidence of the application's behavior of reading prefs, and does not rely on screenshot readings).
- The device is the user's daily machine. During the inspection, no tasks were running and no other App was touched.

Local test: `:core:test` `:core:cliTest` `:app:testDebugUnitTest` `relayTest` (Go) all green;
`python3 -m unittest discover -s tools/i18n`, `translations.py check` (3916 resources × 12 languages),
`test_pull_logs.py`, `:app:assembleDebug`, `:app:compileDebugAndroidTestKotlin` passed.
The device use case (connectedDebugAndroidTest) is not run by convention (native ROM accessibility bindings would hang, see AGENTS.md).
