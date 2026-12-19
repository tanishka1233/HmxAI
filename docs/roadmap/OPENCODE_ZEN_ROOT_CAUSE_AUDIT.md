# OpenCode Zen Root-Cause Audit (Read-Only)

- **Audit date:** 2026-12-19
- **Repository:** `HmxAI`
- **Branch / commit:** `feature/max-unified-agents` @ `000b95c44168d2190d1e6dcb7e4825e8ab6bed78`
- **Official OpenCode reference clone:** `/tmp/opencode/opencode-src` @ `268ed10d9081d01bd87b1abf74ada173dd19361e`
- **AntiGem reference clone:** `/tmp/opencode/antigem-src` @ `a2d1a86a16fb4201ea2f9ec8af6758fac4419de0`
- **Status:** Audit only. No production source, UI, provider settings, credentials, dependencies, tests, or other roadmap files were changed.

## Evidence labels

- **CONFIRMED** — directly observed in checked source code or repository configuration.
- **LIKELY** — a source-backed inference that matches the reported behavior but lacks device/runtime capture.
- **UNKNOWN** — requires device, live server, network, account, or user confirmation; not asserted here.

No API keys, credentials, or secret values are included in this report.

---

## 1. Executive summary

MAX reports:

> `The model account quota is used up. Check the provider account balance or plan.`

This exact message is **CONFIRMED** in `core/src/main/kotlin/com/hmx/assistant/core/agent/StopRules.kt:76`, where it is the display text for `ModelError.QuotaExceeded`.

**Primary root cause — LIKELY, high confidence from source:**

MAX routes free OpenCode Zen models through the sandboxed `opencode serve` process, but it never gives that OpenCode process the OpenCode Zen API key stored in MAX. The bridge path discards the key, the OpenCode server is started without `OPENCODE_API_KEY` or an OpenCode credential connection, and the OpenCode config contains no provider credentials. Official OpenCode therefore treats provider `opencode` as having no credential and enables it with the literal anonymous key `"public"` for free models. If that anonymous/free quota is exhausted or refused, OpenCode returns a free-usage-limit error, and MAX's error mapper turns the wrapped HTTP 503 message containing `"usage limit"` into `QuotaExceeded`, producing the observed message.

**Contributing error-translation defect — CONFIRMED:**

- Official OpenCode wraps the upstream free-limit failure as an HTTP 503 `ServiceUnavailableError` for `session.generate`.
- The message is the provider's human-readable message (for example `"Free usage limit reached."` per OpenCode's own test fixture), not the compact code token `"FreeUsageLimitError"`.
- MAX's `OpenCodeChatProtocol.mapError` recognizes compact `"freeusagelimit"` as `RateLimited`, but does **not** recognize the spaced phrase `"free usage limit"` before it checks `"usage limit"`.
- A 503 message containing `"usage limit"` therefore maps to `ModelError.QuotaExceeded` instead of a free-limit/rate-limit classification.

**Why AntiGem works — CONFIRMED at source level:**

AntiGem also starts `opencode serve` with only server-password/config/autoupdate environment variables, but its app exposes OpenCode's integration API and its provider screen connects the Zen API key through `POST /api/integration/opencode/connect/key`. The key is stored by OpenCode's own credential store, so OpenCode uses the real key instead of `"public"`. MAX has no corresponding call: repository searches found no MAX code referencing `/api/integration`, `connect/key`, `/api/credential`, or `OPENCODE_API_KEY`.

**What remains UNKNOWN without device/runtime evidence:**

- Exact installed OpenCode version and binary hash on the user's device.
- Actual request/response status, headers, URL, and body from the device.
- Exact model selected, whether the stored credential is an OpenCode Zen API key or an OpenCode Go/subscription key, and how AntiGem accepted it.
- Whether the key is actually saved and active under MAX's OpenCode Zen provider.
- Whether anonymous free usage was exhausted, disabled, or refused for another account/region/version reason.

---

## 2. End-to-end source trace

### 2.1 MAX stores the key normally

**Status: CONFIRMED**

- Provider keys are encrypted with `KeyCipher` in `provider-keys.json`:
  - `app/src/main/java/com/hmx/assistant/settings/ProviderKeys.kt:43-46` decrypts the provider key.
  - `ProviderKeys.kt:61-74` stores encrypted key text and bumps a key revision.
  - `ProviderKeys.kt:7-40` provides key-pool helpers (`providerKeys`, `addProviderKey`, `activeApiKey`, `apiKey`).
- The model-building path resolves an active key and passes it to the model factory:
  - `app/src/main/java/com/hmx/assistant/settings/ProviderModelFactory.kt:145-166` calls `modelFactory(configured, apiKey(raw.id), listed?.endpoint, ...)`.
  - `app/src/main/java/com/hmx/assistant/settings/ProviderStore.kt:76-87` defines `openCodeChatFactory` separately from `modelFactory`; the bridge factory signature `(ProviderConfig, ModelEndpoint?, ClientSetup) -> ChatModel?` has no API-key parameter.

