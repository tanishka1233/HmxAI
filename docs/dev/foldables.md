# Folding screen adaptation

The main interface and standalone file viewing pages are laid out with separation creases reported by window available space and Jetpack WindowManager. When windows are not separated by creases and a single column is used, the system bar and keyboard are still handled by the original page.

| Window | Layout |
| --- | --- |
| Available width is less than 640dp or height is less than 480dp | Using legacy single-column pages and chat drawers |
| Available width ≥ 640dp, height ≥ 480dp | The left side is the conversation list, and the right side is the scheduled tasks, memories and skills, and browser selected in the chat or sidebar. The center line is draggable, at least 280dp on the left and 320dp on the right |
| One vertical dividing hinge, at least 280dp left and 360dp left and right, height ≥ 480dp | hinge as fixed demarcation, including zero-width crease |
| Horizontal half-folds, multiple hinges or one side of the hinge is too narrow | Layout in the largest complete area |

**Operation screen. **Dual-column chat puts the running screen on the left. The menu switches back to the session list, and "View Screen" in the list can restore the preview. The mobile phone virtual screen is adjusted according to the preview available space, changing the size, density and Surface of the receiving screen on the same displayId. The long side is up to 2048px, the preview rotates with the application direction, and the short side is scaled to up to 720px. The newly created ordinary background screen follows the size of the main screen, and the short side of the preview is up to 360px. Web pages follow the browser's own viewport policy.

**Control. ** Click the top status or click the screen in automatic operation for the first time to apply for takeover. After the current action ends, clicks, slides, returns and inputs within the screen will be sent to the target of this run. Click the top state again to return, MAX and re-observe before continuing. Reject old coordinates when changing dimensions. Use the floating small window after switching to narrow screen, and the tasks that have been taken over can also be handed back from "Continue" in the chat.

**Regression verification. ** JVM Use cases cover size breakpoints, hinges, coordinate transformations, and control mutexes. Expand `SidebarDestinationsDeviceTest` on the real device to cover sidebar page cutting and narrow-width window switching, `InlineScreenControlDeviceTest` on the real virtual screen to verify dragging columns, holding displayId, click input and return. The latter use case requires a connected mobile assistant and accessibility services, and input validation uses the native page that comes with the test package.

**Physical gesture acceptance. ** `PhysicalFoldDeviceTest` is skipped by default and will only be executed if `physicalFold=true` is explicitly passed in. Applies to `dumpsys device_state` devices with physical poses named `OPENED`, `CLOSED`, `HALF_OPENED`. First expand the screen horizontally, then follow the prompts in the `adb logcat -s PhysicalFoldCheck` log to close the screen and unlock the external screen, keep the half-fold at about 90°, and expand it horizontally again; wait up to three minutes for each posture. The use case retains an unsent draft, checks the single column on the external screen, the title and input box do not cross the hinge when half-folded, and restores the double column after expansion. It reads the physical state and rejects the state override, without calling the simulated fold command. The screenshot is written to `fold-verification/` in the external file directory of the application.

```sh
adb shell am instrument -w -r --no-window-animation \
  -e physicalFold true \
  -e class com.hmx.assistant.ui.PhysicalFoldDeviceTest \
  com.hmx.assistant.test/androidx.test.runner.AndroidJUnitRunner
```
