## Context

`OverlayMotion` (`CapsuleCardContent.kt:272-314`) is the entry and exit animation shared by the two floating layer windows of the capsule: only the zoom/transparency of `graphicsLayer` is moved, the layout is not changed, and the window is not changed frame by frame. The folding path has undergone three rounds of reinforcement: `runOverlayClose` using `withTimeoutOrNull((CARD_OUT_MS * scale) + CLOSE_GRACE_MS)` to stop the frame (MotionDurationScale is calculated as 10 times at most), after timeout `snapTo(0f)` + `closed()`; plus a watchdog (97053397) and explicitly invisible the floating layer root view after closing (ce037717). Expanding the path (`open = true` branch) does not have any timeout:

```kotlin
if (shown.value == 0f) repeat(SETTLE_FRAMES) { withFrameNanos { } }   // 帧停 → 永久挂起
opened()                                                                // cardOut=true、syncWindowVisibility
shown.animateTo(1f, tween(CARD_IN_MS, easing = MaxMotion.Decelerate)) // 帧停 → 卡在中间值
```

The `onOpened` callback of the card window sets `cardOut` to true (the side window `CapsuleOverlay` will no longer draw the capsule accordingly) and synchronizes the window visibility. The frame stops at the SETTLE stage → `opened()` does not execute → the capsule on the edge continues to be drawn ("The floating ball hidden behind" in #323), the window status is stuck at opening; the frame stops at the animateTo stage → the card stops at the zoom between 0.6–1.0, `transformOrigin` points to the docked edge (symptoms: incomplete picture, shrinking to the right). The same is true for waiting for SETTLE in the same place of the side window itself (`CapsuleOverlay`, constant `open = true`. If the frame is stopped, the capsule will never appear.

The reporting machine is Honor 30 Pro+ / HarmonyOS 4.2; the local real machine Huawei Mate X2 / HarmonyOS 4.2 is the same as the OS family, and can be used for behavioral forensics (it is not mandatory whether the frame freeze can be reproduced, the state machine level code can be proved).

## Goals / Non-Goals

**Goals:**
- The expansion path and the collapse path are at the same level to prevent stuck: No matter whether the frame clock is stopped or not, the open branch of `OverlayMotion` reaches the final state within a limited time (`shown = 1f`, `opened()` have been called).
- The branches with permanent openings to the side windows are also guarded.
- `OverlayMotionTest` Mirror four types of scenes (normal, animation off, missing frame timeout, slow motion magnification).
- Real machine forensics, folding the broken frames and returning + expanding the complete geometry (full size, centered, no cropping).

**Non-Goals:**
- Do not change docking/centering geometry algorithms (`CardDocking`, `CapsuleDocking`).
- The existing protection of the collapsed path is not changed, and the window management is not changed (the semantics of `syncWindowVisibility`).
- Interaction races such as "the user clicks the capsule again during the closing animation" are not handled (status quo behavior is maintained).
- Do not open a case for #323 reporting other symptoms of the model (wireless debugging and reconnection).

## Decisions

1. ** Mirror `runOverlayClose` to do `runOverlayOpen` instead of giving the whole `LaunchedEffect` set of timeouts. **
   `runOverlayClose(reduceMotion, animate)` on the collapsed side already has a ready-made test pattern (`runTest` direct test of the hang function, `awaitCancellation` simulated frame stop), and the expanded side copies this shape: `runOverlayOpen(reduceMotion, animate)` inside `withTimeoutOrNull((CARD_IN_MS * scale) + OPEN_GRACE_MS)` wraps the entire section of "SETTLE Wait + `opened()` + `animateTo`". When the timeout occurs, false is returned, and the caller `snapTo(1f)` takes care of the situation and ensures that `opened()` is only compensated once. The alternative (the entire LaunchedEffect set withTimeoutOrNull) will also involve the reduceMotion branch, and the timeout granularity is mixed in the coroutine management layer, which is not as testable as a pure function.

2. **The calling timing of `opened()` remains "before the animation starts", and when the timeout occurs, it is changed to "adjustment after snap". **
   The normal path sequence remains unchanged (SETTLE → `opened()` → animateTo): `cardOut` synchronization of positioning and window visibility occurs before the animation starts, consistent with the status quo. The timeout path first adjusts `snapTo(1f)` and then adjusts `opened()`: when the frame is stopped, there is no next frame to draw, and the order only affects the state - first reset `shown`, and then let the state machine settle. After the frame is restored, the window will directly be in the final state. Use a `var openedCalled` to ensure no repeated calls (the non-idempotent overhead of `syncWindowVisibility` in `onOpened` should also occur only once).

3. **Timeout duration `CARD_IN_MS * scale + OPEN_GRACE_MS`, `OPEN_GRACE_MS` follows 500ms. **
   The expansion animation takes 240ms, which is of the same magnitude as the collapse 180ms; grace has the same value, and the system slow-motion magnification is the same `coerceAtMost(10f)`. The two path constants are named independently and are not shared to avoid being involved in unilateral adjustments in the future.

4. **The side window branch reuses the same `runOverlayOpen`. **
   The `OverlayMotion(open = true, …, onClosed = {})` of `CapsuleOverlay` shares composable with the card. If the guard is placed inside `OverlayMotion`, both places will automatically benefit from it at the same time. There is no need to change it separately at the call point. The timeout behavior for this branch is: the capsule appears directly in full size (snap header), which is acceptable - it should always be displayed.

5. **Real machine forensics uses existing pixel testing + adds new geometric assertions, without adding new dependencies. **
   `CapsuleWindowDeviceTest` already has MAX its own accessibility service to find floating layer nodes, `UiAutomation.takeScreenshot` complete mode than pixels. The expanded state geometry assertion follows the same mode: after clicking on the card, take the `capsule-card` node bounds from the accessibility tree, and assert that (a) the node is symmetrical on the screen with left and right edges (centered horizontally, and the tolerance is converted according to density); (b) the visible height reaches the expected range of the zoom level. This assertion prevents "half-open/cropped" regressions such as point 1 of #323, and does not rely on recurring frame stops.

## Risks / Trade-offs

- [The expansion animation on a real device occasionally exceeds 240ms+500ms (heavy load) and is mistakenly judged to be timed out] → The timeout is only `snapTo(1f)`, and the final state is completely consistent with the natural end of the animation. The only difference that the user sees is that the animation jumps to full size; the implementation of the state machine is the original purpose.
- [`opened()` When the timeout path is called later than the normal path, the side window is drawn a little longer] → Strictly better than the status quo (never dropped); capsules of the order of 500ms show no functional impact.
- [The frame freeze of the reporter cannot be reproduced locally] → The value of the guard is proved by the single test `awaitCancellation` scene + state machine code path; real machine forensics covers "repair without destroying normal expansion/collapse" and "expansion final state geometry is correct". PR It is stated here that the original frame stop cannot be reproduced.
- [Geometry assertions are fragile under different zoom levels/split screens] → The assertion only takes the default gear and vertical screen main screen scenarios, which is consistent with the environment convention of existing device testing (`GestureTapTestActivity` + `CapsuleMode.Always`).

## Migration Plan

Single PR merges into main, no data migration; rollback = revert single commit.

## Open Questions

(None - the guard parameters, call points, and test shapes are all determined against the stowed side.)
