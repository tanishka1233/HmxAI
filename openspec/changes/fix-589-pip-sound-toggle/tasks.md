## 1. Silent ledger (AppMuter)

- [x] 1.1 `AppMuter` Add `muteAgain(packageName, user): Boolean` (directly `audio.mute`, move the key from `unmuted` back to `muted`, clear `early`; fail to leave `unmuted` for retry), and set `unmuted` to `StateFlow<Set<String>>` Exposed (updated at `unmute`/`muteAgain`
- [x] 1.2 `AppMuterTest` Supplementary example: After recovery and re-quieting, return to automatic management, after re-quieting `restoreAll` the ledger is still restored, if re-quieting fails, keep retrying, `userUnmuted` flow is updated with the operation

## 2. Task and takeover routing (TaskRun / Takeover)

- [x] 2.1 `TakeoverPort` Add `muteAgain(packageName)` (TaskRun Anonymous implementation of direct adjustment `p.audio.muteAgain`), `Takeover` Add symmetrical `muteBack(): Boolean`
- [x] 2.2 `TaskRun.unmute()` is changed to `togglePipSound()`: target key ∈ `unmuted` → go to "quiet again" (take over `Takeover.muteBack()`, otherwise `p.audio.muteAgain`), otherwise maintain the existing recovery path
- [x] 2.3 `TaskRun` exposes `pipSoundOn: StateFlow<Boolean>` (`combine` target App flow and `userUnmuted` flow; when taking over, the taken-over package shall prevail), TaskService is provided externally according to the tasks in the display

## 3. Small window UI and copywriting

- [x] 3.1 `AgentPip` Sound button status: `soundOn: Boolean` parameters, when restored, the icon/text is "mute" (`pip_mute`), click to adjust `onToggleSound`; ChatViewModel/ChatScreen/MainActivity press `frames`/`pipInput` Same wiring
- [x] 3.2 Added `pip_mute` copywriting and synchronized 8 language directories (values, zh, b+zh+Hant, ko, fa, in, ar, pt)

## 4. Verification

- [x] 4.1 `./gradlew :app:testDebugUnitTest` (AppMuter new use cases and existing full green) + `:app:assembleDebug` build
- [x] 4.2 Real device verification: automatically mute the task → restore the sound in the small window → press mute again (appops/dumpsys to collect evidence) → restore the ending; save screenshots and timeline `openspec/changes/fix-589-pip-sound-toggle/evidence/`
