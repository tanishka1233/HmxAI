## 1. core: Guard and pass-through

- [x] 1.1 `SandboxGuard.exhausted()` dynamically output minutes according to `budgetMs`; new `SandboxGuardTest`: under default/customized budget, no rejection if less than full, no rejection if full (error code, usedMs, message contains actual minutes), `capTimeout` until the remaining time is reached and legal requests are not moved
- [x] 1.2 `SandboxCapability` Add `budgetMs: Long = SANDBOX_BUDGET_MS` to construct parameters and use them for `guard()`; `TaskTools.toolDispatcher` Add `sandboxBudgetMs` for transparent transmission of parameters (the default value remains unchanged, and no changes are made to other callers)
- [x] 1.3 `./gradlew :core:test` All green

## 2. app: Storage and wiring

- [x] 2.1 `FeatureFlags` Added `sandboxBudgetMinutes()`/`setSandboxBudgetMinutes()` (gear 30/60/120/240, 0/illegal = default 30); added `FeatureFlagsSandboxBudgetTest`: default, gear round trip, illegal value fallback
- [x] 2.2 `TaskRun` Main task and sub-task `toolDispatcher` call in `sandboxBudgetMs`

## 3. app: Set entrance and copywriting

- [x] 3.1 `SettingsSubPages.DuringWorkScreen` Add parameters, `ListRow` (display the current gear minutes) and `SandboxBudgetDialog` (RadioRow gear, no "unlimited"); `SettingsScreen` wiring status and callback
- [x] 3.2 `strings_settings.xml` (values + all language directories) plus `settings_sandbox_budget`, `settings_sandbox_budget_sub`, plurals `settings_sandbox_budget_minutes_n`; `python3 tools/i18n/translations.py check` Passed
- [x] 3.3 `./gradlew :app:testDebugUnitTest` All green

## 4. Verification and Delivery

- [x] 4.1 Local full quantity: `:core:test :core:cliTest :app:testDebugUnitTest` + cli two checks of i18n group
- [x] 4.2 Real machine smoke: the default file behavior remains unchanged + set 240 and the new task will take effect (logcat/ running record evidence collection, put evidence/)
- [ ] 4.3 `openspec validate`; branch, commit (Chinese), PR (related to #774, with test results and evidence description)
