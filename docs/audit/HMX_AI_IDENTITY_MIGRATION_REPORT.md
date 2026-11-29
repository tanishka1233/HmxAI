# HMX-AI Identity Migration Report

Branch: `feature/hmx-identity-migration` (no merge to `main`, no force-push, `main` untouched, GitHub repo name unchanged).

## Objective

Transform the Mika-derived Android project identity:

- App display name `Mika` → **`MAX`** (`app_name` and every user-facing reference).
- Android `applicationId` / `namespace` / Kotlin-Java package `com.wangzan101.mika` → **`com.hmx.assistant`**.
- Product / project / legal / CLI branding → **`HMXPANEL`** (app/project references named `Mika` as the product → `MAX` for the assistant, `HMXPANEL` for the project/CLI; upstream repo URLs and author attribution preserved).
- English-only first-party user-facing text. (Separate `HMX_AI_ENGLISH_LOCALIZATION_AUDIT.md`.)

No new features, no redesign, no unrelated refactoring, no dependency/Gradle upgrades, no AI-provider architecture changes, no database schema changes, no signing-credential changes. Copyrights, Apache-2.0/`NOTICE`/`LICENSE`, upstream URLs, third-party names/coordinates/API identifiers, and historical references are preserved.

## Package migration (`com.wangzan101.mika` → `com.hmx.assistant`)

- Applied across every Kotlin/Java declaration, `import`, `package`, `R` reference, manifest component name, provider authority suffix, `FileProvider`, intent action, deep-link `android:scheme`, App Links `android:host`, `<queries>`, `meta-data`, ProGuard/R8 `keep`/`dontwarn`, Gradle `namespace`/`applicationId`, KSP/Dagger/Room strings, `ClipData`, `Uri`s, and CI/package references.
- Moved source roots on disk (all `com/wangzan101/mika` → `com/hmx/assistant`) in `app/src/{main,test,androidTest}`, `app/src/main/aidl`, and `core/src/{main,test,testFixtures,chatgptCheck}`.
- Manifest components use relative names (`.MikaApp`, `.a11y.MikaAccessibilityService`, `.calls.*`, `.cap.*`, `.wechat.*`, `.download.*`, `.mcp.*`, `.share.*`, `.ui.*`, `.task.*`, `.proactive.*`, `.plugin.*`, `.shizuku.*`, `.plugins.*`, `.files.*`, `.browser.*`, `.personal.*`, `.self.*`, `.capsule.*`, `.voice.*`, `.voicecall.*`, `.selfcheck.*`, `.memory.*`, `.schedule.*`, `.frontdesk.*`, `.mika.*`, `.web.*`, `.export.*`, `.eval.*`, `.agent.*`, `.aidl.*`, `.notification.*`, `.a11y.*`, `.settings.*`, `.i18n.*`, `.storage.*`, `.model.*`, `.core.*`); resolved against the new namespace. (Class names `Mika*` are retained — they are not user-facing.)
- Custom broadcast action `com.wangzan101.mika.SCHEDULE` → `com.hmx.assistant.SCHEDULE`.
- `applicationIdSuffix` `.dev` / `.logs` unchanged; signing configs untouched; `gradlew` executable bit preserved (`100755`).
- `gradle/libs.versions.toml`, AGP 8.7.3, Kotlin 2.1.20, all dependencies unchanged.

### Package-string references that intentionally remain `com.wangzan101.mika`

Only upstream project references are retained (not the installed package id): `https://github.com/wangzan101/Mika`, `https://github.com/wangzan101/mika`, `https://api.github.com/repos/wangzan101/Mika`, `wangzan101/Mika/blob`, `wangzan101/mika`, `x.com/wangzan101`, `@wangzan101`, release artifact `Mika-$tag.apk`, `github.com/wangzan101/Mika`, upstream author attribution, and `NOTICE`/`LICENSE`. `docs/audit/`, `openspec/`, `licenses/`, `NOTICE`, `LICENSE`, and historical changelogs were excluded from package rewriting. `mika-phone-cli`, `mika` CLI command name, `mika@…` legacy ADB-key name, `Download/Mika`, `Pictures/Mika`, `Music/Mika`, `Movies/Mika`, `Download/Mika Browser`, `Theme.Mika`, and `Mika*` code identifiers remain (not user-facing brand text; see below). Historical legacy matching strings (e.g. old Mika greeting `您好，我是 Mika …`, `LEGACY_*`, `LegacyNames`, renamed-tool aliases) remain to migrate stored data / match existing entries.

