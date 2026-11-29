# HMX AI / Mika — Build System Audit

Date: 2026-11-29
Scope: Gradle configuration, wrapper, CI workflow, signing, artifacts.
No local Gradle/APK build was executed.

## 1. Toolchain

| Item | Value | Source |
| --- | --- | --- |
| Gradle | 8.11.1 | `gradle/wrapper/gradle-wrapper.properties` |
| Android Gradle Plugin | 8.7.3 | `gradle/libs.versions.toml` |
| Kotlin | 2.1.20 | `gradle/libs.versions.toml` |
| Java/JVM toolchain | 17 | `app/build.gradle.kts`, `core/build.gradle.kts` |
| compileSdk | 36 | `app/build.gradle.kts` |
| targetSdk | 35 | `app/build.gradle.kts` |
| minSdk | 29 | `app/build.gradle.kts` |
| versionCode / Name | 53 / `0.1.52` | `app/build.gradle.kts` |
| Build tools (CI) | 35.0.0 | `.github/workflows/ci.yml` |

## 2. Modules and plugins

Root `build.gradle.kts` declares plugins `apply false`:
`android.application`, `kotlin.android`, `kotlin.jvm`, `kotlin.compose`,
`kotlin.serialization`.

- `:app` — Android application. Plugins: Android application, Kotlin Android,
  Compose compiler, kotlinx.serialization.
- `:core` — Kotlin/JVM library. Plugins: protobuf, Kotlin JVM, serialization,
  `java-test-fixtures`.

`settings.gradle.kts`:

```kotlin
rootProject.name = "Mika"
include(":core", ":app")
```

Repositories: `google()`, `mavenCentral()`, and a Google-hosted Maven Central mirror
(`maven-central.storage-download.googleapis.com`) to mitigate Maven Central rate limits in
GitHub Actions. `RepositoriesMode.FAIL_ON_PROJECT_REPOS` is set.

## 3. Build types and variants

`app/build.gradle.kts` defines:

| Build type | Notes |
| --- | --- |
| `debug` | Standard; `applicationIdSuffix = ".dev"` and `app_name = "Mika Dev"` when `-PdevInstall` |
| `release` | Signed only when all four signing env vars are present |
| `perf` | Init from release, debug-signed, `isProfileable`, used for performance testing |
| `logs` | Init from perf, `.logs` suffix, debuggable, `ADB_LOGS=true` |

ABI splits:

- `splits.abi.isEnable` is true only when the invoked Gradle task names match
  `(?i)(perf|release)`.
- Includes `arm64-v8a`, `isUniversalApk = true`.
- Result: release/perf builds emit `app-universal-<type>.apk` and
  `app-arm64-v8a-<type>.apk`; a standalone debug build emits `app-debug.apk`.

Packaging:

- `jniLibs.useLegacyPackaging = true` (sandbox must execute from `nativeLibraryDir`).
- sherpa-onnx/onnxruntime `.so` files for `armeabi-v7a`, `x86`, `x86_64` are excluded.
- `androidResources { noCompress += "xz" }` because the rootfs asset is already xz.

## 4. Signing

- Release signing is configured only if all of:
  `HMX_RELEASE_KEYSTORE`, `HMX_RELEASE_KEYSTORE_PASSWORD`, `HMX_RELEASE_KEY_ALIAS`,
  `HMX_RELEASE_KEY_PASSWORD` are non-blank.
