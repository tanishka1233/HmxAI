## Context

Existing links for small window sounds: Tasks automatically mute (`AppMuter`, appops press "Package + User" to mute, the original mode is recorded in the persistent ledger) → the user clicks the small window "Restore Sound" (`ChatViewModel.unmutePip` → `ChatActions.unmuteIn` → `TaskRun.unmute()` → `restorePipSound()` routing) → take over `Takeover.unmute()` → `TakeoverPort.unmute` → `AppMuter.unmute()`; otherwise go to the virtual screen target App → `AppMuter.unmute()`. The latter puts the key into the `unmuted` set (this task will no longer automatically silence it), and there is no reverse operation on the entire link. `AudioMute.mute()` It is a safe re-entry: when the key is not in the ledger, the current (restored) original mode is recorded first, and finally `restoreAll` can still be restored.

## Goals / Non-Goals

**Goals:**
- The small window sound button can be turned on or off: pressing it again after restoring the sound can silence the target App again, and the icon/text switches with the real state.
- The virtual screen path behaves the same as the takeover path.
- Reverse mute follows the existing ledger mechanism, and the sound is still restored at the end of the task (the recovery logic of the process being killed midway is also covered).

**Non-Goals:**
- Do not change automatic mute judgment (`wanted`, home screen visibility, "untouched packages") and setting switches.
- There is no fine-grained control by media stream/volume, but still mute by package (same mechanism as the current situation).
- Do not change core `TaskState`/main loop semantics.

## Decisions

1. **The status source uses the `unmuted` collection of `AppMuter` and is exposed as `StateFlow<Set<String>>`** - it is the real account of "the user has explicitly restored the sound", and the button state is flipped accordingly, continuing the principle of "not forging switch states that have nothing to do with real audio". The alternative "Check appops actual mode when rendering" was rejected: asynchronous shell call, no responsive refresh, and frequent target switching App.

2. **`AppMuter.muteAgain()` Directly adjust `audio.mute(key)`, do not go to `wanted()`/Home screen visibility determination** - symmetrical with `unmute()` directly `audio.restore(key)`: both are explicit user intentions, taking precedence over heuristics. After success, the key is moved from `unmuted` back to `muted` (return to automatic management), and upon failure, it remains in `unmuted` (the button remains "mute" to retry, and the ending `restoreAll` is saved) - symmetrical to the failure semantics of `unmute()`.

3. **`TaskRun.unmute()` is changed to switch `togglePipSound()`**: the current target key ∈ `unmuted` → go to "Quiet again", otherwise the existing "Restore sound" is maintained. The takeover path adds `muteAgain(packageName)` to `TakeoverPort` (`p.audio.muteAgain` is directly called `p.audio.muteAgain` in the anonymous implementation of TaskRun, and `Takeover` adds a symmetrical `muteBack()`; do not borrow `setSound(pkg, false)` - its implementation is mapped to `opened()`. In the takeover scenario, it will be rejected by the judgment of "the main screen is not silent" and falsely reports "possible sound".

4. **状态接线沿用 `frames`/`pipInput` 的旁路 StateFlow 模式**：`TaskRun` 内 `combine(目标 App 流, userUnmuted 流)` 得到 `pipSoundOn: StateFlow<Boolean>`，经 TaskService 对外（跟随显示中的任务），ChatScreen 以参数收、`AgentPip` 以 `soundOn: Boolean` 收。不进 `PipUi`/`TaskState`——那会把 appops 静音概念漏进核心发布状态。

5. **The button maintains "Restore Sound" when there is no recording**: When automatic mute is turned off and the target has never been silenced, key ∉ `unmuted`, the button display is consistent with the current status; click it to enter `unmuted` (current status behavior), and then it can be reversed. No additional distinction is made between "never quiet" forms to avoid introducing a second switch state.

## Risks / Trade-offs

- [To mute again, press the package to mute, and the package visible on the home screen will be muted] → The same mechanism as the existing automatic mute; it only occurs when the user explicitly presses it, and the end/restore is fully restored, and the risk window is only during the task.
- [`unmuted` is only in `AppMuter` memory and is lost after the process is restarted. The button returns to "Restore Sound"] → After restarting, the task also rebuilds the mute state in the recovery process, which is consistent with the status quo; it is not persisted (the status quo `unmuted` is not persisted either).
- [Target App State lags briefly when switching quickly] → `combine` Two responsive streams, recalculated when switching; no anti-shake added.
- [Motion during takeover will affect the home screen on the user's hand App Sound] → This is exactly what the user wants to press the button; the copy clearly states "Mute".

## Migration Plan

Purely incremental behavioral changes, no data migration. Rolling back means restoring the code; the rest records in the ledger are cleaned up as usual from end `restoreAll` / startup recovery, leaving no dirty state.
