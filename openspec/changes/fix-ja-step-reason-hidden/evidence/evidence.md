# fix-ja-step-reason-hidden Evidence collection

Date: 2026-11-21 · Branch: `fix/ja-step-reason-hidden` (based on main 7101e997, v0.1.50)

## Defect location (code reading + character interval fact)

- Introducing commits: f010acab (#765, released by v0.1.50.
- `ChatViewModel.kt` Original `shouldHideRawReason`: `reason.any { it in '\u4e00'..'\u9fa5' }` is hidden in non-Chinese interface.
- `languageDirective("ja")`（同提交引入）要求模型用日语写全部用意；日语书面语必混汉字（検索/設定/連絡先…，均落在 U+4E00–9FA5），假名（U+3040–30FF）是唯一可靠的日/中字符级判别信号。
- Conclusion: In the Japanese interface, the intention of writing the model according to the instructions is almost always hidden, and `StepRow.text` (two entries for step lines and collapsed state summary) degenerates into localized titles.

## Behavior matrix (before revision → after revision)

| Interface | Purpose | Before revision | After revision |
|---|---|---|---|
| ja | 日语（漢字+仮名） | 隐藏 | 显示 |
| en and other non-Chinese | Chinese | Hide | Hide (unchanged) |
| en and other non-Chinese | Japanese | Hide | Show (rare breach scenario, display information loss is smaller) |
| zh Simplified/Traditional | Any | Display | Display (unchanged) |
| Non-Chinese | Pure Chinese characters without kana (confirm setting) | Hide | Hide (cannot be distinguished from Chinese, keep it truthfully) |

## Test verification

New/Modified: `app/src/test/java/com/wangzan101/mika/ui/StepRowLanguageTest.kt`
- `testShouldKeepJapaneseReasonInNonChineseLocale`：非中文界面「検索ボタンをタップして連絡先を探す」「「微信」アプリを開く」不隐藏；中文界面日语照常显示。
- `testShouldHideKanjiOnlyReasonInNonChineseLocale`: "Configuration Confirmation" is still hidden (remaining limitation).
- `testStepRowTextShowsJapaneseReasonUnderJapaneseUi`: When ui_locale=ja, `StepRow.text` directly returns the Japanese meaning (end-to-end assertion).

**Counterfactual verification** (anti-idling test): After temporarily turning the discriminant back to the old version `reason.any { it in '\u4e00'..'\u9fa5' }`,
`StepRowLanguageTest > testShouldKeepJapaneseReasonInNonChineseLocale FAILED`、
`StepRowLanguageTest > testStepRowTextShowsJapaneseReasonUnderJapaneseUi FAILED`（BUILD FAILED in 8s）；
After restoring the repaired version, the same type is all green (BUILD SUCCESSFUL in 6s). Temporary changes use strings to accurately replace advance/return, git checkout are not used, and `git diff` are reviewed afterwards and only formal changes remain (4 lines of implementation + 34 lines of testing).

## Full local testing

- `./gradlew :core:test :core:cliTest :app:testDebugUnitTest` → BUILD SUCCESSFUL（5m；cli 89 tests OK）
- `python3 -m unittest discover -s tools/i18n` → 12 tests OK
- `python3 tools/i18n/translations.py check` → 3699 resources across 12 UI languages passed
- relayTest (Go) is not running locally: the change only involves the app side display judgment, does not touch the core/relay code, and will be reviewed with CI.

## The unfinished part (truthfully)

- No real machine walkthrough was performed: a Japanese interface + an end-to-end task of real model output in Japanese is required, which is costly and relies on model behavior; the judgment logic has been covered by a single test (including counterfactuals) injected into the ui_locale stub.
