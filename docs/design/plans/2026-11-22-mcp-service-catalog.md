# MCP Service Catalog and Guided Access Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Allows users to select services from the complete built-in MCP directory and only authorize or fill in the necessary fields to connect, while retaining complete custom access.

**Architecture:** Use versioned, secret-free default data to describe connections and dynamic forms; parsing, template parsing and validation are placed in pure Kotlin core, and credentials and connection orchestration remain in App's `McpServerStore`. Preset and custom configurations end up sharing existing MCP client, Agent tool assembly and task resource lifecycle; stdio add explicit environment and confirmed package installation.

**Tech Stack:** Kotlin, kotlinx.serialization, OkHttp, Compose, existing Linux sandbox, JUnit/MockWebServer, local HTML prototype.

**Spec:** `docs/design/specs/2026-11-22-mcp-service-catalog-design.md`

## Global Constraints

- The first version directly provides a complete catalog, with a target of 200-300 available presets; there is no online limit based on service batches, and no dedicated Kotlin branches are written for individual services.
- The remote default only uses the official endpoint of the service provider; stdio only accepts official or source-verifiable and reviewed packages; the community hosting agent only uses user customization.
- All secrets are stored encrypted; secrets may not enter directories, normal configurations, URL, argv, or logs.
- stdio The package name, source and version are displayed before the package is downloaded, and the package is installed and cached after the user explicitly confirms it; it is not downloaded silently.
- Supports multiple secrets and multiple common required fields, UI only displays items currently declared by default.
- Tool directories and schema are only discovered from real MCP connections and do not write presets.
- Preset and custom services reuse existing task connection budgets, failure isolation, and `ResourceScope` cleanup.
- New UI First complete the local HTML prototype and obtain user confirmation, and then modify App UI.
- All new user-visible strings cover all existing UI languages ​​of the project; service distinguished names do not need to be translated.
- Do not modify inbound `McpRpc`, `McpTaskTools` or computer connection permission policies; do not change the version number unless it is released.

## Review Focus

- Malicious or corrupted default attempts to write secrets to URL/argv, overwrite reservations header, or send to unofficial addresses: parsers and parsers MUST reject this, see Task 2 of `rejectsSecretExfiltrationAndUnsupportedTargets`.
- Multi-secret configurations must not be aliased or left behind after editing, backup, restoration and deletion: see Task 3 of `fieldSecretsRoundTripMigrateBackupAndDelete`.
- Packages must not be executed when the user cancels the installation, the sandbox is disconnected, the package version changes, or the installation is interrupted: see Task 6 of `installRequiresMatchingConsentAndNeverRunsAfterCancellation`.
- App Upgraded defaults must not silently change the secret destination of an existing service: see Task 4 of `existingPresetConfigKeepsConnectionSnapshotAfterCatalogUpdate`.
- A single bad directory entry, a single service timeout, or a handshake failure must not affect other entries and tasks: see Task 2, Task 4, and Task 10 for isolation/regression testing.

---

### Task 1: Local UI Prototype and Confirmation Gate

**Files:**
- Create: `docs/design/prototypes/2026-11-22-mcp-service-catalog.html`

**Interfaces:**
- Produces: User-confirmed MCP home page, directory, details/connections, success, failure, management and custom page layout; Task 8–9 only implements confirmed prototypes.

- [ ] **Step 1: Make a single-file, clickable local HTML prototype**

Covers mobile phone narrow screen and desktop wide screen; uses the existing light/dark semantics of App, including: empty/non-empty home page, searchable and categorized directory, OAuth, multiple secret and common fields, no authentication, connecting/cancelled, number of successful tools, recoverable failures, stdio package confirmation, management and advanced customization. All data uses explicitly fictional examples and does not solicit the network.

- [ ] **Step 2: Check prototype locally**

Run: Open the above HTML in the browser, click on all processes one by one and check that narrow screen has no horizontal scrolling, keyboard focus, dark and light colors and long copy.
Expected: All states are reachable, the default process does not appear URL/transport, and the custom entrance always exists.

- [ ] **Step 3: Please confirm the prototype**

Show prototypes and explicitly wait for confirmation. The Task Task App UI modifications of Task 8-9 shall not be executed without confirmation; the subsequent purely logical code can be reviewed first, but the sequential execution of this plan will stop here.

