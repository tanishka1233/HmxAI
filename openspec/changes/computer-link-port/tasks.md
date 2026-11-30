## 1. Setup and runtime

- [x] 1.1 `McpSettings`: `port` variable + `setPort()` (1024–65535 verification, disk placement), app single test (save/out-of-bounds/default read, manual old value compatible)
- [x] 1.2 `McpRuntime.setPort()`: write settings + `writeUsbScript()` + `apply()`; `sync()` rebinds at `boundPort != settings.port`
- [x] 1.3 `McpScreen` Advanced area "Listening port" line + dialog box (default 8765 shortcut + digital input verification), `ComputerAccessUi.onPortChange` wiring

## 2. Copywriting and documentation

- [x] 2.1 String ×10 (port line, dialog box title/description/range prompt/restore default/application)
- [x] 2.2 docs/mcp.md (or corresponding paragraph) add one sentence and the port can be changed

## 3. Verification

- [x] 3.1 `./gradlew :core:test :core:cliTest :app:testDebugUnitTest` All green; i18n verification, updateReadme confirmation
- [x] 3.2 Real machine: Change port 9123 → Script/`mcp-usb.json`/Notification/`curl :9123` Full link verification → Restore 8765 and verify again; evidence collection `evidence/`
- [ ] 3.3 Submit, push fork, create PR association #392
