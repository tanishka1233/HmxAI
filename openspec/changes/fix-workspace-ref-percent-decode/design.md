# Design: Yield percent decoding of reference link targets

## Context

- Output reference link: `MarkdownModel.workspaceRefs` (commonmark-java traverses Link/Image targets) →
  `outputRefsParsed` (`SandboxPaths.normalize` filter out of bounds) → `AttachmentMessage.Item(path)` →
  Card name/thumbnail (`AttachImage.Sent` → `AttachFiles.relative` + file gate)/click to open
  (`AttachFiles.openSent` same gate).
- Empirical (native JDK + project used commonmark-java 0.30.1): `[x](/workspace/my%20file.csv)`
  destination returns `my%20file.csv` as-is, `[](<...>)` returns the naked form as-is - the parser is not responsible for decoding,
  The application layer uses whatever it gets. The current code is not decoded, and the encoding target does not match the real file name.
- Warehouse precedent: `ProxyAddress.decodeCredential` uses `URLDecoder.decode(v.replace("+", "%2B"),
  "UTF-8")`；`WebUrlPolicy`/`SearchEngine` 用 `runCatching { URLDecoder.decode(...) }` 容错。

## Goals / Non-Goals

**Goals:**
- Models written according to the CommonMark/URL convention of `%20`, `%E6%8A%A5` and other escaped references can display the correct file name and can be clicked.
  Thumbnails can be loaded.
- Literal `+` and illegal literal `%` sequences in file names are not destroyed.

**Non-Goals:**
- The path analysis of `openSent`/thumbnails is not changed (they already get the final path, no need for double candidate fallback).
- Don't handle `/opt/mika/skills` references that render non-openable bounds (another thing this change doesn't touch).

## Decisions

1. **The decoding point is placed at `workspaceRefs` extraction** (not `outputRefsParsed` or further downstream).
   Reason: Single caller (`WorkspaceRef.kt`), one place to decode the entire link (name, category, thumbnail, open) naturally
   Get the correct path; and deduplication is also done after decoding, `a%20b` and `a b` will not count two cards twice.
2. **Use `java.net.URLDecoder` + `+` to pre-replace, and keep the original string if it fails**, follow the `ProxyAddress` precedent:
   `runCatching { URLDecoder.decode(dest.replace("+", "%2B"), "UTF-8") }.getOrDefault(dest)`。
   - `+` must be protected: the file name can contain the literal `+`, URLDecoder will treat it as a space.
   - Failure (illegal `%` sequence throws IllegalArgumentException) Keep the original string: the file name contains `%` (such as
     `100%.csv`) are still available as `[](<...>)` bare references and are not discarded entirely.
3. **Decoding before `SandboxPaths.normalize`**: `%2F` decodes `/` and will participate in normalization according to the path separator and will still be
   Circled within `/workspace`, no new cross-border areas are added.
4. **The main answer is that the wiring diagram `FinishedReply` looks like `StatusCard`**: `Done`’s answer is the same as
   `Cancelled`'s instructions (summary) are all "answer sample text", which can be found under `MarkdownText` in the operation area
   (`ReplyActions`), draw `OutputRefs`, and click to copy `FinishedReply`
   `AttachFiles.openSent` + failed toast. `conversationId` as `StatusCard` new parameter
   `exchange()` is passed in (the value already exists there). `Failed.reason` The reason for failure is not the answer, so no answer;
   Streaming drafts (`DraftText`) are not picked up (`FinishedReply` are also drawn only after finishing speaking).
   The test caliber follows the maintainer's precedent for this function (7edc0747): analysis layer JVM single test + real machine walkthrough, and the rendering layer is not added
   Compose Test.

## Risks / Trade-offs

- [Literal `%20` file name `<>` naked reference will be misinterpreted as a space] → Accept: `%` in the link target press URI The semantics are
  Escape characters (consistent with browsers); the probability that the model generates a literal `%` filename is much lower than the probability of encoding spaces/Chinese according to the rules.
  Document this boundary in design and testing.
- [After decoding `Item.path` has changed, will the old card rendered in the historical session become invalid] → The old card is from the old version rendering, which is
  Affected by the same defect (cannot be opened); after decoding and re-rendering, it changes from being unable to be opened to being able to be opened, with no fallback.

## Migration Plan

Single commit fix + single test; no data migration. Rolling back restores `workspaceRefs` to one location.

## Open Questions

(none)