- [ ] **Step 4: Commit**

```bash
git add docs/design/specs/2026-11-22-mcp-service-catalog-design.md docs/design/plans/2026-11-22-mcp-service-catalog.md docs/design/prototypes/2026-11-22-mcp-service-catalog.html
git commit -m "docs: design and prototype guided MCP service connections"
```

### Task 2: Versioned default model, directory parsing and security template parsing

**Files:**
- Create: `core/src/main/kotlin/com/wangzan101/mika/core/cap/mcp/McpPreset.kt`
- Create: `core/src/test/kotlin/com/wangzan101/mika/core/cap/mcp/McpPresetTest.kt`

**Interfaces:**
- Produces:
  - `data class McpCatalog(val formatVersion: Int, val presets: List<McpPreset>)`; `McpCatalog.Empty`。
  - `data class McpPreset(val id: String, val name: String, val summary: McpCopy, val category: String, val transport: String, val auth: String, val endpoint: String, val command: List<String>, val fields: List<McpPresetField>, val packageSpec: McpPackageSpec?, val officialSource: String)`。
  - `data class McpPresetField(val id: String, val label: McpCopy, val secret: Boolean, val required: Boolean, val help: McpCopy?)`。
  - `data class McpCopy(val values: Map<String, String>) { fun resolve(languageTag: String): String }`。
  - `data class McpPackageSpec(val ecosystem: String, val name: String, val version: String, val source: String)`。
  - `data class ResolvedMcpPreset(val url: String, val argv: List<String>, val headers: Map<String, String>, val environment: Map<String, String>, val auth: String)`。
  - `object McpCatalogParser { fun parse(text: String): McpCatalog }`。
  - `class McpPresetResolver { fun resolve(preset: McpPreset, values: Map<String, String>): ResolvedMcpPreset }`。

- [ ] **Step 1: Write failing parser/resolver tests**

Test `parsesLocalizedCatalogAndResolvesOnlyDeclaredFields`: Two presets, multi-language copy, multiple secret/normal fields, fixed argv and template values to get deterministic output.
Test `rejectsSecretExfiltrationAndUnsupportedTargets`: Duplicate [[2]]] field ID, secret entry URL or argv, unknown transport/auth/target, empty official source, unlocked package version all failed.
Test `rejectsMalformedCatalogWithoutPartialSuccess`: Overall failure with directory-level format error; individual isolations for subsequent asset loads are overridden by Task 7.
Test `copyResolvesExactLanguageThenBaseThenDefault`: Only language fallback is tested; Task 7 requires no missing translations of official assets.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :core:test --tests 'com.hmx.assistant.core.cap.mcp.McpPresetTest'`
Expected: FAIL, type does not exist.

- [ ] **Step 3: Implement the catalog model, parser and resolver**

Use `kotlinx.serialization`; default JSON to save only declarative templates. Resolver Perform target-aware checking/encoding for common fields, and only allow Bearer, secrets header and env for secrets; secrets are prohibited from entering URL/argv. OAuth Secret fields MUST NOT be required with no authentication.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :core:test --tests 'com.hmx.assistant.core.cap.mcp.McpPresetTest'`
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add core/src/main/kotlin/com/wangzan101/mika/core/cap/mcp/McpPreset.kt core/src/test/kotlin/com/wangzan101/mika/core/cap/mcp/McpPresetTest.kt
git commit -m "feat(mcp): add validated service preset templates"
```

### Task 3: Multi-field configuration, encryption secrets are compatible with old configurations

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/settings/McpFieldSecrets.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/settings/McpServerStore.kt`
- Modify: `app/src/test/java/com/wangzan101/mika/settings/McpServerStoreTest.kt`
- Modify: `app/src/test/java/com/wangzan101/mika/backup/BackupEngineTest.kt`

**Interfaces:**
- Consumes: Task 2 of `McpPreset` / `McpPresetField`.
- Produces:
  - `McpServerConfig` Added `presetId: String? = null`, `presetSnapshot: McpPreset? = null`, `fieldValues: Map<String, String> = emptyMap()`; the snapshot does not contain secrets, the latter only contains non-secret values.
  - `class McpFieldSecrets { fun get(configId: String, fieldId: String): String?; fun set(configId: String, fieldId: String, value: String?); fun all(configId: String): Map<String, String>; fun clear(configId: String) }`, reuse `mcp-server-secrets.bin`.
  - Store Keep existing `token(id)` / `setToken` / OAuth API, and add `secret(configId, fieldId)`, `setSecret(...)`, `secrets(configId)`.

