# HMX AI / Mika — Architecture

## 1. High-level shape

```
┌──────────────────────────────────────────────────────────────┐
│                         :app (Android)                       │
│                                                              │
│  MainActivity / Compose screens (34 routes)                  │
│  ────────────────────────────────────────────────            │
│  MikaApp  (manual composition root, owner interfaces)        │
│   ├─ ChatViewModel / ConversationStore / ProjectStore        │
│   ├─ TaskService / TaskRun / TaskRecovery / TriggerRuntime   │
│   ├─ Accessibility + virtual display automation              │
│   ├─ WebView browser pool + CDP bridge                       │
│   ├─ Sandbox (proot rootfs) + Terminal                       │
│   ├─ Calls (InCallService, standby, voice call)              │
│   ├─ MCP server / remote host / WeChat channel               │
│   ├─ ProviderStore (encrypted keys) / settings               │
│   └─ Notifications, capsule overlay, self-check              │
└───────────────────────────┬──────────────────────────────────┘
                            │ ports / interfaces
┌───────────────────────────▼──────────────────────────────────┐
│                        :core (JVM)                           │
│                                                              │
│  agent/AgentLoop ── tool/ToolDispatcher ── tool/ToolRegistry │
│        │                    │                                │
│        │                    ├─ safety gates / confirmations  │
│        │                    └─ action execution ports        │
│        ▼                                                     │
│  model/* (OpenAI-compatible, Responses, Anthropic, Gemini,   │
│           image, TTS, video, OAuth, key pool, usage)          │
│                                                              │
│  prompt/* (system, roles, tools, feedback, persona)          │
│  cap/* (screen, web, phone, sandbox contracts)               │
│  run/* (RunStore, outbox, events, metrics)                    │
│  learn/*, knowledge/*, memory/*, proactive/*, trigger/*       │
│  mcp/*, remote/*, workspace/*, safety/*, eval/*               │
└──────────────────────────────────────────────────────────────┘
```

## 2. Module relationships

- `:app` depends on `:core` (`implementation(project(":core"))`).
- `:core` has no Android dependency; it defines interfaces (ports) for screen capture,
  gestures, browser control, device shell, workspace files and time.
- `:app` supplies Android adapters:
  - `a11y/AndroidScreen` implements the screen port.
  - `cap/web/*` implements the browser port over WebView/CDP.
  - `cap/phone/shell/*` implements shell/ADB/Shizuku device access.
  - `cap/sandbox/*` implements the workspace/sandbox port over the bundled rootfs.
- `core/src/testFixtures` shares path/workspace contracts with `:app` tests
  (`testFixtures(project(":core"))`).

## 3. Application startup and lifecycle

1. Android creates `MikaApp` (`android:name=".MikaApp"`).
2. `MikaApp.onCreate()` installs `ResourceTexts`/`UiText`, loads language preferences,
   builds stores and runtimes, and registers lifecycle callbacks.
3. `MainActivity` hosts the Compose tree. `singleTask` + `onNewIntent` keeps one UI
   instance; share intents become chat drafts.
4. Long-running work runs in foreground services (`TaskService`, `CallStandbyService`,
   `VoiceCallService`, `WechatService`, `McpService`, `SandboxService`).
5. `BootRestoreReceiver` restores wireless-debugging/standby state after boot when the
   user enabled it.

## 4. Data flow: a user task

```
User message
  → ChatViewModel
  → ConversationStore (append message, build history)
  → TaskService / TaskRun (foreground service)
  → AgentLoop (core)
      → PromptAssembler (system + role + tools + memory)
      → ChatModel.stream(...)
      → tool calls
          → ToolDispatcher
              → safety/confirmation gates
              → Android port (accessibility gesture, WebView CDP, shell, files)
          → tool result appended
      → repeat until done / stopped / budget exhausted
  → RunStore / Outbox (events, metrics, playback records)
  → Chat UI (streaming text, step timeline, artifacts)
```

## 5. AI execution flow

- `core/agent/AgentLoop.kt` is the loop. It tracks step budgets, stop rules,
  confirmations, interruption/steering, context compression and failure summaries.
- `core/model/ChatModel.kt` is the provider contract. Implementations:
  `OpenAiCompatModel`, `ResponsesModel`, `AnthropicModel`, `GeminiModel`,
  `ChatGptSession`, plus image/TTS/video models.
