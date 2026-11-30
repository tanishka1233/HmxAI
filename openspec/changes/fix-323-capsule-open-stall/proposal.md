## Why

#323 (Honor 30 Pro+ / HarmonyOS 4.2): Click the floating ball to expand the card and stop it in the half-open state - the screen shrinks and moves to the docking side ("The open software screen is not full screen"); click the The three-point symptom cycle, v0.1.37 reported that the patient was still re-tested. The collapsed path has three layers of anti-stuck protection (`runOverlayClose` frame stop timeout, 97053397 closing watchdog, ce037717 forced invisible after closing + pixel comparison real machine test), but **the expanded path has no similar guards at all**: `OverlayMotion` `repeat(SETTLE_FRAMES) { withFrameNanos {} }` and `animateTo(1f)` They are all hung on the frame clock. The floating layer hangs permanently as soon as it fails to receive frames - `opened()` is not executed, `cardOut` is not set (the capsule on the side continues to be drawn), the window visibility state machine is stuck at opening, and the card stops at the middle scaling value.

## What Changes

- Add and collapse symmetrical frame stop guards `runOverlayOpen` to the expansion path of `OverlayMotion`: press `MotionDurationScale` to convert the timeout, cover `snapTo(1f)` when the frame stops, and adjust `opened()` to ensure that the state machine (`cardOut`, `syncWindowVisibility`) can always be in place.
- The same `SETTLE_FRAMES` wait for the side window (`CapsuleOverlay`, constant `open = true`) is also included in the guard: the capsule does not freeze in frame and never appears.
- Single test image `OverlayMotionTest`: four types of scenarios: normal animation, off animation, missing frame timeout, and system slow motion magnification.
- Real machine (Huawei Mate X2 / HarmonyOS 4.2, the same OS family as the reported machine) evidence collection: run the existing `CapsuleWindowDeviceTest.closedCardLeavesNoPixelsBehind` (collapse the residual frame and return), and add a new expanded state geometry assertion - the visible size of the card reaches the full size of the zoom gear, horizontally centered, and no welt cropping (section #323 point 1).

## Capabilities

### New Capabilities
- `capsule-overlay-motion`: Frame stop protection for the animation of the floating layer of the suspended capsule (card expansion/folding, side window appearance) - both expansion and folding paths must reach the final state within a limited time, and the frame clock stop cannot jam the state machine in the middle.

### Modified Capabilities

(None - `openspec/specs/` There is no main specification yet. This change establishes a specification for this ability for the first time.)

## Impact

- `app/src/main/java/com/wangzan101/mika/capsule/CapsuleCardContent.kt` (`OverlayMotion`, new `runOverlayOpen`)
- `app/src/test/java/com/wangzan101/mika/capsule/OverlayMotionTest.kt` (new use case)
- `app/src/androidTest/java/com/wangzan101/mika/capsule/CapsuleWindowDeviceTest.kt` (Added expanded state geometry assertion; used for real machine forensics)
- Do not change the docking geometry, do not move `CardDocking`/`CapsuleDocking` Pure function, does not involve other floating layer behaviors.