- [ ] **Step 1: Write failing storage and migration tests**

Test `fieldSecretsRoundTripMigrateBackupAndDelete`: Two secrets for the same service, and the two services do not alias each other; the old Bearer and OAuth keys are readable; deletion only clears the target service; the secret is available after backup and restoration, and the ordinary JSON has no secret.
Test `legacyCustomConfigLoadsWithoutPresetFields`: The transport/token/OAuth/allowlist behavior of the old JSON is completely unchanged.
Test `presetConfigRejectsSecretInPlainFieldValues`: Deny writing `fieldValues` when the default field is declared secret.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.hmx.assistant.settings.McpServerStoreTest' --tests 'com.hmx.assistant.backup.BackupEngineTest'`
Expected: FAIL, new field/method does not exist.

- [ ] **Step 3: Implement scoped field secrets and compatible config**

Use namespaced keys in existing encryption JSON and do not migrate or destroy old token/OAuth keys; all writes follow atomic substitution. The existence of the default field is checked by catalog, and the secret plaintext is only checked by `McpFieldSecrets`.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.hmx.assistant.settings.McpServerStoreTest' --tests 'com.hmx.assistant.backup.BackupEngineTest'`
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/wangzan101/mika/settings/McpFieldSecrets.kt app/src/main/java/com/wangzan101/mika/settings/McpServerStore.kt app/src/test/java/com/wangzan101/mika/settings/McpServerStoreTest.kt app/src/test/java/com/wangzan101/mika/backup/BackupEngineTest.kt
git commit -m "feat(mcp): store multiple preset credentials securely"
```

### Task 4: Unified arrangement defaulted to HTTP/OAuth connections

**Files:**
- Modify: `app/src/main/java/com/wangzan101/mika/settings/McpServerStore.kt`
- Modify: `app/src/test/java/com/wangzan101/mika/settings/McpServerStoreTest.kt`
- Create: `app/src/test/java/com/wangzan101/mika/settings/McpPresetConnectionTest.kt`

**Interfaces:**
- Consumes: Task 2 of catalog/resolver; Task 3 of configuration and secret API.
- Produces:
  - `McpServerStore.catalog: McpCatalog` construction parameters, default `McpCatalog.Empty`.
  - `fun presetConfig(presetId: String, values: Map<String, String>): Result<McpServerConfig>`。
  - `suspend fun connectPreset(presetId: String, values: Map<String, String>, secrets: Map<String, String>): Result<McpTestResult>`; Save the configuration/secret and then go to the existing `test`. If it fails, keep the deactivated configuration.
  - Existing `connectionsFor`, `open`, `authorize` are the same for preset and custom outputs endpoint.

- [ ] **Step 1: Write failing HTTP/OAuth tests**

Test `presetHttpUsesResolvedUrlHeadersAndBearer`: MockWebServer Verified URL, multiple secrets header, normal header and existing initialize/tools/list.
Test `presetOAuthReusesDiscoveryPkceRefreshAndEncryptedStorage`: Use the existing OAuth test avatar and do not add a new service-specific branch.
Test `failedPresetTestLeavesDisabledEditableConfig`: If the connection fails, it will not enter the healthy success state, and no task connection will be generated.
Test `existingPresetConfigKeepsConnectionSnapshotAfterCatalogUpdate`: Saved URL, auth destinations, and argv snapshots are not replaced with directory objects; only new configurations use the new template.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.hmx.assistant.settings.McpPresetConnectionTest'`
Expected: FAIL, default entry is not wired.

- [ ] **Step 3: Implement preset resolution in the existing store**