### 2.2 Free Zen is routed to the bridge before any direct adapter receives the key

**Status: CONFIRMED**

- `app/src/main/java/com/hmx/assistant/settings/OpenCodeZen.kt:7-36`:
  - Zen public endpoint is `https://opencode.ai/inference/openai/v1` (`Base URL`, line 13).
  - `isZenEndpoint` requires HTTPS host `opencode.ai` and path `/inference/openai/v1` (lines 17-21), so OpenCode Go (`/zen/go/v1`) is not included.
  - `isFreeModelId` recognizes `big-pickle` and `*-free` (lines 23-27).
  - `isBridgeModel` returns true only for Zen endpoint plus listed-free or fallback free ID (lines 33-36).
  - The comment at lines 7-10 states that direct public gateway calls return `FreeUsageLimitError`, so free models are routed through OpenCode.
- `app/src/main/java/com/hmx/assistant/settings/ProviderModelFactory.kt:243-246`:
  - `buildModel(cfg, apiKey, endpoint, setup)` checks `OpenCodeZen.isBridgeModel(...)`.
  - If true, it invokes `openCodeChatFactory?.invoke(cfg, endpoint, setup)` and returns **before** the normal adapters at lines 247-290.
  - Thus the `apiKey` value has no path into the bridge factory.
- `app/src/main/java/com/hmx/assistant/MaxApp.kt:265-267`:
  - The factory lambda is `{ cfg, _, _ -> openCode.chatModel(cfg.model, cfg.capabilities) }`.
  - It ignores every argument except model ID and capabilities.
- `app/src/main/java/com/hmx/assistant/opencode/OpenCodeAgent.kt:66-83`:
  - `chatModel(modelID, capabilities)` constructs `OpenCodeChatModel` with the loopback client and `prepare = ::ensureServerForChat`.
  - No key is accepted or forwarded.
- `app/src/main/java/com/hmx/assistant/opencode/OpenCodeChat.kt:34-40`:
  - `OpenCodeChatModel` holds client, model ID, capabilities, prepare callback, and provider ID only. It has no credential parameter.
- Paid Zen and other protocols do receive the key: `ProviderModelFactory.kt:258-290` instantiates `OpenAiCompatModel`, `AnthropicModel`, `GeminiModel`, or `ResponsesModel` with the key where applicable.

### 2.3 The local OpenCode server is started without Zen credentials

**Status: CONFIRMED**

- `app/src/main/java/com/hmx/assistant/opencode/OpenCodeServer.kt:63-100`:
  - Writes a static config and starts:
    `opencode serve --hostname 127.0.0.1 --port <random>` (line 75).
  - Passes only:
    - `OPENCODE_SERVER_PASSWORD`
    - `OPENCODE_CONFIG=/root/.opencode/max/opencode.json`
    - `OPENCODE_DISABLE_AUTOUPDATE=1`
    (lines 76-80).
  - No `OPENCODE_API_KEY`, no `OPENCODE_DISABLE_FREE_MODELS`, and no XDG/OpenCode database override.
- `OpenCodeServer.kt:154-159,195-228`:
  - Writes config at `/root/.opencode/max/opencode.json`.
  - The config defines permissions and the `max-chat` agent only. It deliberately declares **no providers**; comment at lines 203-208 says the built-in `opencode` provider and its free Zen models are expected to be used as supplied by the CLI.
- `app/src/main/java/com/hmx/assistant/cap/sandbox/ProcRunner.kt:65-79`:
  - The sandbox environment sets `HOME=/root` and only a constrained set of basic variables; no provider API key is injected.
- `app/src/main/java/com/hmx/assistant/opencode/OpenCodeClient.kt` and `app/src/main/java/com/hmx/assistant/opencode/OpenCodeChat.kt`:
  - The only auth sent by MAX to the loopback server is HTTP Basic auth using the random server password (`OpenCodeClient.kt:233-237`).
  - There is no client method for OpenCode integrations, credentials, or provider login.
- Repository search in `app/src/main` and `core/src/main` found no occurrences of `/api/integration`, `connect/key`, `/api/credential`, or `OPENCODE_API_KEY`.

### 2.4 Official OpenCode falls back to anonymous `"public"` credentials

**Status: CONFIRMED in official OpenCode source; LIKELY for the device's installed CLI**

Official OpenCode (`/tmp/opencode/opencode-src`):

- `packages/ai/src/providers/opencode.ts:27,43-48`:
  - Provider ID is `opencode`.
  - Environment credential name is `OPENCODE_API_KEY`.
  - Default base URL is `https://opencode.ai/inference/openai/v1`.
  - Auth is `Provider.apiKey(env)`.
- `packages/ai/src/route/auth.ts:44-50`:
  - API-key credentials default to the Authorization header `Bearer <secret>`.
