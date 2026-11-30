This capsule control and small screen changes are based on user fork's main (188ffe4), and the entrance still uses "Settings › Suspended Capsule".

## How to use

1. **Welt semi-circle**: First turn on "Welt auto-hide" in the capsule settings (off by default). The ordinary icon will shrink to a semicircle after 3 seconds of rest, and adopt the existing idle transparency (default 40%); click the semicircle to restore the complete icon first, and then click to expand the card. The semicircle and the one share the same window (just move the whole block out of the screen, only the semicircle is exposed). When changing the state, the window is only moved without changing the size. The animation effect is still displayed when folding and clicking. Only dragging it out of the semicircle will directly place it and follow it from the first frame. After turning on this setting, when waking up/unlocking the screen, cutting out MAX, or exiting full screen and reappearing, the edge semicircle and idle transparency will be directly maintained by default (only the full icon will be expanded when user processing is required, or when the status or number of items changes during hiding, or when it is changed to another thing). New items require user processing, an expanded line of prompts, an open card, voice or dragging to remain fully visible. Turning this setting off immediately restores the full capsule.
2. **system-toggle / Quick Settings**: Only after turning on "Allow adding to quick settings" in the capsule settings, Android will list the tile named "MAX Capsule" as an editable item in the control center; after closing, this registration will be removed. Users still need to add tiles themselves in the "Edit" of the Android Control Center. Click the tile to close or restore the capsule and restore the previous "always display/display when there is a task" mode; long press the tile to directly open MAX instead of the system application details page. When locking the screen, let the system unlock it first. When mobile operation/accessibility is not set up or MAX is in a completely exited state, the user is guided to open MAX without automatically authorizing or starting tasks.
3. **Auto-hide in full screen**: Turn on "Hide capsule in full screen" in the capsule settings. It is turned off by default. Hide the capsule when the foreground home screen application covers the screen and the status bar is invisible; exit full screen recovery. Tasks and notifications continue to run. Capsules are still displayed on read failure, split screen, and normal edge-to-edge pages. Exit full screen or turn off this option to restore; the quick settings tile can also close the capsule directly. Full-screen automatic hiding takes precedence over semicircle display rules, and you can still access it through notifications when you need to deal with things MAX.
4. **Expand small screen zoom**: The small screen of the conversation page supports pinching with two fingers after expansion; the "− / + / ↺" in the lower right corner can also be used to reduce, enlarge or restore the default size. The magnification is limited to 65–180%, the actual window is also limited by the available screen range, and the entire picture is displayed proportionally. The original small screen size will still be used after collapsing, and the current magnification will be retained when expanded. Zoom only adjusts the preview window, does not change the background screen resolution, and does not inject gestures into the background application.

## Wiring and Permission Boundaries

- CapsuleTileService is bound only by Android Quick Settings, the manifest requires BIND_QUICK_SETTINGS_TILE; a normal external App cannot switch capsules on and off with it. The component is disabled by default in the list, and the user sets the switch to only register or unregister this component; the system binds it on demand, cancels the status subscription after stopping listening, and does not add a permanent front-end service.
- Tiles and settings pages share the capsule mode of FeatureFlags. Turning off the tile only changes the capsule display, without stopping the task or changing the system switch. Turning on requires an existing accessibility connection; adding tiles and unlocking are confirmed by the Android system.
- CapsuleEdge determines whether to display the semicircle. CapsuleEdgeContent actually only occupies the width of the semicircle to prevent the other transparent half from blocking the application below; clicking on the semicircle will not trigger a click or screenshot of the complete capsule at the same time.
- The full-screen check only runs when the user has the option turned on and capsule mode is enabled, reading home screen app window borders and system status bar visibility every 500 ms; does not read window text, screenshots, or app content. Vendor windows Insets may behave differently and not automatically hide when confirmation cannot be made.
- Automatic hiding will collapse the expanded capsule card, release the input focus, and cancel the capsule recording; unsent text will retain the existing collapse logic. You can click it again after recovery.
- PipSizing Maintains image proportions and limits window extents. After the two-finger gesture is started, the remaining single finger will not accidentally turn into a drag or "requires you" click; buttons are provided for users who are inconvenient to use two fingers.

