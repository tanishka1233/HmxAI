# HMX AI / Mika — Full Source Audit

Date: 2026-11-29
Repository: `tanishka1233/HmxAI`
Baseline commit: `a410b57`
Modules inspected: `:app`, `:core`, plus `companions/`, `plugins/`, `tools/`, `eval/`, `.github/`

## 1. Project overview

The project is a two-module Android application derived from the open-source Mika
assistant:

| Module | Type | Role |
| --- | --- | --- |
| `:app` | Android application | Compose UI, Android services, accessibility automation, WebView browser, sandbox/terminal, calls, notifications, persistence adapters |
| `:core` | Kotlin/JVM library | Agent loop, model providers, tool registry, prompt assembly, safety gates, screen/web abstractions, MCP/remote protocol, knowledge/memory, eval harness |

Supporting trees:

- `companions/mika` — Python CLI and Skill used by desktop agents.
- `companions/relay` — Go self-hosted remote gateway.
- `companions/mika-feishu` — Python Feishu/Lark connector.
- `plugins/` — in-repo plugin format and two example plugins.
- `eval/` — 128 JSON device-evaluation tasks.
- `tools/` — i18n, log export, sandbox runtime, voice-model publishing scripts.

## 2. Scale and source inventory

| Area | Count |
| --- | --- |
| Kotlin files, `:app` main | 920 |
| Kotlin files, `:app` unit tests | 556 |
| Kotlin files, `:app` instrumentation tests | 194 |
| Kotlin files, `:core` main | 594 |
| Kotlin files, `:core` unit tests | 509 |
| Java files (AIDL-adjacent/test helpers) | 22 |
| XML files under `app/src/main/res` | 1,039 |
| Default English strings (`values/`) | 4,221 across 80 files |
| Localized resource directories | 12 (`ar`, `b+zh+Hant`, `es`, `fa`, `in`, `ja`, `ko`, `pt`, `ru`, `tr`, `vi`, `zh`) |
| Declared permissions | 30 |
| `Route` destinations | 34 |
| Provider presets | 25 |

## 3. Module architecture (actual)

### `:app`

`com.wangzan101.mika.MikaApp` is the manual composition root. It constructs the
process-wide services (conversation store, task runtime, sandbox, WebView pool, MCP,
provider store, memory, triggers, call runtime) and exposes owner interfaces to Android
entry points. There is no Hilt, Dagger, Koin, Room, or WorkManager dependency.

Top-level packages include:

`a11y`, `about`, `backup`, `browser`, `calls`, `cap`, `capsule`, `chat`, `device`,
`download`, `export`, `files`, `frontdesk`, `i18n`, `knowledge`, `mcp`, `media`,
`memory`, `personal`, `plugin`, `pocket`, `proactive`, `record`, `sandbox`, `self`,
`selfcheck`, `settings`, `setup`, `shell`, `skills`, `takeover`, `task`, `teach`,
`terminal`, `ui`, `voice`, `voicecall`, `web`, `wechat`, `workflow`.

### `:core`

Top-level packages include:

`action`, `agent`, `assembly`, `calls`, `cap`, `capability`, `device`, `eval`, `export`,
`frontdesk`, `general`, `learn`, `mcp`, `model`, `net`, `personal`, `proactive`,
`prompt`, `remote`, `run`, `safety`, `screen`, `search`, `self`, `selfcheck`, `tool`,
`trigger`, `workspace`.

The `:core` module has no Android dependency and is testable on the JVM. `:app`
supplies Android implementations of `:core` ports (screen, web, device, workspace).

## 4. UI and navigation

- Jetpack Compose with Material 3. No XML layouts for screens; XML is used for
  resources, manifests, FileProvider paths, accessibility config and network config.
- One `MainActivity` (`app/src/main/java/.../ui/MainActivity.kt`, 1,087 lines) hosts the
  root composition.
- Navigation is a custom stack, not Navigation-Compose:
  `enum class Route { Chat, Personal, Settings, Memory, Plans, Browser, Files, Run,
  Source, PhoneSetup, Models, Usage, SpeechModel, VoiceModel, ImageModel, Welcome,
  ModelSetup, About, License, UpdateMirrors, Screens, Teach, Calls, Report, Playback,
  Persona, VoiceCatalog, RealtimeVoice, VoiceServices, CallMode, CallThink, VoiceCall,
  VideoModel, VoicePacks }` (`ui/Navigation.kt:29`).
- `Chat` is always the root; other destinations are pushed from it or from Settings.
- Strings are resolved through `stringResource`/`tr()` and Android resources. The
  default `values/` set is English.

## 5. Android lifecycle and components

Declared in `app/src/main/AndroidManifest.xml`:

- `MikaApp` application class; `allowBackup="false"`.
- `MainActivity` — launcher, singleTask, handles `SEND`/`SEND_MULTIPLE` and QS tile
  preferences.