- `packages/ai/src/provider.ts:305-330`:
  - A provider-specific `settings.apiKey` is resolved before environment credentials and is sent literally if non-empty.
- `packages/core/src/plugin/provider/opencode.ts:486-524`:
  - The plugin registers integration ID `opencode` with:
    - OAuth method labelled `"OpenCode account"` (lines 104-145, 490).
    - Key method labelled `"API key (service account)"` (line 491).
  - At lines 499-508, if there is no `OPENCODE_API_KEY`, no active integration connection, and no `settings.apiKey`, and free models are not disabled by `OPENCODE_DISABLE_FREE_MODELS`, it enables provider `opencode` and sets:
    `provider.settings = { ...provider.settings, apiKey: "public" }`.
  - At lines 510-524, without a real credential it disables every model whose cost has positive input price.
  - Official tests confirm this behavior:
    - `packages/core/test/plugin/provider-opencode.test.ts:2536-2552` asserts `settings.apiKey === "public"` and paid model disabled without credentials.
    - `provider-opencode.test.ts:2554-2572` asserts free models remain enabled with `"public"`.

**Result:** In MAX's default configuration, the local OpenCode server has no real Zen credential and sends `Authorization: Bearer public` for free models. Whether the device's installed CLI has this exact plugin behavior is `UNKNOWN` without runtime/version inspection, but it is the documented reference behavior of the cloned official source.

### 2.5 Free-limit failure and MAX's misleading error translation

**Status: chain CONFIRMED in source; exact device response body UNKNOWN**

Official OpenCode path:

- `packages/ai/src/provider-error.ts:101-111,294-299`:
  - OpenCode Zen account/cap errors are mapped to `AIError.QuotaExceeded`.
  - `QUOTA_CODES` includes `freeusagelimiterror` (line 108).
  - HTTP 402, quota codes, or HTTP 429 with quota text (`QUOTA_TEXT` includes `usage limit`, lines 168-169) become `AIError.QuotaExceeded`.
- `packages/ai/src/schema/errors.ts:60-69,302-330`:
  - `AIError.message` returns `this.reason.message` (the provider message).
  - `QuotaExceeded` has the message from the provider error.
- Official fixture at `packages/core/test/plugin/provider-opencode.test.ts:1128-1133`:
  - Shows a typical `FreeUsageLimitError` payload:
    `{ type: "FreeUsageLimitError", message: "Free usage limit reached." }`.
- `packages/core/src/session/to-session-error.ts:38-39,61-70`:
  - Session error conversion has a human-readable constant:
    `"Free usage limit reached. Connect a provider or subscribe to OpenCode Go to keep going, or switch models."`
  - If the error body contains `FreeUsageLimitError`, it produces type `provider.free-limit` with that message for session events. (The `session.generate` route itself wraps the underlying failure as described below; exact wire message on the device remains `UNKNOWN`.)

Server generation path:

- `packages/server/src/handlers/session.ts:689-699`:
  - `session.generate` catches unexpected errors and returns
    `new ServiceUnavailableError({ message: error.message, service: "session generation" })`.
- `packages/protocol/src/errors.ts:65-72`:
  - `ServiceUnavailableError` has HTTP status 503.
- Therefore, an upstream free-limit refusal returns to MAX as HTTP **503** with a human message containing the free-limit wording (for example `"Free usage limit reached..."`), rather than the original 429 or compact code token. The exact status/body could not be captured from the user's device and is marked `UNKNOWN`; the source mapping is `LIKELY` to produce the observed result.

MAX error extraction and translation:

- `app/src/main/java/com/hmx/assistant/opencode/OpenCodeClient.kt:245-254`:
  - On non-2xx responses, MAX preserves the HTTP status and extracts `message`, `error.message`, `error`, `error.type`, or `_tag` from the JSON body, falling back to response text.
- `app/src/main/java/com/hmx/assistant/opencode/OpenCodeChat.kt:415-430`:
  1. `isModelUnavailable` -> `ModelNotAvailable`
  2. HTTP 404 -> `ModelNotFound`
  3. HTTP 401/403 -> `Auth`
  4. `e.status == 429 || "freeusagelimit" in lower || "rate limit" in lower || "too many requests" in lower` -> `RateLimited`
  5. `"quota" in lower || "usage limit" in lower` -> `QuotaExceeded`
  6. context-length wording -> `ContextTooLong`
  7. HTTP 500..599 -> `Server`
  8. status 0 -> `BadResponse`
  9. otherwise -> `Server`

For a 503 whose message is `"Free usage limit reached..."`:

- `isModelUnavailable` is false.
- Status is not 404, 401, 403, or 429.
- Compact `"freeusagelimit"` is absent because the words are spaced.
- `"usage limit"` is present.
- `mapError` returns `ModelError.QuotaExceeded`.
- `StopRules.kt:76` renders the exact observed message:
  `The model account quota is used up. Check the provider account balance or plan.`

