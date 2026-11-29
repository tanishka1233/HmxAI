# HMX AI — Release Build Report

Date: 2026-11-29
Repository: <https://github.com/tanishka1233/HmxAI>
Branch: `main`
Build commit: `b1a9dc8184fc5d8a26f91c0d074e04a837704b25`
Workflow run: [CI #46238876910](https://github.com/tanishka1233/HmxAI/actions/runs/46238876910)
Android app job: [app (Android) #141270935388](https://github.com/tanishka1233/HmxAI/actions/runs/46238876910/job/141270935388)

## 1. Initial CI/CD audit findings

- The local project directory had **no `.git`**, and the remote repository was
  **completely empty** (0 commits, no branches).
- GitHub CLI was authenticated as `tanishka1233` with `repo` + `workflow` scopes.
- All four signing secrets existed: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`,
  `KEY_ALIAS`, `KEY_PASSWORD`.
- The existing `ci.yml` built a debug APK but never uploaded it.
- No workflow built a release APK, used the signing secrets, or verified a signature.
- `app/build.gradle.kts` had no release signing config; `assembleRelease` would have
  produced an unsigned APK.
- `gradlew` could not store the executable bit on the Android filesystem; the mode was
  fixed in the Git index (`100755`).
- `perf` is an optimized **debug-signed** profile build, not a production release type.
  It was left untouched and was **not** used for distribution.

Full audit: [`docs/HMX_AI_CI_CD_AUDIT.md`](HMX_AI_CI_CD_AUDIT.md).

## 2. Existing workflows inspected

| Workflow | Disposition |
| --- | --- |
| `.github/workflows/ci.yml` | **Repaired** — extended the Android job with APK packaging, signing, verification and uploads |
| `.github/workflows/mika-test-apk.yml` | Left unchanged (feature-branch debug APK) |
| `.github/workflows/test-apk.yml` | Left unchanged (feature-branch debug APK) |
| `.github/workflows/feishu-connector.yml` | Left unchanged |
| `.github/workflows/pr-maintainer-edits.yml` | Left unchanged |

No duplicate release workflow was created.

## 3. Files changed

| File | Change |
| --- | --- |
| `app/build.gradle.kts` | Added env-driven `release` signing config; only created when all four `HMX_RELEASE_*` variables are present |
| `.github/workflows/ci.yml` | Debug APK packaging/verification/upload; signed release build; certificate fingerprint comparison; artifact upload; keystore cleanup; timeout 40 → 70 min |
| `.gitignore` | Added `*.jks`, `*.keystore`, `*.p12`, `*.pfx`, `hmx-release.*` |
| `docs/HMX_AI_CI_CD_AUDIT.md` | Audit report |
| `docs/HMX_AI_RELEASE_BUILD_REPORT.md` | This report |

No application source, UI, resource, test, or Gradle version was changed.

## 4. Gradle and JDK configuration

| Item | Value |
| --- | --- |
| Gradle wrapper | 8.11.1 |
| Android Gradle Plugin | 8.7.3 |
| Kotlin | 2.1.20 |
| JDK | Temurin 17 |
| compileSdk / targetSdk / minSdk | 36 / 35 / 29 |
| Build tools | 35.0.0 |
| Modules | `:core`, `:app` |
| Release variants | `app-universal-release.apk`, `app-arm64-v8a-release.apk` (ABI split) |

## 5. Signing implementation

Workflow steps:

1. Read the four repository secrets.
2. Decode `KEYSTORE_BASE64` into `$RUNNER_TEMP/hmx-release.p12` with `umask 077`.
3. Export the path/password/alias/password as `HMX_RELEASE_*` environment variables for
   Gradle only.
4. Run `./gradlew :app:assembleRelease`.
5. Read the keystore certificate SHA-256 with `keytool -storepass:env` (password never
   appears on the command line or in logs).
6. Run `apksigner verify --print-certs` on every release APK and compare the signer
   certificate SHA-256 with the keystore certificate.
7. Upload only APKs, checksums, and the public certificate fingerprint.
8. Delete the temporary keystore in a `trap` and in an `if: always()` cleanup step.

No secret value, keystore, or private key is printed, committed, or uploaded.

## 6. Git commits and branches

| Commit | Description |
| --- | --- |
| `b1a9dc8` | Initial import of Mika source with HMX AI CI/CD |
| (this report) | `docs: add HMX AI release build report [skip ci]` |

Branch: `main`, tracking `origin/main`. No force-push was used.

## 7. GitHub Actions results

| Run | Workflow | Result |
| --- | --- | --- |
| [46238876910](https://github.com/tanishka1233/HmxAI/actions/runs/46238876910) | CI | **success** (core, cli, relay, app all green) |
| [46238876876](https://github.com/tanishka1233/HmxAI/actions/runs/46238876876) | Feishu connector | **success** |

Android job duration: 11m51s (07:37:52Z → 07:49:43Z).

## 8. Debug APK result

**PASS**

- Built by `:app:assembleDebug` together with `:app:testDebugUnitTest` and
  `:app:compileDebugAndroidTestKotlin`.
- `apksigner verify`: `Verifies`, 1 signer, `CN=Android Debug` (expected for debug).
- `aapt2 dump badging`: `package: name='com.wangzan101.mika' versionCode='53'
  versionName='0.1.52' compileSdkVersion='36'`.
- Artifact: `HMX-AI-debug-b1a9dc8184fc5d8a26f91c0d074e04a837704b25`
  (artifact ID `15301071716`, 167,709,163 bytes).
- File: `app-debug.apk` (167,708,823 bytes ≈ 159.9 MiB), SHA-256 verified against
  `SHA256SUMS.txt` after download; zip integrity OK; APK Signing Block present.

## 9. Release APK result

**PASS**

- Built by `:app:assembleRelease` with ABI splits.
- `apksigner verify`: `Verifies`, 1 signer for **both** APKs.
- Signer DN: `CN=maurya, OU=HMX Assistant Development, O=HMXPANEL,
  L=mumbai, ST=Maharashtra, C=IN`.
- `aapt2 dump badging`: `package: name='com.wangzan101.mika' versionCode='53'
  versionName='0.1.52' compileSdkVersion='36'`.
- Artifact: `HMX-AI-release-b1a9dc8184fc5d8a26f91c0d074e04a837704b25`
  (artifact ID `15301038482`, 287,104,341 bytes).
- Files:
  - `app-universal-release.apk` — 149,849,821 bytes ≈ 142.9 MiB
  - `app-arm64-v8a-release.apk` — 137,253,678 bytes ≈ 130.9 MiB
  - `SHA256SUMS.txt`, `SIGNING_CERT_SHA256.txt`
- SHA-256 checksums verified after download; zip integrity OK; APK Signing Block present
  in both APKs.

## 10. Signature verification result

**PASS**

- Keystore certificate SHA-256:
  `d16d2a6ee3e5814547e983b3f91c0d41628b6960364cd32f73320d7af6f0fac9`
- `app-universal-release.apk` signer SHA-256: **matches**
- `app-arm64-v8a-release.apk` signer SHA-256: **matches**
- SHA-1: `24577061cb353d97e449aa9df33b5ab2e20a7143`
- Key: RSA 2048-bit
- The workflow fails the job on any mismatch; this run passed the comparison step.

## 11. APK artifact names and locations

Artifacts are attached to run
[46238876910](https://github.com/tanishka1233/HmxAI/actions/runs/46238876910):

| Artifact | Download URL | Retention |
| --- | --- | --- |
| `HMX-AI-debug-b1a9dc8184fc5d8a26f91c0d074e04a837704b25` | <https://github.com/tanishka1233/HmxAI/actions/runs/46238876910/artifacts/15301071716> | 14 days |
| `HMX-AI-release-b1a9dc8184fc5d8a26f91c0d074e04a837704b25` | <https://github.com/tanishka1233/HmxAI/actions/runs/46238876910/artifacts/15301038482> | 30 days |

## 12. Remaining issues / notes

- **No blocking issues.** Both builds, both uploads, and signature verification passed.
- A physical-device install was not performed (CI has no attached device). Installability
  is supported by `apksigner verify`, valid `aapt2` manifest output, checksum validation,
  and zip integrity checks.
- Gradle 8.11.1 emits an upstream "out of date" annotation. It was **not** upgraded, to
  preserve AGP 8.7.3 compatibility.
- `setup-java` reported a non-fatal cache-save race (`another job may be creating this
  cache`); builds were unaffected.
- `app/src/main/assets/runtime/rootfs.tar.xz` is 56.4 MB, above GitHub's 50 MB
  recommendation but below the 100 MB hard limit. No action taken.
- Release builds intentionally run only on push to `main` and manual dispatch, not on
  pull requests (fork PRs cannot access secrets).
- No local APK compilation was performed at any point.

## User action required

None. Download the artifacts above and install either release APK:

- `app-universal-release.apk` — all ABIs in one package.
- `app-arm64-v8a-release.apk` — smaller arm64-only package.
