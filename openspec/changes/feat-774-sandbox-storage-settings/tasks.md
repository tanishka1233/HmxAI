## 1. Core quota injection

- [x] 1.1 `Attachments` Add `AttachmentLimits(maxFileBytes, workspaceMaxBytes)` + `DEFAULT` (= current constant); `importInto`/`withTaskFiles`/`roomFailure`/`copyOne` Add `limits` parameters (default DEFAULT, zero change in behavior)
- [x] 1.2 `FeatureFlags` plus `attachment_max_mb` (gear 200/512/1024/2048, default 200) and `workspace_max_gb` (gear 4/8/16/32, default 4) read/write + fall back to default outside the gear
- [x] 1.3 Wiring three callers: `MaxApp.importAttachments`, `androidWechatImages`, room, `PhoneTaskFiles.start`, `PhoneTaskFiles.start` (preceded by sum check and room lambda

## 2. Setting UI and copywriting

- [x] 2.1 `DuringWorkScreen` Add two lines (upper limit of single file/upper limit of workspace) + two-level pop-up window (according to `SandboxBudgetDialog` mode), `SettingsScreen` transparent transmission status and callback
- [x] 2.2 `chat_attach_too_large` Add `%2$s` actual gear placeholder; rendering point (ChatScreen TOO_LARGE branch) formats the current gear; all languages synchronize this string
- [x] 2.3 New setting string (title×2, gear copy)×12 language, run i18n to check

## 3. Testing and Verification

- [x] 3.1 Single test: FeatureLimits Gear analysis (unset/fall within gear/out of gear); Attachments Inject small limit rejection, DEFAULT release A/B; after relaxing the upper limit of the work area room check and release
- [x] 3.2 Local full amount: `./gradlew :core:test :core:cliTest :app:testDebugUnitTest` + relayTest (Go) + i18n Check all green
- [x] 3.3 Real machine inspection: Default gear display → Adjust gear and write back → Restore default; screenshot to obtain evidence evidence/

## 4. PR

- [x] 4.1 Push branch, build PR (title "Current Status → Change" sentence pattern, correlation #774, first-screen actual test evidence, truthfully state test coverage)
- [x] 4.2 etc. CI Four groups all green (app/cli/core/relay Four groups pass)

## 5. PR #797 review Rework (scheme A: the stall only covers the import of chat attachments and device files)

- [x] 5.1 rebase to latest main with #800: `Attachments`/`AndroidDeviceFiles`/`TaskRun` conflicts resolved with new structure (importOne's onCopied refactoring coexists with limits; device imports collapsed into `DeviceWorkspaceImports`)
- [x] 5.2 Lines outside the rollback range: `WechatImageFiles` (room checks back to fixed `WORKSPACE_MAX`, removes the construction period gear snapshot), `PhoneTaskFiles` (precedes sum and room checks back to fixed values), the two files have zero difference with main
- [x] 5.3 New entrance wiring within the range: `DeviceWorkspaceImports` Add `limits: () -> AttachmentLimits` provider, `copy()` successive fetch; `TaskRun` Construction point injection FeatureFlags gear
- [x] 5.4 Set two strings of subtitles ×12 language rewriting, stating "Only chat attachments and device files are imported; WeChat/computer maintains fixed quota"
- [x] 5.5 Single test: `DeviceWorkspaceImportsTest` Add the use case of "sequential withdrawal of stalls, small limit rejection/relaxation and release"
- [x] 5.6 Local full quantity (core/cli/app single test + i18n check) + openspec validate——app single test 3300+ all green (core/relay and main zero difference without re-running, CI guarantee)
- [ ] 5.7 Push, update PR description, reply review comment, etc. CI Four groups of all green - the first three have been completed (d920103e has been pushed, the text has been changed, scope decision-making and CI two comments have been posted); app/cli/relay green, core red main itself `DocsConsistencyTest` was marked red by the maintainer's 2026-11-22 planning document (this branch core//docs/ has zero changes, main two tip failed with the same version), main after being converted to green rebase re-pushed to close the loop