If the bridge response literally contained compact `FreeUsageLimitError`, step 4 would have matched and MAX would have emitted `RateLimited` instead. The observed `QuotaExceeded` message is therefore consistent with the official spaced/human free-limit message or with any non-429 503 message containing `"usage limit"`/`"quota"`.

Test gap — **CONFIRMED**:

- `app/src/test/java/com/hmx/assistant/opencode/OpenCodeChatTest.kt:203-217` tests only `OpenCodeApiException(429, "FreeUsageLimitError")` -> `RateLimited`.
- There is no test for `OpenCodeApiException(503, "Free usage limit reached.")` or for the server's 503 wrapping behavior.

---

## 3. Credential and auth flow summary

### MAX flow (currently)

1. User enters an API key in MAX's provider settings.
   - UI key entry exists in `app/src/main/java/com/hmx/assistant/settings/ui/models/ModelsProviderDetail.kt:420-465` and is wired through `ModelSetupScreen.kt:214-218`.
   - For OpenCode Zen, the provider preset is in `ProviderPresets.kt:95-97`.
2. Key is encrypted in `provider-keys.json` (`ProviderKeys.kt:61-74`).
3. `activeApiKey`/`apiKey` resolves the active key (`ProviderKeys.kt:31-40`).
4. `ProviderModelFactory.modelForRoleConfig` passes it to `modelFactory` (`ProviderModelFactory.kt:162`).
5. For free Zen, `buildModel` routes to `openCodeChatFactory` before adapters (`ProviderModelFactory.kt:243-246`).
6. The factory lambda discards key, endpoint, and setup (`MaxApp.kt:267`).
7. OpenCode server starts without any key env/config (`OpenCodeServer.kt:63-80,195-228`).
8. OpenCode uses anonymous `"public"` provider settings for free models.

### Official OpenCode flow (available, not used by MAX)

**Status: CONFIRMED in official source**

- Integration API: `POST /api/integration/:integrationID/connect/key`
  - Route definition: `packages/protocol/src/groups/integration.ts:62-72`.
  - Server handler: `packages/server/src/handlers/integration.ts:104-124`.
  - Service stores a `Credential.Key` via `createCredential`:
    `packages/core/src/integration.ts:832-850`.
- Active connection resolution and injection:
  - `packages/core/src/model-resolver.ts:601-605` resolves the active integration connection for the provider.
  - `model-resolver.ts:529-532` converts `Credential.Key` to `{ apiKey: credential.key }`.
  - `model-resolver.ts:398-405` merges credential settings over configured settings, so the stored key replaces `"public"` for requests.
- Credential persistence:
  - Official OpenCode stores credentials in its database, not in `OPENCODE_CONFIG`.
  - `packages/util/src/global.ts:12-27` and `packages/util/src/global-roots.ts:4-17` place data at `$HOME/.local/share/opencode` unless XDG variables override it.
  - `packages/core/src/database/database.ts:67-80` resolves the database under that data directory; `packages/cli/src/database-path.ts:4-12` uses `opencode.db` for normal release channels.
  - In MAX's sandbox, `HOME=/root` (`ProcRunner.kt:76`), so source defaults point to `/root/.local/share/opencode/opencode.db` inside the sandbox. The device's actual file path/contents were not inspected and are `UNKNOWN`.
- Official OAuth/device flow:
  - `packages/core/src/plugin/provider/opencode.ts:36-39,104-168` uses `client_id = "opencode-cli"`, `POST ${server}/auth/device/code`, a verification URL plus user code, and token polling (interval defined as 5 minutes with jitter in source; the device response supplies its own interval).
  - Routes for starting/checking/completing OAuth are defined in `packages/protocol/src/groups/integration.ts:104-175`.
  - This flow is not implemented in MAX.

### AntiGem flow (contrast)

**Status: CONFIRMED in AntiGem source**

- AntiGem starts its OpenCode server with the same three server environment variables and no provider key env:
  - `agy_ide_bridge/pkg/opencode/manager.go:331-357` starts `opencode serve` with `OPENCODE_SERVER_PASSWORD`, `OPENCODE_CONFIG`, `OPENCODE_DISABLE_AUTOUPDATE=1`.
- AntiGem relays OpenCode APIs through its bridge:
  - `agy_ide_bridge/pkg/opencode/manager.go:485-489` routes `/api/opencode/x/*` to OpenCode `/api/*`.
  - `manager.go:553-600` reverse-proxies requests with loopback Basic auth.
- AntiGem's app has client methods for integrations and credentials:
  - `app/src/main/java/ai/antigem/data/agent/opencode/OpenCodeBridgeClient.kt:257-323`
    includes `integrations()`, `startOAuth()`, `oauthStatus()`, `completeOAuth()`, `connectExternal()`, `connectKey()`, `credentials()`, `activateCredential()`, and `removeCredential()`.
  - `connectKey` posts to `/integration/{integrationId}/connect/key`, relayed to OpenCode's official `/api/integration/{integrationId}/connect/key` (`OpenCodeBridgeClient.kt:143-151,288-293`).
