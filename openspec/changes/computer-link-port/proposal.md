# The computer connection port can be customized (issue #392)

## Why

The system services of some mobile phones occupy port 8765, and the MAX computer connection (MCP/CLI cannot be used if the binding fails (issue #392). Setting storage `McpSettings` actually supports the `port` field (read and verify 1024–65535, default 8765), and all runtime links (service binding, `mcp-usb.json` connection information, `connect-computer.sh`, `adb forward` prompts, CLI dynamic read port) all have this value - only there is no write entry: none setter, UI is not set. Just add this last link.

## What Changes

- Settings › Connect to Computer › Advanced Add a new "Listening Port" line: click on the dialog box to edit (1024–65535, shortcut to restore the default 8765), save it and it will take effect.
- After saving: the listening service is hot-rebounded according to the new port (USB and network are both counted); `connect-computer.sh` is rewritten according to the new port; `mcp-usb.json` is republished when USB is on; the port in the foreground service notification is updated synchronously.
- Port verification follows the existing rules on the reading side (1024–65535); illegal input is blocked in the dialog box and will not be placed on the disk.
- The document (docs/mcp.md, etc.) adds that the port can be changed in the settings.

Not done: CLI/Skill side changes (`mika` command has dynamically read the port from `mcp-usb.json`; relay gateway (relay, public network deployment, has nothing to do with the local port of the mobile phone).

## Capabilities

### New Capabilities
- `computer-link-port`: Computer connection listening port settings, hot rebinding and script/information release linkage.

### Modified Capabilities

(There is no existing specs.)

## Impact

- `:app`
  - `settings/McpSettings.kt`: `port` can be written (`setPort`, range check, disk placement)
  - `mcp/McpRuntime.kt`: `setPort()` (write settings + rewrite USB script + `apply()`); `sync()` rebind the listener when the port changes
  - `mcp/ui/McpScreen.kt`: Advanced area "Listening port" line + edit dialog box (`ComputerAccessUi` add `onPortChange`)
  - `res/values*/strings_mcp*.xml` (10 languages)
- `docs/mcp.md` (or computer.md corresponding paragraph): one sentence
- Single test: McpSettings Port access/verification (app); `McpUsb` If there is already a port transparent transmission test, add the script to include the assertion of the new port (core)
