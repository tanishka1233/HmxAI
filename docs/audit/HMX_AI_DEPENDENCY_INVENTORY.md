# HMX AI / Mika — Dependency Inventory

Date: 2026-11-29
Sources: `gradle/libs.versions.toml`, `app/build.gradle.kts`, `core/build.gradle.kts`,
`companions/*/pyproject.toml`, `companions/relay/go.mod`, `app/libs/README.md`,
`licenses/THIRD_PARTY_NOTICES.md`.
Versions are as declared; no online vulnerability lookup was performed.

## 1. Build toolchain

| Component | Version |
| --- | --- |
| Gradle wrapper | 8.11.1 |
| Android Gradle Plugin | 8.7.3 |
| Kotlin | 2.1.20 |
| Kotlin Compose plugin | 2.1.20 |
| Kotlin Serialization plugin | 2.1.20 |
| Protobuf Gradle plugin | 0.9.5 |
| Protobuf compiler | 4.36.2 |
| Java toolchain | 17 |

## 2. Android / Kotlin libraries (`:app` and `:core`)

| Artifact | Version | Module | Purpose |
| --- | --- | --- | --- |
| `com.google.protobuf:protobuf-javalite` | 4.36.2 | app, core | Protobuf runtime |
| `io.opentelemetry.proto:opentelemetry-proto` | 1.11.1-alpha | core | Trace schemas (build-time extraction) |
| `androidx.compose:compose-bom` | 2024.12.01 | app | Compose BOM |
| `androidx.compose.material3:material3` | BOM | app | Material 3 |
| `androidx.compose.ui:ui` | BOM | app | Compose UI |
| `androidx.compose.ui:ui-test-junit4` | BOM | app (androidTest) | Compose tests |
| `androidx.compose.ui:ui-test-manifest` | BOM | app (debug) | Compose test manifest |
| `androidx.activity:activity-compose` | 1.9.3 | app | Activity + Compose |
| `androidx.window:window` | 1.3.0 | app | Window/insets |
| `androidx.webkit:webkit` | 1.12.1 | app | WebView compat |
| `androidx.test:runner` | 1.7.0 | app (androidTest) | Instrumentation runner |
| `androidx.test.ext:junit` | 1.3.0 | app (androidTest) | AndroidX JUnit |
| `androidx.test.espresso:espresso-core` | 3.7.0 | app (androidTest) | Espresso |
| `com.squareup.okhttp3:okhttp` | 4.12.0 | app, core | HTTP client |
| `com.squareup.okhttp3:mockwebserver` | 4.12.0 | app, core (test) | HTTP test server |
| `org.jetbrains.kotlinx:kotlinx-serialization-json` | 1.7.3 | app, core | JSON |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core` | 1.10.2 | core | Coroutines |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | 1.10.2 | app | Android dispatchers |
| `org.jetbrains.kotlinx:kotlinx-coroutines-test` | 1.10.2 | app, core (test) | Test dispatchers |
| `org.apache.commons:commons-compress` | 1.28.0 | core | Archive handling |
| `org.tukaani:xz` | 1.10 | app | XZ decompression |
| `org.commonmark:commonmark` | 0.30.1 | app | Markdown |
| `org.commonmark:commonmark-ext-gfm-tables` | 0.30.1 | app | GFM tables |
| `org.commonmark:commonmark-ext-gfm-strikethrough` | 0.30.1 | app | GFM strikethrough |
| `com.google.mlkit:text-recognition` | 16.0.1 | app | On-device OCR |
| `com.google.mlkit:text-recognition-chinese` | 16.0.1 | app | Chinese OCR |
| `com.google.zxing:core` | 3.5.3 | app | Local QR encoding |
| `dev.rikka.shizuku:api` | 13.1.5 | app | Shizuku API |
| `dev.rikka.shizuku:provider` | 13.1.5 | app | Shizuku provider |
| `junit:junit` | 4.13.2 | app, core (test) | JUnit 4 |
| `org.conscrypt:conscrypt-openjdk-uber` | 2.7.0 | core (test) | TLS test implementation |

### Vendored binary

| File | Version | SHA-256 | Size |
| --- | --- | --- | --- |
| `app/libs/sherpa-onnx-2.0.3-static.aar` | 2.0.3 (static onnxruntime) | `7744a3a8f08f017d59c2d8ed8d9b700345561f5abe9f4e06dc6eaef3a0b977b4` | 39,999,115 B |

Source: `https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.3/sherpa-onnx-static-link-onnxruntime-2.0.3.aar`.
Only `arm64-v8a` native libs are packaged; others are excluded in `app/build.gradle.kts`.

## 3. Build-time assets

| Asset | Approx. size | Purpose |
| --- | --- | --- |
| `app/src/main/assets/runtime/rootfs.tar.xz` | 56.4 MB | proot sandbox rootfs (arm64) |
| `eval/tasks/*.json` | 128 files | Device evaluation tasks packaged into androidTest assets |
| `core/src/main/resources/knowledge/**` | generated index | App/site knowledge |
| `core/src/main/resources/prompts/**` | text | System/role/tool prompts |
| `core/src/main/resources/skills/**` | text | Built-in skills |

## 4. Python companions

### `companions/mika`

| Item | Value |
| --- | --- |
| Package | `mika-phone-cli` 0.1.0 |
| Python | >=3.10 |
| Runtime deps | none |
| Build deps | `setuptools>=61` |

### `companions/mika-feishu`

| Item | Value |
| --- | --- |
| Package | `mika-feishu` 0.1.0 |
| Python | >=3.10 |
| Runtime deps | `lark-oapi>=1.7.5,<2`, `qrcode>=8.2,<9` |
| Build deps | `setuptools>=61` |

## 5. Go companion

`companions/relay/go.mod`:

| Item | Value |
| --- | --- |
| Module | `github.com/wangzan101/Mika/companions/relay` |
| Go | 1.23 |
| Dependency | `github.com/coder/websocket v1.8.15` |

The module path contains the upstream GitHub identity. Per migration rules, upstream URLs
and third-party coordinates are preserved; only app identity strings change.

## 6. Third-party code and licenses

`licenses/THIRD_PARTY_NOTICES.md` records at least:

- FlashPhone (Apache-2.0 fork) for call functionality, with specific upstream commits.
- Volcengine real-time voice WebSocket service (user-supplied credentials).
- Additional notices for bundled libraries and assets.

`NOTICE` states: `Mika`, `Copyright 2026 wangzan101`, Apache-2.0. The project is licensed
under Apache-2.0 (`LICENSE`).

## 7. Dependency risks

| ID | Risk |
| --- | --- |
| D1 | No Gradle dependency verification or lockfiles |
| D2 | One large vendored AAR (39 MB) with manual checksum only |
| D3 | No automated CVE/advisory scanning |
| D4 | Compose BOM 2024.12.01 and AGP 8.7.3 are pinned; upgrades intentionally out of migration scope |
| D5 | `otel-proto` uses an alpha version (`1.11.1-alpha`), used only for build-time schema extraction |
| D6 | Go module path embeds upstream identity; preserved intentionally |

## 8. Migration impact

Identity migration does **not** change dependency coordinates. The following remain
unchanged by design:

- Maven coordinates and versions.
- Go module path and dependency versions.
- Python package names (they are companion tooling, not the Android app identity).
- Vendored AAR and checksum.
- Third-party license notices and upstream URLs.

Only first-party Android identity (package, namespace, app label, product branding,
CI summary text) changes.
