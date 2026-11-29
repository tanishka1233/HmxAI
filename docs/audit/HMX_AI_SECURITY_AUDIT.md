# HMX AI / Mika — Security Audit

Date: 2026-11-29
Scope: source-level review of `:app`, `:core`, manifest, resources, CI configuration.
No device exploitation was performed; findings are source-derived.

## 1. Threat model summary

The app is an on-device AI assistant with unusually broad device powers:

- Accessibility automation of arbitrary apps.
- An in-app WebView browser with CDP control.
- An embedded Linux sandbox (proot) and terminal.
- Shell/ADB/Shizuku device access.
- Telecom/InCall integration and lock-screen standby.
- MCP/remote HTTP endpoints.
- On-device storage of provider API keys.

The principal risks are: privilege abuse by the agent, credential disclosure, exposed
Android components, unsafe network defaults, and supply-chain/build integrity.

## 2. Manifest and component exposure

`app/src/main/AndroidManifest.xml` declares 30 permissions, including:

`INTERNET`, `RECEIVE_SMS`, `RECORD_AUDIO`, `CAMERA`, `ACCESS_FINE_LOCATION`,
`REQUEST_INSTALL_PACKAGES`, `FOREGROUND_SERVICE*`, `MODIFY_AUDIO_SETTINGS`,
`POST_NOTIFICATIONS`, `CALL_PHONE`, `READ_PHONE_STATE`, `READ_CONTACTS`,
`CALL_COMPANION_APP`, `MANAGE_ONGOING_CALLS`, `WAKE_LOCK`, `SCHEDULE_EXACT_ALARM`,
`READ_CALENDAR`, `WRITE_CALENDAR`, `SET_ALARM`, `RECEIVE_BOOT_COMPLETED`,
`READ_MEDIA_IMAGES`, `READ_MEDIA_VISUAL_USER_SELECTED`, `READ_EXTERNAL_STORAGE`
(maxSdk 32), `WRITE_SECURE_SETTINGS`.

Notable protected permissions (`tools:ignore="ProtectedPermissions"`):
`MANAGE_ONGOING_CALLS`, `WRITE_SECURE_SETTINGS`. These normally require signature/privileged
grant; the app relies on shell/ADB provisioning.

Exported components:

| Component | Exported | Guard |
| --- | --- | --- |
| `.ui.MainActivity` | true | Launcher + `SEND`/`SEND_MULTIPLE` + QS tile prefs |
| `.selfcheck.SelfCheckTargetActivity` | true | `INTERACT_ACROSS_USERS_FULL` |
| `.capsule.CapsuleTileService` | true | `BIND_QUICK_SETTINGS_TILE` |
| `.a11y.MikaAccessibilityService` | true | `BIND_ACCESSIBILITY_SERVICE` |
| `.calls.MikaInCallService` | true | `BIND_INCALL_SERVICE` |
| `.mcp.McpService` | true | `INTERACT_ACROSS_USERS_FULL` |
| `.shell.HelperHandoffProvider` | true | `INTERACT_ACROSS_USERS_FULL` |
| `rikka.shizuku.ShizukuProvider` | true | `INTERACT_ACROSS_USERS_FULL` |
| `.setup.BootRestoreReceiver` | true | Boot/time broadcasts only |
| `.task.ExternalScheduleReceiver` | true | Custom action `com.wangzan101.mika.SCHEDULE` |

Assessment:

- Exported components other than `MainActivity` and `BootRestoreReceiver` are protected by
  signature-level or privileged permissions, which is appropriate.
- `ExternalScheduleReceiver` is exported without a permission. It is gated by the
  `ExternalSchedule` feature flag and validates its payload; still, any app can send the
  broadcast. This is an intentional integration point but should be documented to users.
- `MainActivity` accepts arbitrary `SEND`/`SEND_MULTIPLE` content. Treat incoming shares as
  untrusted input (already handled as chat drafts, but content must not be auto-executed).

## 3. Network security

`res/xml/network_security_config.xml`:

```xml
<base-config cleartextTrafficPermitted="true">
    <trust-anchors>
        <certificates src="system" />
        <certificates src="user" />
    </trust-anchors>
</base-config>
```

- Cleartext HTTP is globally permitted, not scoped to localhost/private ranges.
- User-installed CAs are trusted globally.

This is a deliberate trade-off for local model servers and enterprise CAs, but it weakens
transport security for all connections. Recommendation (not implemented, out of migration
scope): scope cleartext to `localhost`/RFC1918 via `domain-config`, and require explicit
opt-in for user CAs.

