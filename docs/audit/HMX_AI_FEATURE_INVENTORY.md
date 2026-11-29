# HMX AI / Mika — Feature Inventory

Status legend:

- **Implemented** — complete source path exists and is wired to UI/Android entry points;
  runtime not re-verified in this audit.
- **Partial** — source exists but a dependency, permission, external service or device
  capability is required.
- **Unverified** — source exists; runtime behavior needs a physical device/external
  service.
- **Not found** — no implementation found.

No feature is marked "functional" based only on source presence.

## Core conversation

| Feature | Status | Primary files | Notes / limitations |
| --- | --- | --- | --- |
| Chat with streaming model replies | Implemented | `app/chat/ui/ChatScreen.kt`, `chat/ui/ChatViewModel.kt`, `core/agent/AgentLoop.kt` | Depends on a configured provider |
| Conversation history/search | Implemented | `chat/ConversationStore.kt`, `chat/ConversationSearch.kt` | File-backed; large histories are indexed |
| Projects and shared workspaces | Implemented | `chat/ProjectStore.kt`, `chat/ProjectDeleter.kt` | Per-project files |
| Attachments (files, photos, camera) | Implemented | `chat/ui/AttachFiles.kt`, `cap/sandbox/Attachments.kt` | System picker/camera; size limits |
| Message actions (copy/select/delete) | Implemented | `chat/ui/ChatCopy.kt`, chat UI tests | |
| Conversation export | Implemented | `export/ExportConversationDialog.kt` | Markdown/JSON export |
| Persona/role configuration | Implemented | `settings/ui/PersonaScreen.kt`, `core/src/main/kotlin/com/hmx/assistant/core/prompt` | |

## Models and providers

| Feature | Status | Primary files | Notes |
| --- | --- | --- | --- |
| 25 provider presets <!-- count-ok --> | Implemented | `settings/ProviderPresets.kt` | DeepSeek, Qwen, Kimi, Zhipu, SiliconFlow, OpenRouter, OpenAI, Anthropic, Gemini, xAI, Groq, Mistral, self-hosted, etc. |
| OpenAI-compatible chat | Implemented | `core/model/OpenAiCompatModel.kt` | |
| OpenAI Responses API | Implemented | `core/model/ResponsesModel.kt` | |
| Anthropic Messages | Implemented | `core/model/AnthropicModel.kt` | |
| Gemini | Implemented | `core/model/GeminiModel.kt` | |
| ChatGPT account sign-in | Implemented | `core/model/chatgpt/*`, `settings/ChatGptSignInService.kt` | Loopback/device-code flow |
| OpenRouter / xAI OAuth | Implemented | `core/model/oauth/*` | |
| Key pools and rotation | Implemented | `core/model/KeyPoolManager.kt`, `KeyRotation.kt` | Cooldowns and failure handling |
| Usage/cost metering | Implemented | `core/model/usage/*` | Provider-specific pricing |
| Image generation/editing | Implemented | `core/model/OpenAiImagesModel.kt`, `GeminiImageModel.kt` | Provider-dependent |
| Text-to-speech | Implemented | `core/model/OpenAiSpeechModel.kt`, `GeminiTtsModel.kt` | |
| Video generation | Implemented | `core/model/ArkSeedance*.kt`, `VideoModel.kt` | Provider-dependent |
| Model capability detection | Implemented | `core/model/Capabilities.kt`, `ModelCatalog.kt` | |

## Agent and tools