## local verification

```bash
./gradlew :core:test :app:testDebugUnitTest :app:assembleDebug
./gradlew :app:assembleDebugAndroidTest
python3 tools/i18n/translations.py check
python3 -m unittest discover -s tools/i18n -v
```

Return to cover semicircle switch and appearance timing, keep display when user processing is required, safe edge position, full screen/split screen/unknown state, restore original capsule mode, set real-time changes, zoom boundary and ratio, tiles are not registered by default and system binding permissions.

Device UI use cases are CapsuleEdgeContentTest and AgentPipResizeTest, covering semicircle tap recovery, zoom button, control hiding after collapse, pinching to take over without accidental touch. Compilation does not mean these use cases have been run on the device.

## Real machine acceptance list

- After "Allow adding to quick settings" is turned on, "MAX Capsule" appears in the edit list of the Control Center; after it is turned off, it is removed from the selectable list. Verification tile short press quick switch, long press to open MAX, lock screen unlock, barrier-free disconnection, boot after complete exit, display mode recovery.
- Turn on and off "auto-hide the edges", verify the left and right edge semicircles and transparency, click only for the first time to restore, and then close it again after 3 seconds; drag the semicircle, rotate the screen and the position after the keyboard pops up; display the complete capsule when receiving new items that need to be processed.
- Video/game full-screen entry and exit, horizontal and vertical screen, temporary status bar pull-out, split screen, automatic hiding on and off; tasks and notifications continue to run while the capsule is hidden.
- After the small screen of the conversation page is expanded, pinch, continuously zoom in and out, and restore the default size; the ends and bottom of the long screen and horizontal web pages on mobile phones are still visible; zooming does not trigger click takeover, close, or background screen actions.

## Verification record (2026-11-07)

None of the core 3,010 tests (2 skipped by default) and Android 1,603 single tests failed; 64 CLI Python tests and 1 cross-language contract test passed. Debug APK and Android device tests APK build passes. Passed 10 translation tool tests and 2,016 resource checks in 10 UI languages.

Use JDK 17, Gradle 8.11.1, Android SDK 36. Add --no-daemon --max-workers=2 -Pkotlin.compiler.execution.strategy=in-process to the local command; after the dependencies are completed, you can add --offline to reproduce. Logs, XML results, and generated summaries are saved in the build directory that has been ignored by the task worktree.

There is no Android real device connected, dp2 and no KVM or Android emulators available. The device interaction use cases have only been compiled. Semicircular gestures, tile taps, system unlocking, manufacturer full-screen recognition and actual zoom effects still need to be accepted according to the list.

## Download test APK from your fork

Each push to feature branch feat/capsule-controls will trigger MAX Dev APK workflow. First enable the workflow on the Actions page of fork; after the build is successful, enter the Artifacts area of ​​the run, download ZIP with submission number MAX-Dev-, unzip and install APK. The archive also contains SHA256SUMS.txt and is retained for 14 days.

This workflow runs the Android single test and builds com.hmx.assistant.dev using -PdevInstall with the app name MAX Dev, which can be installed in parallel with the original MAX. It does not inherit the model configuration and authorization of the original application; when the capsule is opened for the first time in MAX Dev and the mobile phone operation/accessibility is not yet connected, the Android accessibility settings will be turned on, which must be explicitly turned on by the user MAX Dev. If two capsules overlap during testing, the original MAX capsule can be closed first. When the build fails, a test report is also uploaded.

workflow_dispatch can be used to manually select a build branch, but GitHub only displays the manual run entry for the registered default branch workflow; the first build of this function branch is directly triggered by push, and there is no need to merge main in order to run CI.
