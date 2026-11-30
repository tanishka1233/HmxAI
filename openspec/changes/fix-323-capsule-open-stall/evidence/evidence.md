# fix-323-capsule-open-stall Evidence Collection Timeline (2026-11-14)

## Code and unit testing (native)

- `OverlayMotionTest`: 8/8 passed (4 collapsed scenes are original, 4 expanded scenes are new this time:
  `reducedMotionSkipsTheOpenAnimation`、`normalAnimationFinishesBeforeOpenTimeout`、
  `missingFramesCannotKeepTheOverlayOpeningForever`、`openSystemSlowMotionGetsEnoughTimeToFinish`）。
  Result file: `overlay-motion-unit-tests.xml`.
- `./gradlew :app:testDebugUnitTest :core:test`: All passed (BUILD SUCCESSFUL).
- `./gradlew :app:compileDebugAndroidTestKotlin`, `:app:assembleDebug`: Passed.

## Real machine (Huawei Mate X2 / TET-AN50 / HarmonyOS 4.2 / API 31, USB)

Goal: Run `CapsuleWindowDeviceTest` (collapse residual frame regression + new expanded geometry assertion). **Failed to execute, environment blocked**, truthfully recorded:

1. First time `connectedDebugAndroidTest` (class filter CapsuleWindowDeviceTest): Both use cases start with
   `IllegalStateException: MAX accessibility service is not enabled` (DeviceSupport.kt:50) failed.
   Consistent with the documentation of DeviceSupport: instrumentation starts a forced stop App, and the accessibility service is recorded as crashed and will no longer be automatically reconnected.
   Normally, rebinding should be triggered by `rebindAccessibility()`'s "take off and put back".
2. Manual rebinding attempts (all invalid):
   - `settings put secure enabled_accessibility_services` Write back - note the first mistake of writing it in the short form
     `com.wangzan101.mika/.a11y.MaxAccessibilityService`, then change to the complete form
     `com.wangzan101.mika/com.wangzan101.mika.a11y.MaxAccessibilityService` (DeviceSupport matches string in complete form);
   - Take off → force-stop → put back; complete off/on cycle; extended interval (5s/15s) cycle;
   - Go to system settings UI (screenshot + visual model navigation): Accessibility → Downloaded service → MAX (status "Service has stopped") →
     "Use MAX" switch → System confirmation pop-up window "Do you allow MAX to use accessibility services?" → Allow.
3. The system status has been stuck at `Bound services:{} / Binding services:{com.wangzan101.mika/...MaxAccessibilityService}`,
   `Crashed services:{}` is empty; App process is alive (`dumpsys activity services` there is no ServiceRecord for this service,
   i.e. the binding never reaches the application side), logcat with no sign of retry.
4. Evaluation of recovery methods: Restarting has a high probability of clearing pending bindings, but the machine has PIN locks and adb cannot be unlocked (AGENTS.md is known).
   Restarting will lock subsequent sessions, so it is not executed.
5. During this period, the connected test was re-run three times, and it also failed to obtain the instance in service() (environmental issues, not introduced by this change——
   The first failure occurs on a new package before any source code changes are installed; and the changes do not touch the accessibility/service path).
6. During the process, a test infrastructure bug (with this PR) was located and repaired: App own recovery logic
   (`core/device/shell/RecoveryPermissions.kt` of `PermissionCommands.accessibilityService`) writes
   `enabled_accessibility_services` 用的是短形式（`包名/.a11y.MaxAccessibilityService`），而
   `DeviceSupport.rebindAccessibility()` only does string matching in its complete form - any machine that App has run through will be automatically repaired.
   Rebinding is silently skipped (the local SPMN log confirms that App is rewritten upon startup; the maintainer also mentioned in 41468b39 that "the pixel test has not yet been
   The required barrier-free environment is required to complete the operation", suspected to be the same reason). Already made DeviceSupport recognize both ways of writing (check both when removing).
   The hanging binding problem of this machine is independent of this bug: after the repair, the matching takes effect and the rebinding cycle continues, but the hanging binding on the system side is still unclear.
   The test still cannot reach the assertion on this machine.

Conclusion: This real machine does not have the environmental conditions to run the device test (the barrier-free binding is stuck after a forced stop at instrumentation.
ROM no more retries). Equipment testing (including the new `openedCardReachesFullCenteredGeometry`) must be accessible and normal
Execute on the re-bound device - the upstream CI/ maintainer's real machine has been running CapsuleWindowDeviceTest (51bd6d8f, a0c1ea33
Please fix the test twice), please refer to the results. PR The text is marked truthfully.

## Attachment: #323 Original symptom and code side alignment

- Reporter (Honor 30 Pro+ / HarmonyOS 4.2, v0.1.33–0.1.37): The software screen when the hover ball is expanded is incomplete (zoomed out, offset to the side);
  Click × to move the whole card to the right and leave half of it; the capsule is hidden behind the broken card. Click it to return to half open - loop.
- Code alignment: `OverlayMotion` The folding path has a timeout (`runOverlayClose`) + watchdog (97053397) + forced to be invisible after closing
  (ce037717) + pixel regression; `repeat(SETTLE_FRAMES){ withFrameNanos{} }` and `animateTo(1f)` of expanded paths
  Without any protection, the frame stops and the intermediate value is permanently stuck, and `opened()` (→`cardOut`, window visibility synchronization) is not executed, and the side window capsule continues to be drawn.
  ——The three symptoms can be uniformly explained by the "expanded card intermediate state" (scaling close to the docking edge ≈ transformOrigin pointing to the intermediate scaling value of the docking edge).
- This fix does not rely on recurrence: the guard is proved by the single test `awaitCancellation` (frame stop) scene, and the behavioral impact is only the snapTo(1f) after timeout,
  The final state is consistent with the natural completion of the animation.
