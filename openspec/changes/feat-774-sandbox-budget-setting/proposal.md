# The upper limit of sandbox time for each task is made adjustable in the settings (#774)

## Why

issue #774: When users run time-consuming sandbox tasks (dependency installation, compilation, data processing), the cumulative sandbox commands in a task are only hard-coded for 30 minutes (`SandboxGuard.SANDBOX_BUDGET_MS`), and they refuse to continue after that time. The user has no way to relax. There is already a precedent for similar "user-adjustable limits" in the settings (maximum number of task steps, scheduled task duration, token budget), and the sandbox time limit can be opened into gears according to the same mode.

issue Among the three demands, this change only involves "budget time": **Sandbox space** is actually the physical storage balance of the mobile phone (500 MB minimum remaining threshold), and there is no software knob to adjust; **Upload size limit** is on the relay/RemoteTaskFiles link connected to the computer (200 MB), which is another chain and is not suitable to be mixed in the same change.

## What Changes

- Settings › Added "Sandbox time limit for each task" when working: gear 30 (default, consistent with the current situation) / 60 / 120 / 240 minutes, single-select pop-up window, effective from the next task (same semantics as the step limit).
- `FeatureFlags` Added storage keys and reading and writing (only the value in the gear will be recognized, and the default value of 30 will be used if other values ​​are saved).
- Wiring: `TaskRun` This value is passed into `toolDispatcher` of the main task and sub-task → `SandboxCapability(budgetMs)` → `SandboxGuard(budgetMs)` (the construction parameters already exist, but they are never assigned externally).
- The exhaustion prompt is no longer hard-coded "30 minutes", and the number of minutes is dynamically output according to the actual budget.
- New strings and all language translations; core/app single test.

## Capabilities

### New Capabilities

- `sandbox-time-budget`: The upper limit of the cumulative duration of each task's sandbox command - default value, user-adjustable gear, effective time and exhaustion behavior.

### Modified Capabilities

(No existing specification catalog, not applicable.)

## Impact

- core: `SandboxGuard` (dynamic messages), `SandboxCapability`/`TaskTools.toolDispatcher` (transparent transmission parameters, default values remain unchanged).
- app: `FeatureFlags` (new key), `TaskRun` (two connections), `SettingsScreen`/`SettingsSubPages` (one line setting + gear pop-up window), `strings_settings.xml` × all languages.
- Behavioral invariants: The default is still 30 minutes; the 10-minute upper limit for a single command (`timeoutSec` 1..600) remains unchanged; the cycle of repeated failures of the same command (sandbox_loop) remains unchanged; terminals opened by users are not subject to budget constraints.
