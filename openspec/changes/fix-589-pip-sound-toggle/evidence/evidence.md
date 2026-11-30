# #589 Real device verification timeline (Huawei Mate X2, HarmonyOS 4.2, API 31)

## environment

- Build branch `fix/589-pip-sound-toggle` @ 143e6576 (22 files +171/−25, including all fixes), debug package is installed on real machines.
- The task was submitted via USB connection channel `POST /api/v1/tasks`: **Open Huawei Music to play daily recommended songs, and keep playing without stopping** (run `28846183-…`).
- The sound switch is triggered by debug-only temporary broadcast `TaskRun.togglePipSound()` (same entrance as the pip button; the temporary code has been removed after verification and does not enter PR).

**Why broadcast instead of clicking buttons**: During the task operation on the virtual screen App, the system input focus is held by the virtual screen display (`mFocusedWindow=com.huawei.music`, display 94), `adb shell input tap` are all routed into the virtual screen, and the overlay of the main screen MAX window cannot receive injection; `input` None `--display` argument (API 31), `sendevent` was rejected by ROM (Permission denied). This is an environmental limitation of the device and has nothing to do with the fix itself; the button click link (`AgentPip` → `ChatViewModel.togglePipSound` → `togglePipSoundIn` → `TaskRun.togglePipSound`) is overridden by `ChatViewModelTest`.

## appops Timeline (PLAY_AUDIO of com.huawei.music)

| moment | action | appops | conclusion |
| --- | --- | --- | --- |
| T0 | Task to open Huawei Music (automatic mute takes effect) | `ignore` | Prerequisite established |
| T1 | Trigger sound switch (1st time, should be restored) | `Default mode: allow` | Resume ✓ |
| T2 | Trigger the sound switch (for the second time, it should be muted again) | `ignore` | **Reverse mute ✓** |
| T3 | Trigger the sound switch (3rd time, should be restored) | `Default mode: allow` | Can be repeated ✓ |
| T4 | Cancel task and wrap up `restoreAll` | `Default mode: allow` | Finish and restore ✓ |

logcat There is no `could not restore/mute again` failure log in the whole process.

Another round of independent tasks (`c2d97c75-…` opening the Huawei Music homepage) also verified T0 automatic muting (`ignore`) and T4 finishing restoration (`allow`).

## Single test

- `AppMuterTest` Added 4 new cases: after recovery, return to automatic management, and end and still restore; the home screen is visible but still remains (explicit intent takes precedence); if recovery fails, the recovery state can be retried; `userUnmuted` The stream is updated with the operation.
- `./gradlew :app:testDebugUnitTest :app:assembleDebug` is all green; `:core:test` is all green (without touching core).

## Screenshot (saved locally, not published with PR)

- `mika-pip2.png`: The small window that expands while the task is running, the "Restore Sound" button in the upper left corner (previous behavior: press once to restore, press again to have no effect).
- `mika-tk2.png`: Preview automatically expanded when waiting for takeover (this layout has no control buttons and is used for positioning during verification).
- `evidence-running.png`: Home screen status during verification.
