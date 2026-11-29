# HMX-AI English Localization Audit

Goal: English-only first-party user-facing text across `:app`, while preserving existing localized-resource structure (no removal of `values-*` directories), attribution, third-party names, API identifiers, and model-facing content. No local APK builds; verification static + `tools/i18n/translations.py check` + GitHub Actions.

## Android resources (`app/src/main/res`)

- Default `values/` strings*.xml are English. `app_name` = `MAX`; dev `MAX Dev`; logs `MAX Logs`.
- App is branded `HMXPANEL` for project/legal/CLI references; assistant = `MAX`. Upstream `github.com/wangzan101/Mika|mika`, `wangzan101`, `x.com/wangzan101`, `@wangzan101`, `mika-phone-cli`, `mika`, `Mika-$tag.apk`, `Theme.Mika` preserved.
- 13 UI languages retained: `values`, `values-zh`, `values-b+zh+Hant`, `values-ar`, `values-fa`, `values-in`, `values-ja`, `values-ko`, `values-es`, `values-pt`, `values-ru`, `values-tr`, `values-vi`, `values-id`. (Check `AppLanguage`.) Locale dirs are **not** removed.
- 12 `values-*` locale `strings*.xml` sets retained (13 UI languages) with key + placeholder + `<xliff>` parity vs default `values/`, `translatable="false"` filtering, `string-array`/`plurals`. `values-*` not removed. NOTE: task's 'translate everything' vs app's existing multilingual structure + `ChineseTexts`/`translations.py` infra — see `HMX_AI_ENGLISH_ONLY_AUDIT.md`. `tools/i18n/translations.py check` → **4437 resources across 13 UI languages, passes**.
- XML re-validated (well-formed). UTF-8.
- `android:label`/`android:title`/`android:hint`/`android:text`/`android:contentDescription` in XML use `@string`; `ic_notification`, `icon`, `label`s for non-user-facing retained.

### Intentionally retained non-English in resources

- Language autonyms for the language picker (`translatable="false"`): `简体中文`, `繁體中文`, `日本語`, `한국어`, `Español`, `Português`, `Русский`, `Bahasa Indonesia`, `العربية`, `فارسی`, `Türkçe`, `Tiếng Việt`, `English`, etc.
- `Theme.Mika`, `Mika*`, `com.hmx.assistant` internals, `mika`, `mika-phone-cli`, `mika@…`, `Download/Mika`, `Pictures/Mika`, `Music/Mika`, `Movies/Mika`, `Download/Mika Browser`, upstream URLs, `Mika-$tag.apk`, `NOTICE`/`LICENSE`, `licenses/THIRD_PARTY_NOTICES.md`, `openspec/` history. (`NOTICE`, `LICENSE`, `docs/audit/`, `openspec/`, `licenses/` excluded from translation.)
- `tool_mika_*` resource keys; `tool_mika_open_screen` value `Open a MAX page`.

## Hardcoded strings in `:app` main

Scanned Kotlin/Java string literals (comments excluded). First-party **user-facing** + **model-prompt** Chinese translated to English. Translations applied also to `app/src/test` / `app/src/androidTest` assertions referencing those strings. Hardcoded `Mika` user-facing → `MAX`. 

Translated areas (non-exhaustive): `calls/Call*.kt` (`CallPolicy` spoken greeting + call prompts incl. Chinese-call variant, `CallVoiceOps`, `CallWorkRun`, `CallControlOps`, `CallLockedDial`, `CallMediaOps`, `CallStandbyOps`, `CallStateOps`, `CallTelecomAccess`, `CallTelecomEvents`, `CallEndText`, `CallPcmBridge`, `CallSettings`, `CallHistoryOps`, `CallTaskBrief`, `CallAudioOpenGate`, `CallVoiceProfiles`, `CallRuntime`, `CallSummaryGenerator`, `calls/instructions/CallInstructionStore`, `calls/briefing/*`, `calls/CallSummary*`, spoken `calls_closing_line`, `calls_default_greeting`, `calls_task_greeting`), `about/ui/LicensesScreen.kt`, `about/Diagnostics`, `personal/PersonalRuntime`, `settings/*`, `task/*`, `ui/viewer/FileViewerScreen`, `ui/*`, `cap/sandbox/ShareExporter`, `plugin/PluginDisclosure`, `settings/McpServerStore` OAuth HTML, `calls/PhoneDesk` renames (Mika→MAX), `McpServerStore` `clientName`, `ProviderStore.userAgent`, `PersonalMemory`, etc.

