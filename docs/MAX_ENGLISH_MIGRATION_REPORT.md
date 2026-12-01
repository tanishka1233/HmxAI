# MAX English Migration Report

Branch: `feature/max-english-ai`
Base: `feature/max-source-cleanup` (a0c9cb5)

## AI language migration results
- First-party AI instructions and default assistant content translated to English where safe.
- Multilingual response directives preserved per user-selected language.
- Recognition dictionaries and language-selection behavior unchanged.

## Source comment translation results
- 638 non-English comment lines across 372 files translated to English.
- Verified with `verify_comments.py`: `REMAINING COMMENT LINES: 0`.

## Recognition preservation results
- All multilingual button/OCR/accessibility matching data preserved.
- Recognition tests intact.

## Android localization preservation results
- No `res/values*` directories modified.
- Default resources remain English; localized resources untouched.

## Changed files
- See `git diff --stat` on branch `feature/max-english-ai`.

## Git commit
- (to be filled after commit)

## GitHub Actions results
- (to be filled after CI run)

## Remaining issues
- Internal build-time validation messages in `KnowledgeIndex.kt`/`SiteCommands.kt` remain Chinese (developer tooling).
- Internal evidence/trace data labels remain Chinese for parser compatibility (`当前 App:`, `网页标题`, `网页正文`, `退出码`, `生效`, `画面没变化`, `依据`).
- `Teach`/`SkillDrafter` tests updated for English generated output; legacy Chinese skill documents still accepted.
- `ListFailure.text` source wording intentionally kept Chinese (localized via `ModelsCopy`).
- Phase 2 (`mika_*`/`IMikaShell`/`max_` renames) not started.