| Feature | Status | Primary files | Notes |
| --- | --- | --- | --- |
| Tool-calling agent loop | Implemented | `core/agent/AgentLoop.kt` | Budgets, stop rules, steering |
| Tool registry/schema validation | Implemented | `core/tool/ToolRegistry.kt`, `ToolSchema.kt` | Unknown fields rejected |
| Phone control tools | Implemented | `core/tool/Tools.kt`, `cap/phone/*` | Requires accessibility |
| Web/browser tools | Implemented | `core/cap/web/*`, `cap/web/*` | Requires WebView/CDP |
| File/workspace tools | Implemented | `core/workspace/*`, `cap/sandbox/*` | Sandbox permissions apply |
| Shell/root tools | Partial | `cap/phone/shell/*` | Requires ADB/Shizuku/root |
| App sharing tools | Implemented | `cap/phone/*` | Uses Android intents |
| Alarms/calendar/contacts/SMS | Implemented | `core/tool/*`, `cap/phone/*` | Permissions required |
| Media generation tools | Implemented | `core/tool/*`, model backends | Provider-dependent |
| Plugin tools | Implemented | `plugins/`, `plugin/*` | User-installed plugin scripts |
| Legacy tool-name compatibility | Implemented | `core/tool/LegacyNames.kt` | Keeps old run records readable |

## Phone automation

| Feature | Status | Primary files | Notes |
| --- | --- | --- | --- |
| Accessibility tree reading | Implemented | `a11y/MikaAccessibilityService.kt`, `cap/phone/a11y/AndroidScreen.kt` | Broad `typeAllMask` |
| Gestures/taps/swipes | Implemented | `cap/phone/a11y/*` | |
| Virtual display background work | Implemented | `cap/phone/display/*` | Main-screen actions require handover |
| Screenshots/OCR | Implemented | `cap/phone/*`, ML Kit | On-device OCR |
| App access allow/block list | Implemented | `settings/ui/AppAccessScreen.kt` | |
| Device lock/unlock helpers | Partial | `device/AndroidDeviceAccess.kt` | Device/OEM dependent |
| Screen recording/playback | Implemented | `record/*`, `ui/viewer/*` | |
| Self-check harness | Implemented | `selfcheck/*`, `SelfCheckTargetActivity` | Shell-assisted |

## Browser

| Feature | Status | Primary files | Notes |
| --- | --- | --- | --- |
| In-app WebView browser | Implemented | `browser/UserBrowser.kt`, `cap/web/WebScreen.kt` | |
| Background tab pool | Implemented | `cap/web/WebTabPool.kt` | Limits concurrent tabs |
| CDP/devtools automation | Implemented | `cap/web/cdp/WebDevtools.kt` | |
| Login detection/handover | Implemented | `cap/web/LoginProbe.kt`, `WebTakeoverActivity` | |
| Upload/download handling | Implemented | `cap/web/WebFiles.kt`, FileProviders | |
| Page "Ask" assistant | Implemented | `browser/ui/BrowserPageAsk.kt` | |
| Site registry/commands | Implemented | `cap/web/SiteRegistry.kt` | |

## Sandbox and terminal

| Feature | Status | Primary files | Notes |
| --- | --- | --- | --- |
| Bundled proot rootfs | Implemented | `cap/sandbox/*`, `assets/runtime/rootfs.tar.xz` | 56.4 MB asset; arm64 only |
| Terminal UI | Implemented | `terminal/*` | Two terminals max |
| Workspace files | Implemented | `cap/sandbox/*`, `files/*` | |
| Skills sync | Implemented | `cap/sandbox/SkillsSync.kt` | |
| Python/Node tooling in sandbox | Unverified | rootfs content | Depends on bundled runtime |

## Calls and voice

| Feature | Status | Primary files | Notes |
| --- | --- | --- | --- |
| AI incoming call answering | Unverified | `calls/*`, `MikaInCallService` | Telecom/device dependent |
| AI outgoing calls | Unverified | `calls/CallWorkRun.kt`, `CallStandbyService` | Lock-screen constraints |
| Call summaries/transcripts | Implemented | `calls/CallSummaryGenerator.kt` | Cloud consent required |
| In-app real-time voice call | Implemented | `voicecall/*` | Microphone FGS |
| Live speech recognition | Implemented | `voice/*` | Doubao, Bailian, self-hosted Fun-ASR |
| On-device speech | Implemented | `voice/ondevice/*` | sherpa-onnx AAR |
| TTS/voice catalog | Implemented | `voice/model/VolcVoices.kt`, `voice/*` | External catalog names |
| Voice packs | Implemented | `voice/*`, `tools/voice-models` | Download/publish tooling |