- `core/model/KeyPoolManager.kt` and `KeyRotation.kt` rotate multiple API keys and
  apply cooldowns.
- `core/model/usage/*` meters tokens/cost and enforces budgets.
- `core/prompt/*` assembles system prompts, role prompts, tool schemas and feedback
  text from resources under `core/src/main/resources/prompts/`.
- `core/safety/*` contains irreversible-action detection, confirmation gates,
  grounding/evidence ledgers and verification.

## 6. Android interaction flow

### Accessibility automation

- `MikaAccessibilityService` binds with `BIND_ACCESSIBILITY_SERVICE`.
- `AndroidScreen` reads the accessibility tree and performs gestures.
- The app creates a virtual display for background work; main-screen interaction only
  happens when the user hands over a task.
- `SelfCheckTargetActivity` lets shell open a test page on the app's virtual display.

### Browser automation

- `cap/web/WebTabPool` owns WebView tabs; `WebDevtools` connects over CDP.
- `UserBrowser`/`WebScreen` render the user-visible browser.
- `WebTakeoverActivity` moves a background tab to the main display.
- Uploads are exposed through a non-exported `WebFilesProvider`.

### Shell / device access

- `ShellService` runs as the app; `HelperHandoffProvider` hands a Binder to the bundled
  shell helper with a one-time token and caller checks.
- `AndroidAdb` implements ADB pairing/identity; `rikka.shizuku.ShizukuProvider` supports Shizuku.
- These paths require protected permissions (`INTERACT_ACROSS_USERS_FULL`) or user
  setup.

### Calls

- `MikaInCallService` is a Telecom companion (`BIND_INCALL_SERVICE`), not a replacement
  dialer.
- `CallStandbyService` keeps the assistant available on the lock screen.
- `VoiceCallService` runs in-app real-time voice calls with a microphone foreground
  service.

## 7. Persistence

| Data | Mechanism | Location (logical) |
| --- | --- | --- |
| Conversations/projects | JSON files + indexes | app files dir |
| Settings/provider config | JSON files | `filesDir/settings` |
| API keys | AES-GCM ciphertext, key in AndroidKeyStore | `filesDir/settings` |
| Run records/metrics | JSON/JSONL stores | app files dir |
| Remote task receipts | SQLite (`SQLiteOpenHelper`) | app databases |
| Small flags | `SharedPreferences` (68 call sites) | app prefs |
| Workspace/sandbox | files under app-managed workspace | app files dir |
| Backups | ZIP export/import | user-selected location |

## 8. Component responsibilities

| Component | Responsibility |
| --- | --- |
| `MikaApp` | Composition root, process-wide service ownership |
| `MainActivity` | Single UI host, intent handling, navigation stack |
| `ChatViewModel` | Chat state, streaming, attachments, task actions |
| `TaskService` / `TaskRun` | Foreground task execution and progress |
| `AgentLoop` | Model/tool loop, budgets, stop rules, confirmations |
| `ToolDispatcher` | Tool validation, safety gates, execution |
| `ProviderStore` | Provider/model config and encrypted keys |
| `ConversationStore` | Conversation persistence and search |
| `AndroidScreen` | Accessibility tree + gestures |
| `WebTabPool` / `WebDevtools` | WebView tabs and CDP control |
| `SandboxService` / `AndroidSandbox` | proot rootfs lifecycle and terminal |
| `McpService` / `RemoteHost` | Computer/MCP access and bearer auth |
| `CallRuntime` / `MikaInCallService` | AI call handling |
| `NoticeListenerService` / `ProactiveRuntime` | Notification-driven proactive features |
| `TriggerRuntime` / `TriggerAlarmReceiver` | Scheduled tasks and plans |

## 9. Architectural risks

1. Composition root size and manual wiring make lifecycle ownership implicit.
2. `:core` is broad; a single module contains model I/O, safety, learning, eval and
   remote protocol, increasing rebuild and test time.
3. UI state is split between Compose state, stores and services; consistency depends on
   disciplined event flow.
4. Android automation relies on accessibility semantics that vary by OEM/Android version.
5. The bundled sandbox rootfs and native AAR dominate APK size and build time.