- CI maps repository secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`,
  `KEY_PASSWORD` into those env vars and decodes the keystore to `$RUNNER_TEMP`.
- `perf` uses the debug signing config; `logs` inherits from `perf`.
- Signing material is deleted in an `always()` step.

## 5. Custom build logic

`app/build.gradle.kts`:

- `GIT_HASH` build field from `git rev-parse --short=7 HEAD` (falls back to `dev`).
- `BETA = true`, `ADB_LOGS = false` build fields.
- `androidTest` assets include repository `eval/tasks`.
- JVM unit tests are enabled only for `debug` variants to avoid duplicate runs.
- `licenses/THIRD_PARTY_NOTICES.md` is declared as a test input for `LicensesTest`.

`core/build.gradle.kts`:

- Protobuf codegen for OpenTelemetry trace schemas, extracted from `otel-proto` and
  compiled as `lite`.
- `knowledgeIndex` JavaExec task scans `knowledge/` and `skills/` and generates
  `knowledge/index.json`; build fails if validation fails.
- `updateReadme` regenerates generated README sections.
- `chatgptCheck` source set and `chatgptSignInCheck` task for a live sign-in check
  (not part of normal build).
- `repoTest` isolates tests that read repository files.
- `relayGatewayBinary`, `relayTest`, `cliContractTest`, `cliTest` for cross-language
  integration.

## 6. CI workflow (`.github/workflows/ci.yml`)

Triggers: `pull_request`, `push` to `main`, `workflow_dispatch`.

Concurrency: one group per PR number or run id, `cancel-in-progress: true`.

Jobs:

| Job | Runner | Key steps |
| --- | --- | --- |
| `core` | ubuntu-latest | `:core:test` |
| `cli` | ubuntu-latest | `:core:cliTest`, Python i18n tests, translation check, log-tool tests, voice-pack tool tests |
| `app` | ubuntu-latest | `:app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestKotlin`, verify debug APK, build signed release on non-PR, verify/package release, upload artifacts |
| `relay` | ubuntu-latest | Go unit tests, `:core:relayTest` |

Artifacts:

- Debug: `HMX-AI-debug-<sha>` (14 days).
- Release: `HMX-AI-release-<sha>` (30 days), with `SHA256SUMS.txt` and
  `SIGNING_CERT_SHA256.txt`.
- Test reports on failure.

Release gating: release steps run only when `github.event_name != 'pull_request'`, so
manual `workflow_dispatch` on a feature branch can produce a signed release.

## 7. Wrapper and executable bit

- The Android filesystem cannot persist the executable bit; `gradlew` is stored in Git as
  mode `100755`. This must be preserved in all commits.
- `distributionUrl` uses HTTPS and `validateDistributionUrl=true`.

## 8. Build-time assets

| Asset | Size | Notes |
| --- | --- | --- |
| `app/src/main/assets/runtime/rootfs.tar.xz` | ~56.4 MB | proot sandbox rootfs, arm64 |
| `app/libs/sherpa-onnx-2.0.3-static.aar` | ~39 MB | vendored offline ASR |

These dominate APK size and CI time. The sandbox is arm64-only; non-arm64 devices install
but cannot run the sandbox.

## 9. Reproducibility and risk

Strengths:

- Central version catalog.
- Pinned wrapper and plugins.
- Documented checksums for the vendored AAR.
- CI verifies APK signatures and records certificate SHA-256.

Risks:

- No dependency verification/lockfiles.
- No lint/static analysis gate.
- Build behavior depends on Gradle task names for ABI splits (fragile if task names change).
- `GIT_HASH` requires a Git checkout; source archives fall back to `dev`.
- CI downloads SDK/build-tools at runtime; runner image changes can affect builds.

## 10. Identity-sensitive build references

The following must change for the `com.hmx.assistant` migration:

| Location | Current | Target |
| --- | --- | --- |
| `app/build.gradle.kts` `namespace` | `com.wangzan101.mika` | `com.hmx.assistant` |
| `app/build.gradle.kts` `applicationId` | `com.wangzan101.mika` | `com.hmx.assistant` |
| `settings.gradle.kts` `rootProject.name` | `Mika` | `HMXAI` (display-only; not user-facing) |
| `ci.yml` step summary package text | `com.wangzan101.mika` | `com.hmx.assistant` |
| Manifest custom action | `com.wangzan101.mika.SCHEDULE` | `com.hmx.assistant.SCHEDULE` |
| Manifest provider authorities | `${applicationId}.*` | unchanged (derived) |
| Debug/perf/logs `app_name` overrides | `Mika Dev` / `Mika Logs` | `MAX Dev` / `MAX Logs` |

`namespace`/`applicationId` changes require moving source directories and rewriting
package/import statements; this is tracked in the identity migration report.

## 11. Verification strategy (no local builds)

1. Static checks: grep for old package/branding, XML/YAML parsing, resource-key parity.
2. Commit and push the branch.
3. Trigger `ci.yml` via `workflow_dispatch` on the branch.
4. Confirm `core`, `cli`, `app`, `relay` jobs pass and release artifacts are produced.
5. Fix only failures caused by the migration.