## Knowledge, memory, learning

| Feature | Status | Primary files | Notes |
| --- | --- | --- | --- |
| Knowledge base/app guides | Implemented | `core/learn/knowledge/*`, `assets` | Index generated at build |
| Long-term memory | Implemented | `core/learn/memory/*`, `memory/*` | |
| Teach-by-demonstration | Implemented | `core/learn/teach/*`, `teach/*` | |
| Skill authoring | Implemented | `core/learn/skills/*`, `skills/*` | |
| Proactive notifications | Implemented | `proactive/*`, `NoticeListenerService` | Notification access required |
| Proactive learning | Implemented | `proactive/LearnRunner.kt` | |
| Digest/notice pools | Implemented | `core/proactive/*` | |

## Automation and scheduling

| Feature | Status | Primary files | Notes |
| --- | --- | --- | --- |
| Plans/triggers | Implemented | `core/trigger/*`, `task/TriggerRuntime.kt` | Exact alarms |
| Scheduled tasks | Implemented | `TriggerAlarmReceiver`, `TriggerRuntime` | |
| External script scheduling | Implemented | `task/ExternalSchedule.kt` | Exported receiver + feature flag |
| Workflows | Implemented | `workflow/*` | |
| Front desk/personal agent | Implemented | `frontdesk/*`, `personal/*` | |

## Connectivity and integration

| Feature | Status | Primary files | Notes |
| --- | --- | --- | --- |
| MCP server (USB/private network) | Implemented | `mcp/*`, `core/mcp/*` | Bearer token |
| Remote relay gateway | Implemented | `core/remote/*`, `companions/relay` | Go gateway |
| Python CLI companion | Implemented | `companions/mika` | |
| Feishu connector | Implemented | `companions/mika-feishu` | Python tests in CI |
| WeChat channel | Unverified | `wechat/*` | Requires user binding |
| Computer access/CLI | Implemented | `mcp/*`, `shell/*` | ADB/HTTP |
| Backup/restore | Implemented | `backup/*` | ZIP import/export |

## Settings, diagnostics, updates

| Feature | Status | Primary files | Notes |
| --- | --- | --- | --- |
| Settings search/index | Implemented | `settings/ui/SettingsSearchIndex.kt` | |
| Permissions/setup wizard | Implemented | `settings/ui/PhoneSetupScreen.kt`, `setup/*` | |
| Self-check/diagnostics | Implemented | `selfcheck/*`, `about/Diagnostics.kt` | |
| About/update check | Implemented | `about/*`, `about/ui/*` | GitHub releases API |
| Update mirrors | Implemented | `about/*`, `UpdateMirrors` route | |
| Licenses screen | Implemented | `about/ui/LicensesScreen.kt` | |
| Language selection | Implemented | `i18n/AppLanguage.kt` | 13 language options |
| Capsule quick control | Implemented | `capsule/*` | QS tile + overlay |
| Pocket/relock helpers | Implemented | `pocket/*`, `relock` | Device dependent |

## Evaluation

| Feature | Status | Primary files | Notes |
| --- | --- | --- | --- |
| 128 device eval tasks | Implemented | `eval/tasks/*.json` | Device execution required |
| Eval report/scoring | Implemented | `core/eval/*` | |
| Recorded evidence/rescore | Implemented | `core/eval/RecordedEvidence.kt` | |

## Known cross-cutting limitations

- Runtime status of call, WeChat, Shizuku/ADB and OEM-specific automation is unverified.
- Many features depend on protected permissions granted via ADB/shell.
- External services (model providers, Volcengine, Bailian, GitHub releases, voice-model
  hosting) must be configured by the user.
- The app has no own backend; provider keys and data stay on-device except requests to
  user-selected services.
