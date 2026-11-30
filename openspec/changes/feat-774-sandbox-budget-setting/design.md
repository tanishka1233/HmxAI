# The upper limit of sandbox time for each task is made adjustable in the settings (#774)

## Context

`SandboxGuard`（core/cap/sandbox）从任务开始累计每条沙箱命令的 `durationMs`，超过 `SANDBOX_BUDGET_MS = 30 分钟` 后 `exhausted()` 返回拒绝结果，`capTimeout()` 把单条命令的 `timeoutSec` 压到剩余时间内。构造函数本就有 `budgetMs` 参数（JVM 测试用过小预算），只是 app 侧从未传入，恒为默认。设置里已有三个同类先例：任务步数上限（自定义数字）、定时任务时长（固定档位 15/30/60/120，null=不限制）、token 预算——档位弹窗范式取「定时任务时长」（`TriggerRunLimitDialog`：RadioRow 列档位）。

## Goals / Non-Goals

**Goals:**
- Users can select a maximum cumulative duration of sandbox commands for each task from 30/60/120/240 minutes. The default is 30 (consistent with the current situation), which will take effect from the next task.
- The number of minutes in the exhaustion prompt matches the actual budget (no more hard-coding 30).
- The subtask (ChildAgent) takes the same level of budget as the main task (each independently accumulates, consistent with its independent step budget).

**Non-Goals:**
- Do not use the "unrestricted" file: the duration guard is a trap for power consumption/heating. If the same command fails repeatedly, there is another `sandbox_loop` guard, and the cycle does not rely on the time limit.
- No single command 1..600 seconds `timeoutSec` check.
- Do not move the "sandbox space" (physical storage margin + 500 MB threshold) and "upload volume" (relay link 200 MB) - issue The other two demands will be dealt with separately.
- Not entering SelfConfig (`settings_set`): Similar restrictions such as the duration of scheduled tasks are not exposed to the model.

## Decisions

- **Gear 30/60/120/240, storage minutes (Int), 0=not set, default 30. ** Same style as `TRIGGER_RUN_MINUTES`: only recognize the value in the gear, and any illegal value stored will be counted as unset. The 240 cap is enough to cover the long life of installing dependencies + compilation, but will not make the guard useless.
- **core passes `Long` milliseconds, app side conversion. ** `FeatureFlags.sandboxBudgetMinutes(): Int` is used for UI/ storage; `TaskRun` is passed to `* 60_000L` when wiring `toolDispatcher(sandboxBudgetMs = …)` (new parameters, default `SANDBOX_BUDGET_MS`, core single test and other callers have zero changes).
- **`SandboxCapability` Add `budgetMs` construction parameters**, `guard() = SandboxGuard(budgetMs)`; `SANDBOX_BUDGET_MS` constants are retained as default values ​​and conversion bases.
- **Exhaust message dynamization**: `"Sandbox commands in this task have used their ${budgetMs / 60_000} minutes. …"`, English model, only a few minutes different from the existing copy.
- **The setting entrance is placed on the "Working Time" page**, immediately after the "Maximum running time of scheduled tasks" (the same belongs to the task duration limit), reuse `MaxIcons.Clock`, `RadioRow`, `trPlural`.

## Risks / Trade-offs

- 240 minutes of front-end task power consumption/heat generation - the user chooses and bears the responsibility. Not providing "unlimited" gear is the minimum compromise; the default gear remains unchanged, and there is no change in the behavior of existing users.
- The full budget of each sub-task can theoretically add up to a sandbox time of 240×N - the sub-tasks are arranged by the main task and each has a step budget. This is the status quo (each 30 minutes), and the proportion remains unchanged.
- The new string requires 11 language directories to be synchronized, check `tools/i18n` for details.
