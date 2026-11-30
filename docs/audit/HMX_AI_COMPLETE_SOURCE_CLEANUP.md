# HMX AI Complete Source Cleanup — Audit

## Scope and method

This audit covers the first-party source of `MAX` / `HMXPANEL` on branch `feature/max-source-cleanup`. A repository-wide, Git-aware scan was performed over every text file extension present in the project (Kotlin, Java, XML, Gradle, Markdown, JSON, YAML, TOML, properties, HTML, CSS, JavaScript, TypeScript, Python, shell, SQL, configuration files, prompts, tests and documentation). Generated build outputs, external caches, the upstream `reference/` tree, binary assets and the legal notices were excluded from translation.

The scan classified each hit by Unicode script and by context (comment, KDoc, string literal, test fixture, UI resource, documentation, prompt, configuration). Translation was applied only to natural-language comments, KDoc, and Markdown prose; identifiers, code, URLs, resource keys, backticked code spans and persisted protocol strings were protected by placeholders and restored verbatim. Every translated line preserved its original line position and Markdown/Code structure.

## Statistics

| Measure | Result |
| --- | --- |
| First-party files inspected | 4,783 (4,700 text files) |
| Files containing non-English text at baseline | 3,034 |
| Files changed in this cleanup | 3,497 (46,304 insertions / 47,876 deletions, including renames) |
| Scripts discovered | CJK Unified Ideographs (Chinese), Hiragana/Katakana (Japanese), Hangul (Korean), Arabic, Cyrillic (Russian), Devanagari (Hindi) |
| Comment/KDoc/Markdown lines translated (bulk passes) | 36,289 |
| Comment/KDoc/Markdown lines translated (second/fast passes) | 381 |
| Lines translated by manual review (architecture doc) | 413 |
| `Mika` product references discovered (lines) | 8,563 |
| First-party identifiers migrated (`Mika*` → `Max*`) | 4,904 occurrences, 11 files renamed |
| First-party product-name text occurrences migrated | 5,898 |
| Dot-qualified enum/style references migrated | 274 |
| Original repository links updated | 177 lines |
| Storage path names branded | 117 lines |
| Localized resource strings | 4,437 resource keys across 13 UI languages — key parity unchanged |

## Occurrence examples

| File | Category | Original | Corrected |
| --- | --- | --- | --- |
| `app/src/main/AndroidManifest.xml` | XML comment | `按住说话时录音，转成文字…` | `Press and hold to record when speaking and convert it into text…` |
| `app/src/main/java/com/hmx/assistant/capsule/CapsuleModel.kt` | KDoc | `/** 设置里「悬浮胶囊」的三选一… */` | `/** Choose one of the three options for "Suspended Capsule"… */` |
| `core/src/main/kotlin/.../sandbox/SandboxGroup.kt` | KDoc | `沙箱一组:设备支持时提供…` | `A set of sandboxes: provided when the device supports it…` |
| `app/src/main/java/com/hmx/assistant/ui/theme/*` | Identifier | `MikaTheme`, `MikaType`, `MikaIcons`, `LocalMikaColors` | `MaxTheme`, `MaxType`, `MaxIcons`, `LocalMaxColors` |
| `app/src/main/java/com/hmx/assistant/MikaApp.kt` | File/class | `MikaApp` | `MaxApp.kt` / `MaxApp` |
| `app/src/main/java/com/hmx/assistant/about/MikaLinks.kt` | File/object/URL | `MikaLinks`, upstream repo constant | `MaxLinks.kt`, `REPO = https://github.com/tanishka1233/HmxAI` |
| `core/src/main/kotlin/.../model/Messages.kt` | Enum | `Author.Mika` | `Author.MAX` with `@JsonNames("Mika")` compatibility alias |
| `app/src/test/java/com/hmx/assistant/about/MaxLinksTest.kt` | Test fixture | `- Mika 版本：0.1.0…` | `- MAX 版本：0.1.0…` |
| `README.md` | Repository badge | `github.com/wangzan101/Mika` | `github.com/tanishka1233/HmxAI` |
| `app/src/main/res/values-*/strings_*.xml` | Localized product name | `Mika` | `MAX` (values unchanged where they are upstream URLs) |
| `docs/dev/architecture.md` | Documentation | Chinese architecture description | English architecture description |

## Files intentionally excluded

- `app/src/main/res/values-*` / `values-b+*`: these are the localized translations of the English default resources. Their **values** are intentional translations (13 UI languages) and are checked by `tools/i18n/translations.py check`. Only the Latin product name `Mika` was replaced with `MAX`; no translated sentence was rewritten.
- `docs/readme/README.<locale>.md`: localized README translations. They remain as localized documentation; the canonical English README is `README.md`.
- `LICENSE`, `NOTICE`, `licenses/`: upstream legal attribution, Apache-2.0 notice and third-party license text. Preserved verbatim.
- `reference/`: upstream reference tree, not first-party code.
- Binary assets, compiled native runtime (`libmikarun.so`, `cpp/mikarun`, `assets/sandbox/mika`) and AIDL interface `IMikaShell`: external/compiled protocol surfaces. Renaming them would require native recompilation and would break companion/binder compatibility.
- Persisted compatibility strings: `mika_*` SharedPreferences keys, notification channel IDs, `CallPolicy.LEGACY_*` greetings, `Author` decoding alias, tool declaration labels and model-facing prompt tool names (`mika_*`). These are data contracts; changing them would break existing installations and model/tool parsing.
- Test string fixtures that exercise CJK/multilingual input (e.g. `ChineseUi.kt`, `SelfCheckTextTest`, `CallFarewellPolicy` regexes, `VolcVoices` vendor catalog). They are inputs to behavior under test, not untranslated UI text.
- `docs/design/prototypes/*.html`: static design prototypes with embedded mock UI text, not shipped application code.
- Upstream release/update URLs (`/releases/download/…`, `api.github.com/repos/wangzan101/Mika/...`) retained because the HMX AI repository does not yet publish releases; changing them would break update and voice-pack downloads. Upstream authorship is also retained in `NOTICE` and `LICENSE`.

## Remaining exceptions with explanations

The remaining non-English matches are deliberate and classified above: localized translations, multilingual test inputs, vendor/matching data, legal text, upstream URLs, and design prototypes. No first-party Chinese **comment**, KDoc, or canonical English UI string remains unaddressed except where explicitly listed above.

## Verification

- `python3 tools/i18n/translations.py check` → `Translation checks passed: 4437 resources across 13 UI languages.`
- All Android XML files parse successfully (1,040 files checked).
- All JSON files parse successfully (147 files checked).
- No leaked translation placeholders remain.
- Git diff reviewed before commit; no secrets or signing material changed.
- GitHub Actions result: see `docs/HMX_AI_COMPLETE_SOURCE_CLEANUP_REPORT.md`.