- AntiGem's provider UI exposes OpenCode's integration methods:
  - `app/src/main/java/ai/antigem/ui/opencode/OpenCodeProvidersPage.kt:115-123` includes quick tile `"opencode"` (OpenCode Zen).
  - Lines 793-803 show the API-key field; line 826 calls `backend.client.connectKey(integ.id, key.trim(), answer, label)`.
- AntiGem's chat uses OpenCode sessions/prompts and refreshes models from `/integration`, `/provider`, `/model`, and `/model/default`:
  - `OpenCodeChatBackend.kt:519-581`; prompts at `OpenCodeChatBackend.kt:989-1059`.
  - No direct public Zen gateway call was found in AntiGem chat code.

**Conclusion:** AntiGem's same key works because it is stored in OpenCode's credential store through the official integration API, not because AntiGem injects a different provider environment or calls a different public gateway.

---

## 4. Model and provider mapping

**Status: CONFIRMED in source**

- **Free OpenCode Zen chat models**:
  - Routed only when provider base URL is the Zen public gateway `https://opencode.ai/inference/openai/v1` and the model is listed free or matches `big-pickle` / `*-free`.
  - Routed through `OpenCodeAgent.chatModel` -> `OpenCodeChatModel` -> local `opencode serve`.
- **Paid OpenCode Zen models**:
  - Not selected by `OpenCodeZen.isBridgeModel` when the catalog says non-free and the model ID is not a fallback free ID.
  - Use the normal protocol adapter selected by `ProviderModelFactory` with the user's stored key.
- **OpenCode Go**:
  - Separate endpoint `https://opencode.ai/zen/go/v1` (`ProviderPresets.kt:92-94`, `OpenCodeZen.kt:16-21`).
  - Not routed through the free Zen bridge.
- **Gemini, OpenRouter, custom/local providers, and other API-key providers**:
  - Remain on their normal adapters (`ProviderModelFactory.kt:247-290`).
- **Official catalog behavior** (reference clone):
  - `packages/ai/src/providers/catalog/opencode.json` has a flat-by-API structure (`chat-completions`, `messages`, `responses`, `generate-content`, `interactions`, `mistral-chat`).
  - It contains zero-priced entries such as `big-pickle` and `deepseek-v4.1-flash-free`, and paid entries such as `deepseek-v4.1-flash` with positive input/output prices.
  - When OpenCode has no real credential, paid model entries are disabled and free entries remain available under `"public"` (`plugin/provider/opencode.ts:510-524`).

**Potential secondary edge case — UNKNOWN:** If MAX's cached model list classifies a model as free (for example due to stale pricing) while the current OpenCode server/plugin treats it as paid, the model could be routed through the bridge but disabled or rejected under anonymous mode. This was not observed on the device and does not explain the exact QuotaExceeded message by itself, but it should be checked with the user's selected model ID.

---

## 5. MAX files and functions involved

| File | Relevant lines/functions | Role |
|---|---|---|
| `app/src/main/java/com/hmx/assistant/settings/OpenCodeZen.kt` | `12-36` | Zen endpoint detection and free-model bridge predicate |
| `app/src/main/java/com/hmx/assistant/settings/ProviderPresets.kt` | `92-97` | OpenCode Go and OpenCode Zen presets |
| `app/src/main/java/com/hmx/assistant/settings/ProviderKeys.kt` | `7-46,61-74` | Encrypted provider key storage, active key selection, add/remove |
| `app/src/main/java/com/hmx/assistant/settings/ProviderStore.kt` | `76-87` | `openCodeChatFactory` bridge hook and `modelFactory` |
| `app/src/main/java/com/hmx/assistant/settings/ProviderModelFactory.kt` | `145-166,243-290` | Builds models; bridge bypasses adapters and discards key |
| `app/src/main/java/com/hmx/assistant/MaxApp.kt` | `169-198,257-274` | Wires OpenCode server/agent/client; bridge lambda ignores key |
| `app/src/main/java/com/hmx/assistant/opencode/OpenCodeAgent.kt` | `66-83,190-201` | Creates bridge chat model; retries only model-unavailable free models |
| `app/src/main/java/com/hmx/assistant/opencode/OpenCodeChat.kt` | `23-58,68-90,107-183,405-430` | Bridge prompt/instruction flow, candidate models, `mapError` |
| `app/src/main/java/com/hmx/assistant/opencode/OpenCodeServer.kt` | `63-100,154-159,195-228` | Starts loopback `opencode serve` with static config and no credentials |
| `app/src/main/java/com/hmx/assistant/opencode/OpenCodeClient.kt` | `91-110,233-258` | Loopback Basic-auth HTTP client; error-body extraction |
| `app/src/main/java/com/hmx/assistant/opencode/OpenCodeModels.kt` | `21-30` (model/cost shape) and catalog parsing | Parses `/api/model` entries and free flag |
| `app/src/main/java/com/hmx/assistant/opencode/OpenCodeInstaller.kt` | installed binary/config handling | Installs CLI; no credential handling observed |
| `app/src/main/java/com/hmx/assistant/cap/sandbox/ProcRunner.kt` | `65-79` | Sandbox environment, `HOME=/root`, constrained env |
| `core/src/main/kotlin/com/hmx/assistant/core/agent/StopRules.kt` | `76` | Exact observed `QuotaExceeded` display text |
| `core/src/main/kotlin/com/hmx/assistant/core/model/ModelHttp.kt` | `30-39` | Direct OpenAI-compatible 402/quota vs 429 mapping |
| `app/src/main/java/com/hmx/assistant/settings/ui/models/ModelsProviderDetail.kt` | `420-465` | User API-key entry dialog |
| `app/src/main/java/com/hmx/assistant/settings/ui/models/ModelSetupScreen.kt` | `214-218` | Wires provider key add/change/remove actions |
| `app/src/main/res/values/strings.xml` | `186` | UI claims free Zen models need no API key or credits |
| `app/src/test/java/com/hmx/assistant/opencode/OpenCodeChatTest.kt` | `203-217` | Error-mapping tests; misses 503/spaced free-limit case |
| `docs/dev/architecture.md` | `391-393` | Documents free Zen bridge and legacy direct-call rationale |
| `docs/roadmap/MAX_MASTER_IMPLEMENTATION_STATUS.md` | `591-599,616-623` | Records prior bridge decision and licensing constraints |

