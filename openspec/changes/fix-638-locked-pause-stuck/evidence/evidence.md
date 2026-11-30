# #638 Lock screen pause stuck - verification and evidence collection

## Unit testing (proof of fix)

`./gradlew :core:test :core:cliTest :app:testDebugUnitTest` All green (2026-11-16).
`LockStateTest` 5 use cases have been completed, including:

- `screenOnAndUnlockSeenWithoutAnyBroadcast` (new, #638 minimum recurrence): turn off the screen and lock the start,
  SCREEN_ON / USER_PRESENT If no one comes, the screen will be polled to read (`reads > dark`) when the screen is off.
  The system status will light up and the screen will be released within two tick of gate after unlocking. The old code failed at the first step of the use case
  (Screen-off snapshot interactive=false blocks polling, reads does not grow).
- `staleLockedHealsOnSubscribe` (new): Reread immediately after the subscription starts. Missing unlocks do not need to wait for the first 500ms.
- `unlockSeenWithoutAnotherBroadcast` (renovation): Remove the assertion "Do not read when the screen is off", USER_PRESENT comes first
  But while the device is still locked, polling continues until deviceLocked=false.
- `unlockSeenWhenKeyguardClearsBeforeDevice`, `noReadsWithoutSubscribers` (existing, not returning).

## Real machine return (no return certificate)

Huawei Mate X2 (TET-AN50, HarmonyOS 4.2 / API 31), this branch debug package, real model glm-5.3-flash,
The task is injected via "Computer Connection" API (run 20261116-090428-bdn5xo):

1. The phone screen turns off when the task is created (the power button turns off the screen and the PIN lock delay is not reached) → about 10 seconds later the task API status `paused`
   ——The path to pause when the screen is turned off and pressed "Lock" is normal (`!interactive` judgment, the changes are not touched).
2. The power button lights up the screen → the task API status returns to `running` without any manual intervention;
   `dumpsys window` The focus window is `com.android.settings.HWSettings` - continue to operate the phone after the task is resumed
   (events.jsonl The first few steps are to open the settings). **Pause when the screen is off → Automatically continue when the screen is on, with the link intact. **
3. After that, the task was tried repeatedly in the "Return to Desktop" step (the navigation bar search failed, and the shell command was rejected), which was a model capability issue.
   It has nothing to do with this change. It will be canceled after the verification purpose has been achieved (`run-090428-events.jsonl` and the entire process will be kept on file).

Limitation: This machine has a PIN lock and adb cannot be unlocked. The end-to-end link of "lock screen → enter PIN to unlock → automatically continue" cannot be completed on this machine.
(This ROM briefly turning off the screen does not trigger the PIN key lock. The actual test above is the screen off/on screen variant); this scene is composed of
`screenOnAndUnlockSeenWithoutAnyBroadcast` Deterministic coverage with virtual clock (recovery even if all broadcasts are lost).

Screenshot `01-task-running-after-resume.png`: Restore the running chat interface (status interpretation is based on the API/ event flow).

## process record

- During the verification, a pitfall in the local test environment was discovered and fixed: when doing experiments by replacing App with providers.json, the application will be running
  Overwrite provider-keys.json and discard provider keys that are not in the current configuration - **replacing providers must be accompanied by
  provider-keys.json Backup/restore** together, otherwise the real model channel reports "API Key invalid".
  (This pit has nothing to do with this PR and has been recorded in the local AGENTS.md process.)
