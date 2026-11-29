# HMX-AI English-Only Repository Audit

Second, exhaustive repository-wide scan after the identity migration. Branch `feature/hmx-identity-migration`. No local APK builds; verification static + `tools/i18n/translations.py check` + GitHub Actions. Identity preserved: app **MAX**, package **`com.hmx.assistant`**, product **HMXPANEL**.

## Method

Unicode-aware scanner (Python `re`) over **every** first-party file, not just `res/values`. Detected ranges:

- CJK Unified Ideographs U+3400–U+4DBF, U+4E00–U+9FFF, U+F900–U+FAFF
- Hiragana U+3040–U+309F, Katakana U+30A0–U+30FF + U+31F0–U+31FF
- Hangul U+AC00–U+D7AF, U+1100–U+11FF, U+3130–U+318F
- Arabic U+0600–U+06FF/U+0750–U+077F/U+08A0–U+08FF
- Cyrillic U+0400–U+04FF
- Devanagari U+0900–U+097F
- Unicode-escaped forms (`\uXXXX`, `\u{...}`, Android `\uXXXX`, XML `&#x..;`) inspected in context; locale-directory + language-metadata contextual review.

Skipped directories: `.git`, `build`, `.gradle`, `.idea`, `.kotlin`, `node_modules`, `__pycache__`, `dist`, `out`, `target`. Binary/non-text skipped.

## Files scanned

- **4,771** total first-party files inspected; **4,688** text files.
- File types scanned (18): `.kt .java .xml .gradle(.kts) .md .json .yml .yaml .properties .toml .html .css .js .ts .sh .py .sql .txt .aidl .pro .cfg .conf .ini .csv .tmpl` (+ `gradlew`, `Makefile`, `NOTICE`, `LICENSE`, `*.aidl`, `persona.conf`, `baseline-prof.txt`, terminal assets, web fixtures, sandbox `mika` CLI script, `companions/`, `plugins/`).

## Second scan results (post-translation)

A successful CJK regex scan is **not** treated as proof every language is English; classification below is by context.

Raw Unicode match totals on first-party tree (pre-classification; includes exceptions listed below): ~55,667 lines / ~1.23M characters across `.kt .md .xml .json .html .txt .aidl .js .kts .properties .py .yml .yaml .conf .sh .java .css .toml`. These are dominated by retained **test-data**, **snapshot**, **matching-keyword**, **model-facing retained**, **third-party**, **legal**, **proper-noun** and **historical** content — not first-party user-facing English text.

### Verified English-only first-party surfaces (must be English — PASS)

- **User-facing UI**: all Android `res/values*/strings*.xml` translatable content English; 12 `values-*` locale sets English + parity (`translations.py check` = 4437 across 13, PASS); `app_name=MAX`, `MAX Dev`, `MAX Logs`, `HMXPANEL`; hardcoded `:app` user-facing strings English; `MAX` not `Mika`.
- **First-party prompts/instructions**: `:app` call/voice/briefing/persona/plugin prompts translated; `MAX` used. (`core` model-facing Chinese retained — see exceptions; `PersonaPrompt.DEFAULT_NICKNAME`.)
- **First-party translated docs added this pass**: `gradle.properties`, `settings.gradle.kts`, `app/lint.xml`, `app/src/main/baseline-prof.txt`, `app/src/main/assets/terminal/main.js`, `app/src/main/assets/sandbox/mika` comments (this pass), etc.
- **No mixed-language first-party natural-language sentences** introduced; translations preserve placeholders, `<xliff>`, formatted, `string-array`/`plurals`, `@string`, machine tokens.

## Counts by language (presence in first-party tree, pre-classification)

| Language | Files containing it (approx) | Retained-as-exception kinds |
|---|---|---|
| CJK Han (Simplified+Traditional Chinese) | ~3,000 | source comments, test data, snapshots, matching keywords, model-facing retained, third-party, historical |
| Japanese kana + Han | ~40 | matching regexes (`CallFarewellPolicy`), `VolcVoices`, test data, retained prompts |
| Hangul | ~36 | matching regexes, `VolcVoices`, test data |
| Arabic | ~32 | matching regexes, language resources, test data |
| Cyrillic | ~22 | matching regexes, language resources, test data |
| Devanagari | ~3 | matching regexes, test data |
| Other natural-language non-English (Spanish/Portuguese/Russian/etc. in `values-*`) | retained localized dirs | **retained intentionally**, but every translatable value equals English; only language autonyms + proper names non-English |

> Per instruction, this audit does **not** report zero. Explicit exception list follows.

## Remaining matches classification

Every remaining Unicode match in the first-party tree is classified:

1. **Translated** (this + prior pass) — listed in `HMX_AI_ENGLISH_LOCALIZATION_AUDIT.md` + `HMX_AI_IDENTITY_MIGRATION_REPORT.md`.
2. **Technical identifier** — `Mika*`, `com.hmx.assistant`, `mika`, `mika-phone-cli`, `mika@`, `Theme.Mika`, `Download/Mika`, `Pictures/Mika`, `Music/Mika`, `Movies/Mika`, `Download/Mika Browser`, `Mika-$tag.apk`, resource keys, `MikaApp`, snapshot package `com.wangzan101.mika` historical.
3. **Machine-readable protocol / matching value** — `IncomingCallType`, `CallFarewellPolicy`, `ClickFallback`, `SmsLogin`, `LoginProbe`, `SkillReadingView`, `ConversationTitler`, `ChatEvidence`, `TaskReportExport`, `TaskReportViewModel`, `PersonalSystemText`, `LanguagePromptDialog`, `FunAsrProtocol`, `VolcVoices`, `PersonalRuntime` regexes, `VoiceBriefingAuthorization` `我说完了，你去打`+EN, `PERSONAL_INFERRED_MARK`, `补充：`, `[MAX 给你的提示…]`, `CUE_MARK`, `OWNER_TASK_PREFIX`, `PHONE_DTMF_PROMPT_ZH`, `LEGACY_*`, `LegacyNames`, `McpServerStore`, model protocol JSON keys, Android `MANAGE_APP_OPS_MODES`, etc.
4. **Model-facing retained** (not user-facing; documented) — `core` Chinese prompts/feedback, `PersonaPrompt.DEFAULT_NICKNAME`, knowledge/skills, `core` `PersonalAgent`, `prompt-surface`/`loop-snapshots`, `CUE_MARK`, etc.
5. **Third-party content** — `licenses/`, `NOTICE`, `LICENSE`, `openspec/`, `docs/` historical `openspec`, vendored, `gradle/wrapper`, `third_party`, `VolcVoices` vendor catalog, provider names (`通义千问`, `智谱`, `硅基流动`, `火山方舟`, `腾讯混元`, `百度千帆`, `阶跃星辰`, `DeepSeek`, etc.), `mika-phone-cli`, `mika@sandbox`, generated `app/src/main/baseline-prof.txt` member names, `app/src/androidTest/assets/web-fixtures`, `app/src/main/assets` third-party.
6. **Legal attribution** — Apache-2.0, copyright, `wangzan101`, upstream `github.com/wangzan101/Mika|mika`, `@wangzan101`, `x.com/wangzan101`, `NOTICE`/`LICENSE`.
7. **Proper noun** — `Mika` (upstream project + retained `Mika*` identifiers + `PersonaPrompt.DEFAULT_NICKNAME` + historical `mika@…`), `MAX`, `HMXPANEL`, `MikaPhone`, `mika-phone-cli`, language autonyms, Android, Volcengine, etc.
8. **Historical** — `docs/`, `docs/audit`, `openspec/`, changelogs, legacy matching `您好，我是 Mika …`, old package `com.wangzan101.mika` in historical refs, `mika@…`, `Download/Mika`.
9. **Test data** — `core/src/test/resources`, `app/src/{test,androidTest}/...`, `web-fixtures`, `eval-smoke`, `loop-snapshots`, `prompt-surface`, `PromptSurface`, `LoopSnapshot`, `FakeChatModel`, snapshots, `Redactor` test strings, CJK UI-test fixtures; unchanged to preserve test semantics (renamed package `com.wangzan101.mika`→`com.hmx.assistant` inside test sources where present).
10. **Unresolved — requires correction**: **none newly introduced.** Remaining natural-language Chinese is enumerated above as retained; nothing in first-party user-facing/UI/docs added here is left non-English. (Full per-line dump available via the scanner; not reproduced inline given volume.)

## Intentionally retained exceptions (with reasons)

- `mika` CLI command, `mika-phone-cli`, `mika` skill filenames, `mika@sandbox`, `mika@…` legacy ADB key, `Download/Mika*`, `Pictures/Mika`, `Music/Mika`, `Movies/Mika`, `Download/Mika Browser`: functional locations/command names, not natural-language text.
- `Mika*` class/resource names, `Theme.Mika`, `Mika-$tag.apk`, `MikaLinks`, `MikaApp`, `MikaDialog`, `MikaTheme`, `MikaType`, `MikaCard`, `MikaSpace`, `MikaShapes`, `MikaIcons`: internal identifiers / upstream artifact; not user-facing.
- `com.wangzan101.mika` in `docs/audit`, `openspec`, `licenses`, `NOTICE`, `LICENSE`, history: preserved; installed package is `com.hmx.assistant`.
- `NOTICE`, `LICENSE`, `licenses/`, third-party license text, `wangzan101` attribution, upstream URLs: preserved verbatim (legal/third-party exception).
- `core` model-facing Chinese + `core` snapshot test data + `PersonaPrompt.DEFAULT_NICKNAME="Mika"`: retained per prior scope to avoid snapshot/behavior breakage; not user-facing UI. (`:app`-level first-party prompts were translated.)
- Chinese **matching keywords** / protocol tokens: retained (machine-readable), not natural-language output.
- Language autonyms in `AppLanguage` + `values-*` non-translatable: retained.
- `web-fixtures`, `eval` assets, `baseline-prof.txt` generated content, vendored/third-party: not first-party English-only targets.

## Resource resolution

`translations.py check` PASS; XML well-formed; `values-*` not removed; `tools/i18n/translations.py` placeholder/key parity; `app_name`/`MAX`/`HMXPANEL`; no broken `@string`. No `resConfigs` restricting locales added; no `NonTranslatable` added; `android:supportsRtl` unchanged; locale-qualified resources still resolve (English fallback).

## Strict scope

Only localization changes. No redesign, no features, no removal, no unrelated refactor, no package/app/branding change, no dependency upgrade, no signing change. No local APK builds. No secrets exposed.