`McpServerStore` receives the catalog injected by the caller; the test injects directly into the temporary directory, and the App assets are loaded in the Task 7 wiring. The custom configuration continues to use the original fields; the default configuration uses the saved secret-less snapshot and the current secret. All HTTP security checks, disallow redirects, OAuth endpoint checks and task lifecycle reuse existing implementations.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.hmx.assistant.settings.McpPresetConnectionTest' --tests 'com.hmx.assistant.settings.McpServerStoreTest'`
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/wangzan101/mika/settings/McpServerStore.kt app/src/test/java/com/wangzan101/mika/settings/McpServerStoreTest.kt app/src/test/java/com/wangzan101/mika/settings/McpPresetConnectionTest.kt
git commit -m "feat(mcp): connect presets through existing client paths"
```

### Task 5: Explicit secret environment for stdio

**Files:**
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/cap/mcp/StdioMcpClient.kt`
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/cap/sandbox/SandboxPort.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/cap/sandbox/AndroidSandbox.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/cap/sandbox/ProcRunner.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/MaxApp.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/settings/McpServerStore.kt`
- Modify: `core/src/test/kotlin/com/wangzan101/mika/core/cap/mcp/StdioMcpClientTest.kt`
- Modify: `app/src/test/java/com/wangzan101/mika/cap/sandbox/SandboxUsageConcurrencyTest.kt`

**Interfaces:**
- Produces: `McpStdioLauncher.launch(workspace: String, argv: List<String>, environment: Map<String, String>)`;`SandboxPort.openProcess(..., environment: Map<String, String> = emptyMap())`. Old callers use the default empty environment.

- [ ] **Step 1: Write failing environment tests**

Test `stdioPassesOnlyResolvedEnvironment`: Two secrets and a normal env to reach launcher, argv without secrets.
Test `sandboxProcessEnvironmentUsesExplicitAllowlist`: Only appends the parsed environment, does not inherit the model service provider, App or host environment; retains basic items such as PATH/HOME/TZ.
Test `legacyStdioConfigStillLaunchesWithNoExtraEnvironment`: Old custom configuration behavior unchanged.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :core:test --tests 'com.hmx.assistant.core.cap.mcp.StdioMcpClientTest'`
Run: `./gradlew :app:testDebugUnitTest --tests 'com.hmx.assistant.cap.sandbox.SandboxUsageConcurrencyTest'`
Expected: FAIL, environment parameter does not exist.

- [ ] **Step 3: Thread explicit environment through launcher and sandbox**

Keep argv without shell, process tree lease and shutdown semantics; environment key only allows `[A-Za-z_][A-Za-z0-9_]*`, value is not logged.

- [ ] **Step 4: Run tests to verify they pass**

Run: Same as Step 2.
Expected: PASS。

- [ ] **Step 5: Commit**

```bash
git add core/src/main/kotlin/com/wangzan101/mika/core/cap/mcp/StdioMcpClient.kt core/src/main/kotlin/com/wangzan101/mika/core/cap/sandbox/SandboxPort.kt app/src/main/java/com/wangzan101/mika/cap/sandbox/AndroidSandbox.kt app/src/main/java/com/wangzan101/mika/cap/sandbox/ProcRunner.kt app/src/main/java/com/wangzan101/mika/MaxApp.kt app/src/main/java/com/wangzan101/mika/settings/McpServerStore.kt core/src/test/kotlin/com/wangzan101/mika/core/cap/mcp/StdioMcpClientTest.kt app/src/test/java/com/wangzan101/mika/cap/sandbox/SandboxUsageConcurrencyTest.kt
git commit -m "feat(mcp): pass explicit secrets to sandbox stdio"
```

