## Why

issue #774 reported three hard-coded sandbox limits: budget time (PR #780 has been made adjustable), workspace space (4 GB),
The size of a single uploaded file (200 MiB). The last two are still written in `Attachments` constants: chat attachments / WeChat pictures /
When computers send tasks with files, they will hit the upper limit of 200 MiB single file and 4 GB workspace. Users have no way to relax and can only watch.
Looking at "Upload failed: more than 200 MiB". According to the same mode of the merged sandbox duration, open these two storage limits as
Gear radio in settings.

## What Changes

- Added FeatureFlags key and read: `attachment_max_mb` (gear 200/512/1024/2048, default 200, zero change in stock behavior),
  `workspace_max_gb` (gear 4/8/16/32, default 4).
- `Attachments`'s single file limit and workspace limit were changed from object constants to injectable parameters (default = current constants, existing callers and
  The behavior remains unchanged when the test does not pass parameters). The stall only covers two device-side import entrances: chat attachments (MaxApp.importAttachments) and
  Device file import (#800's `DeviceWorkspaceImports`, SAF authorization directory and mobile assistant), each time the file is imported, the file is taken;
  Computer transmission (`RemoteTaskFiles`/`PhoneTaskFiles`) and WeChat protocol layer (`WechatImages` 10 MiB) are not within the scope,
  Keep limits fixed (PR #797 review Explicit scope decisions).
- The "Task Run" setting page adds two rows of radio options (according to SandboxBudgetDialog mode): upper limit of single file and upper limit of work area.
- The failed copy "exceeded the 200 MiB limit" in the chat was changed to include the actual upper limit value (`chat_attach_too_large` with placeholder added and synchronized
  All translated).
- The lower limit of the remaining space of the device `MIN_FREE` (500 MiB) is the device safety line and is not open.

## Capabilities

### New Capabilities

- `sandbox-storage-limits`: The upper limit of the size of a single uploaded file and the upper limit of the workspace space can be adjusted by the user according to fixed gears in the settings.
  The default is consistent with the existing 200 MiB / 4 GB; the gear limit only restricts the import of chat attachments and device files into two entrances, computer transmission and WeChat pictures
  Keep limits fixed and set copy to indicate the range.

### Modified Capabilities

(None - `sandbox-time-budget` is the ability that has been integrated in the previous piece, and its requirements are not affected this time.)

## Impact

- `app/src/main/java/com/wangzan101/mika/cap/sandbox/Attachments.kt`: constant → injection parameter.
- `app/src/main/java/com/wangzan101/mika/settings/FeatureFlags.kt`: Two new keys + gear verification.
- `app/src/main/java/com/wangzan101/mika/MaxApp.kt`: The chat attachment calls the click FeatureFlags.
- `app/src/main/java/com/wangzan101/mika/task/DeviceWorkspaceImports.kt` (#800 new): Injection during construction
  `limits: () -> AttachmentLimits` provider, `copy()` are fetched and passed to `Attachments.importOne` successively;
  `TaskRun.kt` constructs the point connected to FeatureFlags. The WeChat/computer path does not change (`WechatImageFiles.kt`, `PhoneTaskFiles.kt`
  zero difference from main).
- `app/src/main/java/com/wangzan101/mika/settings/ui/SettingsSubPages.kt`, `SettingsScreen.kt`: Setting line + gear pop-up window.
- `app/src/main/res/values*/strings_chat.xml`: `chat_attach_too_large` plus `%2$s` placeholder, all languages ​​are synchronized.
- `app/src/main/res/values*/strings_settings.xml`: New string ×12 language.
- Single test: FeatureFlags gear analysis, Attachments limit injection (rejection of small limit/release after relaxation), copy formatting.