## Branding

- `app_name` = `MAX`; dev `MAX Dev`; logs `MAX Logs`; app-id `com.hmx.assistant`.
- `mika`/`Mika` user-facing words → `MAX` for the assistant; project/legal/CLI `Mika` → `HMXPANEL`. Product strings use `HMXPANEL`; `mcp_usb_client_instructions`/`mcp_cli_install_prompt` reference the `HMXPANEL` CLI.
- Root project `rootProject.name` = `HMXAI` (repo name not renamed; `HMXPANEL` is branding, not the repo).
- Internal code identifiers/classes/resource keys containing `Mika` (`MikaApp`, `MikaTheme`, `MikaType`, `MikaCard`, `MikaDialog`, `MikaIcons`, `MikaLinks`, `MikaSpace`, `MikaShapes`, `tool_mika_*`, `Mika*`, `com.hmx.assistant.*` under `mika.*` packages, `mika` test/snapshot data, etc.) retained intentionally — not user-facing, preserve stability. `mika-phone-cli`, `mika` sandbox command, `mika` skill filenames retained.

## ADB identity

`mika@${Build.MODEL}` → `hmx@${Build.MODEL}` for newly generated ADB keys; `fail_key_unreadable_body` updated to mention old `mika@…` / `hmx@…` paired-device entries. `mika@sandbox` uname string in the sandbox rootfs left unchanged (not app branding; not in scope).

## Localization scope

See `HMX_AI_ENGLISH_LOCALIZATION_AUDIT.md`. 13 UI languages retained; all 12 `values-*` locale `strings*.xml` regenerated English from default `values/` translatable resources; key parity enforced by `tools/i18n/translations.py check` (4437 resources across 13 UI languages — passes). Hardcoded first-party user-facing + prompt Chinese in `:app` translated. **Retained Chinese** (documented, not user-facing): model-facing prompts in `core`, snapshot/prompt-surface test data, `core` `PersonaPrompt.DEFAULT_NICKNAME`, `ToolLabels` Chinese keys, `IncomingCallType` matching keywords, `CallFarewellPolicy` speech regexes, `ClickFallback`, `SmsLogin`, `LoginProbe`, `SkillReadingView` matching headers, `FunAsrProtocol` language tags, `VolcVoices` vendor voice catalog, `TaskReportExport` keyword regexes, `ChatEvidence`/`ConversationTitler` matching, `LanguagePromptDialog` language aliases, language autonyms (`简体中文`/`繁體中文`/`日本語`/`한국어`/etc.), `VoiceBriefingAuthorization` token `我说完了，你去打` + EN "I'm done, make the call", Chinese-call model-prompt branch, `CUE_MARK`, `PERSONAL_INFERRED_MARK`, and `PersonalSystemText` markers, plus `补充：`. Knowledge/skills resources and model-facing feedback/snapshots retained. 

## Remaining external configuration needs (not in repo)

- **Android/Firebase/Google**: re-register app id `com.hmx.assistant` (and `.com.hmx.assistant.dev` / `.com.hmx.assistant.logs` if used) in Firebase Console / Google Cloud OAuth consent; update `google-services.json`, OAuth client IDs, redirect/intent-filter hosts tied to old `com.wangzan101.mika`; Android package registration for any third-party SDKs (Volcengine, Shizuku, WeChat, etc.) bound to old package; Play Store listing/app id + signing key continuity (`KEYSTORE_*` unchanged in repo but Google must re-register `com.hmx.assistant`); `Firebase App Distribution` if used.
- **ADB/on-device**: existing paired-device entries named `mika@…` must be re-paired once (new key name `hmx@…`); existing `Download/Mika`, `Pictures/Mika`, `Music/Mika`, `Movies/Mika`, `Download/Mika Browser` folders not auto-migrated; `mika@sandbox` harmless.
- **MCP/OAuth**: re-register `http://127.0.0.1` redirect + any package-bound OAuth; `clientName` `Mika`→`MAX`; `mika-phone-cli` CLI name retained.
- **Upstream/legal**: upstream repo `wangzan101/Mika`, author `wangzan101`, `NOTICE`, `LICENSE`, Apache-2.0 intact; release artifact name `Mika-$tag.apk` from existing upstream releases unchanged.
- **CI/CD**: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` unchanged; `GITHUB_TOKEN`; no local builds; verify on branch via `gh workflow run ci.yml --ref feature/hmx-identity-migration` (CI `push` triggers only `main`; `workflow_dispatch` used).