### Task 6: Confirmed stdio package installation and workspace caching

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/mcp/McpPackageManager.kt`
- Create: `app/src/main/java/com/wangzan101/mika/mcp/McpPackageConsent.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/MaxApp.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/settings/McpServerStore.kt`
- Modify: `core/src/main/kotlin/com/wangzan101/mika/core/cap/sandbox/SandboxPackages.kt`
- Modify: `tools/sandbox/build-runtime.py`
- Modify: `app/src/main/assets/runtime/rootfs.tar.xz` and `app/src/main/assets/runtime/packages.json` (generated from existing build scripts, no manual modification of the binary)
- Create: `app/src/test/java/com/wangzan101/mika/mcp/McpPackageManagerTest.kt`

**Interfaces:**
- Consumes: `McpPackageSpec`;Task 5's stdio environment.
- Produces:
  - `interface McpPackageProvisioner { suspend fun prepare(workspace: String, spec: McpPackageSpec, confirmed: Boolean): List<String> }`, returns the argv prefix after installation, and does not execute the MCP service itself.
  - `class McpPackageConsent { fun accepted(spec: McpPackageSpec): Boolean; fun accept(spec: McpPackageSpec); fun clear() }`, agree to bind package name + exact version + source.
  - Store Requires explicit confirmation when the default contains packages and is not cached; no new version can be downloaded without new confirmation in the task.

- [ ] **Step 1: Write failing provisioning tests**

Test `installRequiresMatchingConsentAndNeverRunsAfterCancellation`: Unconfirmed, canceled, source or version changes will not install/start; you can install after confirming the exact version.
Test `installIsPerWorkspaceCachedAndFailureIsRetryable`: The same transaction in the same workspace is only installed once; interruption does not leave a success mark; another workspace uses an existing but independent cache.
Test `networkOffAndUnsupportedPackageFailWithGuidance`: When not connected to the Internet or the package requires native build/installation scripts, an explicit error is returned and is not silently bypassed.
Test `nodeAndPythonPackagesResolvePinnedArgvWithoutSecrets`: Package name@exact version generation determined argv, secret only passed Task 5 environments.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.hmx.assistant.mcp.McpPackageManagerTest'`
Expected: FAIL, provisioner does not exist.

- [ ] **Step 3: Implement pinned package provisioning**

Reuse `SandboxPort.run` and tree lock; Node uses exact version, `--ignore-scripts --no-audit --no-fund`, Python uses exact version, `--only-binary=:all:`. Installs into a workspace controlled cache, marking success as atomic writes; packages that must execute an install script or build natively are not supported. Supplement the existing runtime for the Node package manager by building manifests and rebuilding assets using the project's existing processes, logging verification output.

- [ ] **Step 4: Run tests and runtime asset checks**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.hmx.assistant.mcp.McpPackageManagerTest' --tests 'com.hmx.assistant.cap.sandbox.BundledRuntimeTest'`
Expected: PASS;The version of the generated asset is consistent with the package manifest.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/wangzan101/mika/mcp/McpPackageManager.kt app/src/main/java/com/wangzan101/mika/mcp/McpPackageConsent.kt app/src/main/java/com/wangzan101/mika/MaxApp.kt app/src/main/java/com/wangzan101/mika/settings/McpServerStore.kt core/src/main/kotlin/com/wangzan101/mika/core/cap/sandbox/SandboxPackages.kt tools/sandbox/build-runtime.py app/src/main/assets/runtime/rootfs.tar.xz app/src/main/assets/runtime/packages.json app/src/test/java/com/wangzan101/mika/mcp/McpPackageManagerTest.kt
git commit -m "feat(mcp): provision confirmed stdio packages in sandbox"
```

### Task 7: Complete built-in catalog, all languages and batch verification tools

**Files:**
- Create: `app/src/main/assets/mcp/catalog.json`
- Create: `app/src/main/java/com/wangzan101/mika/settings/McpCatalogAssets.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/MaxApp.kt`
- Create: `app/src/test/java/com/wangzan101/mika/settings/McpCatalogAssetsTest.kt`
- Create: `tools/mcp/check_catalog.py`
- Create: `tools/mcp/tests/test_check_catalog.py`

**Interfaces:**
- Consumes: Task 2 for parser/model; Task 4 for `McpServerStore.catalog`.
- Produces: `McpCatalogAssets.load(context: Context): McpCatalog`; A single damaged item is recorded and skipped, and other items are not blocked. Directory verification tools output structured JSON reports without writing back to the directory or falsifying verification status.

- [ ] **Step 1: Write failing catalog tests**

Test `bundledCatalogHasAtLeast200UniqueUsablePresets`: At least 200 official assets, no damage items are counted.
Test `everyPresetHasAllLocaleCopyAndValidOfficialSource`: All descriptions/field labels cover existing UI languages; remote entries have official source evidence; stdio packages have provenance and exact versions.
Test `catalogLoaderSkipsOnlyMalformedEntries`: Bad entries do not affect good entries.
Test `checkerSeparatesVerifiedUnreachableAndUnsupported`: No secret. The result classification of initialize/tools/list is true. Network failure is never written as verified.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.hmx.assistant.settings.McpCatalogAssetsTest' && python3 -I -m unittest discover -s tools/mcp/tests -p 'test_check_catalog.py' -v`
Expected: FAIL, official directories and tools do not exist.

