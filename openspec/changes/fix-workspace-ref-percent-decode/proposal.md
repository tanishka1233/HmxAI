# Proposal: The `/workspace` link target quoted by the output cannot be decoded if it is escaped with a percent sign.

## Why

main `b63f358d` (output reference, not yet released with the version) has two gaps, and the real machine walkthrough (PR #748) hit them one after another:

1. **The main answer does not render the quote card at all**: `OutputRefs` is only connected to the interjection reply (`FinishedReply`);
   Task answers (`ExchangeStatus.Done`) and explanations after stopping (`Cancelled.summary`) only draw
   `MarkdownText`, the prompt word `6e927608` clearly says to the task sandbox "the result file is delivered using Markdown reference"——
   The model does so, but the user cannot see the card. Walk-through test: task answers include
   `![…](/workspace/%E6%8A%A5%E5%91%8A.png)` and `[my report.csv](/workspace/my%20report.csv)`,
   The interface only has inline text, no thumbnails, and no file cards.
2. **Link target percent sign escape is not decoded**: `MarkdownModel.workspaceRefs` vs Markdown link/image target
   Do not perform percent sign decoding (commonmark-java 0.30.1, the actual measurement returns `my%20file.csv`, `%E6%8A%A5%E5%91%8A.png` as is.
   When the model refers to a file name with spaces according to the CommonMark rule, it must write `%20` (naked spaces are illegal in the `[](...)` target),
   It is customary to reference Chinese file names according to URLs in the form `%E6%8A%A5` - even if these references are rendered, their names will have encoded strings.
   Card, click to open the file gate and the file cannot be found according to the literal path, and the message "File does not exist" will pop up; the picture thumbnail is empty. Fix it before it's released.

## What Changes

- `StatusCard` (`ChatScreen`) supplements `OutputRefs`: `Done`'s answer, `Cancelled`'s explanation (summary)
  Render the reference card below `MarkdownText` and click to remove the existing `AttachFiles.openSent` (photo `FinishedReply`
  , `conversationId` is passed in as a new parameter).
- `MarkdownModel.workspaceRefs` The extracted link/image target is first **percent-tolerant decoded** (`%HH` press UTF-8
  solution; illegal escapes are retained as they are), and then enter the deduplication and subsequent `SandboxPaths.normalize` filtering.
- Decoding follows the existing precedent in the warehouse (`ProxyAddress.decodeCredential`): replace `+` before `URLDecoder` with
  `%2B`, the literal `+` in the file name cannot be converted into spaces; when decoding and throwing an exception, the original string is retained (the literal `%` file name is still available
  `[](<...>)` naked form reference).
- Complement `MarkdownModelTest` (decoded shape) and `WorkspaceRefTest` (decoded path into `Item.path`, photo
  The classification is correct); the wiring is based on the maintainer's test caliber for this function (analytical layer single test + real machine walkthrough).

## Capabilities

### New Capabilities
- `workspace-ref-parsing`: Answer `/workspace` Extraction of output references and parsing before rendering (including percent sign escaping)
  Decoding semantics, out-of-bounds filtering).

### Modified Capabilities

(None - this feature has just been implemented in main, and there is no corresponding specification under openspec/specs yet.)

## Impact

- `app/src/main/java/com/wangzan101/mika/ui/MarkdownModel.kt` (workspaceRefs in one place, about +10 lines)
- `app/src/test/.../MarkdownModelTest.kt`, `WorkspaceRefTest.kt` (new use case)
- Downstream `WorkspaceRef.kt`/`ChatAttachments.kt`/`AttachSources.openSent` No need to change, after getting the decoding
  The path is restored and opened.
