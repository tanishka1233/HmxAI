# Remote screen lighting and unlocking verification

Date: 2026-10-31. Commit `65e82c0d01ac0f016db76cde4c76cb9a3c03183c` based on main (0.1.16).

## Scope and layering

- Remote screen opening/unlocking is turned off by default on the mobile phone, and credentials can only be configured locally on the computer connection settings page.
- `core/device/DeviceAccess.kt` is responsible for the serial preparation process and actual status verification; platform input and identification are provided by Android adaptation.
- `app/settings/DeviceAccessSettings.kt` Encrypts the atomic store using a separate Keystore key, retains a non-secret state, and does not cache decrypted credentials.
- `McpDeviceTools` provides status, bright screen, and unlock interfaces, rejects all parameters, and uses the original MCP authentication; does not enter the model tool directory or task history.
- `TaskGate` Keep the original logic and automatically release after unlocking. Home screen device management is independent of Agent virtual screens.
- The settings page uses existing groups, rows, buttons and input components, corresponding to Chinese and English resources; old credentials are not restored or displayed, and the screenshot prohibition flag is set when editing.

## Automatic verification

Build environment: JDK 17. Android SDK 36. The warehouse currently has Gradle/AGP/Kotlin versions.

```sh
./gradlew :core:test :app:testDebugUnitTest \
  :app:assembleDebug :app:assembleDebugAndroidTest
```

Final results: core 2416 items, app JVM 977 items, no failures, no errors; 2 original tests in core were skipped. Covers dependency direction, document consistency, Chinese and English resources, original regression and new function testing.

New verification coverage: off by default, no assistant, first unlock boundary, idempotent screen, command is successful but the screen is not actually lit, no credential lock screen, PIN/ password process, wipe after input, persistent pause after wrong credentials, concurrent calls, cancellation, manual unlock/revoke permission while waiting, encrypted storage and key loss, credential update invalidates old requests, MCP parameters/authentication restrictions, original lock screen self-drawing PIN controls and SIM/ Unknown controls are excluded.

## Android 16 test machine

Through independent MAX Dev (application identification `com.hmx.assistant.dev`, the debugging package with locally changed application identification is not included in this change) verification, the original release version and its data are retained. Development versions USB MCP use independent port 18765; no copies of the original model Key or other private data are made.

The user only configures real lock screen credentials on the phone, and the test script does not read or output the credentials. Records contain only the following non-secret states:

| Stage | interactive | keyguard_showing | device_locked | ready |
| --- | --- | --- | --- | --- |
| Start | true | false | false | true |
| Turn off and lock the screen | false | true | true | false |
| Remotely brighten the screen and return awake | true | true | true | false |
| Remote PIN Unlock returns unlocked | true | false | false | true |

The persistent occupancy before submission is monitored, and the occupancy is cleared after success, proving that the credential submission path has actually been traveled, instead of only detecting the unlocked state.

The `pinEntry` of the original Android lock screen is self-drawn `com.android.keyguard.PasswordTextView` and does not declare editable. The recognition rules are based on the original ID, class name and password flags, and the rest only recognize edit boxes with password flags and matching input types, and there are regression tests; coordinate blind spots are not followed, and the control text is not read.

`DeviceAccessSectionTest` Passed on the real machine: secondary input confirmation, saving conditions and input value not displayed after saving. The test only uses simulated data from a separate cache and does not cover real configuration. The first test page did not enter the foreground. After termination, it was rerun from the development version foreground. The result was OK (1 test). Remove the test package after verification.

## Explicit unverified parts

- Real device verification uses the user's existing PIN; the phone's lock screen type is not changed. Therefore, the passwordless/sliding and password scenarios are covered by automatic testing and have not yet been individually switched for verification on this real device.
- Password supports 4–64 printable ASCII characters, PIN as 4–16 digits; does not support patterns, SIM PIN, or unknown vendor credentials pages.
- Launching an existing MAX MCP before first unlocking after reboot is not supported.
- The above real machine record is earlier than the change of "credential keys are only directed to the SystemUI window" (`ShellService.injectTo`); after the change, you need to rerun PIN to unlock on the real machine, and verify that when there are other windows above the lock screen, it returns to `input_failed` without input.
- The error PIN was not intentionally submitted to the real machine; stopping retry after failure is verified by automatic testing.
- There are no changes to the original task payment/confirmation strategy, no models configured for verification, or external App tasks performed.

手机使用步骤见 [电脑连接说明](../mcp.md)。
