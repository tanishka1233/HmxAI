# Task: LockState Polling self-healing (#638)

## 1. Implementation

- [x] 1.1 `DeviceStateWatcher.kt`: `LockState` polling guard changed from `last.interactive && last.locked` to `last.locked`;
      When the subscription starts (watched changes to true), immediately `refresh()` enters the polling loop again
- [x] 1.2 Rewrite the comments of `LockState` / `Reading`: delete the old convention of "don't read when the screen is off, wait SCREEN_ON",
      It states "reread when locked, broadcast only as acceleration signal", quoting #638 (consistent with #590/#627 comment style)

## 2. Test

- [x] 2.1 Modification `LockStateTest.unlockSeenWithoutAnotherBroadcast`: also read when the screen is off;
      The assertion is changed to "When all broadcasts are lost, poll and see the bright screen → unlock in two steps, gate release"
- [x] 2.2 Added `LockStateTest.screenOnAndUnlockSeenWithoutAnyBroadcast`:
      Starting from the screen-off lock, refresh() is not adjusted once, and gate is released within two tick (#638 minimum recurrence)
- [x] 2.3 Newly added `LockStateTest.staleLockedHealsOnSubscribe`: reread when subscription starts, and correct "locked" on the spot if expired
- [x] 2.4 Review existing use cases without regression: `unlockSeenWhenKeyguardClearsBeforeDevice`, `noReadsWithoutSubscribers`

## 3. Verification and Delivery

- [x] 3.1 Local full-scale single test: `./gradlew :core:test :core:cliTest :app:testDebugUnitTest` Full green
- [x] 3.2 Build debug Packaged real machine: Regression verification that the lock screen pause path is still normal (the screen turns off during the task → the "Waiting for you to unlock the phone" banner appears),
      Take screenshots and collect evidence into evidence/
- [x] 3.3 Forensic placement evidence/ (timeline + screenshot), indicating that the automatic recovery of unlocking is covered by a single test
      (The local PIN lock adb cannot be unlocked and cannot be unlocked end-to-end; write PR truthfully)
- [ ] 3.4 Submit, push fork, build PR Relevance #638, the text includes the root cause, amendments, test results and limitations
