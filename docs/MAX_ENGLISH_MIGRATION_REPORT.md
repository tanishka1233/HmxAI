# MAX English Migration Report

Branch: `feature/max-english-ai`
Base: `feature/max-source-cleanup` (`a0c9cb5`)
Target: English-first AI instructions, prompts and source comments while keeping MAX / `com.hmx.assistant` / HMXPANEL identity and all multilingual recognition and Android localization resources intact.

## AI language migration results
- First-party AI instructions and default assistant content translated to English where safe.
- Multilingual response directives preserved per user-selected language.
- Recognition dictionaries and language-selection behavior unchanged.
- Legacy Chinese protocol/localized source strings remain readable through explicit backward-compatibility paths (see below).

## Source comment translation results
- 638 non-English comment lines across 372 files translated to English.
- Verified by re-scanning the source tree after translation: `REMAINING COMMENT LINES: 0`.

## Recognition preservation results
- All multilingual button/OCR/accessibility matching data preserved.
- Recognition tests intact.

## Android localization preservation results
- No `res/values*` directories modified.
- Default resources remain English; localized resources untouched.
- `Bucket 1` Android localization resources and `Bucket 3` multilingual recognition dictionaries/tests were not changed.

## Failure inventory (CI triage)

Failures were classified before each fix cycle:

| Class | Meaning |
| --- | --- |
| A | Expected-string mismatch after an intentional English migration |
| B | Golden snapshot drift caused by intentional source changes |
| C | Real behavior regression |
| D | Recognition/fixture drift |
| E | Infrastructure or flaky test |

| Class | Test(s) | Root cause | Correction |
| --- | --- | --- | --- |
| A | `ScreenMapRenderTest` (`renderMapListsScreensAndOutgoingEdges`, `renderMapFor...`) | Production map text is now English (`Now on the ... screen`, `Tap ... -> ...`), tests still asserted Chinese. | Updated assertions to the final English wording. |
| A | `TeachRouteTest` (`foldsLauncherStepsIntoOneDirectLaunch`, `appSwitchMidDemoBecomesOneSwitchStep`, `demoStartedInsideAnAppDoesNotInventALaunchStep`, `windowOnlyPackagesDoNotBecomeTheEntryApp`) | `TeachRoute` emits `Launch` / `Tapped` / `Switch to` / `Return to`; `Teach.kt` still capitalized step labels inconsistently, and a test had over-escaped quotes. | Capitalized `Teach.kt` step labels to match `TeachRoute`, corrected test escaping, updated assertions. |
| A | `SkillDrafterTest.requestHasNoScreenText` | Draft request uses `Goal: ` with a space after the colon. | Updated expectation to `Goal: 给...`. |
| A | `ToolDispatcherInteractTest.actionsAreLogged` | Action log now says `Applied` instead of `生效`. | Updated expectations to `Applied`. |
| A | `SelfCheckReportTest.issueLinkPrefillsOnlyTheTitle` | Issue title is now `[Compatibility] ...`, so the URL encodes `Compatibility` rather than `兼容性`. | Updated the expected percent-encoded URL. |
| A | `DeskToolExecutorTest` / `DeskTools` | `WORDS_DESCRIPTION` had been translated although the desk-tool schema text is a localized/protocol string. | Restored the Chinese source string and matching test, consistent with the other intentionally Chinese protocol labels. |
| B | `PromptSurfaceTest` (`systemPromptPerCombination`, `rolePrompts`, `toolDefinitions`, `layeredSurfaces`) | Prompt sources and tool descriptions intentionally changed to English; goldens were stale. | Regenerated `prompt-surface/**` from sources on CI. |
| B | `PromptLayoutTest.layerSizesRendered` | Layer byte sizes changed with the English prompt edits. | Regenerated `prompt-surface/sizes.txt` and `layers/sizes.txt`. |
| B | `LoopScenarioTest` (`irreversibleDoneDirectlyIsVerified`, `ungroundedValueIsNudgedOnceThenLabelled`) | The English verifier prompt changes the verifier request text/hash in loop snapshots. | Regenerated `loop-snapshots/l_unconfirmed_labelled.txt` and `m_irreversible_verified.txt`. |
| B | `SystemPromptAssemblyTest.goldenPerCapabilityCombination` | Sandbox capability system prompts changed because the English `run_command` description and sandbox prompt were restored. | Regenerated `prompts/golden/*.txt` with `UPDATE_GOLDEN=1`. |
| C | `VerifierSourcesTest.commandOutputGroundsTheAnswer` | **Real regression:** changing `退出码` to `Exit code` made `Redactor.CODE_WORD` treat the word `code` as a one-time-code marker and mask the nearby 4-digit result (`1287`) as `***`. | Excluded `code` immediately preceded by `exit ` from the one-time-code marker regex. Exit-status numbers are no longer redacted; real OTP/code masking is unchanged. |
| C | `ToolDispatcherSandboxTest.sandboxFactsFeedTheVerifierEvidence` | Same `Exit code` / `Redactor` masking regression: `1287 data.csv` became `*** data.csv` in evidence. | Fixed by the same `Redactor` change. |
| D | `ChatViewModelTest`, `RunLearningMemoryTest`, `SedimentationWiringTest`, `KnowledgeIndexTest`, `DeskToolExecutorTest`, `SkillDrafterTest`, `PersonalAgentTest`, `NoticeRunsTest`, `AgentLoopScreenMapTest` | Earlier rounds of English status/tag strings changed assertions or fixtures. | Added backward-compatible Chinese/English parsing where the source is protocol/localized, otherwise updated expectations. No assertions were weakened and no tests were skipped. |
| E | `WebDownloadsTest.perTaskQuotaAndTimeout`, `CapsulePreviewTest.unchangedFramesAreNotPushed` | One-off app-test failures; both passed on the following runs without production changes. | Re-ran; no code change. |