### Source-history confirmation

`git show --stat 68fd1a8` confirms the free-Zen bridge with model fallback was introduced in commit `68fd1a8f00a523e827e731e7eb947649246f1092` (`2026-12-17`) across `OpenCodeChat.kt`, `OpenCodeZen.kt`, `ProviderModelFactory.kt`, `OpenCodeServer.kt`, and related tests/docs. The current code still preserves that design.

---

## 6. Official compatibility assessment

**Status: CONFIRMED for source compatibility; runtime version compatibility UNKNOWN**

MAX's server launch is broadly compatible with current official OpenCode:

- Loopback binding with basic auth password: `OpenCodeServer.kt:75-88`.
- Static config generated in current v2 format: `OpenCodeServer.kt:203-228`.
- Uses official `/api/session` creation, instruction entries, `/generate`, deletion, and `/api/model` listing: `OpenCodeClient.kt`, `OpenCodeChat.kt`.
- Uses `/api/experimental/session/{id}/instructions/entries/{key}` and `/api/session/{id}/generate` consistent with the checked official v2 clone.

The missing compatibility piece is **provider credential lifecycle**:

- Official OpenCode expects either:
  1. an environment key (`OPENCODE_API_KEY`), or
  2. an active integration credential stored via `/api/integration/opencode/connect/key` or OAuth, or
  3. user-configured API settings in OpenCode itself.
- MAX provides none of those for the free-Zen bridge.
- Official OpenCode will not discover MAX's encrypted `provider-keys.json`; the sandbox process has a separate `HOME` and no access to MAX's key file/storage path.

---

## 7. Browser-based Zen login feasibility

**Status: Protocol-supported by official OpenCode; not implemented in MAX**

- Official plugin defines an OAuth method for integration `opencode`, labelled `"OpenCode account"`:
  - `packages/core/src/plugin/provider/opencode.ts:104-145`.
  - It calls `POST ${Console}/auth/device/code` with `client_id = "opencode-cli"` and returns `verification_uri_complete` with a user code.
  - The user opens the verification URL in a browser; OpenCode polls/token-refreshes using the device flow.
- The OpenCode server exposes OAuth attempt APIs:
  - Start: `POST /api/integration/:integrationID/connect/oauth`.
  - Status: `GET /api/integration/:integrationID/connect/oauth/:attemptID`.
  - Complete/cancel: `POST .../complete`, `DELETE .../:attemptID`.
  - Defined in `packages/protocol/src/groups/integration.ts:104-175`.
- AntiGem demonstrates the client pattern:
  - `OpenCodeBridgeClient.kt:260-275,288-293` starts OAuth, polls attempt status, completes/cancels, and handles key connections.
  - `OpenCodeProvidersPage.kt:830-839` opens a URL in the Android browser and copies the device code if present.
- MAX currently has no OpenCode integration auth UI or client methods. Feasibility on Android is good in principle because the device-code flow does not require a loopback callback on the phone and MAX already has browser/foreground-service patterns for other sign-ins. It is larger scope than forwarding the existing Zen API key.

**Recommendation order:**

1. Minimal, lower-risk: forward MAX's active OpenCode Zen API key to the local OpenCode server through the official `/api/integration/opencode/connect/key` route.
2. Optional follow-up: expose OpenCode's own provider login/credential UI using its integration endpoints, including browser/device OAuth.
3. Do not directly edit OpenCode's SQLite database or inject credentials into logs/static config files.

---

