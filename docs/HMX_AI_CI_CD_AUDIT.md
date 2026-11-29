# HMX AI — CI/CD Build Configuration Audit

Date: 2026-11-29
Repository: <https://github.com/tanishka1233/HmxAI>
Project: Mika source tree (`com.wangzan101.mika`, version 0.1.52 / versionCode 53)

## 1. Repository state

| Check | Result |
| --- | --- |
| Local project directory | `/storage/emulated/0/AIProjects/HMXAI` (= `/mnt/sdcard/AIProjects/HMXAI`) |
| Local Git repository | **Missing** — no `.git` directory was present |
| Remote repository | `https://github.com/tanishka1233/HmxAI.git` |
| Remote state | **Empty** — 0 commits, no branches, default branch `main` |
| GitHub CLI auth | `tanishka1233`, scopes `repo`, `workflow` |
| Repository secrets | `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` all present |

Because the local tree had no Git metadata and the remote was empty, the source was
initialized as a fresh repository, the remote was added, and the baseline was pushed to
`main`. No existing history or user changes were overwritten.

## 2. Existing workflow inventory

| Workflow | Triggers | What it does | APK artifact |
| --- | --- | --- | --- |
| `.github/workflows/ci.yml` | PR, push `main`, manual | core JVM tests, Python CLI tests, Android unit tests + debug build + androidTest compilation, Go relay tests | **None** (debug APK built but discarded) |
| `.github/workflows/mika-test-apk.yml` | push `feature/ai-call-summary`, manual | debug APK for one feature branch | debug only |
| `.github/workflows/test-apk.yml` | push `feat/capsule-controls`, manual | `-PdevInstall` debug APK for one feature branch | debug only |
| `.github/workflows/feishu-connector.yml` | PR/push touching `companions/mika-feishu` | Python connector tests | none |
| `.github/workflows/pr-maintainer-edits.yml` | PR events | PR policy check | none |

**No release APK workflow exists. No workflow uses the four signing secrets.**

## 3. Gradle and toolchain configuration

| Item | Value |
| --- | --- |
| Gradle wrapper | 8.11.1 (`gradle/wrapper/gradle-wrapper.properties`) |
| Android Gradle Plugin | 8.7.3 (`gradle/libs.versions.toml`) |
| Kotlin | 2.1.20 |
| JDK toolchain | 17 (`jvmToolchain(17)`, `sourceCompatibility`/`targetCompatibility` 17) |
| compileSdk | 36 |
| minSdk / targetSdk | 29 / 35 |
| Default build-tools | 35.0.0 (AGP 8.7.3 default) |
| Modules | `:core` (JVM/Kotlin), `:app` (Android application) |
| applicationId | `com.wangzan101.mika` |
| Build types | `debug`, `release` (implicit), `perf`, `logs` |
| Product flavors | none |
| ABI splits | Enabled only when the task name matches `perf`/`release`; produces `app-universal-<type>.apk` and `app-arm64-v8a-<type>.apk` |
| Unit tests | `:app:testDebugUnitTest`, `:core:test`, `:core:cliTest`, `:core:relayTest` |
| Lint | No dedicated lint task wired into CI |

### The `perf` build type

`perf` is **not** a production release type. It inherits `release` (non-debuggable,
optimized) but is explicitly signed with the **local debug keystore** and marked
`isProfileable`. It exists so UI/performance testing runs on optimized code while still
being able to overwrite the debug install and keep app data. It must **not** be used for
distribution, and it was not substituted for `release`.

`logs` inherits `perf` and is a debuggable side-by-side diagnostic build.

## 4. Signing configuration

- `release` had **no signing config**; `assembleRelease` would emit
  `app-release-unsigned.apk`.
- `perf` uses `signingConfigs.getByName("debug")`.
- The four GitHub secrets existed but were referenced by no workflow.
- No keystore, `.p12`, `.jks`, or private key is present in the source tree.
- `.gitignore` did not explicitly exclude keystore files.

## 5. Identified issues

1. Local tree was not a Git repository; remote was empty.
2. `gradlew` lacked the executable bit on the Android filesystem (`660`), so a naive
   commit would break `./gradlew` on CI.
3. No release signing configuration in `app/build.gradle.kts`.
4. No workflow built or uploaded a signed release APK.
5. `ci.yml` built a debug APK but never uploaded it as an artifact.
6. No APK signature verification anywhere.
7. No keystore cleanup step (nothing decoded one yet).
8. `.gitignore` did not exclude signing material.
9. Release builds produce **two** ABI-split APKs; artifact globs must not assume
   `app-release.apk`.
10. The `app` job timeout (40 min) is tight once a release build is added.

## 6. Required changes

1. Add an env-driven `release` signing config to `app/build.gradle.kts`. It is only
   created when all four `HMX_RELEASE_*` environment variables are present, so local
   builds keep their previous unsigned behavior.
2. Repair `.github/workflows/ci.yml` (do not add a duplicate workflow):
   - keep existing tests and debug build;
   - package and upload the debug APK;
   - on non-PR events, decode `KEYSTORE_BASE64` into `$RUNNER_TEMP`, build
     `:app:assembleRelease`, verify signatures with `apksigner`, compare the signer
     certificate SHA-256 with the keystore certificate, and upload both release APKs;
   - always delete temporary signing material;
   - raise the job timeout.
3. Add keystore patterns to `.gitignore`.
4. Never print, commit, or upload private signing material.

## 7. Local build policy

No Android compilation is performed locally. All APK builds run on GitHub Actions
`ubuntu-latest` runners. Local work is limited to Git, file editing, YAML/shell
validation, and GitHub API/CLI operations.