- `SelfNotificationActivity`, `TakeoverActivity`, `FileViewerActivity`,
  `TerminalActivity`, `WebTakeoverActivity`, `SelfCheckTargetActivity`.
- Services: `CapsuleTileService`, `MikaAccessibilityService`,
  `NoticeListenerService`, `TaskService`, `MikaInCallService`,
  `CallStandbyService`, `CallStandbyRecoveryJob`, `VoiceCallService`,
  `WechatService`, `McpService`, `ChatGptSignInService`, `SandboxService`.
- Receivers: `CallNotificationAction`, `OwnerReplyReceiver`, `PairingCodeReceiver`,
  `BootRestoreReceiver`, `TriggerAlarmReceiver`, `ExternalScheduleReceiver`,
  `TeachReceiver`.
- Providers: `WebFilesProvider`, `VideoPlaybackFilesProvider`,
  `AttachFilesProvider`, `ReportFilesProvider`, `UpdateFilesProvider`,
  `HelperHandoffProvider`, `rikka.shizuku.ShizukuProvider`.

## 6. Data, persistence and networking

- No Room database. Most state is JSON/files plus `SharedPreferences` (68
  `getSharedPreferences` call sites).
- One SQLite helper: `task/RemoteTaskReceipts.kt` (`SQLiteOpenHelper`, schema version 2).
- API keys and provider secrets are encrypted with AES-GCM through
  `settings/KeyCipher.kt`; the key lives in AndroidKeyStore
  (`KeystoreKeyCipher`, alias `mika-provider-keys`).
- HTTP uses OkHttp. `:core` also contains a custom HTTP server and MCP/remote
  endpoints (`core/remote/RemoteHost.kt`, `RemoteAccess.kt`).
- The browser is an in-app WebView with a CDP/devtools bridge
  (`cap/web`, `browser/`). A separate `TerminalWebView` exposes a JS `Bridge`.
- Network security config permits cleartext HTTP and user-installed CAs
  (`res/xml/network_security_config.xml`), intentionally for local model servers and
  enterprise CAs.

## 7. AI execution

`core/agent/AgentLoop.kt` (889 lines) drives a tool-calling loop over a
`ChatModel`. `core/tool/ToolDispatcher.kt` validates tool calls, enforces safety
gates, and returns results. `core/src/main/kotlin/com/hmx/assistant/core/prompt` assembles system/role/tool prompts.
`core/src/main/kotlin/com/hmx/assistant/core/model` implements OpenAI-compatible, Responses, Anthropic, Gemini, image, TTS and
video backends, plus ChatGPT/OpenRouter/xAI sign-in and key-pool rotation.
Provider presets include DeepSeek, Qwen, Kimi, Zhipu, SiliconFlow, OpenRouter, OpenAI,
Anthropic, Gemini, xAI, Groq, Mistral, Ollama/self-hosted, Volcengine and others.

## 8. Major technical findings

1. **Manual dependency injection at scale.** `MikaApp` is 843 lines and constructs most
   process services. This is functional but makes unit isolation and lifecycle reasoning
   harder.
2. **Android automation is accessibility-first.** The accessibility service requests
   `typeAllMask`, window content, gestures and screenshots. It is the highest-privilege
   component in the app.
3. **Shell/ADB/Shizuku paths are first-class.** `cap/phone/shell` includes an ADB
   implementation, helper handoff provider and shell service. These are protected by
   `INTERACT_ACROSS_USERS_FULL`, but they substantially expand the attack surface on
   developer devices.
4. **Chinese-first internal text.** Default UI resources are English, but 2,590 Han
   string literals remain in main source (functional regexes, tool-label keys, voice
   catalog names, call scripts, diagnostics and legal text). See
   `HMX_AI_ENGLISH_LOCALIZATION_AUDIT.md`.
5. **Large binary assets.** `app/src/main/assets/runtime/rootfs.tar.xz` is 56.4 MB and
   `app/libs/sherpa-onnx-2.0.3-static.aar` is 39 MB. This drives APK size and CI time.
6. **No static analysis gate.** CI runs unit tests, debug build, androidTest compilation
   and a release build; it does not run Android Lint or Detekt/ktlint.
7. **ABI split behavior depends on the Gradle task name.** `splits.abi.isEnable` checks
   `gradle.startParameter.taskNames` for `perf`/`release`
   (`app/build.gradle.kts`). Release builds therefore emit universal and arm64 APKs;
   debug builds emit a single `app-debug.apk` when built separately.

## 9. Audit limitations

- No APK was compiled locally. Compilation status is established only by GitHub Actions.
- Runtime behavior of calls, WeChat, MCP, Shizuku/ADB and accessibility automation was
  not exercised in this audit. Those features are classified as source-present and
  require device verification.
- Dependency vulnerability status was not resolved against an online advisory database
  in this environment; versions are inventoried in `HMX_AI_DEPENDENCY_INVENTORY.md`.
