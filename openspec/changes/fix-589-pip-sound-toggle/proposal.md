## Why

The sound button in the upper left corner of the small window (AgentPip) is "one-time recovery of sound": after the task is automatically muted, the user can click it to play the sound of the current App, but clicking it again has no reverse effect - the sound keeps ringing, and can only be stopped after closing the entire small window and waiting for the task to end (issue #589, #588 are duplicate posts). The root cause is that after `AppMuter.unmute()` puts the key into the `unmuted` set, there is no "re-quiet" entry on the entire link.

## What Changes

- `AppMuter` Added symmetrical user operations `muteAgain(packageName, user)`: when the user explicitly presses the key, it is directly muted via `AudioMute.mute` (without going through the `wanted`/home screen visibility determination of automatic muting), and the key is moved from `unmuted` back to `muted`; at the same time, the `unmuted` set is exposed as `StateFlow` for the button to display its true state.
- `TaskRun` Expand the `unmute()` of the floating layer into a switch that switches according to the current state: when the target App has been restored by the user, go to "Quiet Again", otherwise the existing "Restore Sound" will be maintained; the takeover path passes through `TakeoverPort` and goes in the off direction of `setSound(pkg, false)`. Added external `StateFlow` for small window sound status (target App + unmuted record synthesis).
- `AgentPip` 的声音按钮跟随真实状态切换图标与文案（`恢复声音` / `静音`），点击即切换；无状态信息时维持现状显示「恢复声音」。
- Added `pip_mute` copywriting, synchronized with existing `pip_unmute` to 8 language directories.
- Single test: `AppMuterTest` complements the semantics of `muteAgain` (directly static, returns to automatic management, ends with restoreAll still restored, and does not lose records in case of failure).

Unchanged: the automatic mute determination rules (`wanted`, main screen visible, untouched packages); the "App mute switch turned on in the settings; the restoration responsibility of the closing `restoreAll`; the routing logic of the two paths of takeover/virtual screen.

## Capabilities

### New Capabilities
- `pip-sound-toggle`: The two-way switching behavior of the small window sound button - the button action and display status are based on the real records of the task mute ledger.

### Modified Capabilities

(None - `AppMuter` The existing automatic muting requirements remain unchanged, but a user explicit reverse operation is added.)

## Impact

- `app/src/main/java/com/wangzan101/mika/task/AppMuter.kt`: Added `muteAgain` and `userUnmuted` StateFlow.
- `app/src/main/java/com/wangzan101/mika/task/TaskRun.kt`: `unmute()` Changed to a toggle switch and added a small window sound status stream.
- `app/src/main/java/com/wangzan101/mika/takeover/Takeover.kt` / `TakeoverPort`: Take over the path compensation direction.
- `app/src/main/java/com/wangzan101/mika/ui/`: `ChatViewModel` (action and status), `ChatScreen`/`MainActivity` (wiring), `AgentPip.kt` (button status).
- `app/src/main/res/values*/strings_chat.xml`: Add `pip_mute`.
- `app/src/test/java/com/wangzan101/mika/task/AppMuterTest.kt`: New use case.
- Risk: Reverse mute is still mute by package (another instance of the same package on the home screen will be muted at the same time) - the same mechanism as the existing automatic mute, and the ending is unified and restored; explicit user intention takes precedence, symmetrical with `unmute`.
