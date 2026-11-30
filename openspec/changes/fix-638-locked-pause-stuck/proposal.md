# Proposal: Lock screen pause is no longer stuck - polling self-heals when broadcast is lost (#638)

## Why

#638: After the task stops at "Waiting for you to unlock the phone", the user turns on the screen, unlocks the phone, and uses the phone normally. The pause banner does not disappear for 1 hour.
The promised "automatically continue after unlocking" does not take effect, and there is no "continue" on the interface, so resending can only be stopped. The root cause is deterministic:
The polling guard of `DeviceStateWatcher.LockState` uses the last snapshot to judge `interactive && locked` before re-reading.
After the screen is turned off, the snapshot stops at interactive=false. The code comment clearly stipulates "Do not read when the screen is turned off, wait for SCREEN_ON"——
Recovery is completely bet on the two broadcasts SCREEN_ON / USER_PRESENT; ROM (HyperOS / Android 17, etc.) misses any broadcast,
`locked` is permanently stuck at true, and no event will trigger rereading afterwards. Transient false alarm on `isDeviceLocked` on this ROM
(~50 seconds after recovery before being caught) It will also get stuck in the current situation because no one can correct it.

## What Changes

- `LockState` The polling guard was changed from "reread when the screen is on and locked" to "reread when it is locked" (screen off is also a type of lock):
  As long as the last read is locked, press 500ms to continue re-reading the system status, and the unlock will be restored immediately after reading;
- When someone starts subscribing to this state, it will be reread immediately (without waiting for the first 500ms), and the old state will heal itself immediately;
- Updated comments and `LockStateTest`: The original agreement of "Don't read when the screen is off, wait for SCREEN_ON" is invalid.
  Added a new regression use case "All broadcasts are lost (SCREEN_ON / USER_PRESENT none come), the task will continue automatically after turning on the screen + unlocking".

Unchanged: suspension judgment semantics (still `!interactive || deviceLocked`), suspension copywriting, unattended unlocking path,
Other reasons for suspension (moved away/assistant disconnected/user working on the page).

## Capabilities

### New Capabilities
- `device-lock-pause-recovery`: After the task is suspended due to screen shutdown/lock screen, how to detect the recovery and automatically continue (without relying on broadcasting).

### Modified Capabilities

(None - This change does not change any other requirements of the existing specification.)

## Impact

- Code: `app/src/main/java/com/wangzan101/mika/task/DeviceStateWatcher.kt` (`LockState` polling and comments only).
- Test: `app/src/test/java/com/wangzan101/mika/task/LockStateTest.kt` (change 1 use case, add 2 new cases).
- Cost: Two more system queries every 500ms when the screen is off and someone is waiting (isInteractive local cache, isDeviceLocked one binder call),
  It only occurs during "task paused waiting to be unlocked" and is acceptable.
- Risk: Pause under true lock screen will be delayed by at most one polling cycle (≤0.5s), with no functional impact; if ROM is `isDeviceLocked`
  If it returns to true continuously (rather than instantaneously) when it is unlocked, this repair will not solve it and requires separate arbitration by the maintainer - as stated in PR.
