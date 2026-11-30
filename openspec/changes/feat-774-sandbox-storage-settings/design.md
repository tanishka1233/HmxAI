# design: Adjustable sandbox storage limit (follow-up to #774)

## Context

PR #780 The cumulative duration of the sandbox command has been made into a single gear selection on the "Task Run" page. The mode is:
FeatureFlags New key (only recognize the value in the gear, fall back to the default outside the gear) → call point reading flags transparent transmission →
Set page level popup (`SandboxBudgetDialog` mode) → new string ×12 languages.
This time, the remaining two hard-coded limits of #774 are transformed into isomorphic modifications:

- Single file 200 MiB: `Attachments.MAX_BYTES`, checked when accumulating block by block in `copyOne`;
- Workspace 4 GB: `Attachments.WORKSPACE_MAX`, in `roomFailure` (chat attachment) and
  `WechatImageFiles`/`PhoneTaskFiles` comes with the room check to compare.

All three import paths converge to `Attachments.importInto` / `Attachments.withTaskFiles`.

## Goals / Non-Goals

**Goals**
- The two limits are adjustable by gear, and the default behavior is consistent with the status quo byte by byte (not set = 200 MiB / 4 GB).
- The stall covers the import of chat attachments and device files (`DeviceWorkspaceImports` of #800: SAF authorization directory + mobile assistant),
  Import the current file each time (not the construction snapshot).
- The over-limit prompt contains the actual gear value, no longer hard-coding 200 MiB.

**Non-Goals**
- PC Transmission (core `RemoteTaskFiles` of `MAX_BYTES` 200 MiB, app `PhoneTaskFiles` of workspace fixed workspace check)
  Do not connect the gears - there is no setting interface on the computer side CLI, and the separation of the limits on both sides will be misleading; keep it fixed and write the setting copy (PR #797 review).
- WeChat pictures do not connect to the file level - the protocol layer `WechatImages.MAX_BYTES` (10 MiB) takes effect independently in the download/verification stage, and the entire paragraph
  The `ByteArray` memory method is also not suitable for scaling to hundreds MB; app side room checks remain fixed `WORKSPACE_MAX`.
- The remaining space safety line of the immovable device is `MIN_FREE` (500 MiB, device safety).
- Upload temporary storage without using the browser `UploadStaging` (web Automation domain, another story), sharing limit
  `ShareRules.MAX_BYTES` / `SHARE_MAX_BYTES` (sandbox → user export, foolproof purpose),
  `AttachSources.MAX_BYTES` (UI decoding cache, non-user contract).
- There is no custom value input, only the gear level (consistent with the gear level convention of task steps/duration/token budget).

## Decisions

1. **Use small value objects for quota injection without using loose parameters. **
   `Attachments` Riga `data class AttachmentLimits(val maxFileBytes: Long, val workspaceMaxBytes: Long)`
   Associated with `DEFAULT` (= present constant). `importInto`/`withTaskFiles`/`roomFailure` Add
   `limits: AttachmentLimits = AttachmentLimits.DEFAULT` parameters.
   The alternative (each method has two Long parameters) has to pass through three layers on the `withTaskFiles` link, which is tiring to read;
   The alternative (turning Attachments into a stateful class) involves too much. Constant ontology retained——
   Existing references to `MIN_FREE`, tests, and WechatImageFiles/PhoneTaskFiles continue to be used.

2. **Gear value: single file 200/512/1024/2048 MiB, work area 4/8/16/32 GB. **
   Just like the duration gear, "the default is in the first gear, doubling upwards". 32 GB Cap: rootfs Shared with all workspaces
   No matter how big the mobile phone user partition is, it is easy to eat through the system disk; single file 2 GiB is capped: no matter how big it is, users should be guided to
   Computer connection/file manager, chat attachment channel is not suitable for carrying the number GB.
   prefs stores MB numbers (`attachment_max_mb`) and GB numbers (`workspace_max_gb`),
   读取时 `takeIf { it in 档位 } ?: 默认`——与 `sandboxBudgetMinutes` 同一防御。

3. **The setting entrance is placed on the "Task Run" page (DuringWorkScreen), next to the sandbox duration slot. **
   #774 The user perspective is a set of three items (time/space/single file) in the "sandbox limit", and the duration is already
   DuringWorkScreen; if removed, they will be dismantled. UI Copy `SandboxBudgetDialog` (single selection,
   No "no limit"). Display value reuses `SandboxCopy.size` existing capacity format.

4. **Over-limit copy: `chat_attach_too_large` plus `%2$s` (actual gear value), the rendering point is
   Format the current gear. ** Rendering point (ChatScreen of AttachmentFailureReason.TOO_LARGE
   Branch) already has context, just read FeatureFlags once and format it; no longer
   `AttachmentFailure` contains the number of bytes (the reason is that the enumeration is mapped by ChatViewModel, expanding the model
   Big impact). The gear read is SharedPreferences once getInt, the rendering frequency is low, and there is no performance problem.

5. **Connection point: two entrances, the stalls are taken one by one. **
   `MaxApp.importAttachments` (chat attachment) and `TaskRun` are injected when constructing `DeviceWorkspaceImports`
   `limits: () -> AttachmentLimits` provider, `copy()` Each import is passed to `Attachments.importOne`
   (#800 Collaps device import into this class, SAF `fromFolder` and assistant `fromHelper` share `copy`, one connection takes effect in two ways).
   WeChat is not connected to the computer path (see Non-Goals). Changes to settings take effect immediately (new values will be read next time you import) - there is no storage limit
   Regarding the consistency issue of "Ongoing Tasks", the import is instantaneous on a file-by-file basis.

## Risks / Trade-offs

- [The user partition is filled up after the gear is increased] → `MIN_FREE` 500 MiB The safety line is copyOne every 16 MiB
  Check again, regardless of the gear position, and keep it safe.
- [Change `chat_attach_too_large` Add placeholder to omit a certain language] → `tools/i18n` of parity
  The check will be red, blocked by CI.
- [Scope was misunderstood as being valid for all entrances] → Set the subtitle to state "Only chat attachments and device files are imported; WeChat/computer maintains a fixed limit";
  `DeviceWorkspaceImportsTest` Asserts provider are fetched successively (it will take effect when the same instance is adjusted to prevent rollback to a structural snapshot).

## Migration Plan

Purely add the prefs key, default value = current behavior, no migration required; rollback = delete the setting line (the remaining keys in prefs are unreadable).

## Open Questions

None - stall collections and entry locations follow the pattern accepted by the maintainer in #780.
