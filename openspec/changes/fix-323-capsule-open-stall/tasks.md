## 1. Expand path guard

- [x] 1.1 `CapsuleCardContent.kt`: Added `runOverlayOpen(reduceMotion, animate)` (`withTimeoutOrNull((CARD_IN_MS * scale) + OPEN_GRACE_MS)`, scale takes MotionDurationScale, `coerceAtMost(10f)`), `OverlayMotion`'s open branch segment (SETTLE Waiting, `opened()`, `animateTo`) are included in the guard; timeout `snapTo(1f)` and make up `opened()`, `openedCalled` to ensure exactly once; the behavior of closing the animation branch remains unchanged
- [x] 1.2 Confirm that the side window `CapsuleOverlay` (constant `open = true`) automatically benefits from the same composable without changing the call point

## 2. Unit testing

- [x] 2.1 `OverlayMotionTest` Supplement `runOverlayOpen` four scenarios: normal completion without being cheated, reduceMotion direct return, missing frame (`awaitCancellation`) timeout placement, slow-motion magnification conversion (maximum magnification is cut to 10 times)

## 3. Real machine forensics (Huawei Mate X2 / HarmonyOS 4.2)

- [ ] 3.1 Existing `CapsuleWindowDeviceTest.closedCardLeavesNoPixelsBehind` passes after modification (returns with broken frames) - **Blocked**: The local accessibility binding is stuck after instrumentation forced stop (Binding hangs and does not retry, restarting can solve it but PIN lock cannot adb solve it), neither device use case can reach the assertion; see evidence.md for details
- [ ] 3.2 `CapsuleWindowDeviceTest` Added expanded state geometry assertion: after clicking on the card, the `capsule-card` node bounds is in the screen, left and right sides are symmetrical (centering tolerance), and the height is not lower than the expected lower limit of the gear; the real machine runs and a screenshot is left - the use case has been written and compiled; the machine is blocked as above, and will be executed on a device with normal accessibility environment.
- [x] 3.3 Evidence dropped `evidence/`: timeline + screenshots (whether to be released with PR is decided by the user) - the timeline and single test results have been dropped, and the real machine screenshots are not available because the use case cannot be executed.
- [x] 3.4 (Discovered during implementation) Fixed `DeviceSupport.rebindAccessibility()` only recognizing the complete component name and mismatching App self-written short form (`PermissionCommands.accessibilityService`), causing rebinding to be skipped in the test infrastructure bug

## 4. Construction and finishing

- [x] 4.1 `./gradlew :app:testDebugUnitTest` (full amount) and `:app:assembleDebug` passed
- [x] 4.2 Submit (Chinese submission information), push fork, build PR Relevance #323, the first screen of the text gives actual test evidence; truthfully state that the original frame stop cannot be reproduced, and the guard is proven by single testing and code paths (PR #621)