### Chinese greeting migration

`CallPolicy.DEFAULT_GREETING` now `"Hello, I'm MAX, an AI phone assistant. Is there anything you'd like me to pass along?"`; `TASK_GREETING` `"…Is now a good time to talk?"`; English resource `calls_default_greeting`/`calls_task_greeting` aligned. `migrateDefaultGreeting` maps legacy Chinese `您好，我是 Mika 的 AI 电话助手。请问有什么需要我转告？` / `您好，我是 Mika AI 电话助手。…` → new English defaults. `CLOSING_LINE` English; Chinese `calls_closing_line` resource English.

### Intentionally retained non-English in `:app` main (not user-facing)

- **Matching keywords / protocol tokens**, not rendered text: `IncomingCallType` Chinese caller-id aliases + regexes; `CallFarewellPolicy` farewell/negation regexes (zh/ja/ko/hi/ar/…); `ClickFallback`; `SmsLogin`; `LoginProbe` (web login detection); `SkillReadingView` skill-section headers (`入口`,`步骤`,`容易出错的地方`,`怎样算办成`,`什么时候停下交给用户`); `ConversationTitler`; `ChatEvidence`; `TaskReportExport` keyword/number regexes; `TaskReportViewModel` `当前 App:` marker; `PersonalSystemText` `补充：` marker; `LanguagePromptDialog` language aliases; `FunAsrProtocol` language names; `ToolLabels` Chinese keys; `ProviderPresets`/`AllowanceRoute` third-party provider names; `VolcVoices` vendor voice catalog; `AndroidScreen`/`SplashScan`/`AndroidSelfCheck` on-screen app text keywords; `VoiceBriefingAuthorization` `我说完了，你去打` + English `I'm done, make the call`; `PersonalRuntime` `记住|记一下|记下来|别忘|remember`.
- **Model-facing** prompts/feedback (not UI; per prior scope): `CallPolicy` legacy matching; `CallRuntime` `PHONE_DTMF_PROMPT_ZH` (Chinese-call variant, has English `_EN`); `VoiceBriefingConversation` Chinese pre-call prompt + `CUE_MARK`; `PhoneDesk` Chinese variant + `OWNER_TASK_PREFIX`; `CallInstructionStore` was translated (first-party app prompt) but remaining model keys; `VolcRealtimeProtocol` DTMF tool schema (ZH+EN); `PERSONAL_INFERRED_MARK`; `core` retained Chinese model prompts & snapshots.
- `mika@sandbox`; `Download/Mika*`, `Pictures/Mika`, `Music/Mika`, `Movies/Mika`, `Download/Mika Browser`; `mika@…` legacy key; `mika-phone-cli`; `mika`.
- Comments/KDoc and test names (not user-facing).

## `core` module

Model-facing Chinese prompts, `core` `PersonaPrompt.DEFAULT_NICKNAME="Mika"`, `core` knowledge/skills resources, `core/src/test/resources/{prompt-surface,loop-snapshots}` snapshot data, and `core` test fixtures retained (not user-facing UI; avoids snapshot breakage / unrelated behavior changes). `core` package renamed `com.wangzan101.mika`→`com.hmx.assistant`. App-name `Mika`→`MAX` only where core emits user-facing app identity. `Download/Mika` retained.

## Not in scope

- No new translations added; localized `values-*` dirs not removed. Knowledge/skills content retained. No changes to `NOTICE`/`LICENSE`/`licenses/`. No DB/`Room`/schema, no `applicationIdSuffix`, no signing, no Gradle/dependency changes. No local builds.