## 8. Recommended minimal fix (not implemented; awaiting authorization)

### Fix A — Forward MAX's active Zen key to OpenCode (primary)

**Scope:** Keep existing routing and UI; only give the local OpenCode process the credential the user already entered in MAX.

- When a free Zen model is prepared and the OpenCode server is running:
  - Resolve the active key for the corresponding MAX OpenCode Zen provider (`activeApiKey(providerId)`), without logging it.
  - Call the loopback OpenCode endpoint:
    `POST /api/integration/opencode/connect/key`
    with JSON `{ "key": "<active key>", "label": "MAX" }`
    using the existing loopback Basic auth.
  - Prefer reusing the key supplier / provider ID from `ProviderModelFactory` instead of rebuilding the bridge signature around a discarded key.
- On key rotation/update:
  - Sync the new active key.
  - Avoid deleting unrelated user credentials created directly in OpenCode. If managing a MAX-owned credential, identify it conservatively by label/integration and leave other credentials intact.
- On key removal:
  - Do not leave a stale MAX key silently active; remove/deactivate only the MAX-managed credential or inform the user.
- On server start/restart:
  - Ensure the credential is present before the first generation; handle transient server-start ordering.
- Keep the key in memory/loopback traffic only; never write it to diagnostics, logs, UI state, or the static config file.

**Why this is official and safe:** The route and credential store are official OpenCode behavior, and the same flow is used by AntiGem. It avoids depending on private storage formats.

### Fix B — Correct free-limit error classification (small, independently useful)

Update `OpenCodeChatProtocol.mapError` so free-usage-limit messages are recognized before generic quota/usage-limit mapping, for example:

- Recognize both compact and spaced forms (`"freeusagelimit"`, `"free usage limit"`, `"free usage limit reached"`).
- Handle the observed server shape: HTTP 503 + free-limit wording.
- Classify as a free-limit/rate-limited error (or a dedicated error type if the existing model supports one) rather than `QuotaExceeded`, or at minimum word the UI accurately: free anonymous quota vs account balance.

Add tests for:

- `OpenCodeApiException(503, "Free usage limit reached.")`
- `OpenCodeApiException(503, "Free usage limit reached. Connect a provider or subscribe to OpenCode Go to keep going, or switch models.")`
- `OpenCodeApiException(429, "FreeUsageLimitError")`
- Actual/fixture OpenCode 503 error JSON shape.
- Genuine paid quota/402/insufficient_quota still mapping to `QuotaExceeded`.

### Fix C — Align UI copy with actual credential behavior

`strings.xml:186` currently states:

> `The free OpenCode Zen models work through this CLI, so no API key or credits are needed for them.`

This is only true while anonymous free quota is available. After review, adjust copy to explain that a Zen API key can be connected/forwarded if anonymous free quota is exhausted, without changing MAX's visual identity or primary flows.

### What not to change in the minimal fix

- Do not alter provider routing for paid Zen, OpenCode Go, Gemini, OpenRouter, custom/local providers, or normal API-key providers.
- Do not change OpenCode installer/sandbox behavior or dynamic registry behavior.
- Do not replace unified Chat/Coding modes, shared specialists, MAX Assistant, conversation settings/pending draft persistence, frozen task snapshots, or self-development safeguards.
- Do not copy AntiGem code/assets (AntiGem is GPLv3; MAX is Apache-2.0).

---

## 9. Regression risks

- **Secret handling:** Forwarding keys over loopback must not log request bodies, expose keys in diagnostics, or persist them in plaintext outside OpenCode's credential store and MAX's encrypted provider store.
- **Credential ownership/removal:** Deleting or rotating a MAX key must not remove a user's separate OpenCode Console/OAuth credential. Conversely, leaving an old key active after removal could mislead users.
- **Provider live refresh:** Connecting a key may require OpenCode provider/model refresh or server restart depending on plugin update ordering; test whether a newly connected key takes effect on the next request without restart and whether paid model enablement updates.
- **Key pool behavior:** MAX supports multiple keys and rejected-key tracking (`KeyPoolManager`). Forwarding only the currently active key may differ from direct-adapter key-pool failover; define and test desired behavior for rejected keys.
- **Server lifecycle/concurrency:** Server starts lazily from main chat; syncing credentials must not race `ensure()`, spawn duplicate processes, block startup excessively, or leave partial state on failure.
- **OpenCode version differences:** The installed CLI version on device is unknown. Older/newer versions may differ in `/api/integration` routes, credential store format, or config schema. A version capability check or clear update guidance may be needed.
- **Error translation side effects:** Changing `mapError` can change failover/retry classification (`Failover.kt`, `ModelPool.kt`, `ModelCaller.kt` reference `QuotaExceeded`). Ensure genuine quota errors still stop/fail over as intended while free-limit errors are classified accurately.
- **Free vs paid model drift:** A stale MAX model list could route a paid model through the free bridge or a free model through direct adapter logic. Keep model/provider mapping tests and verify catalog changes.
- **Unified architecture preservation:** All existing unified agent tests and provider-model tests must remain green; do not alter Chat/Coding mode switching, conversation overrides, frozen task snapshots, or OpenCode install/update behavior.
- **Uninstall cleanup:** Verify removing OpenCode and its sandbox data does not leave stale credential state that affects a later reinstall, and does not delete unrelated app data.
- **No device-side validation in this audit:** All runtime behavior still requires device testing after authorization.