- [ ] **Step 3: Populate and validate the complete catalog**

Batch sorting of 200–300 common services; remote endpoints only accept official, stdio packages to verify publisher/source and precise version; all copywriting is self-written and covers all UI languages. Use common categories and common icons and don't copy external descriptions. `McpCatalogAssets` loads assets, `MaxApp` injects directories into `McpServerStore`. The verification tool only sends requests without secret protocols, and the results are output in a separate report; entries that have not been actually verified are marked as unverified and are not falsely reported.

- [ ] **Step 4: Run tests and the offline/online checks**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.hmx.assistant.settings.McpCatalogAssetsTest' && python3 -I -m unittest discover -s tools/mcp/tests -p 'test_check_catalog.py' -v`
Expected: PASS。
Run: `python3 -I tools/mcp/check_catalog.py app/src/main/assets/mcp/catalog.json --output <临时报告路径>`。
Expected: Report item by item verified/unreachable/unsupported; failed items have real reasons and do not block other items.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/assets/mcp/catalog.json app/src/main/java/com/wangzan101/mika/settings/McpCatalogAssets.kt app/src/main/java/com/wangzan101/mika/MaxApp.kt app/src/test/java/com/wangzan101/mika/settings/McpCatalogAssetsTest.kt tools/mcp/check_catalog.py tools/mcp/tests/test_check_catalog.py
git commit -m "feat(mcp): bundle the complete guided service catalog"
```

### Task 8: Directory browsing and guided connections UI

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/mcp/ui/McpCatalogScreen.kt`
- Create: `app/src/main/java/com/wangzan101/mika/mcp/ui/McpConnectScreen.kt`
- Create: `app/src/main/java/com/wangzan101/mika/mcp/ui/McpConnectorState.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/mcp/ui/McpServersScreen.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/settings/ui/SettingsScreen.kt`
- Modify: `app/src/main/res/values*/strings_settings.xml` with necessary `strings_mcp.xml`
- Create: `app/src/test/java/com/wangzan101/mika/mcp/ui/McpConnectorStateTest.kt`
- Modify: `app/src/androidTest/java/com/wangzan101/mika/settings/ui/SettingsScreenTest.kt`

**Interfaces:**
- Consumes: Task 1 confirmed prototype; Task 4/6 connection and confirmation API;Task 7 directory.
- Produces: `McpConnectorState` State flow and actions: `openPreset(id)`, `updateField(id,value)`, `authorize(openBrowser)`, `confirmPackage()`, `connect()`, `cancel()`, `retry()`. UI Do not assemble it yourself URL/header/argv.

- [ ] **Step 1: Write failing state and UI tests**

State tests Override: Select default to only load declaration fields, multiple secret inputs, OAuth Automatically test after callback, enable only after successful connection, retain input if failed, cancel without downloading, stdio Package confirmation version does not match and needs to be reconfirmed.
UI tests Covers: Empty state to enter directory, search/categorization, default page without URL/transport, custom entrance visible, number of successful tools, failed retry, return without losing unsubmitted non-secret input.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.hmx.assistant.mcp.ui.McpConnectorStateTest' :app:compileDebugAndroidTestKotlin`
Expected: FAIL, state machine and page do not exist.

- [ ] **Step 3: Implement the approved prototype with existing Compose components**