## Golden regeneration
Local Gradle/APK builds were not run because the device had less than 1.5 GB available RAM. Goldens were regenerated on GitHub Actions instead:
- A temporary `snapshots (regen)` job ran filtered core tests with `-PupdateSnapshots` and `UPDATE_GOLDEN=1`.
- The job uploaded `prompt-surface`, `loop-snapshots` and `prompts/golden` artifacts.
- Regenerated files were reviewed, committed, and the temporary job was removed from `.github/workflows/ci.yml`.

## Backward compatibility kept (intentional)
- Action protocol/localized labels remain Chinese where parsers or localized UI depend on them: `当前 App:`, `网页标题`, `网页正文`, `依据`, `生效`, `画面没变化`, `退出码`.
- `ListFailure.text` stays Chinese (localized through `ModelsCopy`).
- `StopSummary` localization table, `CANCELLED_OUTCOME = "已取消"`, `WEB_CHANNEL_PREFIX = "用网页"`, eval `CHANNEL_PREFIX`, and `AttachmentLines` `"附件:"` remain Chinese.
- `Site ` detection accepts legacy `网站 ` in `ChatEvidence.kt`, `CapsuleThread.kt` and `TaskMemoryRecorder.kt`.
- `PersonalAgent` accepts both `已取消` and `Cancelled`; memory notes and `Scoring` still recognize legacy Chinese status words (`核查未通过`, `已安全停止`, `步上限`).
- `SkillDrafter.SECTION_TITLES` still accepts the Chinese headings (`入口`, `步骤`, `容易出错的地方`, `怎样算办成`, `什么时候停下交给用户`).
- `Teach` legacy `insertBefore` behavior preserved.

## Verification
- Source comment verifier: `REMAINING COMMENT LINES: 0`.
- CI: `relay (Go)` and `cli (Python)` passed consistently; `app (Android)` passed on runs `46713006144`, `46720565733`, `46726212182`, `46796364225` and `46798999527`.
- Core after the string and `Redactor` fixes failed only on golden snapshots (run `46798999527`, 4545 tests, 7 golden failures, 1 skipped).
- Final full CI run after committing regenerated goldens: `46800282879` — **success** for `core (JVM)`, `app (Android)`, `relay (Go)` and `cli (Python)`; debug APK and signed release APK steps completed in the app job.

## Remaining issues
- Internal build-time validation messages in `KnowledgeIndex.kt` / `SiteCommands.kt` remain Chinese (developer tooling).
- Internal evidence/trace labels listed above remain Chinese for parser compatibility and localized source behavior.
- Phase 2 (`mika_*` / `IMikaShell` / `max_` renames) not started.
