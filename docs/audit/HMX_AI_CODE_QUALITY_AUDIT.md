# HMX AI / Mika — Code Quality Audit

Date: 2026-11-29
Scope: `:app` main/test, `:core` main/test, build configuration, tooling.
Method: static inspection and counts. No local compilation was performed.

## 1. Test coverage footprint

| Suite | Test files | `@Test` methods |
| --- | --- | --- |
| `:core` unit tests | part of 1,030 test files total | part of 8,812 total |
| `:app` unit tests | (above) | (above) |
| `:app` instrumentation | 183 files | 903 |

Combined JVM test files: 1,030; JVM `@Test` methods: 8,812. Instrumentation:
183 files, 903 methods. This is a very large, test-heavy codebase.

Strengths:

- `:core` is pure JVM and heavily unit-tested, including prompt-surface snapshots,
  loop snapshots, eval-task validation and docs consistency.
- `core/build.gradle.kts` defines a dedicated `repoTest` task so documentation/README
  consistency checks do not invalidate the entire test suite on every app change.
- Snapshot tests (`loop-snapshots`, `prompt-surface`) protect model-facing behavior.
- Android instrumentation covers Compose screens and device flows.

Weaknesses:

- Test volume is uneven: business logic in `:core` is well covered; large Android UI
  files and service wiring have thinner direct coverage.
- Many tests embed Chinese fixtures and comments, increasing maintenance cost and
  localization risk (see localization audit).

## 2. Static analysis and formatting

- No Detekt, ktlint, or Spotless configuration in the repository.
- Android Lint is available but `app/lint.xml` only suppresses
  ProduceStateDoesNotAssignValue; CI does not run `lint`.
- Kotlin style is declared (`kotlin.code.style=official`) but not enforced.
- No CI gate for formatting or static analysis.

Recommendation: add a non-blocking lint job first, then enforce on changed files.

## 3. Code size and complexity hotspots

Largest main-source files:

| Lines | File |
| --- | --- |
| 1,087 | `app/.../ui/MainActivity.kt` |
| 1,016 | `app/.../chat/ConversationStore.kt` |
| 971 | `app/.../proactive/ProactiveLearnScreen.kt` |
| 937 | `app/.../chat/ui/ChatScreen.kt` |
| 937 | `app/.../cap/web/WebScreen.kt` |
| 925 | `app/.../cap/phone/shell/ShellCallAudio.kt` |
| 920 | `app/.../calls/ui/CallSettingsScreen.kt` |
| 907 | `app/.../selfcheck/AndroidSelfCheck.kt` |
| 889 | `core/.../agent/AgentLoop.kt` |
| 874 | `app/.../settings/ui/SettingsScreen.kt` |
| 862 | `app/.../browser/UserBrowser.kt` |
| 851 | `app/.../voicecall/ui/VoiceCallPage.kt` |
| 843 | `app/.../MikaApp.kt` |
| 840 | `app/.../voice/ui/VoiceHold.kt` |

Total main Kotlin: ~239,669 lines across `:app` + `:core`.

These are not automatically defects, but they concentrate risk, slow review, and make
the manual composition root (`MikaApp`) hard to reason about.

## 4. Error handling

Counts in main source:

| Pattern | Count |
| --- | --- |
| `catch (e: Exception)` | 356 |
| `catch (t: Throwable)` | 52 |
| `runBlocking` | 13 |
| `Thread.sleep` | 7 |
| `@Deprecated` | 4 |
| `kotlinx.coroutines.GlobalScope` | 0 |
| `TODO(` | 0 |
| `FIXME` | 0 |

Broad `catch (Exception)` is common. This is often justified at tool/network boundaries
(turn failures into tool results), but it can hide programming errors. `runBlocking` and
`Thread.sleep` appear in low-level bridges/tests; each should be justified.

## 5. Architecture quality

- Clear `:core` (pure JVM) vs `:app` (Android) split is a genuine strength.
- Manual dependency injection via `MikaApp` avoids framework overhead but creates a
  large, implicit object graph. There is no single place that documents ownership and
  teardown for every service.
- Navigation is a hand-rolled `Route` enum and stack. Simple and predictable, but lacks
  deep-link/state-restoration features of Navigation-Compose.
- Persistence is mostly JSON files + `SharedPreferences` (68 call sites). This is simple
  but offers no schema migration framework; one SQLite helper exists
  (`RemoteTaskReceipts`, version 2).

## 6. Naming and identity coupling

The codebase uses "Mika" as an internal brand across:

- Package `com.wangzan101.mika` (19,618 references).
- Class names: `MikaApp`, `MikaAccessibilityService`, `MikaInCallService`, `MikaTheme`,
  `MikaLinks`, `MikaQuit`.
- Resource names/strings and docs.

For the identity migration, user-facing strings must become `MAX`/`HMXPANEL`, while
internal identifiers may remain only where renaming would be high-risk and non-user-facing.
This audit treats identity coupling as a maintainability concern, not a defect.

## 7. Documentation and consistency tests

- `docs/` contains architecture, build, CI and release notes.
- `:core` includes docs-consistency tests (`DocsConsistencyTest`, `ReadmeSectionsTest`,
  `ReadmeTranslationsTest`) that keep README and generated sections aligned with source.
- `tools/i18n/translations.py check` enforces resource key/placeholder parity across
  locales; it runs in CI.

These are above-average safeguards for an open-source Android project.

## 8. Dependency and build hygiene

- Versions are centralized in `gradle/libs.versions.toml`.
- Gradle wrapper is pinned (`8.11.1`).
- `org.gradle.caching` and `parallel` are enabled.
- One vendored binary AAR (`sherpa-onnx`) with documented checksums.
- No dependency lockfiles or verification metadata; supply-chain reproducibility is
  moderate.

## 9. Findings summary

| ID | Severity | Finding |
| --- | --- | --- |
| Q1 | Medium | No static analysis/formatting gate in CI |
| Q2 | Medium | Several >900-line files concentrate risk |
| Q3 | Medium | Manual DI graph is large and implicit |
| Q4 | Low | Broad exception handling is common |
| Q5 | Low | File/SharedPreferences persistence lacks schema migrations |
| Q6 | Low | Identity ("Mika") is deeply coupled to packages/classes |
| Q7 | Info | Very strong test volume and docs-consistency checks |

## 10. Recommended (non-blocking) follow-ups

1. Add a lint job that reports but does not fail, then ratchet.
2. Split `MikaApp` ownership into documented feature graphs.
3. Introduce a small migration helper for JSON settings files.
4. Track `runBlocking`/`Thread.sleep` call sites with justification comments.
5. Keep the localization checker in CI after the English-only migration.
