# device-lock-pause-recovery Capability specifications (new)

## ADDED Requirements

### Requirement: The recovery of the lock screen pause does not rely on the broadcast.
After the task is suspended in "Waiting for you to unlock the phone" due to the screen being turned off/locked, the recovery determination must be driven by actively rereading the system status:
As long as there are tasks waiting for this status, and the last read is still "locked" (screen off or locked, it counts), continue to reread according to the established polling cycle;
Broadcasting (SCREEN_ON / USER_PRESENT) only serves as an acceleration signal for immediate rereading and is not allowed to be the only way to recover.

#### Scenario: Even if all broadcasts are lost, they can still continue automatically.
- **WHEN** The task is suspended waiting for unlocking. The system will not deliver any SCREEN_ON / USER_PRESENT broadcasts from now on. The user will turn on the screen and unlock the phone.
- **THEN** When the next polling reads "Screen is on and unlocked", the pause will be automatically lifted and the task will continue without the user needing to click any button.

#### Scenario: Polling does not stop when the screen is off
- **WHEN** The last time I read it was that the screen was off (interactive=false)
- **THEN** Polling still continues (otherwise there will be no event to trigger rereading after the screen is turned on)

#### Scenario: Do not read the system when no one is waiting
- **WHEN** There are no subscribers waiting for this lock screen status
- **THEN** Do not initiate periodic system reads

### Requirement: Calibrate old state when subscription starts
When a new subscriber starts waiting for the lock screen state, the system status should be reread immediately so that the old value that has been stopped can be calibrated when waiting starts.
Instead of waiting for the first polling cycle.

#### Scenario: Subscribe to heal yourself
- **WHEN** The expired "locked" is parked in the status. At this moment, the system is actually unlocked and subscribers are waiting.
- **THEN** Reread immediately after the subscription starts, the status will immediately change to "unlocked", and the waiter will be released immediately

### Requirement: The recovery judgment is still based on the true value of the system.
The recovery only recognizes the true value read (the screen is on and the device is unlocked), and is not released due to broadcast arrival or the unlocking process claiming to be successful;
During the real lock screen period (such as the window where the unlock broadcast is earlier than the lock screen interface exit), it cannot be released in advance.

#### Scenario: The unlock broadcast comes first and the device is still locked.
- **WHEN** Reread to bright screen but `isDeviceLocked` is still true
- **THEN** Stay paused until read device is actually unlocked