The home page retains the added list; the directory supports search and categories; details/connection/success/failure by prototype. All asynchronous actions can be cancelled, secrets do not enter `rememberSaveable`, screenshot status or logs; complete new/replace string synchronization in all languages.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.hmx.assistant.mcp.ui.McpConnectorStateTest' :app:assembleDebugAndroidTest -PdevInstall`
Expected: PASS/ was built successfully; the new string integrity test passed.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/wangzan101/mika/ui app/src/main/java/com/wangzan101/mika/settings/ui/SettingsScreen.kt app/src/main/res app/src/test/java/com/wangzan101/mika/mcp/ui/McpConnectorStateTest.kt app/src/androidTest/java/com/wangzan101/mika/settings/ui/SettingsScreenTest.kt
git commit -m "feat(mcp): add guided service catalog connections"
```

### Task 9: Service management and complete customization page

**Files:**
- Create: `app/src/main/java/com/wangzan101/mika/mcp/ui/McpServerManageScreen.kt`
- Create: `app/src/main/java/com/wangzan101/mika/mcp/ui/McpCustomServerScreen.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/mcp/ui/McpServersScreen.kt`
- Modify: `app/src/main/java/com/wangzan101/mika/mcp/ui/McpConnectorState.kt`
- Modify: `app/src/main/res/values*/strings_settings.xml`
- Modify: `app/src/test/java/com/wangzan101/mika/mcp/ui/McpConnectorStateTest.kt`
- Modify: `app/src/androidTest/java/com/wangzan101/mika/settings/ui/SettingsScreenTest.kt`

**Interfaces:**
- Produces: Management actions `test`, `setEnabled`, `reauthorize`, `replaceSecrets`, `delete`; customization still produces the original `McpServerConfig`, and supports all existing advanced fields.

- [ ] **Step 1: Write failing management/custom tests**

Coverage: view real tools, start and stop, retest, OAuth reauthorize, replace only selected secrets, delete and clean all secrets; custom HTTP/SSE/stdio, Bearer/OAuth, secret request headers, stdio secret environment, multiple request headers, allowlist, local HTTP, trust annotations and advanced values ​​​​can be configured; advanced items are collapsed by default.

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.hmx.assistant.mcp.ui.McpConnectorStateTest' :app:compileDebugAndroidTestKotlin`
Expected: FAIL, Management/customization page is not completed.

- [ ] **Step 3: Implement management and custom flows**

Reuse components by confirmed prototype; customizations share store with presets. Deleting the copy does not lie about revoking third-party authorization; the old custom configuration can be edited without losing fields.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :app:testDebugUnitTest --tests 'com.hmx.assistant.mcp.ui.McpConnectorStateTest' :app:assembleDebugAndroidTest -PdevInstall`
Expected: PASS/Build successfully.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/java/com/wangzan101/mika/ui app/src/main/res app/src/test/java/com/wangzan101/mika/mcp/ui/McpConnectorStateTest.kt app/src/androidTest/java/com/wangzan101/mika/settings/ui/SettingsScreenTest.kt
git commit -m "feat(mcp): complete service management and custom setup"
```

### Task 10: Full link regression, real service and real machine acceptance

**Files:**
- Modify only if a reproduced defect requires it; otherwise no new files.

**Interfaces:**
- Consumes: All previous tasks.
- Produces: Test evidence, real service compatibility report and real machine acceptance results; do not describe unverified items as passed.

- [ ] **Step 1: Run JVM and catalog regression**

Run: `./gradlew :core:test :app:testDebugUnitTest`
Run: `python3 -I -m unittest discover -s tools/mcp/tests -v`
Expected: PASS; If there is an existing local load sensitivity flake, record the original output and judge according to the existing agreement of the project, without concealing it.

- [ ] **Step 2: Run protocol, backup and UI build checks**

Run: `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest -PdevInstall`
Expected: Build successful; no regressions for old customization MCP, backup restore, and inbound testing.

- [ ] **Step 3: Verify representative real services without private user data**

Override OAuth, single/multiple secrets, extra normal fields, no authentication, Node stdio, Python stdio with dedicated test accounts/keys; override wrong keys, deauthorization, refresh, offline, pagination and large results. Compare the actual results with the Task 7 report. Only general root causes of failures are repaired, and service special cases are not written.

- [ ] **Step 4: Run phone smoke tests**

Verification on real machine: directory search, OAuth round trip, API Key, multi-field, stdio confirmation/cancel/caching, real call in task, task end process cleanup, backup and restore, horizontal and vertical screen/dark and light color, RTL and at least one CJK language. Using the project-agreed core smoke subset, it takes about 6 hours to run the full suite.

- [ ] **Step 5: Final review and commit**

Check that git diff does not contain secrets, temporary reports or test accounts; confirm that all planned items and acceptance results are accurately recorded. If there are any final corrections, submit:

```bash
git add <verified-changed-files>
git commit -m "test(mcp): verify guided catalog connections"
```
