# Design: The computer connection port is customizable (issue #392)

## Context

`McpSettings` (mcp.json) already supports `port` (1024–65535, default 8765) when reading, but there is no write entry; full link dynamics at runtime:
- `McpRuntime.startServer` Use `settings.port` to build `RemoteHost` (binding failure throws exception → `McpServerState.Failed`)
- `sync()` publishes `mcp-usb.json` using the actual bound port when USB is on (`McpUsb.info(port,…)`, `forward` commands have the same origin)
- `writeUsbScript()` uses `settings.port` to generate `connect-computer.sh` (the content contains ports and is only rewritten when it changes)
- CLI reads the port from `mcp-usb.json` every time, no need to change
- `McpService` Notify copywriter with port, `onStartCommand` rebuild each time

## Goals / Non-Goals

**Goals:** The port can be changed in the advanced area, and it will take effect immediately after saving (rebinding/rewriting scripts/republishing/changing notifications); the existing manual configuration is fully compatible.

**Non-Goals:** CLI/Skill side, relay gateway (relay), automatically change the port and try again (just report an error and display it when occupied, consistent with the status quo).

## Decisions

1. **`McpSettings.setPort(port: Int)`, `port` changed from `val` to `@Volatile private var` + getter. **
   Read validation rules (1024–65535) are used as-is for setter: No silent correction outside `require` - the range constraint is blocked first in the UI dialog box, and the storage layer is covered. `save()` Originally writes the `port` field, no need to change the format.

2. **The rebinding of port changes is placed in `sync()`: `host != null && (hostListen != want || host!!.boundPort != settings.port)` is `stopListener()`. **
   `RemoteHost` binds the precise port (throw it away after occupying it), `boundPort` is the actual listening port, which can be used as the basis for change detection. No additional hostPort fields are introduced.

3. **Entry `McpRuntime.setPort(port)` = `settings.setPort` + `writeUsbScript()` + `apply()`. **
   `apply()` Follow the existing path of switches: one is on → `ensureRunning()` restart service → `onStartCommand` rebuild notification + `sync()` (rebind + republish info); both are off → only save settings, rewrite scripts. `writeUsbScript` Idempotent (the content does not change and is not written to disk).

4. **UI is placed in the "Advanced" area (now there are only two switches and port footnotes for the USB/ network). **
   Upgrade the port footer to a clickable "Listening Port" line + dialog box: default "Default 8765" + numerical input (within 5 digits, only accept numbers), the apply button is only available in 1024–65535. `ComputerAccessUi` Add `onPortChange: (Int) -> Unit` to pass to the bottom layer, which is the same as other callbacks.

## Risks / Trade-offs

- [Change the port during operation, and the session connected to the computer is disconnected] → This is the purpose of changing the port (change to an available port); `mcp-usb.json` re-publish + the script prompts a new `forward` command, and the computer can be reconnected; it is consistent with the destructiveness of changing the token and is less destructive.
- [Hot rebinding is temporarily unavailable] → The switch is stopped/started, and the path is the same; when the binding fails `McpServerState.Failed`, the reason is displayed as usual, and the user can change it again.
- [Two places for range verification (UI + require)] → UI is responsible for the experience and storage layer, and the rules have the same source of constants (1024..65535 is already on the reading side).

## Migration Plan

Pure incremental: The default behavior remains unchanged; users who have manually written `port` remain the same. Rolling back means restoring the code. mcp.json Multi-write is legal and the old code of port fields can also be read.
