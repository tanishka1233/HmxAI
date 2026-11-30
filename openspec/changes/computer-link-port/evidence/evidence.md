# Verification and forensics of computer-link-port (issue #392)

Branch `feat/392-computer-link-port` (based on main `8d61573e`).

## Unit testing (all green)

- `:core:test :core:cliTest :app:testDebugUnitTest` passed; i18n verification (2187 resources × 10 languages),
  `updateReadme` (no difference) passes.
- New use case (`McpSettingsTest`):
  - `portChangePersistsAndReloads`: Change 9123 persistence, reread takes effect, does not affect the switch
  - `portOutsideRangeIsRejected`: 1023/65536/0/-1 Toss IllegalArgumentException, no placement
  - `handEditedPortInFileStillRead`: Manually write port into mcp.json before making changes and continue to press it to read (stock compatible)

## Real device verification (Huawei Mate X2, TET-AN50, 2026-11-08)

- Package: `:app:assemblePerf` arm64 perf package, `adb install -r` override installation (0.1.38 → this branch).
- Verify that the entire USB computer connection is open (booted by `connect-computer.sh`, i.e. the hot path.

| # | Steps | Result | Evidence |
| --- | --- | --- | --- |
| 1 | Baseline: Default port bootstrap connection | `mcp-usb.json` port 8765, `adb forward tcp:8765` followed by `/api/v1/tasks` back to normal | — |
| 2 | Settings › Connect to Computer › Advanced Settings | Added "Listening Port" line to display 8765, footnote "Port 8765. USB access will be closed after the phone restarts." | 01-port-row-default.png |
| 3 | Click the line to open the dialog box | "Default (8765)" shortcut + custom input box (only numbers, 5-digit limit), complete description copy | 02-port-dialog.png |
| 4 | Custom 9123 application | The row value changes to 9123; `connect-computer.sh` content changes to `tcp:9123`; `mcp-usb.json`'s `port`/`api_url`/`forward` are all 9123; old port 8765 connection refused (hot-rebound); `adb forward tcp:9123` after API Normal; front-end service notification "connected via USB, port 9123 (only monitored on this machine)" | 03-port-changed.png |
| 5 | Restore "Default (8765)" | Row value returns to 8765, script/info/ notifications all return to 8765, API restore available | 04-port-restored.png |

- Halfway through 8765, curl was blocked for a time. The troubleshooting was that `adb forward` on the computer side was lost after locking the phone screen (`adb forward --list`
  Only 9123 is left), the mobile phone side monitoring is always (`/proc/net/tcp6` loopback 8765) - non-application problem, the forwarding will be restored after reconstruction.
  Record it here to avoid misjudgment.
- The screenshots are all from MAX's own settings page, without personal information; they have been visually inspected one by one.
- After verification, the USB connection has been closed, all adb forwarding has been cleared, and no status changes will be retained on the phone.