---

## 10. Required device tests (after explicit authorization)

1. **Environment capture:** Record installed OpenCode version/hash, Android/MAX build, selected provider/model IDs, and whether the OpenCode server starts cleanly. Do not capture secrets.
2. **Key storage check:** Confirm the user can add/update/remove an OpenCode Zen API key under MAX's provider settings and that it is stored encrypted, not in plain config/logs.
3. **Minimal bridge test:** With a valid Zen API key configured in MAX, open a free Zen model in main Chat and in Coding mode; confirm:
   - No anonymous `public` credential is used for the request.
   - The request succeeds (or fails with an actionable provider message, not a false balance message).
   - OpenCode credential list shows the expected `opencode` connection and active credential (redact key material).
4. **Error-mapping test:** Reproduce a free-limit condition and capture only non-secret error status/message; verify MAX classifies it as free-limit/rate-limit (or an accurate actionable message), not account balance quota.
5. **Paid Zen comparison:** If the user has a paid Zen model, test it with the same key in MAX's normal direct adapter and compare with the free-model bridge path.
6. **AntiGem comparison:** On the same device/network/account, confirm AntiGem still succeeds with the same key/model, and capture which AntiGem sign-in method was used (API key vs OAuth account).
7. **Rotation/removal:** Change/remove the MAX key and verify OpenCode stops using the old key and does not remove unrelated credentials.
8. **Regression matrix:** Verify OpenCode Go, Gemini, OpenRouter, custom/local providers, direct Zen paid models, Chat/Coding mode switching, conversation persistence, frozen task execution, and self-development safeguards remain unchanged.
9. **Logs/diagnostics:** Confirm no API keys appear in UI, logs, crash reports, or exported diagnostics.
10. **Optional OAuth path:** If browser/device login is later implemented, test device code display/copy, browser open, polling, completion, cancellation, expiry, and background/resume behavior.

No CI, Gradle, APK, paid API, or device tests were run during this audit, per the read-only scope.

---

## 11. Questions requiring user confirmation

1. **Which exact model produced the error in MAX?** For example `big-pickle`, a `*-free` model, or a paid Zen model? Was it selected under the OpenCode Zen provider or through the OpenCode agent screen?
2. **What kind of key works in AntiGem?** Is it an OpenCode Zen API key, an OpenCode Go subscription key, or an OpenCode Console/OAuth account sign-in? Which AntiGem screen/method accepted it (API key field vs "OpenCode account" sign-in)?
3. **Is the key actually saved and active in MAX's OpenCode Zen provider?** Or was it only saved in AntiGem/OpenCode?
4. **Does a paid Zen model work in MAX with the same key?** This separates bridge/key-forwarding failure from direct-adapter/auth failure.
5. **Did MAX ever succeed with free Zen before, and did it stop after quota/account activity?** Does AntiGem still succeed with the same key/model at the same time and on the same network?
6. **Was any OpenCode Console/account sign-in done on the device?** Or has the sandbox OpenCode installation ever been logged in separately?
7. **What OpenCode version is installed on the device?** If unknown, can a device log capture (redacted) be provided after authorization?
8. **Preferred remediation after review:** forward the already-entered Zen API key to the local OpenCode server first (minimal), or also add browser/device OAuth login and credential management to MAX's OpenCode screen?
9. **Authorization:** May implementation and tests begin after you review this report? No changes will be made before explicit approval.

---

## 12. Evidence limitations and conclusion

This audit is source-complete for the MAX and official OpenCode code paths and strongly consistent with the reported symptom, but it is not a packet capture from the user's device. The exact installed OpenCode version, request URL/headers/status/body, credential contents/type, and account quota state remain `UNKNOWN`. The network/runtime conclusion is therefore labeled `LIKELY` rather than `CONFIRMED`.

**Summary verdict:**

- **Source-confirmed defect 1:** MAX's free Zen bridge drops the stored provider key and never forwards it to the local OpenCode server; OpenCode therefore defaults to anonymous `"public"` credentials.
- **Source-confirmed defect 2:** MAX maps HTTP 503 free-usage-limit messages containing `"usage limit"` to `ModelError.QuotaExceeded`, whose display string is exactly the user-observed message.
- **Source-confirmed comparison:** AntiGem forwards keys through OpenCode's official integration credential API; MAX does not.
- **Recommended next action:** Review this report, confirm the key/model/version questions above, then authorize the minimal fix (key forwarding via `/api/integration/opencode/connect/key` plus error-mapping correction and regression tests).