## 4. Credential storage

- Provider API keys are encrypted with AES-GCM (`settings/KeyCipher.kt`:
  `AesGcmKeyCipher`, 12-byte IV + ciphertext with auth tag).
- The AES key is held in AndroidKeyStore (`KeystoreKeyCipher`, alias `mika-provider-keys`).
- MCP server tokens are generated with `SecureRandom` and stored encrypted
  (`settings/McpSettings.kt`, `McpServerStore.kt`).
- No hardcoded API keys or long secrets were found in source.
- Backup (`backup/BackupEngine.kt`) copies `files/` and `shared_prefs/`; key material is
  encrypted at rest, but backups should be treated as sensitive.

## 5. WebView and browser

- `ui/terminal/TerminalWebView.kt:92` calls `addJavascriptInterface(bridge, "Bridge")`.
  This exposes a native bridge to page JavaScript. It is limited to the terminal surface,
  but any content loaded there must be trusted.
- The main browser uses WebView + CDP (`cap/web`, `browser/`). CDP control is local.
- File uploads go through non-exported FileProviders with `grantUriPermissions`.
- Recommendation: keep the JS bridge surface minimal and never load untrusted third-party
  pages into the terminal WebView.

## 6. Accessibility service

`res/xml/accessibility_service.xml` requests:

- `typeAllMask` events
- `flagRetrieveInteractiveWindows`, `flagReportViewIds`, `flagIncludeNotImportantViews`
- `canPerformGestures`, `canRetrieveWindowContent`, `canTakeScreenshot`

This is the maximum practical accessibility capability. The service description
(`a11y_service_description`) states it is used on the app's virtual screen and only acts on
the main screen when the user hands over a task. Source-level enforcement of that boundary
should be treated as critical; any bypass is a high-severity issue.

## 7. Shell / ADB / Shizuku

- `cap/phone/shell/HelperHub.kt` uses one-time nonces (`HandoffNonces`) for helper handoff.
- `shell/HelperHandoffProvider.kt` is exported but permission-protected.
- ADB identity uses a keystore-backed key (`AndroidAdb.kt`).
- These paths grant near-root device control. They are opt-in and require user provisioning,
  but they represent the largest attack surface if the device is shared or compromised.

## 8. Remote/MCP endpoints

- `core/remote/RemoteHost.kt` and `app/mcp/McpRuntime.kt` expose HTTP endpoints.
- Authentication is a bearer token; `McpSettings.token()` generates a random token.
- `allowAllInterfaces` is configurable; binding to all interfaces exposes the endpoint to the
  LAN. Defaults should keep it loopback/USB unless the user opts in.
- `companions/relay` is a separate Go gateway with its own auth; reviewed only at source
  level.

## 9. Logging and data leakage

- 319 `Log.*` call sites in `:app` main. No hardcoded tokens were found in log statements,
  but several log error objects and handoff reasons. Debug/log build types enable more
  logging (`ADB_LOGS`).
- Conversation, memory and knowledge data are stored as plain files in app-private storage.
  Root/backup access can read them.
- `allowBackup="false"` prevents Android auto-backup, but the app has its own ZIP export.

## 10. Build and supply chain

- Dependencies are version-pinned in `gradle/libs.versions.toml`.
- The only local binary is `app/libs/sherpa-onnx-2.0.3-static.aar` (39 MB), with checksums
  documented in `app/libs/README.md`.
- CI uses GitHub-hosted runners, `persist-credentials: false`, and removes signing material
  after release builds.
- No dependency vulnerability scan (e.g., OWASP Dependency-Check) is configured.
- Release signing keys are repository secrets, injected only for non-PR runs.

## 11. Findings summary

| ID | Severity | Finding |
| --- | --- | --- |
| S1 | High | Accessibility service holds maximal capabilities; boundary enforcement is source-only |
| S2 | Medium | Cleartext HTTP and user CAs permitted globally |
| S3 | Medium | Exported `ExternalScheduleReceiver` without permission |
| S4 | Medium | JS bridge in terminal WebView |
| S5 | Medium | Broad device permissions (SMS, calls, contacts, secure settings) |
| S6 | Low | No automated dependency vulnerability scanning |
| S7 | Low | Sensitive data stored in plain files (encrypted keys excepted) |
| S8 | Info | Manual DI makes security-critical wiring harder to audit |

## 12. Out of scope / not verified

- Runtime permission grant flows on OEM devices.
- Actual exploitability of exported components.
- Network interception tests.
- Third-party dependency CVEs.
- Relay gateway and Python companion deep review.
