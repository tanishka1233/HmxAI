# Design: LockState Polling self-healing (#638)

## Context

`DeviceStateWatcher` Provide a `StateFlow<Boolean>` for the home screen "inoperable (screen off or locked)":
Broadcast (SCREEN_OFF / SCREEN_ON / USER_PRESENT) comes and is read again;
Poll reread every 500ms when someone is subscribed and the snapshot is "screen on and locked" (introduced for #590/#627: when unlocked
USER_PRESENT Exit earlier than the lock screen interface, and there will be no broadcast after that, only polling.) `TaskGate` Before changing the screen tools
Check it, if it is locked, it will pause to "Waiting for you to unlock the phone", and hang on `locked.first { !it }` to wait for automatic recovery.

#638 Exposed gap: the snapshot after turning off the screen is `interactive=false`, polling guard `last.interactive && last.locked`
Constantly false——Polling stopped, recovery can only rely on SCREEN_ON / USER_PRESENT. HyperOS / Android 17 broadcast
When missed, `locked` is permanently stuck in true; the instantaneous false alarm of `isDeviceLocked` on this ROM is also uncorrected.

## Goals / Non-Goals

**Goals:**
- When all broadcasts are lost (SCREEN_ON / USER_PRESENT less than one), the task can still continue automatically within about one polling cycle after the screen is turned on + unlocked;
- Transient `isDeviceLocked` false positives no longer cause a permanent pause (recovered the next time the unlock is read);
- The pause judgment semantics and pause/resume copywriting will not be changed, and other gate reasons will not be touched.

**Non-Goals:**
- Does not resolve the ROM false report that "`isDeviceLocked` keeps returning true when unlocked" (requires another layer of arbitration, left to the maintainer);
- Do not add a manual "continue" button to LOCKED pause (not necessary after polling self-healing; and involves gate semantics);
- No polling cycle adjustment, no screen off and frequency reduction (500ms × one binder read, only occurs during pause, not worth complicating).

## Decisions

1. **Guard changed to "Poll when locked"**: `if (last.locked) refresh()`. Turning off the screen (`!interactive`) is also considered locked.
   So the polling continues to run while the screen is off - this is exactly what is needed for self-healing: after missing SCREEN_ON, the first one reads `interactive=true`
   The polling brings the snapshot back to reality. There is no harm in reading multiple times under the real lock screen; the existing behavior will be restored immediately after reading and unlocking.
2. **Subscription starts immediate reread**: `collectLatest { watched -> if (watched) refresh(); while … }`.
   It is too wasteful to wait up to 500ms for the first self-healing when hanging on gate; read it once when subscribing, and calibrate the old state on the spot.
   (It is still not read once when no one subscribes, and the `noReadsWithoutSubscribers` use case remains.)
3. **Comment rewrite**: Delete the old convention of "Don't read when the screen is off, wait for SCREEN_ON" and change it to "Reread when the screen is locked, and the broadcast is only used as an acceleration signal".
   Put #638 into a comment, consistent with the existing comment style of #590/#627.
4. **The test is written against the behavior**, except for polling implementation details:
   - Modification `unlockSeenWithoutAnotherBroadcast`: Read even when the screen is off (delete the assertion "Don't read when the screen is off"),
     When all broadcasts are lost, you can see the bright screen + unlock by polling;
   - Added `screenOnAndUnlockSeenWithoutAnyBroadcast`: Starting from the screen off lock, only the system status is changed,
     `refresh()` is not adjusted once, and gate is released within two tick - the smallest recurrence of #638;
   - Added `staleStateHealsOnSubscribe`: reread when the subscription starts, and the stuck old value will be corrected immediately.

## Risks / Trade-offs

- **Continuously read binder while the screen is off**: `isDeviceLocked` every 500ms, only in the "Someone is waiting for this state"
  (= the task is suspended while waiting for unlocking); compared with the user loss caused by being stuck for one hour, the cost is negligible.
- **When the screen is truly locked, the pause remains unchanged and resumes earlier**: The behavior only changes for the better to the outside world; if the system still reports that it is locked for a short time after the screen is turned on,
  (USER_PRESENT is earlier than the window exited from the lock screen), polling will still wait until `deviceLocked` changes to false, and will not be released in advance
  (The `unlockSeenWhenKeyguardClearsBeforeDevice` use case continues to cover).
- **Snapshot concurrency**: `last` is `@Volatile`, the reading, modification and writing of polling and broadcast/subscription threads are still "the last write wins",
  Consistent with the status quo; all write paths read system true values, and there is no source of write-dead values.
