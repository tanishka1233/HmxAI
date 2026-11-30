## 1. Repair

- [x] 1.1 `MarkdownModel.workspaceRefs`: Extract the Link/Image target and follow the `ProxyAddress` precedent
  Tolerant percent sign decoding (`+` is pre-replaced with `%2B`, `runCatching` fails to retain the original string), deduplicates and returns
- [x] 1.2 Confirmation `WorkspaceRef.outputRefsParsed` No need to change (normalize Filtering is still checked after decoding
  `..` and out of bounds)

## 2. Test

- [x] 2.1 `MarkdownModelTest`: `%20`, Chinese `%E6%8A%A5`, literal `+`, illegal `%` sequence,
  `<>` naked form is not affected, `%2F` is still trapped by normalize after decoding
- [x] 2.2 `WorkspaceRefTest`: The `Item.path` parsed from the encoding reference is the decoding path and photo classification is correct.
  Out-of-bounds encoding references (such as `%2E%2E`) are discarded
- [x] 2.3 Run `:app:testDebugUnitTest` related filtering and `:core:test` full volume to confirm that there is no regression

## 3. Main answer wiring (real machine inspection found: Done/Cancelled does not render reference cards)

- [x] 3.1 `StatusCard` Add `conversationId` parameters (passed in at the calling site `exchange()`, `Done`'s answer
  Draw `OutputRefs` under `MarkdownText` and over `ReplyActions` with `Cancelled`,
  Click on `FinishedReply` of `openSent` + fail toast
- [x] 3.2 Re-test of the reinstalled and repaired version of the real machine: the task answer contains `%20`/`%E6` When quoting, the card appears, the name is decoded, and it can be opened by clicking on it.
  Screenshot evidence collection

## 4. Delivery

- [ ] 4.1 Submit (Chinese submission information), push branch `fix/workspace-ref-percent-decode`, establish PR association
  Output citation function background, single test results and commonmark 0.30.1 behavioral empirical explanation are attached to the text.
- [ ] 4.2 etc. CI Four groups (app/core/cli/relay) are all green; real machine walkthrough to obtain evidence `evidence/` and supplement PR
